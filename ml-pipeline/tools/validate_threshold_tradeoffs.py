"""
Empirical Threshold & False-Alert Tradeoff Validation.
Evaluates V2 Curated Isolation Forest on development/validation data across operating points.
"""

import sys
import json
from pathlib import Path
from datetime import datetime, timezone

_cur_dir = Path(__file__).resolve().parent
_root = _cur_dir.parent
if str(_root) not in sys.path:
    sys.path.insert(0, str(_root))

from app.bootstrap.prediction import PredictionBootstrap
from app.domain.log_entry import LogEntry
from app.services.binary_metrics import binary_metrics


def run_threshold_validation():
    ps = PredictionBootstrap.create()

    if ps.metadata.feature_version != "2.0.0":
        raise ValueError("Threshold validation requires the V2 model")

    data_path = _root / "data/labeled_operational_logs.jsonl"
    if not data_path.exists():
        data_path = Path("data/labeled_operational_logs.jsonl")
    if not data_path.exists():
        print(f"Error: {data_path} not found.")
        return

    records = []
    with open(data_path, "r", encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if line:
                records.append(json.loads(line))

    # Exclude ambiguous labels (is_anomaly is None)
    eval_records = [r for r in records if type(r.get("is_anomaly")) is bool]
    n_pos = sum(1 for r in eval_records if r["is_anomaly"] is True)
    n_neg = sum(1 for r in eval_records if r["is_anomaly"] is False)

    log_entries = [
        LogEntry(
            timestamp=datetime.fromisoformat(r["timestamp"].replace("Z", "+00:00")),
            level=r.get("level", "INFO"),
            service_name=r.get("service_name", "unknown"),
            message=r.get("message", ""),
        )
        for r in eval_records
    ]

    feat_matrix = ps._feature_builder.build(log_entries)
    scores = ps._model.decision_function(feat_matrix)

    thresholds = [-0.06, -0.05, -0.04, -0.03, -0.02, -0.01, 0.00, 0.01, 0.02, 0.03, 0.04, 0.05]
    metrics = []

    labels = [row["is_anomaly"] for row in eval_records]
    for t in thresholds:
        # Lower Isolation Forest scores are more anomalous.
        row = binary_metrics(labels, scores < t)
        # Preserve the original JSON keys for historical report readers.
        metrics.append({
            "threshold": t,
            **{key: value for key, value in row.items() if key not in ("average_precision", "roc_auc")},
            "fpr": row["false_positive_rate"],
            "fp_per_1000_normal": row["false_alerts_per_1000_normal"],
            "fp_per_1000_total": row["false_alerts_per_1000_total"],
        })

    output = {
        "dataset": "labeled_operational_logs.jsonl",
        "dataset_type": "development_validation_operational_sample",
        "total_records": len(eval_records),
        "anomalies": n_pos,
        "normal": n_neg,
        "model_version": ps.metadata.model_version,
        "feature_count": ps.metadata.feature_count,
        "threshold_evaluations": metrics,
    }

    out_file = _root / "artifacts/threshold_validation_results.json"
    with open(out_file, "w", encoding="utf-8") as f:
        json.dump(output, f, indent=2)

    print(f"Validation complete across {len(thresholds)} operating points.")
    print(f"Results written to {out_file}")
    print(json.dumps(output, indent=2))


if __name__ == "__main__":
    run_threshold_validation()
