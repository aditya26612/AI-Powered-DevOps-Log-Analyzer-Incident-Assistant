"""Release verification must exercise real serving bundles without modifying them."""
from dataclasses import replace

import pytest

from app.core.config import Settings
from app.services.prediction_service import PredictionService
from app.verification import verify_model


@pytest.fixture
def configure(monkeypatch):
    def select(version="v2", **overrides):
        values = dict(ACTIVE_MODEL=version, MODEL_PATH="", ANOMALY_THRESHOLD=None,
                      SHADOW_MODE_ENABLED=False)
        settings = Settings(_env_file=None, **(values | overrides))
        monkeypatch.setattr("app.bootstrap.prediction.get_settings", lambda: settings)
        monkeypatch.setattr(verify_model, "get_settings", lambda: settings)
    return select


@pytest.mark.parametrize("version,summary", [
    ("v1", "model=1.0.0 features=41 threshold=0.0 scaler=True"),
    ("v2", "model=2.0.0-candidate features=40 threshold=-0.02 scaler=False"),
])
def test_configured_release(configure, capsys, version, summary):
    configure(version)
    assert verify_model.main() == 0
    assert f"{summary} probes=2" in capsys.readouterr().out


def test_missing_configured_model_does_not_fall_back(configure, tmp_path, capsys):
    configure(MODEL_PATH=str(tmp_path / "model.pkl"))
    assert verify_model.main() == 1
    output = capsys.readouterr()
    assert "FileNotFoundError" in output.err
    assert not output.out


def test_wrong_cutoff_rejected_by_bootstrap(configure, capsys):
    configure(ANOMALY_THRESHOLD=0.0)
    assert verify_model.main() == 1
    assert "threshold does not match" in capsys.readouterr().err


def test_shadow_verification_cannot_write_audit(configure):
    configure("v1", SHADOW_MODE_ENABLED=True)
    with pytest.raises(ValueError, match="SHADOW_MODE_ENABLED"):
        verify_model.verify()


@pytest.mark.parametrize("change,error", [
    ({"decision_score": -0.01}, "decision score"),
    ({"is_anomaly": True, "prediction": -1}, "classification"),
    ({"prediction": -1}, "classification"),
])
def test_prediction_drift_fails_and_closes_service(configure, monkeypatch, capsys, change, error):
    configure()
    predict = PredictionService.predict
    closed = []

    def altered(service, log):
        return replace(predict(service, log), **change)

    monkeypatch.setattr(PredictionService, "predict", altered)
    monkeypatch.setattr(PredictionService, "close", lambda service: closed.append(service))
    assert verify_model.main() == 1
    assert error in capsys.readouterr().err
    assert len(closed) == 1
