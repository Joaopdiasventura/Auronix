# Auronix fraud model jobs

This directory is an offline Python training module. It generates synthetic transfer attempts, validates JSONL records, fits a logistic regression candidate, evaluates it on a temporal test split, and publishes candidate parameters to PostgreSQL. Python is not an online scoring service; the Spring Boot application calculates live scores from an activated model.

For the centralized local stack and repeatable generate-to-promote command, start with the repository-root [README](../README.md) and `make fraud-model`.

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

Feature names and order live in `src/auronix_fraud/contracts.py`, schema version 1. Normalization is fitted on the oldest 70% training interval only. The next 15% selects a review threshold subject to `--max-review-rate`; the newest 15% is reserved for final metrics. Thresholds only route transactions to review. They are not automatic blocking thresholds. Reports include class rates, average precision, precision, recall, confusion matrix, review fraction, scenario breakdowns, and a prior-only baseline.

Artifacts are JSON, not pickle. A candidate contains its algorithm, feature schema, ordered feature list, scaler and logistic regression parameters, review threshold, metrics, dataset SHA-256, seed, generator and package versions, temporal window, row counts, and source commit. The version is derived from the dataset hash and training configuration, so identical inputs reproduce a version while new data or settings produce a new candidate.

## PostgreSQL publication

Run PostgreSQL and apply the Spring Boot Flyway migration first. Give the offline job its dedicated publisher role through `AURONIX_MODEL_DATABASE_URL`, or set `AURONIX_MODEL_DB_HOST`, `AURONIX_MODEL_DB_PORT`, `AURONIX_MODEL_DB_NAME`, `AURONIX_MODEL_DB_USER`, and `AURONIX_MODEL_DB_PASSWORD`:

```sh
uv run auronix-fraud publish data/fraud_model_candidate.json
uv run auronix-fraud promote fraud-logreg-v1-<dataset-hash>-<config-hash> --actor operator@example.com --reason "reviewed synthetic pipeline candidate"
```

Publication inserts an inactive candidate and verifies its checksum. Promotion calls a PostgreSQL function that locks the registry, deactivates the prior version, activates the candidate, and writes an audit row in one transaction. Java reads only the active artifact and writes transfer decisions with its application database role. Production grants should let the Python role insert model candidates and execute promotion, and let Java select the model registry and write transfer decisions; neither role needs the other's credential.

The Java feature builder uses the request's server timestamp and account creation time. It counts previous persisted attempts in the preceding hour/day/30 days, including all request states, and uses a 5,000 minor-unit median fallback when there is no 30-day history. These rules are part of schema version 1.

## Limits

Synthetic labels and scenarios encode the simulator's own assumptions. These metrics demonstrate a reproducible pipeline and Java/Python parameter compatibility; they do not establish performance against real-world fraud or authorize automated declines. A model that cannot be loaded leaves a transfer in technical failure for explicit retry or operations handling. Review decisions do not settle funds.

For the permission model, apply `registry_permissions.sql` as the database owner after provisioning the `auronix_app` and `auronix_model_publisher` roles. Provision passwords and connection URLs externally; this repository contains no credentials. Run tests with `uv run pytest`.
