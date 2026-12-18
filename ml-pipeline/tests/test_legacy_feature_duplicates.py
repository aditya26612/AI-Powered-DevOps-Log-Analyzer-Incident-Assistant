"""A complete output schema must not hide collisions between legacy extractors."""
from datetime import datetime, timezone
from types import SimpleNamespace

import pytest

from app.domain.log_entry import LogEntry
from app.features import orchestrator
from app.features.validators.feature_validator import FeatureValidationError


LOG = LogEntry(datetime(2026, 1, 1, tzinfo=timezone.utc), "INFO", "checkout", "ok")


def test_duplicate_schema_declaration_rejected_at_initialization(monkeypatch):
    names = orchestrator.FEATURE_NAMES.copy()
    names[-1] = names[0]  # Same width as the valid schema.
    monkeypatch.setattr(orchestrator, "FEATURE_NAMES", names)
    with pytest.raises(FeatureValidationError, match="Duplicate.*log_level"):
        orchestrator.FeatureOrchestrator()


@pytest.mark.parametrize("extra", [
    {"log_level": 5},  # Would silently change the INFO level to FATAL.
    {"log_level": 2},  # Identical values still violate unique ownership.
    {"message_length": 0, "log_level": 0},
])
def test_duplicate_outputs_rejected_even_when_all_features_present(extra):
    legacy = orchestrator.FeatureOrchestrator()
    legacy._extractors += (SimpleNamespace(extract=lambda log: extra),)
    with pytest.raises(FeatureValidationError, match="Duplicate") as error:
        legacy.extract(LOG)
    for name in extra:
        assert name in str(error.value)


def test_feature_names_can_repeat_across_separate_log_entries():
    legacy = orchestrator.FeatureOrchestrator()
    first = legacy.extract(LOG)
    second = legacy.extract(LOG)
    assert first.feature_names == second.feature_names == orchestrator.FEATURE_NAMES
    assert len(set(first.feature_names)) == 41
    assert first.values == second.values
