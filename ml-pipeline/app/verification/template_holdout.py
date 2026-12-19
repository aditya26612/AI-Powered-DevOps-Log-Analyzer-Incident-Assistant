"""Reproduce the historical template comparison without reusing fitted state."""
import json
from pathlib import Path

import numpy as np
from sklearn.ensemble import IsolationForest
from sklearn.model_selection import GroupShuffleSplit
from sklearn.preprocessing import StandardScaler

from app.data.dataset_loader import DatasetLoader
from app.features.curated_orchestrator import CuratedFeatureOrchestrator
from app.features.orchestrator import FeatureOrchestrator
from app.features.utils.template_extractor import TemplateExtractor
from app.services.binary_metrics import binary_metrics
from app.services.feature_matrix_builder import FeatureMatrixBuilder


def evaluate_template_holdout(logs, legacy, curated):
    """Inputs are unscaled, row-aligned feature matrices. No release is loaded or saved."""
    if len(logs) != len(legacy) or len(logs) != len(curated):
        raise ValueError("Feature matrices must align with logs")
    groups = np.array([TemplateExtractor.extract_template(log.message) for log in logs])
    split = GroupShuffleSplit(n_splits=1, test_size=0.2, random_state=42)
    train, test = next(split.split(legacy, groups=groups))
    if np.intersect1d(train, test).size or np.intersect1d(groups[train], groups[test]).size:
        raise ValueError("Template holdout overlaps training data")

    labels = np.array([logs[i].is_anomaly for i in test])
    scaler = StandardScaler().fit(legacy[train])
    legacy_model = IsolationForest(n_estimators=200, contamination=0.05, random_state=42)
    legacy_model.fit(scaler.transform(legacy[train]))
    curated_model = IsolationForest(
        n_estimators=300, contamination=0.08, max_samples=512, max_features=0.85, random_state=42
    )
    curated_model.fit(curated[train])

    def metrics(model, features):
        # Preserve Figure 13's zero cutoff for both refits, independent of serving.
        raw = model.decision_function(features)
        return binary_metrics(labels, raw < 0.0, -raw)

    return {
        "train_rows": len(train),
        "test_rows": len(test),
        "train_templates": len(set(groups[train])),
        "test_templates": len(set(groups[test])),
        "cutoff": 0.0,
        "legacy": metrics(legacy_model, scaler.transform(legacy[test])),
        "curated": metrics(curated_model, curated[test]),
    }


if __name__ == "__main__":
    corpus = Path(__file__).resolve().parents[2] / "data" / "synthetic_logs.json"
    rows = DatasetLoader.load(corpus)
    report = evaluate_template_holdout(
        rows,
        FeatureMatrixBuilder(FeatureOrchestrator()).build(rows),
        FeatureMatrixBuilder(CuratedFeatureOrchestrator()).build(rows),
    )
    print(json.dumps(report, indent=2, allow_nan=False))
