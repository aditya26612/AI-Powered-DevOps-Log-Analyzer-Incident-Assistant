"""Shadow failures must remain observable without changing primary inference."""
from datetime import datetime, timezone
from threading import Event
from types import SimpleNamespace

import numpy as np
import pytest

from app.api.v1.dependencies import get_prediction_service
from app.bootstrap import prediction
from app.core.config import Settings
from app.domain.log_entry import LogEntry
from app.services.prediction_service import PredictionService
from app.services.preprocessing_service import PreprocessingService
from app.services.shadow_recorder import ShadowAuditRecorder


LOG = LogEntry(datetime(2026, 1, 1, tzinfo=timezone.utc), "INFO", "private-service", "private-log")


def service(score, recorder=None, background=False):
    builder = SimpleNamespace(build=lambda logs: np.zeros((len(logs), 1)))
    return PredictionService(
        model=SimpleNamespace(decision_function=lambda x: np.full(len(x), 0.1)),
        feature_builder=builder, preprocessor=PreprocessingService(None),
        metadata=SimpleNamespace(model_version="1.0.0"),
        shadow_model=SimpleNamespace(decision_function=score),
        shadow_feature_builder=builder, shadow_recorder=recorder, background_shadow=background,
    )


@pytest.mark.parametrize("scores", [
    [0], [0, 0, 0], [[0], [0]], [0, np.nan], [0, np.inf], [0, -1.01],
    [0, 1.01], ["0", "1"], [True, False],
])
def test_invalid_batch_rejected_without_partial_audit(tmp_path, scores):
    recorder = ShadowAuditRecorder(tmp_path / "audit.jsonl")
    model = service(lambda _: scores, recorder)
    rows = model.predict_batch([LOG, LOG])
    assert all(row.prediction == 1 and row.decision_score == 0.1 for row in rows)
    assert all(row.shadow_prediction is None and row.shadow_decision_score is None for row in rows)
    assert model.shadow_stats()["invalid_scores"] == 2
    assert model.shadow_stats()["completed"] == 0
    assert not recorder.output_path.exists()


def test_bad_candidate_threshold_preserves_primary(monkeypatch):
    settings = Settings(_env_file=None, ACTIVE_MODEL="v1", MODEL_PATH="", ANOMALY_THRESHOLD=None,
                        SHADOW_MODE_ENABLED=True, CANDIDATE_THRESHOLD=0.0)
    monkeypatch.setattr(prediction, "get_settings", lambda: settings)
    model = prediction.PredictionBootstrap.create()
    try:
        assert model.shadow_stats()["enabled"] is False
        assert model.metadata.model_version == "1.0.0"
        assert model.predict(LOG).shadow_prediction is None
    finally:
        model.close()


def test_busy_and_oversize_drops_and_authenticated_monitoring(tmp_path, monkeypatch, prediction_client):
    entered, release = Event(), Event()

    def delayed(x):
        entered.set()
        assert release.wait(5)
        return np.zeros(len(x))

    recorder = ShadowAuditRecorder(tmp_path / "audit.jsonl")
    model = service(delayed, recorder, background=True)
    monkeypatch.setitem(prediction_client.app.dependency_overrides, get_prediction_service, lambda: model)
    route = "/api/v1/system/shadow"
    try:
        assert model.predict(LOG).shadow_prediction is None
        assert entered.wait(2)
        assert len(model.predict_batch([LOG] * 3)) == 3
        assert len(model.predict_batch([LOG] * 257)) == 257
        assert prediction_client.get(route, headers={"X-API-Key": ""}).status_code == 401
        response = prediction_client.get(route)
        assert response.status_code == 200
        stats = response.json()
        assert stats["enabled"] and stats["dropped_busy"] == 3
        assert stats["dropped_oversize"] == 257 and stats["dropped"] == 260
        assert "private-" not in response.text
    finally:
        release.set()
        model.close()
    assert model.shadow_stats()["completed"] == 1
    assert "private-" not in recorder.output_path.read_text()


def test_inference_exception_and_rejected_submission_are_separate():
    def broken(_):
        raise TimeoutError()

    model = service(broken, background=True)
    try:
        assert model.predict(LOG).prediction == 1
    finally:
        model.close()
    assert model.shadow_stats()["inference_errors"] == 1
    assert model.predict(LOG).prediction == 1
    assert model.shadow_stats()["dropped_submission"] == 1


def test_retention_and_restart(tmp_path):
    path = tmp_path / "audit.jsonl"
    recorder = ShadowAuditRecorder(path, max_bytes=512, backups=2)
    for index in range(6):
        assert recorder.record(str(index), LOG.timestamp.isoformat(), "sample",
                               "v1", 1, 0.1, "v2", -1, -0.1, -0.02, True)
    reopened = ShadowAuditRecorder(path, max_bytes=512, backups=2)
    assert [row["event_id"] for row in reopened.read_all()] == ["3", "4", "5"]
    assert reopened.summarize()["disagreements"] == 3
    assert len(list(tmp_path.iterdir())) == 3
    assert all(file.stat().st_size <= 512 for file in tmp_path.iterdir())


def test_audit_failure_does_not_count_as_inference_failure(tmp_path):
    recorder = ShadowAuditRecorder(tmp_path / "audit.jsonl", max_bytes=10)
    model = service(lambda _: [-0.02], recorder)
    result = model.predict(LOG)
    assert result.prediction == result.shadow_prediction == 1
    assert model.shadow_stats()["completed"] == 1
    assert model.shadow_stats()["audit_errors"] == 1
    assert model.shadow_stats()["inference_errors"] == 0
    assert not recorder.output_path.exists()
