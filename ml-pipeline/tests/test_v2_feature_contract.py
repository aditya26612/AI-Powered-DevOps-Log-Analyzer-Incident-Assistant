"""Independent V2 feature expectations. Never regenerate these from model output."""
import json
from pathlib import Path

import numpy as np
import pytest

from app.api.v1.schemas.requests.prediction_request import PredictionRequest
from app.bootstrap.prediction import load_bundle
from app.domain.log_entry import LogEntry


GOLDEN = json.loads((Path(__file__).parent / "data/stage05-v2-golden.json").read_text(encoding="utf-8"))
NAMES = GOLDEN["ordered_names"]
ARTIFACT = Path("artifacts/candidates/v2_curated_isolation_forest/model.pkl")


@pytest.fixture(scope="module")
def builder():
    _, features, scaler, metadata = load_bundle(ARTIFACT, "v2")
    assert scaler is None
    assert metadata.feature_names == NAMES
    assert len(NAMES) == len(set(NAMES)) == 40
    return features


def event(message, level="INFO", service="payment-service", stamp="2026-11-19T10:00:00Z"):
    request = PredictionRequest(timestamp=stamp, level=level, service_name=service, message=message)
    return LogEntry(request.timestamp, request.level, request.service_name, request.message)


# Columns 1..17 in the frozen schema. Fractions are hand counts over Unicode
# characters. Variance is sample variance; entropy constants use base-2 frequencies.
TEXT_CASES = [
    # Tokens Aa1, bb, bb, Zzzz. The ellipsis is punctuation but not an ASCII
    # special character. The uncased Chinese letter contributes to alphabetic ratio.
    ("Aa1! bb bb\tZzzz…中", [
        17, 4, 11/4, 2/17, 8/17, 1/17, 11/17, 1/17, 4, 2, 11/12, 3/17, 1,
        0.930652, 3/4, 11/17, 2/17,
    ]),
    # Tokens OK, t, 22. Accented characters count toward case and length.
    ("OK\nÉté ⚠ 22", [
        11, 3, 5/3, 3/11, 2/11, 2/11, 5/11, 0, 2, 1, 1/3, 3/11, 1,
        0.976615, 1, 9/11, 1/11,
    ]),
    # Hyphens, paths, colons and dots stay inside the three tokens.
    ("x-y /v1:a foo.bar", [
        17, 3, 5, 0, 10/17, 1/17, 10/17, 4/17, 7, 3, 4, 2/17, 0,
        0.98087, 1, 14/17, 4/17,
    ]),
    ("aaaa", [4, 1, 4, 0, 1, 0, 1, 0, 4, 4, 0, 0, 0, 0, 1, 1/4, 0]),
    ("!?", [2, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 1, 0, 1, 1]),
]


@pytest.mark.parametrize("message,values", TEXT_CASES)
def test_complete_golden_vector(builder, message, values):
    # INFO, text/statistics, no operational flags, 10 UTC, payment-service.
    expected = [2, *values, *([0] * 14), 10, 0, 0, 1, 0, 0, 0, 0]
    actual = builder.build([event(message)])
    assert actual.shape == (1, 40)
    for name, got, want in zip(NAMES, actual[0], expected, strict=True):
        assert got == pytest.approx(round(want, 6), abs=1e-10, rel=0), name


# One positive per flag with the other thirteen required to stay off.
FLAGS = {
    "contains_exception": "IllegalStateException",
    "contains_stacktrace": "failed\n\tat com.example.App.run(App.java:7)",
    "contains_timeout": "request TIMED OUT",
    "contains_database_error": "JDBC",
    "contains_network_error": "connection refused",
    "contains_memory_error": "OOM",
    "contains_http_status": "HTTP 503",
    "contains_ip_address": "10.0.0.8",
    "contains_port_number": "localhost:8080",
    "contains_kubernetes_keyword": "kubectl",
    "contains_docker_keyword": "containerd",
    "contains_spring_keyword": "DispatcherServlet",
    "contains_jvm_keyword": "JVM",
    "contains_authentication_keyword": "OAuth",
}


@pytest.mark.parametrize("flag,message", FLAGS.items())
def test_isolated_indicator(builder, flag, message):
    assert NAMES[18:32] == list(FLAGS)
    row = builder.build([event(message)])[0]
    assert dict(zip(FLAGS, row[18:32], strict=True)) == {key: int(key == flag) for key in FLAGS}


@pytest.mark.parametrize("message,active", [
    ("timeouts 600 999.999.999.999 host:7 pods dockers", set()),
    ("JDBC timeout at 10.0.0.8:8080", {"database_error", "timeout", "ip_address", "port_number"}),
    ("java.lang.OutOfMemoryError: Java heap space\n\tat App.run(App.java:7)",
     {"exception", "memory_error", "jvm_keyword", "stacktrace"}),
])
def test_combined_and_near_match_indicators(builder, message, active):
    row = builder.build([event(message)])[0]
    assert {key for key, value in zip(FLAGS, row[18:32], strict=True) if value} == {
        "contains_" + key for key in active
    }


SERVICES = ["api-gateway", "user-service", " PAYMENT-SERVICE ", "order-service",
            "k8s-kubelet", "docker-daemon", "unseen-service"]
LEVELS = ["TRACE", "DEBUG", "info", "WARN", "ERROR", "FATAL", "OTHER"]


def test_service_and_severity_encodings_in_batch(builder):
    rows = builder.build([event("ok", level, service)
                          for level, service in zip(LEVELS, SERVICES, strict=True)])
    np.testing.assert_array_equal(rows[:, 0], [0, 1, 2, 3, 4, 5, -1])
    np.testing.assert_array_equal(rows[:, 33:], np.eye(7))


@pytest.mark.parametrize("stamp,hour", [
    ("2026-11-19T00:30:00+01:00", 23),
    ("2026-11-19T19:30:00-05:00", 0),
    ("2026-11-19T05:45:00+05:30", 0),
    ("2026-11-19T17:00:00", 17),
])
def test_hour_after_request_normalization(builder, stamp, hour):
    assert NAMES[32] == "hour_of_day"
    assert builder.build([event("ok", stamp=stamp)])[0, 32] == hour


def test_probes_distinguish_every_feature_column(builder):
    # Guard the coverage itself. Two identical column histories could hide a swap.
    logs = [event(message) for message, _ in TEXT_CASES]
    logs.extend(event(message) for message in FLAGS.values())
    logs.extend(event("ok", level, service) for level, service in zip(LEVELS, SERVICES, strict=True))
    logs.append(event("ok", stamp="2026-11-19T00:30:00+01:00"))
    columns = builder.build(logs).T
    seen = {}
    for name, column in zip(NAMES, columns, strict=True):
        assert np.ptp(column) > 0, name
        key = tuple(column)
        assert key not in seen, (name, seen.get(key))
        seen[key] = name
