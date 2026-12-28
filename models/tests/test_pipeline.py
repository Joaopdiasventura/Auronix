import json
from pathlib import Path

import pytest

from auronix_fraud.contracts import FEATURES, validate_model_contract, score
from auronix_fraud.dataset import load_dataset
from auronix_fraud.evaluate import evaluate_artifact
from auronix_fraud.registry import database_url, promote_candidate, publish_candidate
from psycopg.conninfo import conninfo_to_dict
from auronix_fraud.simulator import generate_dataset
from auronix_fraud.train import train
from auronix_fraud.validation import validate_jsonl


def test_generator_is_deterministic_and_hits_final_rate(tmp_path: Path) -> None:
    first = tmp_path / "one.jsonl"
    second = tmp_path / "two.jsonl"
    one = generate_dataset(first, seed=7, account_count=12, event_count=500, duration_days=30, fraud_rate=0.08)
    two = generate_dataset(second, seed=7, account_count=12, event_count=500, duration_days=30, fraud_rate=0.08)
    assert first.read_bytes() == second.read_bytes()
    assert one["achievedFraudRate"] == two["achievedFraudRate"] == 0.08
    assert one["lastTimestamp"][:10] == "2026-01-31"
    assert validate_jsonl(first)["rejected"] == 0
    rows = [json.loads(line) for line in first.read_text().splitlines()]
    assert all(row["features"]["is_new_beneficiary"] for row in rows if row["scenario"] == "new_beneficiary_drain")
    assert all(row["isFraud"] == (row["scenario"] != "legitimate") for row in rows)


def test_validation_reports_invalid_rows_without_silently_dropping(tmp_path: Path) -> None:
    path = tmp_path / "dataset.jsonl"
    generate_dataset(path, seed=8, account_count=8, event_count=100, fraud_rate=0.1)
    lines = path.read_text().splitlines()
    invalid = json.loads(lines[10])
    invalid["event"]["amount"] = 0
    lines[10] = json.dumps(invalid)
    path.write_text("\n".join(lines) + "\n")
    report = validate_jsonl(path)
    assert report["accepted"] == 99
    assert report["rejected"] == 1
    assert report["rejectedRows"][0]["line"] == 11
    assert "positive integer" in report["rejectedRows"][0]["reason"]


def test_scenario_is_excluded_and_temporal_splits_have_both_classes(tmp_path: Path) -> None:
    dataset = tmp_path / "dataset.jsonl"
    generate_dataset(dataset, seed=9, account_count=20, event_count=800, fraud_rate=0.1)
    data = load_dataset(dataset)
    assert data["features"].shape[1] == len(FEATURES)
    assert "scenario" not in FEATURES
    assert [data["rows"][data["splits"][name].start]["occurredAt"] for name in ("train", "validation", "test")] == sorted(
        data["rows"][data["splits"][name].start]["occurredAt"] for name in ("train", "validation", "test")
    )


def test_temporal_split_rejects_a_missing_class(tmp_path: Path) -> None:
    path = tmp_path / "rare.jsonl"
    generate_dataset(path, seed=10, account_count=8, event_count=200, fraud_rate=0.01)
    with pytest.raises(ValueError, match="split needs at least"):
        load_dataset(path)


def test_training_emits_supported_versioned_artifact_and_score(tmp_path: Path) -> None:
    dataset = tmp_path / "dataset.jsonl"
    output = tmp_path / "candidate.json"
    repeat_output = tmp_path / "candidate-repeat.json"
    generate_dataset(dataset, seed=11, account_count=20, event_count=1_000, duration_days=30, fraud_rate=0.1)
    artifact = train(dataset, output, max_review_rate=0.25)
    repeated_artifact = train(dataset, repeat_output, max_review_rate=0.25)
    assert output.read_bytes() == repeat_output.read_bytes()
    assert repeated_artifact["modelVersion"] == artifact["modelVersion"]
    contract = validate_model_contract(artifact)
    assert contract.model_version.startswith("fraud-logreg-v1-")
    assert len(artifact["metrics"]["test"]["confusionMatrixLabels0Then1"]) == 2
    assert 0 <= artifact["reviewThreshold"] <= 1
    row = json.loads(dataset.read_text().splitlines()[-1])
    assert 0 <= score(contract, row["features"]) <= 1
    assert artifact["provenance"]["datasetSha256"]
    re_evaluated = evaluate_artifact(dataset, artifact)
    assert re_evaluated["test"]["averagePrecision"] == pytest.approx(artifact["metrics"]["test"]["averagePrecision"])


