from fastapi.testclient import TestClient

from app.api.v1.routes.system import get_system_service
from app.artifacts.artifact_manager import ArtifactManager
from app.core.config import get_settings
from app.main import app
from app.services.system_service import SystemService

client = TestClient(app)


def test_health():

    response = client.get(
        "/api/v1/system/health"
    )

    assert response.status_code == 200

    body = response.json()

    assert body["status"] == "UP"


def test_readiness_requires_successful_startup():
    assert client.get("/api/v1/system/ready").status_code == 503

    with TestClient(app) as started:
        assert started.get("/api/v1/system/ready").status_code == 204

    assert client.get("/api/v1/system/ready").status_code == 503


def test_readiness_rejects_missing_artifacts_after_startup(tmp_path, monkeypatch):
    service = SystemService(get_settings(), ArtifactManager(tmp_path))
    monkeypatch.setitem(app.dependency_overrides, get_system_service, lambda: service)

    with TestClient(app) as started:
        health = started.get("/api/v1/system/health")
        assert health.status_code == 200
        assert health.json()["model_loaded"] is False
        assert started.get("/api/v1/system/ready").status_code == 503


def test_model_info():

    response = client.get(
        "/api/v1/system/model"
    )

    assert response.status_code == 200

    body = response.json()

    assert body["model_name"] == "CuratedIsolationForest"
    assert body["model_version"] == "2.0.0-candidate"
    assert body["feature_count"] == 40
    assert body["calibrated_decision_threshold"] == -0.02
    assert body["requires_scaler"] is False


def test_model_info_alias():

    response = client.get(
        "/api/v1/system/model-info"
    )

    assert response.status_code == 200

    body = response.json()

    assert body["model_name"] == "CuratedIsolationForest"
    assert body["model_version"] == "2.0.0-candidate"
    assert body["feature_count"] == 40
    assert body["calibrated_decision_threshold"] == -0.02
    assert body["requires_scaler"] is False
