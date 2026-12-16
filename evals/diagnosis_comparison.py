"""Summarize the diagnosis prompt comparison and its groundedness review."""

import argparse
from collections import Counter
from pathlib import Path
import json

from diagnosis_summary import FIXTURE, percentile, sha256

VARIANTS = ("current_rrf", "log_only", "log_first_rrf")


def summarize(capture, review):
    data = FIXTURE.read_bytes()
    expected = {row["id"]: row["expectedSeverity"] for row in json.loads(data)}
    if capture["dataset_sha256"] != sha256(data).hexdigest() or not capture.get("finished_utc"):
        raise ValueError("Expected a complete capture for the original diagnosis fixture")
    if capture["started_utc"] != review["capture_started_utc"]:
        raise ValueError("Review belongs to another capture")
    rows = {(row["variant"], row["result"]["id"]): row for row in capture["cases"]}
    required = {(variant, case) for variant in VARIANTS for case in expected}
    if rows.keys() != required or len(rows) != len(capture["cases"]):
        raise ValueError("Expected one capture per variant and case")
    scores = {(row["variant"], row["id"]): row for row in review["cases"]}
    valid = {key for key, row in rows.items() if row["result"]["status"] == "valid"}
    if scores.keys() != valid or len(scores) != len(review["cases"]):
        raise ValueError("Expected one review of each valid response")
    for row in scores.values():
        if type(row["grounded"]) is not bool or not row["note"].strip():
            raise ValueError("Grounding decisions need a boolean and a note")
    if any(rows["log_only", case]["retrievedChunkIds"] for case in expected):
        raise ValueError("Log-only results must not contain retrieved chunks")
    totals = {}
    for variant in VARIANTS:
        results = [rows[variant, case]["result"] for case in expected]
        times = [result["latencyMs"] for result in results]
        totals[variant] = {
            "cases": len(results),
            "statuses": dict(Counter(result["status"] for result in results)),
            "grounded": sum(scores[key]["grounded"] for key in scores if key[0] == variant),
            "severity_matches": sum(result["status"] == "valid"
                                    and result["response"]["severity"] == expected[result["id"]]
                                    for result in results),
            "p95_ms": percentile(times, 0.95),
        }
    totals["same_ordered_chunks"] = sum(
        rows["current_rrf", case]["retrievedChunkIds"] == rows["log_first_rrf", case]["retrievedChunkIds"]
        for case in expected
    )
    return totals


if __name__ == "__main__":
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument("capture", type=Path)
    args.add_argument("review", type=Path)
    paths = args.parse_args()
    print(json.dumps(summarize(json.loads(paths.capture.read_text(encoding="utf-8")),
                              json.loads(paths.review.read_text(encoding="utf-8"))), indent=2))
