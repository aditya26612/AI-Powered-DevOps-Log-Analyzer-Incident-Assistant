"""Compare guarded and hybrid recommendations from the same paired run."""
from collections import Counter
import json
from diagnosis_advice import decode
from diagnosis_split import read
from diagnosis_summary import FIXTURE, percentile, sha256


def summarize(run):
    previous, key = read("noaction-capture"), read("advice-key")
    parent = read("split-capture")
    fixture = FIXTURE.read_bytes()
    ids = [x["id"] for x in json.loads(fixture)]
    if (not run.get("finished_utc") or run["parent_started_utc"] != parent["started_utc"]
            or len(ids) != 20 or len(set(ids)) != 20 or set(ids) != set(key)
            or run["dataset_sha256"] != sha256(fixture).hexdigest()):
        raise ValueError("Incomplete run or mismatched fixture")
    for k in ("menu", "temperature", "models", "max_output_tokens", "recommendation_template"):
        if run[k] != previous[k]:
            raise ValueError("Changed condition: " + k)
    menu = dict(line.split(" - ", 1) for line in run["menu"].splitlines())
    frozen = {row["id"]: row["first"]["response"] for row in parent["cases"]}
    routine = {x["id"]: x["rule"] for x in previous["cases"] if x.get("rule")}
    variants = ("guarded", "hybrid")
    order = [(c, variants[(i+j) % 2]) for i, c in enumerate(ids) for j in range(2)]
    rows = {}
    for pair, r in zip(order, run["cases"], strict=True):
        c, v = pair
        if (pair != (r["id"], r["variant"]) or r["candidateIds"] or r["retrievedChunkIds"]
                or any(r["response"][k] != frozen[c][k] for k in ("summary", "rootCause", "severity"))):
            raise ValueError("Inputs changed: " + c)
        rule = r.get("rule")
        if c in routine:
            if rule != routine[c] or "operationalCode" in r:
                raise ValueError("Changed no-action handling")
            path, code = "routine", "NONE"
        elif rule:
            path, code = "operational", r["operationalCode"]
            if v != "hybrid" or code not in menu or code == "NONE":
                raise ValueError("Unexpected override")
        else:
            path, code = "model", decode(r.get("raw", "").strip(), menu)
            if (r["status"] == "accepted") != bool(code):
                raise ValueError("Incorrect model status")
        if (bool(rule) != (r["status"] == "deterministic") or (rule and "raw" in r)
                or menu.get(code) != r["response"]["recommendation"]):
            raise ValueError("Decision mismatch: " + c)
        rows[pair] = dict(path=path, rule=rule, code=code, match=code in key[c], ms=r["recommendationMs"])
    totals = {}
    for v in variants:
        batch = [rows[c, v] for c in ids]
        times = [x["ms"] for x in batch]
        totals[v] = dict(matches=sum(x["match"] for x in batch),
                         paths=dict(Counter(x["path"] for x in batch)),
                         correct=dict(Counter(x["path"] for x in batch if x["match"])),
                         p50_ms=percentile(times, .50), p95_ms=percentile(times, .95))
    return dict(totals=totals,
                rule_only_matches=sum(rows[c, "guarded" if rows[c, "hybrid"]["path"] == "model"
                                           else "hybrid"]["match"] for c in ids),
                details=[dict(id=c, expected=key[c], guarded=rows[c, "guarded"], hybrid=rows[c, "hybrid"])
                         for c in ids])


if __name__ == "__main__":
    print(json.dumps(summarize(read("hybrid-capture")), indent=2))
