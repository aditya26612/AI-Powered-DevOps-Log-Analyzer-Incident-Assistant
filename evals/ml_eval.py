"""Evaluate the immutable serving bundles on the historical and held-out cases."""

import argparse
from datetime import datetime, timezone
from hashlib import sha256
import json
import platform
from pathlib import Path
import sys
from unittest.mock import patch

import numpy as np
from sklearn import __version__ as sklearn_version
from sklearn.metrics import average_precision_score, confusion_matrix, roc_auc_score

ROOT = Path(__file__).resolve().parents[1]
ML = ROOT / "ml-pipeline"
sys.path.insert(0, str(ML))

from app.bootstrap.prediction import PredictionBootstrap
from app.core.config import Settings
from app.domain.log_entry import LogEntry

MODELS = {
    "v1": (ML / "artifacts/model.pkl", 0.0),
    "v2": (ML / "artifacts/candidates/v2_curated_isolation_forest/model.pkl", -0.02),
}
DATASETS = {
    "baseline": ML / "data/labeled_operational_logs.jsonl",
    "held_out": ROOT / "evals/ml-held-out-v1.json",
}


def digest(path):
    return sha256(path.read_bytes()).hexdigest()


def metrics(rows):
    labels = [row["expected"] for row in rows]
    predictions = [row["predicted"] for row in rows]
    scores = [-row["decision_score"] for row in rows]
    tn, fp, fn, tp = map(int, confusion_matrix(labels, predictions, labels=[False, True]).ravel())
    return {
        "tp": tp, "fp": fp, "tn": tn, "fn": fn,
        "precision": tp / (tp + fp) if tp + fp else 0.0,
        "recall": tp / (tp + fn) if tp + fn else 0.0,
        "f1": 2 * tp / (2 * tp + fp + fn) if (tp + fp + fn) else 0.0,
        "false_alerts_per_1000_normal": 1000 * fp / (tn + fp) if tn + fp else None,
        "average_precision": average_precision_score(labels, scores),
        "roc_auc": roc_auc_score(labels, scores),
    }


def load_datasets():
    baseline = [json.loads(line) for line in DATASETS["baseline"].read_text(encoding="utf-8").splitlines()]
    held_out = json.loads(DATASETS["held_out"].read_text(encoding="utf-8"))
    if any(type(row["is_anomaly"]) is not bool for row in held_out):
        raise ValueError("Held-out cases require explicit boolean labels")
    controls = {row["message"].strip().casefold() for row in baseline}
    entries = json.loads((ML / "data/synthetic_logs.json").read_text(encoding="utf-8"))
    controls.update(row["message"].strip().casefold() for row in entries)
    messages = {row["message"].strip().casefold() for row in held_out}
    if len(messages) != len(held_out) or messages.intersection(controls):
        raise ValueError("Held-out messages must be distinct from each other and the checked corpora")
    return {"baseline": baseline, "held_out": held_out}


def evaluate(service, rows):
    labeled = [row for row in rows if type(row["is_anomaly"]) is bool]
    default_time = "2026-12-16T10:00:00+00:00"
    logs = [
        LogEntry(timestamp=datetime.fromisoformat(raw.get("timestamp", default_time).replace("Z", "+00:00")), level=raw["level"],
                 service_name=raw["service_name"], message=raw["message"])
        for raw in labeled
    ]
    predictions = service.predict_batch(logs)
    output = [
        {"id": raw.get("id", index), "category": raw.get("category", "unspecified"),
         "expected": raw["is_anomaly"], "predicted": bool(pred.is_anomaly),
         "decision_score": float(pred.decision_score)}
        for index, (raw, pred) in enumerate(zip(labeled, predictions, strict=True), start=1)
    ]
    categories = {}
    for case in output:
        category = categories.setdefault(case["category"], {"total": 0, "missed_incidents": 0, "false_alerts": 0})
        category["total"] += 1
        category["missed_incidents"] += int(case["expected"] and not case["predicted"])
        category["false_alerts"] += int(not case["expected"] and case["predicted"])
    return {"n": len(output), "excluded": len(rows) - len(output),
            "metrics": metrics(output), "by_category": categories, "cases": output}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True, help="Write report to this path")
    args = parser.parse_args()
    datasets = load_datasets()
    report = {
        "run_utc": datetime.now(timezone.utc).isoformat(timespec="seconds"),
        "environment": {"os": platform.platform(), "python": platform.python_version(),
                        "scikit_learn": sklearn_version, "numpy": np.__version__},
        "datasets": {name: {"path": file.relative_to(ROOT).as_posix(), "sha256": digest(file)}
                     for name, file in DATASETS.items()},
        "models": {},
    }
    for version, (artifact, threshold) in MODELS.items():
        settings = Settings(_env_file=None, ACTIVE_MODEL=version, MODEL_PATH=str(artifact),
                            ANOMALY_THRESHOLD=threshold, SHADOW_MODE_ENABLED=False)
        with patch("app.bootstrap.prediction.get_settings", return_value=settings):
            service = PredictionBootstrap.create()
        report["models"][version] = {
            "model_version": service.metadata.model_version, "threshold": service.threshold,
            "artifact_sha256": digest(artifact),
            "datasets": {key: evaluate(service, rows) for key, rows in datasets.items()},
        }
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(report, indent=2, allow_nan=False) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
