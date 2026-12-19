"""Verify the rows actually fitted and scored, beyond checking split indices."""
from types import SimpleNamespace

import numpy as np
import pytest
from sklearn.model_selection import GroupShuffleSplit
from sklearn.preprocessing import StandardScaler

from app.verification import template_holdout as holdout


def test_only_grouped_training_rows_reach_scaler_and_both_forests(monkeypatch):
    groups = np.repeat(list("abcdefghij"), 2)
    logs = [SimpleNamespace(message=f"{group} request {i}", is_anomaly=i % 2 == 0)
            for i, group in enumerate(groups)]
    legacy = np.arange(len(logs)).reshape(-1, 1)
    curated = legacy + 100
    train, test = next(GroupShuffleSplit(n_splits=1, test_size=0.2, random_state=42)
                       .split(legacy, groups=groups))
    expected = StandardScaler().fit(legacy[train])
    fits, scores, scaling = [], [], []

    class RecordingScaler(StandardScaler):
        def fit(self, x, *args, **kwargs):
            scaling.append(x.copy())
            return super().fit(x, *args, **kwargs)

    class RecordingForest:
        def __init__(self, **kwargs):
            pass

        def fit(self, x):
            self.fit_rows = x.copy()
            fits.append(self.fit_rows)
            return self

        def decision_function(self, x):
            scores.append((self.fit_rows, x.copy()))
            # Even rows are incidents. Equality at zero must remain normal.
            return np.where(test % 2 == 0, -0.01, 0.0)

    monkeypatch.setattr(holdout, "StandardScaler", RecordingScaler)
    monkeypatch.setattr(holdout, "IsolationForest", RecordingForest)
    result = holdout.evaluate_template_holdout(logs, legacy, curated)
    assert len(scaling) == 1 and len(fits) == len(scores) == 2
    np.testing.assert_array_equal(scaling[0], legacy[train])
    for (fitted, scored), matrix in zip(scores, (expected.transform(legacy), curated), strict=True):
        np.testing.assert_allclose(fitted, matrix[train])
        np.testing.assert_allclose(scored, matrix[test])
    assert result["train_rows"] == 16 and result["test_rows"] == 4
    assert result["train_templates"] == 8 and result["test_templates"] == 2
    assert result["legacy"]["f1"] == result["curated"]["f1"] == 1.0


@pytest.mark.parametrize("test_row", [0, 1])
def test_rejects_reused_row_or_distinct_row_with_same_template(monkeypatch, test_row):
    logs = [SimpleNamespace(message=f"checkout {i}") for i in range(2)]
    matrix = np.arange(2).reshape(-1, 1)
    monkeypatch.setattr(GroupShuffleSplit, "split", lambda *a, **kw: iter([
        (np.array([0]), np.array([test_row]))
    ]))
    with pytest.raises(ValueError, match="overlaps"):
        holdout.evaluate_template_holdout(logs, matrix, matrix)


def test_rejects_misaligned_features():
    with pytest.raises(ValueError, match="align"):
        holdout.evaluate_template_holdout([object()], np.zeros((1, 1)), np.zeros((2, 1)))
