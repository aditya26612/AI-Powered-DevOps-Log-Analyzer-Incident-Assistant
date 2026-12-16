"""Paired no-action evaluation. Rule-only replay reuses the control decisions."""
from collections import Counter
import json
from diagnosis_advice import decode
from diagnosis_split import read
from diagnosis_summary import FIXTURE, percentile, sha256


def summarize(run):
    prior = read("relevance-capture")
    parent = read("split-capture")
    key = read("advice-key")
    data = FIXTURE.read_bytes()
    cases = [item["id"] for item in json.loads(data)]
    if (not run.get("finished_utc") or run["parent_started_utc"] != parent["started_utc"]
            or run["dataset_sha256"] != sha256(data).hexdigest()
            or set(cases) != set(key) or len(cases) != len(key) or len(cases) != 20):
        raise ValueError("Incomplete or incompatible evidence")
    for field in ("models", "temperature", "max_output_tokens", "menu", "recommendation_template"):
        if run[field] != prior[field]:
            raise ValueError("Changed condition: " + field)
    frozen = {x["id"]: x["first"]["response"] for x in parent["cases"]}
    menu = dict(line.split(" - ", 1) for line in run["menu"].splitlines())
    variants = ("none", "guarded")
    pairs = [(c, variants[(i+j) % 2]) for i, c in enumerate(cases) for j in range(2)]
    rows = {}
    for pair, row in zip(pairs, run["cases"], strict=True):
        c, variant = pair
        if (pair != (row["id"], row["variant"]) or row["candidateIds"] or row["retrievedChunkIds"]
                or any(row["response"][k] != frozen[c][k] for k in ("summary", "severity", "rootCause"))):
            raise ValueError("Unexpected retrieval, order or diagnosis: " + c)
        rule = row.get("rule")
        if rule:
            if variant != "guarded" or "raw" in row or row["status"] != "deterministic":
                raise ValueError("Invalid bypass: " + c)
            code = "NONE"
        else:
            code = decode(row.get("raw", "").strip(), menu)
            if row["status"] == "deterministic" or (row["status"] == "accepted") != bool(code):
                raise ValueError("Bad model decision: " + c)
        if row["response"]["recommendation"] != menu.get(code):
            raise ValueError("Action mismatch: " + c)
        rows[pair] = dict(code=code, match=code in key[c], rule=rule,
                          ms=row["recommendationMs"], status=row["status"])
    totals = {}
    for variant in variants:
        group = [rows[c, variant] for c in cases]
        times = [x["ms"] for x in group]
        totals[variant] = dict(
            statuses=dict(Counter(x["status"] for x in group)),
            matches=sum(x["match"] for x in group),
            correct_none=sum(x["code"] == "NONE" and x["match"] for x in group),
            false_none=[c for c in cases if rows[c, variant]["code"] == "NONE" and "NONE" not in key[c]],
            p50_ms=percentile(times, .50), p95_ms=percentile(times, .95))
    bypass = [c for c in cases if rows[c, "guarded"]["rule"]]
    return dict(totals=totals, bypass=bypass,
                false_bypass=[c for c in bypass if "NONE" not in key[c]],
                rule_only_matches=sum(rows[c, "guarded" if c in bypass else "none"]["match"] for c in cases),
                other_changes=[c for c in cases if c not in bypass
                               and rows[c, "none"]["code"] != rows[c, "guarded"]["code"]],
                details=[dict(id=c, expected=key[c], control=rows[c, "none"], guarded=rows[c, "guarded"])
                         for c in cases])


if __name__ == "__main__":
    print(json.dumps(summarize(read("noaction-capture")), indent=2))
