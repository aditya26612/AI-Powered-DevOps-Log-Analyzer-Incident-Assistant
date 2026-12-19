"""Read-only dataset audit and optional synthetic development evaluation."""
import argparse
import json
from hashlib import sha256
from itertools import combinations

import numpy as np
from sklearn.ensemble import IsolationForest

from app.domain.log_entry import LogEntry
from app.features.curated_orchestrator import CuratedFeatureOrchestrator
from app.services.binary_metrics import binary_metrics
from app.services.feature_matrix_builder import FeatureMatrixBuilder
from app.verification.dataset_validation import SOURCES, load_events, profile


ROLES = ("train", "validation", "template", "service")
CUTOFF = -0.02


def fingerprint(value):
    return sha256(json.dumps(value, sort_keys=True).encode()).hexdigest()


def overlap(a, b):
    return {key: len({getattr(e, key) for e in a} & {getattr(e, key) for e in b})
            for key in ("uid", "normalized", "template", "service")}


def check_parts(parts):
    if set(parts) != set(ROLES):
        raise ValueError("Expected four development partitions")
    for group in parts.values():
        if not group or len({e.uid for e in group}) != len(group):
            raise ValueError("Empty partition or repeated ID")
        if any(e.timestamp is None or type(e.label) is not bool for e in group):
            raise ValueError("Development evaluation requires timestamps and known labels")
    for a, b in combinations(ROLES, 2):
        shared = overlap(parts[a], parts[b])
        if (shared["uid"] or shared["normalized"] or
                shared["template"] or
                ("service" in (a, b) and shared["service"])):
            raise ValueError(f"Leakage between {a} and {b}")
    if max(e.timestamp for e in parts["train"]) >= min(e.timestamp for e in parts["validation"]):
        raise ValueError("Invalid chronological boundary")


def partition(events, held_service="docker-daemon"):
    """Hold out a service, then whole templates, then the latest fifth of remaining rows."""
    if any(e.timestamp is None for e in events):
        raise ValueError("Chronology requires timestamps")
    ordered = sorted(events, key=lambda e: (e.timestamp, e.uid))
    service = [e for e in ordered if e.service == held_service]
    other = [e for e in ordered if e.service != held_service]
    candidates = {e.template for e in other} - {e.template for e in service}
    selected = set(sorted(candidates, key=fingerprint)[:len(candidates) // 5])
    template = [e for e in other if e.template in selected]
    rest = [e for e in other if e.template not in selected]
    if not rest:
        raise ValueError("No rows left for chronological split")
    boundary = rest[len(rest) * 4 // 5].timestamp
    train = [e for e in rest if e.timestamp < boundary]
    seen = {e.template for e in train}
    validation = [e for e in rest if e.timestamp >= boundary and e.template not in seen]
    seen.update(e.template for e in validation)
    service = [e for e in service if e.template not in seen]
    parts = dict(train=train, validation=validation, template=template, service=service)
    check_parts(parts)
    return parts


def evaluate(parts):
    """Fixed offline comparator. Only training features enter fit. No threshold search."""
    check_parts(parts)
    builder = FeatureMatrixBuilder(CuratedFeatureOrchestrator())

    def matrix(events):
        return builder.build([LogEntry(e.timestamp, e.level, e.service, e.message) for e in events])

    model = IsolationForest(n_estimators=300, contamination=0.08, max_samples=512,
                            max_features=0.85, random_state=42)
    model.fit(matrix(parts["train"]))
    results = {}
    for role in ROLES[1:]:
        events = parts[role]
        scores = np.asarray(model.decision_function(matrix(events)))
        if scores.shape != (len(events),) or not np.isfinite(scores).all():
            raise ValueError("Invalid evaluation scores")
        results[role] = binary_metrics([e.label for e in events], scores < CUTOFF, -scores)
    return results


def run(score=False, expected=None):
    sources = {name: load_events(name) for name in SOURCES}
    inventory = {name: {**profile(rows), "sha256": digest}
                 for name, (rows, digest) in sources.items()}
    cross = {f"{a}/{b}": overlap(sources[a][0], sources[b][0])
             for a, b in combinations(sources, 2)}
    rows = sources["synthetic"][0]
    parts = partition(rows)
    assigned = {e.uid for group in parts.values() for e in group}
    excluded = [e for e in rows if e.uid not in assigned]
    manifest = {
        "protocol": 1, "cutoff": CUTOFF, "held_service": "docker-daemon",
        "datasets": inventory, "source_overlap": cross,
        "partitions": {key: {**profile(group), "ids_sha256": fingerprint([e.uid for e in group])}
                       for key, group in parts.items()},
        "partition_overlap": {f"{a}/{b}": overlap(parts[a], parts[b])
                              for a, b in combinations(ROLES, 2)},
        "excluded_template_repeats": profile(excluded),
        "final_test": "reserved - no unseen independent source supplied",
    }
    digest = fingerprint(manifest)
    if expected is not None and digest != expected:
        raise ValueError("Dataset or partition manifest changed")
    report = {"manifest_sha256": digest, "manifest": manifest}
    if score:
        report["synthetic_refit"] = evaluate(parts)
    return report


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--evaluate", action="store_true", help="Fit one disposable offline comparator")
    parser.add_argument("--expect-manifest", help="Reject changes before fitting")
    args = parser.parse_args()
    print(json.dumps(run(args.evaluate, args.expect_manifest), indent=2, allow_nan=False))
