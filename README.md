# Auronix

Auronix is a Spring Boot, PostgreSQL, RabbitMQ, Redis, and Angular application for asynchronous account transfers. See [`server/docs/en/application/README.md`](server/docs/en/application/README.md) for the transfer lifecycle and fraud review flow.

The fraud model is trained offline in [`models/`](models/README.md). From `models/`, use `uv sync --locked --extra test`, then `uv run auronix-fraud generate`, `validate`, and `train`. The model artifact is published as an inactive PostgreSQL candidate and activated with an audited `promote` command. Java loads the active version and scores transfer requests before locked financial settlement. Synthetic-data results demonstrate the pipeline; they do not establish real-world fraud performance.
