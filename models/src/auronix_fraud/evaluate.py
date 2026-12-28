from __future__ import annotations

from typing import Any
from pathlib import Path
import hashlib
import json

import numpy as np
from sklearn.dummy import DummyClassifier
from sklearn.metrics import average_precision_score, confusion_matrix, precision_score, recall_score


def choose_review_threshold(labels: np.ndarray, scores: np.ndarray, *, target_recall: float, max_review_rate: float) -> float:
    candidates = sorted(set(float(score) for score in scores), reverse=True) + [0.0, 1.0]
    choices = []
    for threshold in candidates:
        predicted = scores >= threshold
        review_rate = float(predicted.mean())
        if review_rate <= max_review_rate:
            recall = float(recall_score(labels, predicted, zero_division=0))
            precision = float(precision_score(labels, predicted, zero_division=0))
            choices.append((recall >= target_recall, recall, precision, threshold))
    if not choices:
        return 1.0
    qualifying = [choice for choice in choices if choice[0]]
    # If the configured review ceiling makes target recall impossible, maximize
    # recall within the ceiling and expose that trade-off in the report.
    return max(qualifying or choices, key=lambda choice: (choice[1], choice[2], choice[3]))[3]


def _classification(labels: np.ndarray, scores: np.ndarray, threshold: float) -> dict[str, Any]:
    predictions = (scores >= threshold).astype(int)
    return {
        "averagePrecision": float(average_precision_score(labels, scores)) if np.any(labels == 1) else 0.0,
        "precision": float(precision_score(labels, predictions, zero_division=0)),
        "recall": float(recall_score(labels, predictions, zero_division=0)),
        "confusionMatrixLabels0Then1": confusion_matrix(labels, predictions, labels=[0, 1]).tolist(),
        "reviewRate": float(predictions.mean()),
    }


def evaluate_test(labels: np.ndarray, scores: np.ndarray, scenarios: np.ndarray, threshold: float, train_labels: np.ndarray) -> dict[str, Any]:
    test = _classification(labels, scores, threshold)
    by_scenario = {}
    for scenario in sorted(set(scenarios.tolist())):
        mask = scenarios == scenario
        by_scenario[scenario] = {
            "rows": int(mask.sum()),
            "fraudRate": float(labels[mask].mean()),
            **_classification(labels[mask], scores[mask], threshold),
        }
    baseline = DummyClassifier(strategy="prior")
    baseline.fit(np.zeros((len(train_labels), 1)), train_labels)
    baseline_scores = baseline.predict_proba(np.zeros((len(labels), 1)))[:, 1]
    baseline_threshold = 0.5
    return {
        **test,
        "fraudRate": float(labels.mean()),
        "byScenario": by_scenario,
        "baseline": _classification(labels, baseline_scores, baseline_threshold),
    }
from .contracts import validate_model_contract
from .dataset import load_dataset




def evaluate_artifact(dataset_path: Path, artifact: dict[str, Any], *, min_class_examples: int = 2) -> dict[str, Any]:
    model = validate_model_contract(artifact)
    digest = hashlib.sha256(dataset_path.read_bytes()).hexdigest()
    expected_digest = artifact.get("provenance", {}).get("datasetSha256")
    if expected_digest and expected_digest != digest:
        raise ValueError("evaluation dataset SHA-256 does not match the candidate provenance")
    data = load_dataset(dataset_path, min_class_examples=min_class_examples)
    x, labels, scenarios = data["features"], data["labels"], data["scenarios"]
    scaled = (x - np.asarray(model.means)) / np.asarray(model.scales)
    linear = scaled @ np.asarray(model.coefficients) + model.intercept
    scores = np.empty_like(linear, dtype=np.float64)
    positive = linear >= 0
    scores[positive] = 1.0 / (1.0 + np.exp(-linear[positive]))
    exp_values = np.exp(linear[~positive])
    scores[~positive] = exp_values / (1.0 + exp_values)
    split = data["splits"]
    validation = split["validation"]
    validation_scores = scores[validation]
    validation_labels = labels[validation]
    validation_predictions = validation_scores >= model.review_threshold
    return {
        "validation": {
            "fraudRate": float(validation_labels.mean()),
            "precision": float(precision_score(validation_labels, validation_predictions, zero_division=0)),
            "recall": float(recall_score(validation_labels, validation_predictions, zero_division=0)),
            "reviewRate": float(validation_predictions.mean()),
            "reviewThreshold": model.review_threshold,
        },
        "test": evaluate_test(
            labels[split["test"]], scores[split["test"]], scenarios[split["test"]],
            model.review_threshold, labels[split["train"]]
        ),
        "splits": {
            name: {"rows": int(section.stop - section.start), "fraudRate": float(labels[section].mean()), "fraudRows": int(labels[section].sum())}
            for name, section in split.items()
        },
    }
