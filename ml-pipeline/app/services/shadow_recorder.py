"""Size-bounded JSONL shadow audit for one writer per output path."""

from __future__ import annotations

import json
import logging
import threading
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

logger = logging.getLogger(__name__)


class ShadowAuditRecorder:
    """Rotate within a recorder lock. Use a separate file per worker."""

    def __init__(self, output_path: str | Path | None = None, *,
                 max_bytes: int = 5 * 1024 * 1024, backups: int = 3) -> None:
        if max_bytes <= 0 or backups < 1:
            raise ValueError("Audit size and backup count must be positive")
        self._max_bytes = max_bytes
        self._backups = backups
        self._output_path = Path(output_path) if output_path else Path("artifacts/shadow_audit.jsonl")
        self._lock = threading.Lock()
        if self._output_path.parent:
            self._output_path.parent.mkdir(parents=True, exist_ok=True)

    @property
    def output_path(self) -> Path:
        return self._output_path

    def _file(self, index: int) -> Path:
        if index == 0:
            return self._output_path
        return self._output_path.with_name(f"{self._output_path.name}.{index}")

    def _append(self, line: bytes) -> None:
        if len(line) > self._max_bytes:
            raise ValueError("Audit row exceeds file budget")
        with self._lock:
            path = self._output_path
            if path.exists() and path.stat().st_size + len(line) > self._max_bytes:
                for index in reversed(range(self._backups)):
                    source = self._file(index)
                    if source.exists():
                        source.replace(self._file(index + 1))
            with path.open("ab") as stream:
                stream.write(line)

    def record(
        self,
        event_id: str,
        timestamp: str,
        service_name: str,
        primary_model_version: str,
        primary_prediction: int,
        primary_score: float,
        shadow_model_version: str,
        shadow_prediction: int,
        shadow_score: float,
        shadow_threshold: float,
        is_disagreement: bool,
        review_status: str = "pending_review",
    ) -> bool:
        """Return False on a failed append so the caller can count lost audit rows."""
        record: dict[str, Any] = {
            "event_id": str(event_id),
            "timestamp": str(timestamp),
            "service_name": str(service_name),
            "primary_model_version": str(primary_model_version),
            "primary_prediction": int(primary_prediction),
            "primary_score": round(float(primary_score), 6),
            "shadow_model_version": str(shadow_model_version),
            "shadow_prediction": int(shadow_prediction),
            "shadow_score": round(float(shadow_score), 6),
            "shadow_threshold": round(float(shadow_threshold), 6),
            "is_disagreement": bool(is_disagreement),
            "review_status": str(review_status),
            "recorded_at": datetime.now(timezone.utc).isoformat(),
        }

        try:
            line = json.dumps(record, allow_nan=False).encode("utf-8") + b"\n"
            self._append(line)
            return True
        except (OSError, ValueError, TypeError):
            logger.warning("Shadow audit write failed")
            return False

    def read_all(self) -> list[dict[str, Any]]:
        """Read only retained rows, oldest first, including rotated files."""
        records = []
        with self._lock:
            for index in reversed(range(self._backups + 1)):
                path = self._file(index)
                if path.exists():
                    with path.open(encoding="utf-8") as stream:
                        records.extend(json.loads(line) for line in stream if line.strip())
        return records

    def read_disagreements(self) -> list[dict[str, Any]]:
        """Read only records where primary and shadow models disagreed."""
        return [r for r in self.read_all() if r.get("is_disagreement")]

    def summarize(self) -> dict[str, Any]:
        """Compute summary statistics for shadow evaluations."""
        records = self.read_all()
        total = len(records)
        disagreements = sum(1 for r in records if r.get("is_disagreement"))
        agreements = total - disagreements
        disagreement_rate = (disagreements / total) if total > 0 else 0.0

        return {
            "total_evaluations": total,
            "agreements": agreements,
            "disagreements": disagreements,
            "disagreement_rate": round(disagreement_rate, 4),
            "output_path": str(self._output_path),
        }
