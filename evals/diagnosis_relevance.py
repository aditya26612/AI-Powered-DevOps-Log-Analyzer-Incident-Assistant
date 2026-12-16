"""Recompute the paired recommendation retrieval experiment from saved evidence."""
import json
from collections import Counter
from diagnosis_advice import decode
from diagnosis_summary import FIXTURE, percentile, sha256
from diagnosis_split import read

VARIANTS = ("rrf", "none", "filtered")


def keep(terms):
    return len(set(terms)) >= 2 or any(
        len(t) >= 5 and any(c.isalpha() for c in t) and any(c.isdigit() for c in t)
        for t in terms)


def summarize(run):
    parent = read("split-capture")
    prior = read("advice-capture")
    key = read("advice-key")
    fixture = FIXTURE.read_bytes()
    ids = [x["id"] for x in json.loads(fixture)]
    if (not run.get("finished_utc") or run["parent_started_utc"] != parent["started_utc"]
            or run["dataset_sha256"] != sha256(fixture).hexdigest()
            or len(set(ids)) != 20 or set(ids) != set(key)):
        raise ValueError("Incomplete run or mismatched fixture")
    for field in ("models", "temperature", "max_output_tokens", "recommendation_template",
                  "menu", "dataset_sha256", "prompt_sha256"):
        if run[field] != prior[field]:
            raise ValueError("Changed condition: " + field)
    menu = dict(line.split(" - ", 1) for line in run["menu"].splitlines())
    frozen = {x["id"]: x["first"]["response"] for x in parent["cases"]}
    expected = [(case, VARIANTS[(i + j) % 3]) for i, case in enumerate(ids) for j in range(3)]
    rows = {}
    for pair, row in zip(expected, run["cases"], strict=True):
        case, variant = pair
        if pair != (row["id"], row["variant"]):
            raise ValueError("Wrong order: " + case)
        if any(row["response"][k] != frozen[case][k] for k in ("summary", "rootCause", "severity")):
            raise ValueError("Diagnosis drift: " + case)
        candidates = row["candidateIds"]
        if variant == "none" and candidates:
            raise ValueError("Retrieval in control")
        selected = candidates
        if variant == "filtered":
            overlap = row["sharedTerms"]
            if set(overlap) != set(candidates):
                raise ValueError("Missing overlap evidence")
            selected = [c for c in candidates if keep(overlap[c])]
        if selected != row["retrievedChunkIds"]:
            raise ValueError("Unexpected context: " + case)
        code = decode(row.get("raw", "").strip(), menu)
        if ((row["status"] == "accepted") != bool(code)
                or row["response"]["recommendation"] != menu.get(code)):
            raise ValueError("Decoder mismatch: " + case)
        rows[pair] = dict(code=code, match=code in key[case], latency_ms=row["recommendationMs"],
                          status=row["status"], candidates=candidates, context=selected)

    def compare(left, right):
        return {name: [c for c in ids if rows[c, left]["match"] == old and rows[c, right]["match"] != old]
                for name, old in (("gained", False), ("lost", True))}

    totals = {}
    for variant in VARIANTS:
        batch = [rows[c, variant] for c in ids]
        totals[variant] = dict(
            statuses=dict(Counter(x["status"] for x in batch)),
            matches=sum(x["match"] for x in batch),
            correct_none=sum(x["code"] == "NONE" and x["match"] for x in batch),
            candidates=sum(len(x["candidates"]) for x in batch),
            retained=sum(len(x["context"]) for x in batch),
            with_context=sum(bool(x["context"]) for x in batch),
            p50_ms=percentile([x["latency_ms"] for x in batch], .5),
            p95_ms=percentile([x["latency_ms"] for x in batch], .95))
    return dict(totals=totals,
                candidate_drift=[c for c in ids if rows[c, "rrf"]["candidates"] != rows[c, "filtered"]["candidates"]],
                rrf_to_filtered=compare("rrf", "filtered"), none_to_filtered=compare("none", "filtered"),
                cases=[dict(id=c, expected=key[c], **{v: rows[c, v] for v in VARIANTS}) for c in ids])


if __name__ == "__main__":
    print(json.dumps(summarize(read("relevance-capture")), indent=2))
