"""Serving release checks use disposable copies, never the packaged files."""
import hashlib
import json
from pathlib import Path
import shutil

import pytest

from app.artifacts import releases
from app.artifacts.artifact_manager import ArtifactManager
from app.bootstrap import prediction


V1 = Path("artifacts")
V2 = V1 / "candidates/v2_curated_isolation_forest"


@pytest.mark.parametrize("field,value", [
    ("feature_count", "40"),
    ("feature_count", True),
    ("requires_scaler", "false"),
    ("requires_scaler", 0),
    ("calibrated_decision_threshold", "-0.02"),
    ("calibrated_decision_threshold", float("nan")),
    ("contamination", float("inf")),
    ("dataset_size", 0),
    ("feature_names", ["repeat"] * 40),
    ("feature_names", [42] * 40),
    ("trained_at", "invalid"),
    ("sha256_model", "xyz"),
    ("sklearn_version", " "),
])
def test_metadata_rejects_invalid_values(tmp_path, field, value):
    data = json.loads((V2 / "metadata.json").read_bytes())
    data[field] = value
    (tmp_path / "metadata.json").write_text(json.dumps(data))
    with pytest.raises(ValueError):
        ArtifactManager(tmp_path).load_metadata()


@pytest.fixture
def forbid_load(monkeypatch):
    def unexpected(*args, **kwargs):
        pytest.fail("An invalid bundle reached deserialization")
    monkeypatch.setattr(prediction.joblib, "load", unexpected)


@pytest.mark.parametrize("version,source,filename", [
    ("v1", V1, "model.pkl"),
    ("v1", V1, "scaler.pkl"),
    ("v2", V2, "model.pkl"),
])
def test_entire_bundle_verified_before_loading(tmp_path, forbid_load, version, source, filename):
    shutil.copyfile(source / "metadata.json", tmp_path / "metadata.json")
    if filename == "scaler.pkl":
        shutil.copyfile(source / "model.pkl", tmp_path / "model.pkl")
    (tmp_path / filename).write_bytes(b"corrupt")
    with pytest.raises(ValueError, match=filename + " checksum"):
        prediction.load_bundle(tmp_path / "model.pkl", version)


def test_missing_v1_scaler_stops_before_model_load(tmp_path, forbid_load):
    for filename in ("model.pkl", "metadata.json"):
        shutil.copyfile(V1 / filename, tmp_path / filename)
    with pytest.raises(FileNotFoundError, match="scaler.pkl"):
        prediction.load_bundle(tmp_path / "model.pkl", "v1")


def test_replacing_model_and_declared_checksum_does_not_bypass_pin(tmp_path, forbid_load):
    data = json.loads((V2 / "metadata.json").read_bytes())
    replacement = b"replacement"
    data["sha256_model"] = hashlib.sha256(replacement).hexdigest()
    (tmp_path / "metadata.json").write_text(json.dumps(data))
    (tmp_path / "model.pkl").write_bytes(replacement)
    with pytest.raises(ValueError, match="metadata checksum"):
        prediction.load_bundle(tmp_path / "model.pkl", "v2")


@pytest.mark.parametrize("version,source", [("v1", V1), ("v2", V2)])
def test_unknown_sklearn_runtime_rejected(monkeypatch, forbid_load, version, source):
    monkeypatch.setattr(releases.sklearn, "__version__", "9.0.0")
    with pytest.raises(ValueError, match="scikit-learn version mismatch"):
        prediction.load_bundle(source / "model.pkl", version)


def test_python_minor_mismatch_rejected(monkeypatch, forbid_load):
    from types import SimpleNamespace

    runtime = SimpleNamespace(version_info=SimpleNamespace(major=3, minor=12))
    monkeypatch.setattr(releases, "sys", runtime)
    with pytest.raises(ValueError, match="Python version mismatch"):
        prediction.load_bundle(V2 / "model.pkl", "v2")


def test_legacy_rollback_warning_and_defaults(monkeypatch):
    metadata = ArtifactManager(V1).load_metadata()
    assert metadata.requires_scaler is True
    assert metadata.calibrated_decision_threshold == 0.0
    monkeypatch.setattr(releases.sklearn, "__version__", "1.8.0")
    with pytest.warns(RuntimeWarning, match="Legacy V1 rollback"):
        releases.check_runtime(metadata)


def test_unknown_release_rejected(forbid_load):
    with pytest.raises(ValueError, match="Unknown serving release"):
        prediction.load_bundle(V1 / "model.pkl", "v3")
