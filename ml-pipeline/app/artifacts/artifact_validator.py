"""Validate artifact files and parse metadata without coercing field types."""
import math
from pathlib import Path
import re

from pydantic import TypeAdapter, ValidationError

from app.domain.model_metadata import ModelMetadata


_METADATA = TypeAdapter(ModelMetadata)


class ArtifactValidator:
    @staticmethod
    def exists(path: Path) -> bool:
        return path.is_file()

    @staticmethod
    def validate(path: Path) -> None:
        if not path.is_file():
            raise FileNotFoundError(path)
        if not path.stat().st_size:
            raise ValueError("Empty artifact file")

    @staticmethod
    def parse_metadata(raw: bytes) -> ModelMetadata:
        try:
            info = _METADATA.validate_json(raw, strict=True)
        except ValidationError as exc:
            # Avoid echoing arbitrary metadata values in startup diagnostics.
            loc = exc.errors(include_input=False)[0]["loc"]
            field = loc[0] if loc else "document"
            raise ValueError(f"Invalid artifact metadata: {field}") from None

        names = info.feature_names
        if (not names or info.feature_count != len(names) or len(set(names)) != len(names)
                or any(not name.strip() for name in names)):
            raise ValueError("Invalid ordered feature schema")
        if not all(value.strip() for value in (
            info.model_name, info.model_version, info.algorithm, info.feature_version,
            info.python_version, info.sklearn_version,
        )):
            raise ValueError("Empty artifact metadata identifier")
        if (info.dataset_size <= 0 or not 0 < info.contamination <= 0.5
                or not math.isfinite(info.calibrated_decision_threshold)
                or (info.max_samples is not None and info.max_samples <= 0)
                or (info.max_features is not None and not 0 < info.max_features <= 1)):
            raise ValueError("Invalid numeric artifact metadata")
        if info.sha256_model is not None and not re.fullmatch("[0-9a-f]{64}", info.sha256_model):
            raise ValueError("Invalid model checksum format")
        return info
