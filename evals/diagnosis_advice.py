"""Recompute the isolated action-selection experiment from saved synthetic evidence."""
import json
from collections import Counter
from diagnosis_summary import FIXTURE, percentile
from diagnosis_split import read, summarize as split_summary


def unique_fields(pairs):
    if len(dict(pairs)) != len(pairs):
        raise ValueError("duplicate code")
    return dict(pairs)


def decode(raw, menu):
    try:
        data = json.loads(raw, object_pairs_hook=unique_fields)
    except (ValueError, TypeError):
        return None
    if (isinstance(data, dict) and set(data) == {"code"}
            and isinstance(data["code"], str) and data["code"] in menu):
        return data["code"]
    return None


def score(run, plain=False):
    parent, grades = read("split-capture"), read("split-review")
    old = split_summary(parent, grades)["split"]
    if not run.get("finished_utc") or run["parent_started_utc"] != parent["started_utc"]:
        raise ValueError("Incomplete or mismatched run")
    for key in ("dataset_sha256", "models", "temperature", "max_output_tokens", "prompt_sha256"):
        if parent[key] != run[key]:
            raise ValueError(key)
    menu = dict(line.split(" - ", 1) for line in run["menu"].splitlines())
    expected = read("advice-key")
    labels = {x["id"]: x["expectedSeverity"] for x in json.loads(FIXTURE.read_bytes())}
    grounded = {x["id"]: x["grounded"] for x in grades["cases"]}
    if set(expected) != set(labels) or not all(set(v) <= menu.keys() for v in expected.values()):
        raise ValueError("Action key mismatch")
    counts = Counter()
    detail = []
    changed_chunks = []
    for row, before in zip(run["cases"], parent["cases"], strict=True):
        key = row["id"]
        if key != before["id"] or not row["retrievedChunkIds"]:
            raise ValueError("Wrong case or absent runbooks: " + key)
        if row["retrievedChunkIds"] != before["retrievedChunkIds"]:
            changed_chunks.append(key)
        response = row["response"]
        if any(response[k] != before["first"]["response"][k] for k in ("summary", "rootCause", "severity")):
            raise ValueError("Frozen diagnosis changed: " + key)
        raw = row.get("raw", "").strip()
        code = (raw if raw in menu else None) if plain else decode(raw, menu)
        if (row["status"] == "accepted") != bool(code) or response["recommendation"] != menu.get(code):
            raise ValueError("Decoder mismatch: " + key)
        match = code in expected[key]
        counts["severity_matches"] += response["severity"] == labels[key]
        counts["accepted"] += bool(code)
        counts["action_matches"] += match
        counts["grounded_with_matching_action"] += grounded[key] and match
        detail.append(dict(id=key, code=code, action_match=match, previously_usable=next(
            x["action_usable"] for x in grades["cases"] if x["id"] == key)))
    return dict(cases=len(detail), changed_chunks=changed_chunks, **counts, diagnosis_grounded=sum(grounded.values()),
                p95_ms=percentile([x["recommendationMs"] for x in run["cases"]], .95),
                previous_advice_p95_ms=old["recommendation_p95_ms"], details=detail)


if __name__ == "__main__":
    print(json.dumps({"plain": score(read("advice-plain"), plain=True),
                      "json": score(read("advice-capture"))}, indent=2))
