"""Score a saved split diagnosis experiment against the original comparison."""
import json
from pathlib import Path
from collections import Counter

from diagnosis_summary import FIXTURE, percentile
from diagnosis_comparison import summarize as baseline_summary

RESULTS = Path(__file__).parent / "results"


def read(name):
    return json.loads((RESULTS / f"diagnosis-{name}-v1.json").read_bytes())


def is_json_object(text):
    try:
        return isinstance(json.loads(text), dict)
    except json.JSONDecodeError:
        return False


def summarize(run, review):
    baseline = read("comparison-capture")
    previous = baseline_summary(baseline, read("comparison-review"))
    expected = {x["id"]: x["expectedSeverity"] for x in json.loads(FIXTURE.read_bytes())}
    if not run.get("finished_utc") or review["capture_started_utc"] != run["started_utc"]:
        raise ValueError("Incomplete capture or review for another run")
    for key in ("dataset_sha256", "models", "temperature", "max_output_tokens", "prompt_sha256"):
        if run[key] != baseline[key]:
            raise ValueError(f"Baseline mismatch: {key}")
    if run["diagnosis_template_sha256"] != baseline["variant_prompt_sha256"]["log_only"]:
        raise ValueError("First pass differs from log-only template")
    rows = run["cases"]
    if len(rows) != 20 or [x["id"] for x in rows] != list(expected):
        raise ValueError("Expected the original twenty cases in order")
    valid = {x["id"]: x for x in rows if x["status"] == "valid"}
    grades = {x["id"]: x for x in review["cases"]}
    if set(valid) != set(grades) or len(grades) != len(review["cases"]):
        raise ValueError("Review each valid case once")
    chunks = {x["result"]["id"]: x["retrievedChunkIds"] for x in baseline["cases"]
              if x["variant"] == "current_rrf"}
    for key, row in valid.items():
        first = row["first"]
        if first["id"] != key or first["status"] != "valid" or not row["response"]["recommendation"].strip():
            raise ValueError(key)
        for field in ("summary", "rootCause", "severity"):
            if row["response"][field] != first["response"][field]:
                raise ValueError(f"{key}: changed {field}")
        if (not all(type(grades[key][k]) is bool for k in
                    ("grounded", "advice_grounded", "action_usable")) or not grades[key]["note"].strip()):
            raise ValueError("Missing grounding decision")
    return {
        "baseline": previous,
        "split": {
            "cases": len(rows),
            "statuses": dict(Counter(row["status"] for row in rows)),
            "diagnosis_grounded": sum(g["grounded"] for g in grades.values()),
            "full_grounded": sum(g["grounded"] and g["advice_grounded"] for g in grades.values()),
            "json_object_advice": sum(is_json_object(x["response"]["recommendation"]) for x in valid.values()),
            "usable_actions": sum(g["action_usable"] for g in grades.values()),
            "severity_matches": sum(x["response"]["severity"] == expected[k] for k, x in valid.items()),
            "p95_ms": percentile([x["latencyMs"] for x in rows], .95),
            "diagnosis_p95_ms": percentile([x["first"]["latencyMs"] for x in rows], .95),
            "recommendation_p95_ms": percentile([x["recommendationMs"] for x in rows
                                                 if "recommendationMs" in x], .95),
            "frozen_diagnoses": len(valid),
            "same_ordered_chunks_as_current_rrf": sum(x.get("retrievedChunkIds") == chunks[x["id"]]
                                                      for x in rows),
        },
    }


if __name__ == "__main__":
    print(json.dumps(summarize(read("split-capture"), read("split-review")), indent=2))
