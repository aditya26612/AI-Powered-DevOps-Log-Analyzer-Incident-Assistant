"""
===============================================================================
DevInsight AI - Evaluator Service
===============================================================================

Evaluates a trained anomaly detection model.

Responsibilities
----------------
- Compute anomaly statistics
- Produce a TrainingReport

This service performs no training and no artifact management.

Author : DevInsight AI
Version: 1.0.0
===============================================================================
"""

from __future__ import annotations

import numpy as np

from app.domain.training_report import TrainingReport
from app.domain.training_result import TrainingResult
from app.services.binary_metrics import binary_metrics


class Evaluator:
    """
    Evaluates a trained Isolation Forest model.
    """

    @staticmethod
    def evaluate(
        result: TrainingResult,
        predictions: np.ndarray,
        artifacts_saved: bool,
        y_true: np.ndarray | None = None,
        decision_scores: np.ndarray | None = None,
    ) -> TrainingReport:
        """
        Produce the final training report.
        """

        anomaly_count = int(np.sum(predictions == -1))

        anomaly_ratio = anomaly_count / len(predictions) if len(predictions) > 0 else 0.0

        # Prediction volume includes unknown rows. Supervised metrics exclude them.
        metrics = {}
        counts = None
        if y_true is not None:
            metrics = binary_metrics(y_true, predictions == -1, decision_scores)
            counts = {key: metrics[key] for key in ("tp", "fp", "tn", "fn")}
            if not sum(counts.values()):
                counts = None

        def rounded(key, digits=4):
            value = metrics.get(key)
            return round(value, digits) if value is not None else None

        return TrainingReport(
            sample_count=result.sample_count,
            feature_count=result.feature_count,
            anomaly_count=anomaly_count,
            anomaly_ratio=round(anomaly_ratio, 6),
            training_time_seconds=result.training_time_seconds,
            artifacts_saved=artifacts_saved,
            precision=rounded("precision"),
            recall=rounded("recall"),
            f1_score=rounded("f1"),
            f2_score=rounded("f2"),
            roc_auc=rounded("roc_auc"),
            average_precision=rounded("average_precision"),
            false_positive_rate=rounded("false_positive_rate"),
            false_alerts_per_1000_normal=rounded("false_alerts_per_1000_normal", 2),
            false_alerts_per_1000_total=rounded("false_alerts_per_1000_total", 2),
            test_sample_count=sum(counts.values()) if counts else None,
            confusion_matrix=counts,
        )
