"""Verify the configured primary release with python -m app.verification.verify_model."""
import sys
from contextlib import closing
from datetime import datetime, timezone
from math import isclose

from app.bootstrap.prediction import PredictionBootstrap
from app.core.config import get_settings
from app.domain.log_entry import LogEntry


# Fixed Stage 05 probes, independent of the training corpus and test directory.
# The V2 normal score is negative but above the release cutoff of -0.02.
_PROBES = (
    ("startup", "Application started successfully", False),
    ("heap", "java.lang.OutOfMemoryError: Java heap space\n\tat java.base/java.util.Arrays.copyOf(Arrays.java:1)", True),
)
_EXPECTED_SCORES = {
    "1.0.0": (0.06308812637513156, -0.034795696930853603),
    "2.0.0-candidate": (-0.017861649834468696, -0.05915708338631853),
}


def verify() -> str:
    """Load through the same bootstrap as FastAPI and check both decision branches."""
    if get_settings().SHADOW_MODE_ENABLED:
        raise ValueError("Disable SHADOW_MODE_ENABLED for verification to avoid audit writes")

    with closing(PredictionBootstrap.create()) as service:
        metadata = service.metadata
        scores = _EXPECTED_SCORES[metadata.model_version]
        for (name, message, expected), score in zip(_PROBES, scores, strict=True):
            result = service.predict(LogEntry(
                timestamp=datetime(2026, 11, 19, 10, tzinfo=timezone.utc),
                level="INFO", service_name="payment-service", message=message,
            ))
            if not isclose(result.decision_score, score, rel_tol=0, abs_tol=1e-10):
                raise ValueError(f"{name} probe returned an unexpected decision score")
            if (result.is_anomaly != expected
                    or result.prediction != (-1 if expected else 1)
                    or (result.decision_score < service.threshold) != expected):
                raise ValueError(f"{name} probe returned an inconsistent classification")

        return (f"Verified model={metadata.model_version} features={metadata.feature_count} "
                f"threshold={service.threshold} scaler={metadata.requires_scaler} "
                f"probes={len(scores)}")


def main() -> int:
    try:
        print(verify())
    except Exception as exc:
        print(f"Verification failed ({type(exc).__name__}): {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
