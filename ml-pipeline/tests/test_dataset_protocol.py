import json
from dataclasses import replace
from datetime import datetime, timedelta, timezone

import numpy as np
import pytest

from app.verification import dataset_protocol as protocol
from app.verification.dataset_validation import Event, load_events, profile


ROW = dict(log_id="a", message="hello", level="INFO", service_name="checkout",
           timestamp="2026-01-01T00:00:00Z", is_true_anomaly=False)


@pytest.mark.parametrize("change", [
    {"message": " "}, {"service_name": None}, {"log_id": ""}, {"level": "INVALID"},
    {"timestamp": "yesterday"}, {"timestamp": "2026-01-01"}, {"is_true_anomaly": "false"},
    {"is_true_anomaly": 1}, {"is_anomaly": True}, {"label_scope": "session"},
])
def test_rejects_invalid_events_before_coercion(tmp_path, change):
    path = tmp_path / "events.json"
    path.write_text(json.dumps([{**ROW, **change}]))
    with pytest.raises(ValueError, match="invalid record 1"):
        load_events("synthetic", path)


@pytest.mark.parametrize("rows", [
    [], [ROW, ROW], [ROW, {**ROW, "log_id": "b", "message": " HELLO ", "is_true_anomaly": True}]
])
def test_rejects_empty_duplicate_and_conflicting_data(tmp_path, rows):
    path = tmp_path / "events.json"
    path.write_text(json.dumps(rows))
    with pytest.raises(ValueError):
        load_events("synthetic", path)


def test_diagnostic_sources_keep_uncertain_and_blank_probes_out_of_training():
    baseline, _ = load_events("baseline")
    challenge, _ = load_events("challenge")
    assert profile(baseline)["uncertain"] == 2
    assert profile(challenge)["blank_messages"] == 1
    with pytest.raises(ValueError, match="timestamps"):
        protocol.partition(challenge)


def test_current_corpus_deterministic_partition_and_exclusions():
    events, _ = load_events("synthetic")
    parts = protocol.partition(events)
    assert parts == protocol.partition(events[::-1])
    assert {e.service for e in parts["service"]} == {"docker-daemon"}
    assigned = {e.uid for group in parts.values() for e in group}
    kept = {e.template for group in parts.values() for e in group}
    assert all(e.template in kept for e in events if e.uid not in assigned)
    assert all({e.label for e in group} == {True, False} for group in parts.values())
    assert max(e.timestamp for e in parts["train"]) < min(e.timestamp for e in parts["validation"])
    for a, b in protocol.combinations(parts, 2):
        overlap = protocol.overlap(parts[a], parts[b])
        assert overlap["uid"] == overlap["normalized"] == overlap["template"] == 0
        if "service" in (a, b):
            assert overlap["service"] == 0


@pytest.fixture
def parts():
    start = datetime(2026, 1, 1, tzinfo=timezone.utc)
    return {role: [Event(role, role + " 12", "INFO", role, start + timedelta(hours=i), True)]
            for i, role in enumerate(protocol.ROLES)}


@pytest.mark.parametrize("role,change", [
    ("validation", {"uid": "train"}), ("template", {"message": "  TRAIN   12 "}),
    ("validation", {"message": "train 56"}), ("service", {"service": "train"}),
    ("validation", {"timestamp": datetime(2026, 1, 1, tzinfo=timezone.utc)}),
    ("validation", {"label": None}),
])
def test_leakage_and_unknown_targets_fail_before_fit(parts, role, change, monkeypatch):
    parts[role][0] = replace(parts[role][0], **change)
    monkeypatch.setattr(protocol, "IsolationForest", lambda **kw: pytest.fail("fit reached"))
    with pytest.raises(ValueError):
        protocol.evaluate(parts)


def test_only_training_features_reach_fit_and_cutoff_is_strict(parts, monkeypatch):
    calls = []

    class Forest:
        def __init__(self, **kwargs):
            pass

        def fit(self, matrix):
            calls.append(("fit", matrix))

        def decision_function(self, matrix):
            calls.append(("score", matrix))
            return np.array([-0.02])

    def build(self, rows):
        assert all(row.is_anomaly is None and row.log_id is None for row in rows)
        return [row.service_name for row in rows]

    monkeypatch.setattr(protocol, "IsolationForest", Forest)
    monkeypatch.setattr(protocol.FeatureMatrixBuilder, "build", build)
    results = protocol.evaluate(parts)
    assert calls == [("fit", ["train"]), ("score", ["validation"]),
                     ("score", ["template"]), ("score", ["service"])]
    assert all(metrics["fn"] == 1 for metrics in results.values())


def test_manifest_drift_blocks_evaluation(monkeypatch, parts):
    monkeypatch.setattr(protocol, "partition", lambda events: parts)
    monkeypatch.setattr(protocol, "load_events", lambda source: (parts["train"], "old"))
    digest = protocol.run()["manifest_sha256"]
    monkeypatch.setattr(protocol, "load_events", lambda source: (parts["train"], "new"))
    monkeypatch.setattr(protocol, "evaluate", lambda data: pytest.fail("fit reached"))
    with pytest.raises(ValueError, match="manifest changed"):
        protocol.run(score=True, expected=digest)
