"""Offline paired action scoring. The Java runner never reads the key."""
import json
import re
from collections import Counter
from datetime import datetime
from pathlib import Path
from diagnosis_advice import decode
from diagnosis_split import read
from diagnosis_summary import percentile, sha256

BASE = Path(__file__).resolve().parent
ROOT = BASE.parent
ARMS = ("guarded", "hybrid")


def golden(version="v1"):
    if version not in ("v1", "v2"):
        raise ValueError("Unknown golden set")
    manifest = json.loads((BASE / f"action-golden-manifest-{version}.json").read_bytes())
    for path, digest in manifest["sha256"].items():
        if sha256((ROOT / path).read_bytes().replace(b"\r\n", b"\n")).hexdigest() != digest:
            raise ValueError("Frozen file changed: " + path)
    raw = (BASE / f"action-golden-{version}.json").read_bytes()
    inputs = json.loads(raw)
    key = json.loads((BASE / f"action-golden-key-{version}.json").read_bytes())
    ids = [x["id"] for x in inputs]

    def normalize(row):
        return " ".join(re.findall(r"[a-z0-9]+", row["message"].lower()))

    old = {normalize(x) for path in manifest["checked_against"]
           for x in json.loads((ROOT / path).read_bytes())}
    new = {normalize(x) for x in inputs}
    if len(ids) != 32 or len(set(ids)) != 32 or set(ids) != set(key) or len(new) != 32 or new & old:
        raise ValueError("Unexpected overlap, duplicates or missing labels")
    return ids, key, manifest, sha256(raw).hexdigest()


def summarize(run, arms=ARMS, version="v1"):
    control, candidate = arms
    if version == "v2":
        if arms != ("hybrid", "contextual") or run.get("diagnosis_source") != "fresh-log-only-v2":
            raise ValueError("Expected fresh paired holdout")
    elif arms == ("hybrid", "contextual"):
        if run["diagnoses"] != read("golden-capture")["diagnoses"]:
            raise ValueError("Saved diagnosis drift")
    ids, key, manifest, digest = golden(version)
    prior = read("hybrid-capture")
    if (not run.get("finished_utc") or run["dataset_sha256"] != digest
            or datetime.fromisoformat(run["started_utc"].replace("Z", "+00:00")) <= datetime.fromisoformat(manifest["frozen_utc"])):
        raise ValueError("Incomplete capture or incorrect freeze")
    for field in ("models", "menu", "recommendation_template", "temperature", "max_output_tokens"):
        if run[field] != prior[field]:
            raise ValueError("Changed condition: " + field)
    if run["diagnosis_template_sha256"] != read("split-capture")["diagnosis_template_sha256"]:
        raise ValueError("Diagnosis prompt drift")
    menu = dict(line.split(" - ", 1) for line in run["menu"].splitlines())
    categories = Counter(x["group"] for x in key.values())
    if sorted(categories.values()) != [8, 8, 8, 8]:
        raise ValueError("Unexpected group counts")
    if [x["id"] for x in run["diagnoses"]] != ids:
        raise ValueError("Missing diagnosis")
    detail = {}
    for i, (c, first) in enumerate(zip(ids, run["diagnoses"], strict=True)):
        label = key[c]
        allowed = {label["preferred"], *label["alternatives"]}
        if not allowed <= menu.keys() or not label["rationale"]:
            raise ValueError("Bad key: " + c)
        detail[c] = dict(group=label["group"], preferred=label["preferred"])
        for j in range(2):
            r = run["cases"][2*i+j]
            arm = arms[(i+j) % 2]
            if r["id"] != c or r["variant"] != arm or r["candidateIds"] or r["retrievedChunkIds"]:
                raise ValueError("Unexpected inputs: " + c)
            for field in ("summary", "rootCause", "severity"):
                original = first["response"][field] if first["status"] == "valid" else ""
                if r["response"][field] != original:
                    raise ValueError("Shared input drift: " + c)
            if r.get("rule"):
                code = r.get("operationalCode", "NONE")
                path = "routine" if code == "NONE" else "operational"
                if (path == "operational" and arm == "guarded") or code not in menu or "raw" in r:
                    raise ValueError("Invalid rule decision: " + c)
            else:
                path = "model"
                code = decode(r.get("raw", "").strip(), menu)
                if (r["status"] == "accepted") != bool(code):
                    raise ValueError("Decoder mismatch: " + c)
            if ((r["status"] == "deterministic") != (path != "model")
                    or menu.get(code) != r["response"]["recommendation"] or r["recommendationMs"] < 0):
                raise ValueError("Bad decision: " + c)
            detail[c][arm] = dict(code=code, exact=code == label["preferred"], acceptable=code in allowed,
                                  ms=r["recommendationMs"], path=path, status=r["status"], rule=r.get("rule"))
        a, b = detail[c][control], detail[c][candidate]
        if (a["path"] == "routine" or (arms == ARMS and b["path"] == "routine")) and a["rule"] != b["rule"]:
            raise ValueError("Routine decision drift")
    if len(run["cases"]) != 64:
        raise ValueError("Unexpected count")

    def metrics(rows):
        return dict(n=len(rows), exact=sum(x["exact"] for x in rows),
                    acceptable=sum(x["acceptable"] for x in rows))

    totals = {}
    for arm in arms:
        batch = [x[arm] for x in detail.values()]
        times = [r["ms"] for r in batch]
        totals[arm] = dict(**metrics(batch), statuses=dict(Counter(r["status"] for r in batch)),
            by_group={g:metrics([x[arm] for x in detail.values() if x["group"] == g]) for g in categories},
            by_path={p:metrics([r for r in batch if r["path"] == p]) for p in ("routine","operational","model")},
            false_none=[c for c,x in detail.items() if x[arm]["code"] == "NONE" and x["preferred"] != "NONE"],
            p50_ms=percentile(times, .50), p95_ms=percentile(times, .95))
    return dict(totals=totals, diagnosis_statuses=dict(Counter(d["status"] for d in run["diagnoses"])),
                gained=[c for c,x in detail.items() if x[candidate]["exact"] and not x[control]["exact"]],
                lost=[c for c,x in detail.items() if x[control]["exact"] and not x[candidate]["exact"]],
                rule_only_exact=sum(x[control if x[candidate]["path"] == x[control]["path"] == "model" else candidate]["exact"]
                                    for x in detail.values()), details=detail)


if __name__ == "__main__":
    import argparse
    parser = argparse.ArgumentParser()
    modes = parser.add_mutually_exclusive_group()
    modes.add_argument("--context", action="store_true")
    modes.add_argument("--holdout", action="store_true")
    args = parser.parse_args()
    if args.holdout:
        raw = json.loads((BASE / "results/diagnosis-context-capture-v2.json").read_bytes())
        result = summarize(raw, ("hybrid", "contextual"), "v2")
    elif args.context:
        result = summarize(read("context-capture"), ("hybrid", "contextual"))
    else:
        result = summarize(read("golden-capture"))
    print(json.dumps(result, indent=2))
