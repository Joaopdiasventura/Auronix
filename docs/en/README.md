# Auronix Server Documentation

This documentation describes the current Auronix backend from the repository implementation. The code, manifests, scripts, Terraform stacks, tests, and GitHub Actions workflow are the source of truth.

## Start here

- [Architecture and transfer consistency](architecture/README.md): outbox, async transfer lifecycle, idempotency, RabbitMQ delivery, and SSE limits.
- [Fraud model lifecycle](fraud-model.md): synthetic generation through evaluation, registry publication, and promotion.
- [Local configuration and testing](configuration/README.md) and [test matrix](testing/README.md).
- [Infrastructure overview](infrastructure/README.md), [Terraform](terraform/README.md), [Kubernetes](kubernetes/README.md), and [operations](operations/README.md).
- [CI validation and security](ci-cd/README.md) and [application API](application/README.md).
- [Angular client architecture and API contract](client-application.md).

## Project Snapshot

Auronix is a Java 25 / Spring Boot 4.0.6 API backed by PostgreSQL, RabbitMQ, and Redis. PostgreSQL is the source of truth for financial state, the transactional outbox, and processed-event idempotency records. RabbitMQ carries asynchronous domain events. Redis is used for SSE connection metadata and Pub/Sub distribution between replicas.

Local development uses Docker Compose. Kubernetes workloads use one Kustomize base and local, staging, and production overlays. Terraform has separate AWS/EKS and Kubernetes roots. Each AWS environment includes in-cluster PostgreSQL, RabbitMQ, and Redis; the first two use persistent single-replica storage and Redis is ephemeral. AWS Secrets Manager feeds External Secrets. Python model training stays outside Kubernetes. GitHub Actions only validates and builds local images.
