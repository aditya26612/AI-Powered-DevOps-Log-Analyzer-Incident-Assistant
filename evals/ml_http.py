"""Measure the pinned FastAPI model over loopback with synthetic requests."""

import argparse
from http.client import HTTPConnection
from itertools import cycle, islice
import json
import os
from pathlib import Path
import secrets
import socket
import subprocess
import sys
import tempfile
import time

import numpy as np

from ml_eval import DATASETS, MODELS, ML, digest


def free_port():
    with socket.socket() as listener:
        listener.bind(("127.0.0.1", 0))
        return listener.getsockname()[1]


def measure(output):
    cases = json.loads(DATASETS["held_out"].read_text(encoding="utf-8"))
    artifact, threshold = MODELS["v2"]
    key = secrets.token_hex(32)
    headers = {"Content-Type": "application/json", "X-API-Key": key}
    env = {name: os.environ[name] for name in ("PATH", "SYSTEMROOT", "TEMP", "TMP", "WINDIR", "USERPROFILE")
           if name in os.environ}
    env.update(ACTIVE_MODEL="v2", ANOMALY_THRESHOLD=str(threshold), MODEL_PATH=str(artifact),
               SHADOW_MODE_ENABLED="false", INTERNAL_API_KEY=key, PYTHONUTF8="1")
    port = free_port()
    cmd = [sys.executable, "-B", "-m", "uvicorn", "app.main:app", "--app-dir", str(ML),
           "--host", "127.0.0.1", "--port", str(port), "--workers", "1", "--no-access-log"]
    with tempfile.TemporaryDirectory(prefix="devinsight-ml-eval-") as cwd:
        with subprocess.Popen(cmd, cwd=cwd, env=env, stdout=subprocess.DEVNULL,
                              stderr=subprocess.DEVNULL) as server:
            client = HTTPConnection("127.0.0.1", port, timeout=10)
            try:
                deadline = time.monotonic() + 45
                while time.monotonic() < deadline and server.poll() is None:
                    try:
                        client.request("GET", "/api/v1/system/ready")
                        response = client.getresponse()
                        response.read()
                        if response.status == 204:
                            break
                    except OSError:
                        client.close()
                    time.sleep(0.25)
                else:
                    raise RuntimeError("Isolated FastAPI process did not report V2 ready")
                rows = []
                for index, case in enumerate(islice(cycle(cases), 116)):
                    payload = {field: case[field] for field in ("level", "service_name", "message")}
                    payload["timestamp"] = "2026-12-16T10:00:00Z"
                    body = json.dumps(payload).encode("utf-8")
                    start = time.perf_counter_ns()
                    client.request("POST", "/api/v1/predict", body=body, headers=headers)
                    result = client.getresponse()
                    value = result.read()
                    elapsed = (time.perf_counter_ns() - start) / 1_000_000
                    if result.status != 200 or json.loads(value)["model_version"] != "2.0.0-candidate":
                        raise RuntimeError(f"Request {index + 1} did not return the pinned model")
                    if index >= 16:
                        rows.append({"case_id": case["id"], "latency_ms": elapsed, "http_status": result.status})
            finally:
                client.close()
                if server.poll() is None:
                    server.terminate()
    values = [row["latency_ms"] for row in rows]
    report = {"scope": "One Uvicorn worker, sequential loopback HTTP v1 predict requests",
              "model": "2.0.0-candidate", "artifact_sha256": digest(artifact), "threshold": threshold,
              "warmups": 16, "samples": len(values), "p50_ms": float(np.percentile(values, 50)),
              "p95_ms": float(np.percentile(values, 95)), "requests": rows}
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    measure(parser.parse_args().output)
