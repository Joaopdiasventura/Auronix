# Auronix fraud model jobs

This directory is an offline Python training module. It generates synthetic transfer attempts, validates JSONL records, fits a logistic regression candidate, evaluates it on a temporal test split, and publishes candidate parameters to PostgreSQL. Python is not an online scoring service; the Spring Boot application calculates live scores from an activated model.

For the centralized local stack and repeatable generate-to-promote command, start with the repository-root [README](../../README.md) and `make fraud-model`.

## Setup and pipeline

Python 3.11 through 3.13 is supported. `uv.lock` pins the complete dependency graph:

```sh
cd models
uv sync --locked --extra test
uv run auronix-fraud generate --seed 574749 --accounts 100 --events 20000 --duration-days 30 --fraud-rate 0.02 --output data/auronix_synthetic.jsonl
uv run auronix-fraud validate data/auronix_synthetic.jsonl
uv run auronix-fraud train data/auronix_synthetic.jsonl --output data/fraud_model_candidate.json --max-review-rate 0.20
uv run auronix-fraud evaluate data/auronix_synthetic.jsonl data/fraud_model_candidate.json
```

Generation also writes `data/auronix_synthetic.accounts.json` with account and user IDs, creation times, and replay starting balances. The JSONL envelope keeps `event` exactly compatible with `CreateTransferEvent` (`eventId`, `payerUserId`, `payeeAccountId`, `amount`). Timestamp, account mapping, features, label, and scenario are envelope metadata. Data and model artifacts are ignored by Git.

The simulator seeds both classes and controls the final fraud proportion exactly to the nearest row, including fraud events in velocity bursts. Timestamps span the configured duration. Velocity burst attempts are close together; other gaps are spread proportionally to the requested window. Account age advances with simulated time. Historical counts include every prior transfer attempt, including attempts later rejected or sent to review. This matches persisted Auronix transfer request history and Java feature calculation.

`validate` checks each JSONL row and writes a sibling `.validation.json` report. Invalid rows are listed by line and reason; the command exits nonzero if any row is rejected. Unusually large but structurally valid amounts are retained as model signals. Training refuses a dataset containing rejected rows or a temporal split without enough examples of both classes. `scenario` is only used for reports and is forbidden as a training feature.

## Model and evaluation contract

Feature names and order live in [`contracts.py`](../../models/src/auronix_fraud/contracts.py), schema version 1. Normalization is fitted on the oldest 70% training interval only. The next 15% selects a review threshold subject to `--max-review-rate`; the newest 15% is reserved for final metrics. Thresholds only route transactions to review. They are not automatic blocking thresholds. Reports include class rates, average precision, precision, recall, confusion matrix, review fraction, scenario breakdowns, and a prior-only baseline.

Artifacts are JSON, not pickle. A candidate contains its algorithm, feature schema, ordered feature list, scaler and logistic regression parameters, review threshold, metrics, dataset SHA-256, seed, generator and package versions, temporal window, row counts, and source commit. The version is derived from the dataset hash and training configuration, so identical inputs reproduce a version while new data or settings produce a new candidate.

## PostgreSQL publication

Run PostgreSQL and apply the Spring Boot Flyway migration first. Give the offline job its dedicated publisher role through `AURONIX_MODEL_DATABASE_URL`, or set `AURONIX_MODEL_DB_HOST`, `AURONIX_MODEL_DB_PORT`, `AURONIX_MODEL_DB_NAME`, `AURONIX_MODEL_DB_USER`, and `AURONIX_MODEL_DB_PASSWORD`:

```sh
uv run auronix-fraud publish data/fraud_model_candidate.json
uv run auronix-fraud promote fraud-logreg-v1-<dataset-hash>-<config-hash> --actor operator@example.com --reason "reviewed synthetic pipeline candidate"
```

Publication inserts an inactive candidate and verifies its checksum. Promotion calls a PostgreSQL function that locks the registry, deactivates the prior version, activates the candidate, and writes an audit row in one transaction. Java reads only the active artifact and writes transfer decisions with its application database role. Production grants should let the Python role insert model candidates and execute promotion, and let Java select the model registry and write transfer decisions; neither role needs the other's credential.

The Java feature builder uses the request's server timestamp and account creation time. Schema version 1 includes amount in minor units, account age, prior outgoing attempts in the preceding hour/day/30 days, minutes since the previous attempt, whether this is the first transfer to the beneficiary in 30 days, and prior attempts to that beneficiary. Counts use every persisted request state, including review, rejection, and technical failure; the simulator uses the same definition. Java uses a 5,000 minor-unit median fallback when there is no 30-day history. Python/Java parity is tested with a fixed vector at absolute score tolerance `1e-12`.

`POST /transaction` persists a `PENDING_EVALUATION` request and its `transfer.create` outbox event together. The RabbitMQ consumer evaluates the model before the account-locking settlement transaction. An above-threshold request moves to `UNDER_REVIEW` without moving funds. A low-risk request proceeds to settlement, where the server still locks both accounts in deterministic ID order and revalidates the balance; a failed financial revalidation becomes `REJECTED`. Missing active model or processing failure becomes `TECHNICAL_FAILURE`, never automatic approval. Request updates are published via the outbox and idempotent RabbitMQ consumer to SSE. `GET /transaction/request/{id}` exposes customer-safe state and timestamps but no score, threshold, model version, or internal reason code.

Flyway alone manages schema creation and changes; Hibernate runs in `validate` mode. Fresh databases run `V1__initial_schema.sql`, followed by `V2__webauthn_step_up.sql` for reviewed-transfer authorization persistence. V1 creates application and registry objects and can backfill completed historical ledger rows when such rows are present after schema creation. V2 adds credentials, durable single-use challenges, authorization audit, the payer/status/time query index, and the explicit authorized-for-settlement state. A database with a different or pre-existing Flyway history requires a deliberate compatibility strategy. Do not rewrite or delete applied migrations in persistent or deployed databases. The explicit volume reset documented in the root README is only for disposable local development data.

## Limits

Synthetic labels and scenarios encode the simulator's own assumptions. These metrics demonstrate a reproducible pipeline and Java/Python parameter compatibility; they do not establish performance against real-world fraud or authorize automated declines. A model that cannot be loaded leaves a transfer in technical failure for explicit retry or operations handling. Review decisions do not settle funds.

For the permission model, apply `registry_permissions.sql` as the database owner after provisioning the `auronix_app` and `auronix_model_publisher` roles. Provision passwords and connection URLs externally; this repository contains no credentials. Run tests with `uv run pytest`.
