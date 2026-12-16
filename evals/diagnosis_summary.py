"""Join a diagnosis capture to case-specific reviewer decisions."""

import argparse
from collections import Counter
from hashlib import sha256
import json
import math
from pathlib import Path

CRITERIA = ("finding", "grounded", "action")
FIXTURE = (Path(__file__).resolve().parents[1] / "llm-service/src/test/resources/evals/diagnosis-v1.json")


def percentile(samples, level):
    return sorted(samples)[math.ceil(level * len(samples)) - 1] if samples else None


def summarize(capture, review):
    fixtures = json.loads(FIXTURE.read_text(encoding="utf-8"))
    expected = {case["id"]: case for case in fixtures}
    assert capture["dataset_sha256"] == sha256(FIXTURE.read_bytes()).hexdigest()
    assert capture["finished_utc"] and capture["planned_cases"] == len(expected)
    reviewed = {row["id"]: row for row in review["cases"]}
    outputs = {row["id"]: row for row in capture["cases"]}
    assert len(outputs) == len(capture["cases"]) and set(outputs) == set(expected)
    assert len(reviewed) == len(review["cases"])
    assert review["capture_started_utc"] == capture["started_utc"]
    assert set(reviewed) == {key for key, row in outputs.items() if row["status"] == "valid"}

    totals = dict.fromkeys((*CRITERIA, "severity_matches", "complete_quality_pass"), 0)
    cases = []
    for key, output in outputs.items():
        if key not in reviewed:
            continue
        row = reviewed[key]
        assert row["note"].strip() and all(type(row[name]) is bool for name in CRITERIA)
        severity_matches = output["response"]["severity"] == expected[key]["expectedSeverity"]
        reviewed_case = {name: row[name] for name in CRITERIA}
        reviewed_case["severity_matches"] = severity_matches
        reviewed_case["complete_quality_pass"] = all(reviewed_case.values())
        for name, passed in reviewed_case.items():
            totals[name] += int(passed)
        cases.append({"id": key, **reviewed_case, "note": row["note"]})

    latency = [row["latencyMs"] for row in outputs.values()]
    valid_latency = [row["latencyMs"] for row in outputs.values() if row["status"] == "valid"]
    return {
        "planned": len(expected),
        "status_counts": dict(Counter(row["status"] for row in outputs.values())),
        "reviewed_valid": len(reviewed),
        "quality_counts": totals,
        "latency_ms_all": {"p50": percentile(latency, 0.50), "p95": percentile(latency, 0.95)},
        "latency_ms_valid": {"p50": percentile(valid_latency, 0.50), "p95": percentile(valid_latency, 0.95)},
        "cases": cases,
    }


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("capture", type=Path)
    parser.add_argument("review", type=Path)
    args = parser.parse_args()
    capture = json.loads(args.capture.read_text(encoding="utf-8"))
    review = json.loads(args.review.read_text(encoding="utf-8"))
    print(json.dumps(summarize(capture, review), indent=2))
