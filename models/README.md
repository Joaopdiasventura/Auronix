# Auronix fraud-model tooling

This is a bounded offline Python module for synthetic data generation, validation, training, evaluation, and PostgreSQL model publication. It does not run in Kubernetes or provide online scoring; Java loads the active model and calculates transfer scores.

Install Python 3.11–3.13 and `uv`, then run `uv sync --locked --extra test` and `uv run pytest` here. The repeatable full local pipeline is `make fraud-model` from the repository root. See the canonical [fraud-model lifecycle](../docs/en/fraud-model.md) and the [English docs index](../docs/en/README.md).