def test_model_contract_rejects_feature_reordering() -> None:
    artifact = {
        "modelVersion": "test",
        "algorithm": "logistic-regression",
        "featureSchemaVersion": 1,
        "features": list(reversed(FEATURES)),
        "means": [0.0] * len(FEATURES),
        "scales": [1.0] * len(FEATURES),
        "coefficients": [0.0] * len(FEATURES),
        "intercept": 0.0,
        "reviewThreshold": 0.5,
    }
    with pytest.raises(ValueError, match="feature order"):
        validate_model_contract(artifact)


def test_fixed_vector_score_matches_java_parity_contract() -> None:
    artifact = {
        "modelVersion": "parity-v1",
        "algorithm": "logistic-regression",
        "featureSchemaVersion": 1,
        "features": list(FEATURES),
        "means": [1000, 100, 0, 1, 30, 0, 0, 1],
        "scales": [500, 100, 2, 4, 60, 1, 3, 2],
        "coefficients": [0.001, 0.2, 0.5, -0.1, 0.02, 0.4, 0.1, 0.3],
        "intercept": -1.5,
        "reviewThreshold": 0.6,
    }
    vector = dict(zip(FEATURES, [2500, 200, 3, 5, 10, True, 2, 4], strict=True))
    assert score(validate_model_contract(artifact), vector) == pytest.approx(0.5653736147259241, abs=1e-12)


def test_registry_publishes_inactive_candidate_and_requests_audited_promotion(tmp_path: Path, monkeypatch: pytest.MonkeyPatch) -> None:
    artifact = {
        "modelVersion": "registry-test-v1",
        "algorithm": "logistic-regression",
        "featureSchemaVersion": 1,
        "features": list(FEATURES),
        "means": [0.0] * len(FEATURES),
        "scales": [1.0] * len(FEATURES),
        "coefficients": [0.0] * len(FEATURES),
        "intercept": 0.0,
        "reviewThreshold": 0.5,
        "provenance": {"datasetSha256": "fixture"},
    }
    artifact_path = tmp_path / "candidate.json"
    artifact_path.write_text(json.dumps(artifact), encoding="utf-8")

    class Cursor:
        def fetchone(self) -> tuple[str]:
            return (self.connection_checksum,)

        def __init__(self, connection_checksum: str) -> None:
            self.connection_checksum = connection_checksum

    class Connection:
        def __init__(self) -> None:
            self.queries: list[tuple[str, tuple | None]] = []
            self.checksum = ""

        def __enter__(self) -> "Connection":
            return self

        def __exit__(self, *args: object) -> None:
            return None

        def execute(self, query: str, params: tuple | None = None) -> Cursor:
            self.queries.append((query, params))
            if query.startswith("INSERT") and params is not None:
                self.checksum = params[6]
            return Cursor(self.checksum)

    connection = Connection()
    monkeypatch.setenv("AURONIX_MODEL_DATABASE_URL", "postgresql://publisher:secret@localhost/auronix")
    monkeypatch.setattr("auronix_fraud.registry.psycopg.connect", lambda url: connection)

    published = publish_candidate(artifact_path)
    assert published["active"] is False
    assert published["modelVersion"] == "registry-test-v1"
    insert_sql, insert_params = connection.queries[0]
    assert "active" in insert_sql and "false" in insert_sql
    assert "ON CONFLICT (model_version) DO NOTHING" in insert_sql
    assert insert_params is not None and insert_params[0] == "registry-test-v1"
    assert insert_params[6] == published["checksum"]

    promote_candidate("registry-test-v1", "operator@example.com", "reviewed candidate")
    promotion_sql, promotion_params = connection.queries[2]
    assert promotion_sql == "SELECT promote_fraud_model(%s, %s, %s)"
    assert promotion_params == ("registry-test-v1", "operator@example.com", "reviewed candidate")


def test_registry_connection_settings_escape_password_safely(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("AURONIX_MODEL_DATABASE_URL", raising=False)
    monkeypatch.setenv("AURONIX_MODEL_DB_HOST", "db")
    monkeypatch.setenv("AURONIX_MODEL_DB_PORT", "5432")
    monkeypatch.setenv("AURONIX_MODEL_DB_NAME", "auronix")
    monkeypatch.setenv("AURONIX_MODEL_DB_USER", "publisher")
    monkeypatch.setenv("AURONIX_MODEL_DB_PASSWORD", "local: secret with spaces")

    parsed = conninfo_to_dict(database_url())

    assert parsed["host"] == "db"
    assert parsed["dbname"] == "auronix"
    assert parsed["user"] == "publisher"
    assert parsed["password"] == "local: secret with spaces"
