"""Shared binary metrics. True means anomalous and higher scores mean more anomalous."""
import numpy as np
from sklearn.metrics import average_precision_score, roc_auc_score


def binary_metrics(labels, predicted, scores=None):
    """Use only labeled rows for both rates. An absent denominator has no rate."""
    labels = np.asarray(labels)
    predicted = np.asarray(predicted)
    if (labels.ndim != 1 or predicted.shape != labels.shape
            or (scores is not None and np.shape(scores) != labels.shape)):
        raise ValueError("Labels, predictions and scores must be aligned vectors")

    known = np.isin(labels, (0, 1))
    actual = labels[known].astype(bool)
    alerts = predicted[known].astype(bool)
    tp = int(np.count_nonzero(actual & alerts))
    fp = int(np.count_nonzero(~actual & alerts))
    tn = int(np.count_nonzero(~actual & ~alerts))
    fn = int(np.count_nonzero(actual & ~alerts))
    normal = tn + fp
    total = len(actual)

    # A model that never alerts gets zero precision on a labeled evaluation.
    def ratio(numerator, denominator):
        if not total:
            return None
        return numerator / denominator if denominator else 0.0

    ap = roc = None
    if scores is not None and 0 < normal < total:
        ranked = np.asarray(scores)[known]
        ap = float(average_precision_score(actual, ranked))
        roc = float(roc_auc_score(actual, ranked))

    return {
        "tp": tp, "fp": fp, "tn": tn, "fn": fn,
        "precision": ratio(tp, tp + fp),
        "recall": ratio(tp, tp + fn),
        "f1": ratio(2 * tp, 2 * tp + fp + fn),
        "f2": ratio(5 * tp, 5 * tp + fp + 4 * fn),
        "false_positive_rate": fp / normal if normal else None,
        "false_alerts_per_1000_normal": 1000 * fp / normal if normal else None,
        "false_alerts_per_1000_total": 1000 * fp / total if total else None,
        "average_precision": ap,
        "roc_auc": roc,
    }
