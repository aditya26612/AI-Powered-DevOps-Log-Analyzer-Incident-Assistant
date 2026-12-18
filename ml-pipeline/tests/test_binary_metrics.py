"""Regression coverage for the two distinct false-alert denominators."""
import json
import runpy
from pathlib import Path
from types import SimpleNamespace

import numpy as np
import pytest

from app.services.binary_metrics import binary_metrics
from app.services.evaluator import Evaluator


def test_normal_and_total_rates_exclude_uncertain_rows():
    labels = [True, False, False, False, None, np.nan]
    predictions = np.array([-1, -1, 1, 1, -1, 1])
    report = Evaluator.evaluate(
        SimpleNamespace(sample_count=20, feature_count=40, training_time_seconds=0.1),
        predictions, False, np.array(labels), np.array([0.9, 0.5, 0.1, 0.2, 1, -1]),
    )
    assert report.anomaly_count == 3
    assert report.test_sample_count == 4
    assert report.false_positive_rate == 0.3333
    assert report.false_alerts_per_1000_normal == 333.33
    assert report.false_alerts_per_1000_total == report.false_alerts_per_1000 == 250
    assert report.average_precision == report.pr_auc == 1


@pytest.mark.parametrize("labels, predicted, normal, total", [
    ([True, True], [True, False], None, 0),
    ([False, False], [True, False], 500, 500),
    ([True, False], [False, False], 0, 0),
    ([None, np.nan], [True, False], None, None),
    ([], [], None, None),
])
def test_absent_denominator_is_distinct_from_zero(labels, predicted, normal, total):
    metrics = binary_metrics(labels, predicted)
    assert metrics["false_alerts_per_1000_normal"] == normal
    assert metrics["false_alerts_per_1000_total"] == total
    assert metrics["false_positive_rate"] == (None if normal is None else normal / 1000)
    if total is None:
        assert metrics["precision"] is None
    elif not any(predicted):
        assert metrics["precision"] == 0


def test_reject_misaligned_scores():
    with pytest.raises(ValueError, match="aligned"):
        binary_metrics([True, False], [True, False], [0.5])


def test_offline_metrics_match_saved_v2_evidence():
    root = Path(__file__).resolve().parents[2]
    offline = runpy.run_path(str(root / "evals/ml_eval.py"))
    saved = json.loads((root / "evals/results/ml-v1.json").read_text(encoding="utf-8"))
    baseline = saved["models"]["v2"]["datasets"]["baseline"]
    metrics = offline["metrics"](baseline["cases"])
    for key, value in baseline["metrics"].items():
        assert metrics[key] == pytest.approx(value)
    assert metrics["false_alerts_per_1000_normal"] == pytest.approx(8000 / 149)
    assert metrics["false_alerts_per_1000_total"] == pytest.approx(8000 / 213)


def test_threshold_report_uses_shared_rates_and_preserves_aliases(monkeypatch, tmp_path):
    from tools import validate_threshold_tradeoffs as sweep

    (tmp_path / "artifacts").mkdir()
    monkeypatch.setattr(sweep, "_root", tmp_path)
    service = SimpleNamespace(
        metadata=SimpleNamespace(feature_version="2.0.0", model_version="stub", feature_count=40),
        _feature_builder=SimpleNamespace(build=lambda logs: logs),
        _model=SimpleNamespace(decision_function=lambda logs: np.full(len(logs), -0.02)),
    )
    monkeypatch.setattr(sweep.PredictionBootstrap, "create", lambda: service)
    sweep.run_threshold_validation()
    report = json.loads((tmp_path / "artifacts/threshold_validation_results.json").read_text())
    rows = {row["threshold"]: row for row in report["threshold_evaluations"]}
    assert rows[-0.02]["precision"] == 0
    all_alert = rows[0.0]
    assert all_alert["false_alerts_per_1000_normal"] == all_alert["fp_per_1000_normal"] == 1000
    assert all_alert["false_alerts_per_1000_total"] == pytest.approx(149000 / 213)
    assert all_alert["fp_per_1000_total"] == all_alert["false_alerts_per_1000_total"]
