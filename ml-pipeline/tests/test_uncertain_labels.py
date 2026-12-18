from dataclasses import replace
from pathlib import Path
from types import SimpleNamespace

import numpy as np
import pytest
from sklearn.model_selection import GroupShuffleSplit, train_test_split

from app.bootstrap.training import TrainingBootstrap
from app.core.training_config import TrainingConfig
from app.data.dataset_loader import DatasetLoader
from app.services.evaluator import Evaluator


def evaluate(labels, predictions, scores):
    result = SimpleNamespace(sample_count=20, feature_count=40, training_time_seconds=0.1)
    return Evaluator.evaluate(result, np.array(predictions), False,
                              np.array(labels), np.array(scores))


def test_unknown_rows_do_not_change_supervised_metrics_or_score_alignment():
    report = evaluate([None, True, False, np.nan, False], [-1, -1, 1, 1, -1],
                      [0.99, 0.8, -0.2, -0.9, 0.3])
    assert report.test_sample_count == 3
    assert report.confusion_matrix == {"tp": 1, "fp": 1, "tn": 1, "fn": 0}
    assert report.precision == report.false_positive_rate == 0.5
    assert report.recall == report.roc_auc == report.pr_auc == 1.0
    assert report.f1_score == 0.6667
    assert report.false_alerts_per_1000 == 333.33
    assert report.anomaly_count == 3
    assert report.anomaly_ratio == 0.6


def test_single_class_after_mask_has_no_roc_auc():
    report = evaluate([None, False], [-1, 1], [0.9, -0.2])
    assert report.test_sample_count == 1
    assert report.confusion_matrix == {"tp": 0, "fp": 0, "tn": 1, "fn": 0}
    assert report.roc_auc is None


def run_pipeline(monkeypatch, labels, strategy="random", test_size=0.0):
    config = TrainingConfig(save_artifacts=False, split_strategy=strategy, test_size=test_size,
                            enable_scaling=False, n_estimators=3, max_samples=4)
    pipeline = TrainingBootstrap.create(config)
    entries = DatasetLoader.load(Path("data/labeled_operational_logs.jsonl"))
    logs = [replace(entries[0], message=f"event {chr(65 + i)}", is_anomaly=label)
            for i, label in enumerate(labels)]
    monkeypatch.setattr(pipeline._dataset_loader, "load", lambda path: logs)
    return pipeline.run()


@pytest.mark.parametrize("strategy", ["random", "template_grouped", "stratified"])
def test_fully_unlabeled_preserves_unsupervised_reporting(monkeypatch, strategy):
    report = run_pipeline(monkeypatch, [None] * 12, strategy, 0.5)
    assert report.sample_count == 6
    assert report.test_sample_count is None
    assert report.confusion_matrix is None
    assert report.precision is report.recall is report.f1_score is None
    assert report.roc_auc is report.pr_auc is report.false_alerts_per_1000 is None


def test_stratified_split_keeps_unknown_group_separate(monkeypatch):
    report = run_pipeline(monkeypatch, [True, False, None] * 4, "stratified", 0.5)
    assert report.sample_count == 6
    assert report.test_sample_count == 4
    counts = report.confusion_matrix
    assert counts["tp"] + counts["fn"] == counts["tn"] + counts["fp"] == 2


def test_single_uncertain_row_does_not_break_stratification(monkeypatch):
    labels = [True, False] * 6 + [None]
    with pytest.warns(UserWarning, match="random split"):
        report = run_pipeline(monkeypatch, labels, "stratified", 0.5)
    _, held_out = train_test_split(labels, test_size=0.5, random_state=42)
    assert report.test_sample_count == sum(value is not None for value in held_out)


def test_operational_dataset_excludes_both_uncertain_rows():
    config = TrainingConfig(dataset_path=Path("data/labeled_operational_logs.jsonl"),
                            save_artifacts=False, test_size=0.0, n_estimators=3, max_samples=32)
    report = TrainingBootstrap.create(config).run()
    assert report.sample_count == 215
    assert report.test_sample_count == 213
    counts = report.confusion_matrix
    assert counts["tp"] + counts["fn"] == 64
    assert counts["tn"] + counts["fp"] == 149
    assert not report.artifacts_saved


@pytest.mark.parametrize("strategy", ["random", "template_grouped"])
def test_mixed_split_scores_only_known_rows_in_test_partition(monkeypatch, strategy):
    indices = np.arange(12)
    if strategy == "template_grouped":
        # Each generated message has a unique letter suffix in index order.
        splitter = GroupShuffleSplit(n_splits=1, test_size=0.5, random_state=42)
        _, held_out = next(splitter.split(indices, groups=indices))
    else:
        _, held_out = train_test_split(indices, test_size=0.5, random_state=42)
    labels = [True] * 12
    for index, label in zip(held_out, [None, False, None, False, True, False], strict=True):
        labels[index] = label
    report = run_pipeline(monkeypatch, labels, strategy, 0.5)
    assert report.sample_count == 6
    assert report.test_sample_count == 4
    counts = report.confusion_matrix
    assert counts["tp"] + counts["fn"] == 1
    assert counts["tn"] + counts["fp"] == 3
