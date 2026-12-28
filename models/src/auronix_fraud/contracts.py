from __future__ import annotations

from dataclasses import dataclass
from typing import Any

FEATURE_SCHEMA_VERSION = 1
GENERATOR_VERSION = "auronix-simulator-2.0.0"
ALGORITHM = "logistic-regression"
FEATURES = (
    "amount_minor",
    "account_age_days",
    "outgoing_count_last_hour",
    "outgoing_count_last_24h",
    "minutes_since_last_outgoing",
    "is_new_beneficiary",
    "beneficiary_count_last_30d",
    "amount_vs_median_30d",
)
FORBIDDEN_FEATURES = frozenset({"scenario", "isFraud", "eventId", "payerUserId", "payeeAccountId"})
EVENT_FIELDS = frozenset({"eventId", "payerUserId", "payeeAccountId", "amount"})
ENVELOPE_FIELDS = frozenset({"event", "payerAccountId", "occurredAt", "featureSchemaVersion", "features", "isFraud", "scenario"})


@dataclass(frozen=True)
class ModelArtifact:
    model_version: str
    algorithm: str
    feature_schema_version: int
    features: tuple[str, ...]
    means: tuple[float, ...]
    scales: tuple[float, ...]
    coefficients: tuple[float, ...]
    intercept: float
    review_threshold: float
    raw: dict[str, Any]


def validate_model_contract(artifact: dict[str, Any]) -> ModelArtifact:
    if artifact.get("algorithm") != ALGORITHM:
        raise ValueError("unsupported model algorithm")
    if artifact.get("featureSchemaVersion") != FEATURE_SCHEMA_VERSION:
        raise ValueError("unsupported feature schema version")
    if tuple(artifact.get("features", ())) != FEATURES:
        raise ValueError("feature order does not match the supported schema")
    names = ("means", "scales", "coefficients")
    arrays = [artifact.get(name) for name in names]
    if any(not isinstance(values, list) or len(values) != len(FEATURES) for values in arrays):
        raise ValueError("model parameter arrays do not match the feature schema")
    import math

    for values in arrays:
        if any(not isinstance(value, (int, float)) or not math.isfinite(value) for value in values):
            raise ValueError("model parameters must be finite numbers")
    if any(scale <= 0 for scale in arrays[1]):
        raise ValueError("model scales must be positive")
    intercept = artifact.get("intercept")
    threshold = artifact.get("reviewThreshold")
    if not isinstance(intercept, (int, float)) or not math.isfinite(intercept):
        raise ValueError("model intercept must be finite")
    if not isinstance(threshold, (int, float)) or not 0 <= threshold <= 1:
        raise ValueError("review threshold must be between zero and one")
    version = artifact.get("modelVersion")
    if not isinstance(version, str) or not version:
        raise ValueError("model version is required")
    return ModelArtifact(
        model_version=version,
        algorithm=ALGORITHM,
        feature_schema_version=FEATURE_SCHEMA_VERSION,
        features=FEATURES,
        means=tuple(float(value) for value in arrays[0]),
        scales=tuple(float(value) for value in arrays[1]),
        coefficients=tuple(float(value) for value in arrays[2]),
        intercept=float(intercept),
        review_threshold=float(threshold),
        raw=artifact,
    )


def score(artifact: ModelArtifact, features: dict[str, float | int | bool]) -> float:
    if tuple(artifact.features) != FEATURES:
        raise ValueError("feature order does not match the supported schema")
    if set(features) != set(FEATURES):
        raise ValueError("feature names do not match the supported schema")
    linear = artifact.intercept
    for index, name in enumerate(FEATURES):
        linear += ((float(features[name]) - artifact.means[index]) / artifact.scales[index]) * artifact.coefficients[index]
    if linear >= 0:
        return 1.0 / (1.0 + __import__("math").exp(-linear))
    exp_value = __import__("math").exp(linear)
    return exp_value / (1.0 + exp_value)
