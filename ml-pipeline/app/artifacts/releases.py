"""Trust anchors for the two packaged releases, independent of the selected directory."""
from dataclasses import dataclass
import hashlib
from pathlib import Path
import sys
import warnings

import sklearn

from app.artifacts.artifact_validator import ArtifactValidator
from app.domain.model_metadata import ModelMetadata


@dataclass(frozen=True)
class Release:
    metadata_sha256: str
    model_sha256: str
    scaler_sha256: str | None = None


# Match the repository's MODEL_ARTIFACT_MANIFEST.json. Release changes require review.
RELEASES = {
    "v1": Release(
        metadata_sha256="b8140a4ce8974016c29faa52654add483027225628da54446d6c8aca3670787e",
        model_sha256="f20a0402a69f405faa6f17cc5b8d4677ee5c3769b4e0fc4a2db3d0abddcd221f",
        scaler_sha256="c3cea0ccb34fb2b90f62c675f2503d664b220e94da6e8ce03e4c7d73346fe356",
    ),
    "v2": Release(
        metadata_sha256="102c4310f0ada5f2d2cad8246ded9e34ed2737bbb39fe223029dec1712466071",
        model_sha256="f4d1d9939b4cbd2dc5da7e8ca60da0ea5b5f4688283a4530a35d1d45bca2451d",
    ),
}


def verified_bytes(path: Path, expected: str) -> bytes:
    ArtifactValidator.validate(path)
    data = path.read_bytes()
    if hashlib.sha256(data).hexdigest() != expected:
        raise ValueError(f"{path.name} checksum mismatch")
    return data


def check_runtime(metadata: ModelMetadata) -> None:
    python = f"{sys.version_info.major}.{sys.version_info.minor}"
    if not metadata.python_version.startswith(python + "."):
        raise ValueError(f"Python version mismatch: trained {metadata.python_version}, running {python}")
    runtime = sklearn.__version__
    if metadata.sklearn_version == runtime:
        return
    mismatch = f"scikit-learn version mismatch: trained {metadata.sklearn_version}, running {runtime}"
    # Preserve the packaged V1 rollback path on the project's pinned runtime only.
    if (metadata.model_version, metadata.sklearn_version, runtime) == ("1.0.0", "1.9.0", "1.8.0"):
        warnings.warn(f"Legacy V1 rollback: {mismatch}. Compatibility is not guaranteed.",
                      RuntimeWarning, stacklevel=2)
        return
    raise ValueError(mismatch)
