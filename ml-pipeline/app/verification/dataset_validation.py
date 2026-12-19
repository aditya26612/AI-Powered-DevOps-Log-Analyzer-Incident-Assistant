"""Strict offline adapters. Validate before any DataFrame type coercion."""
import json
from collections import Counter
from dataclasses import dataclass
from datetime import datetime, timezone
from hashlib import sha256
from pathlib import Path

from app.data.dataset_validator import DatasetValidationError
from app.features.constants import LOG_LEVEL_ENCODING
from app.features.utils.template_extractor import TemplateExtractor


@dataclass(frozen=True)
class Event:
    uid: str
    message: str
    level: str
    service: str
    timestamp: datetime | None
    label: bool | None

    @property
    def normalized(self):
        return " ".join(self.message.casefold().split())

    @property
    def template(self):
        return TemplateExtractor.extract_template(self.normalized)


ROOT = Path(__file__).resolve().parents[2]
SOURCES = {
    "synthetic": ROOT / "data/synthetic_logs.json",
    "baseline": ROOT / "data/labeled_operational_logs.jsonl",
    "regression": ROOT.parent / "evals/ml-held-out-v1.json",
    "challenge": ROOT / "data/operational_challenge_scenarios.jsonl",
}


def parse_event(row, source):
    if not isinstance(row, dict) or row.get("label_scope", "event") != "event":
        raise DatasetValidationError("Expected an event-level record")

    def field(key, allow_blank=False):
        value = row.get(key)
        if not isinstance(value, str) or (not allow_blank and not value.strip()):
            raise DatasetValidationError(f"Invalid {key}")
        return value if allow_blank else value.strip()

    challenge = source == "challenge"
    uid = field("name" if challenge else "id" if source == "regression" else "log_id")
    message = field("msg" if challenge else "message", allow_blank=True)
    if not challenge and not message.strip():
        raise DatasetValidationError("Empty message")
    service = field("service" if challenge else "service_name").casefold()
    level = field("level").upper()
    if level not in LOG_LEVEL_ENCODING:
        raise DatasetValidationError("Unknown severity")
    timestamp = None
    if source in ("synthetic", "baseline") or "timestamp" in row:
        timestamp = datetime.fromisoformat(field("timestamp"))
        if timestamp.tzinfo is None:
            raise DatasetValidationError("Timestamp requires a time zone")
        timestamp = timestamp.astimezone(timezone.utc)

    if challenge:
        label = {"NORMAL": False, "ANOMALY": True}[field("expected")]
    elif source == "baseline":
        label = {"NORMAL": False, "ANOMALOUS": True, "UNCERTAIN": None}[field("ground_truth")]
        if row["ambiguity_flag"] is not (label is None):
            raise DatasetValidationError("Inconsistent ambiguity flag")
        if row["is_anomaly"] is not label:
            raise DatasetValidationError("Conflicting ground truth")
    else:
        label = row["is_true_anomaly" if source == "synthetic" else "is_anomaly"]
        if type(label) is not bool:
            raise DatasetValidationError("Expected boolean label")
    for key in ("is_anomaly", "is_true_anomaly"):
        if key in row and row[key] is not label:
            raise DatasetValidationError("Inconsistent label")
    return Event(uid, message, level, service, timestamp, label)


def load_events(source, path=None):
    if source not in SOURCES:
        raise DatasetValidationError("Unknown source schema")
    path = path or SOURCES[source]
    raw = path.read_bytes()
    try:
        rows = ([json.loads(line) for line in raw.splitlines() if line.strip()]
                if path.suffix == ".jsonl" else json.loads(raw))
    except (ValueError, UnicodeError):
        raise DatasetValidationError(f"{source}: malformed JSON") from None
    if not isinstance(rows, list) or not rows:
        raise DatasetValidationError(f"{source}: empty or invalid dataset")
    events, ids, labels = [], set(), {}
    for i, row in enumerate(rows, 1):
        try:
            event = parse_event(row, source)
        except (KeyError, ValueError, TypeError):
            raise DatasetValidationError(f"{source}: invalid record {i}") from None
        if event.uid in ids:
            raise DatasetValidationError(f"{source}: duplicate ID at record {i}")
        ids.add(event.uid)
        if event.label is not None:
            if labels.setdefault(event.normalized, event.label) != event.label:
                raise DatasetValidationError(f"{source}: conflicting messages at record {i}")
        events.append(event)
    return events, sha256(raw).hexdigest()


def profile(events):
    counts = Counter(e.label for e in events)
    return {
        "rows": len(events), "positives": counts[True], "normal": counts[False],
        "uncertain": counts[None], "services": len({e.service for e in events}),
        "templates": len({e.template for e in events}),
        "duplicate_messages": len(events) - len({e.normalized for e in events}),
        "blank_messages": sum(not e.normalized for e in events),
        "missing_time": sum(e.timestamp is None for e in events),
        "severity_by_label": dict(sorted(Counter(
            f"{e.level}/{e.label}" for e in events
        ).items())),
    }
