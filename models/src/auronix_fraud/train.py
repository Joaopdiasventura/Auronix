from __future__ import annotations

import hashlib
import json
import os
import subprocess
from pathlib import Path
from typing import Any

import numpy as np
from sklearn.linear_model import LogisticRegression
from sklearn.metrics import precision_score, recall_score

from . import __version__
from .contracts import ALGORITHM, FEATURE_SCHEMA_VERSION, FEATURES, GENERATOR_VERSION
from .dataset import load_dataset
from .evaluate import evaluate_test, choose_review_threshold


def _sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _source_sha256() -> str:
    source_dir = Path(__file__).resolve().parent
    digest = hashlib.sha256()
    for source_path in sorted(source_dir.glob("*.py")):
        digest.update(source_path.name.encode())
        digest.update(source_path.read_bytes())
    return digest.hexdigest()


def train(
    dataset_path: Path,
    output_path: Path,
    *,
    seed: int = 42,
    target_recall: float = 0.90,
    max_review_rate: float = 0.20,
    min_class_examples: int = 2,
) -> dict[str, Any]:
    if not 0 < target_recall <= 1 or not 0 < max_review_rate <= 1:
        raise ValueError("target recall and max review rate must be in (0, 1]")
    data = load_dataset(dataset_path, min_class_examples=min_class_examples)
    labels = data["labels"]
    split = data["splits"]
    train_slice, validation_slice, test_slice = split["train"], split["validation"], split["test"]
    train_x, train_y = data["features"][train_slice], labels[train_slice]
    validation_x, validation_y = data["features"][validation_slice], labels[validation_slice]
    test_x, test_y = data["features"][test_slice], labels[test_slice]

    means = train_x.mean(axis=0)
    scales = train_x.std(axis=0)
    scales[scales == 0] = 1.0
    model = LogisticRegression(class_weight="balanced", max_iter=1_000, random_state=seed, solver="lbfgs")
    model.fit((train_x - means) / scales, train_y)
    validation_scores = model.predict_proba((validation_x - means) / scales)[:, 1]
    threshold = choose_review_threshold(validation_y, validation_scores, target_recall=target_recall, max_review_rate=max_review_rate)
    test_scores = model.predict_proba((test_x - means) / scales)[:, 1]
    test_metrics = evaluate_test(test_y, test_scores, data["scenarios"][test_slice], threshold, train_y)
    validation_review = validation_scores >= threshold
    validation_metrics = {
        "fraudRate": float(validation_y.mean()),
        "precision": float(precision_score(validation_y, validation_review, zero_division=0)),
        "recall": float(recall_score(validation_y, validation_review, zero_division=0)),
        "reviewRate": float(validation_review.mean()),
        "targetRecall": target_recall,
        "maxReviewRate": max_review_rate,
        "targetRecallMet": bool(recall_score(validation_y, validation_review, zero_division=0) >= target_recall),
    }
    metrics = {
        "validation": validation_metrics,
        "test": test_metrics,
        "splits": {
            name: {
                "rows": int(section.stop - section.start),
                "fraudRate": float(labels[section].mean()),
                "fraudRows": int(labels[section].sum()),
            }
            for name, section in split.items()
        },
    }
    dataset_hash = _sha256(dataset_path)
    source_commit = os.environ.get("AURONIX_SOURCE_COMMIT") or os.environ.get("GITHUB_SHA")
    if not source_commit:
        try:
            source_commit = subprocess.run(["git", "rev-parse", "HEAD"], cwd=Path(__file__).resolve().parents[3], check=True, capture_output=True, text=True).stdout.strip()
        except (OSError, subprocess.CalledProcessError):
            source_commit = "unknown"
    sidecar = dataset_path.with_suffix(".accounts.json")
    generation = json.loads(sidecar.read_text(encoding="utf-8")) if sidecar.exists() else {}
    source_hash = _source_sha256()
    config_fingerprint = hashlib.sha256(json.dumps({
        "seed": seed,
        "targetRecall": target_recall,
        "maxReviewRate": max_review_rate,
        "minClassExamples": min_class_examples,
        "schema": FEATURE_SCHEMA_VERSION,
        "trainingPackageVersion": __version__,
        "generatorVersion": generation.get("generatorVersion", "unknown"),
        "sourceCommit": source_commit,
        "trainingSourceSha256": source_hash,
        "modelParameters": {"classWeight": "balanced", "solver": "lbfgs", "maxIterations": 1_000},
    }, sort_keys=True).encode()).hexdigest()[:10]
    model_version = f"fraud-logreg-v{FEATURE_SCHEMA_VERSION}-{dataset_hash[:12]}-{config_fingerprint}"
    artifact = {
        "modelVersion": model_version,
        "algorithm": ALGORITHM,
        "featureSchemaVersion": FEATURE_SCHEMA_VERSION,
        "features": list(FEATURES),
        "means": means.tolist(),
        "scales": scales.tolist(),
        "coefficients": model.coef_[0].tolist(),
        "intercept": float(model.intercept_[0]),
        "reviewThreshold": float(threshold),
        "metrics": metrics,
        "provenance": {
            "datasetSha256": dataset_hash,
            "seed": generation.get("seed"),
            "generatorVersion": generation.get("generatorVersion", "unknown"),
            "sourceCommit": source_commit,
            "trainingSourceSha256": source_hash,
            "trainingPackageVersion": __version__,
            "rowCounts": {name: value["rows"] for name, value in metrics["splits"].items()},
            "timeWindow": {
                "first": data["rows"][0]["occurredAt"],
                "last": data["rows"][-1]["occurredAt"],
            },
            "synthetic": True,
        },
    }
    output_path.parent.mkdir(parents=True, exist_ok=True)
    output_path.write_text(json.dumps(artifact, indent=2, allow_nan=False) + "\n", encoding="utf-8")
    return artifact
