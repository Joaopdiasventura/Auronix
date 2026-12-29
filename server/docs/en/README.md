# Auronix Server Documentation

This documentation describes the current Auronix backend from the repository implementation. The code, manifests, scripts, Terraform stacks, tests, and GitHub Actions workflow are the source of truth.

## Topics

- [Architecture](architecture/README.md)
- [Application](application/README.md)
- [Infrastructure](infrastructure/README.md)
- [Kubernetes](kubernetes/README.md)
- [Terraform](terraform/README.md)
- [Configuration](configuration/README.md)
- [Testing](testing/README.md)
- [CI/CD](ci-cd/README.md)
- [Operations](operations/README.md)
- [Security](security/README.md)

## Project Snapshot

Auronix is a Java 26 Spring Boot 4.0.6 API backed by PostgreSQL, RabbitMQ, and Redis. PostgreSQL is the source of truth for financial state, the transactional outbox, and processed-event idempotency records. RabbitMQ carries asynchronous domain events. Redis is used for SSE connection metadata and Pub/Sub distribution between replicas.

Local development uses Docker Compose. Kubernetes workloads use one Kustomize base and local, staging, and production overlays. Terraform has separate AWS/EKS and Kubernetes roots. Each AWS environment includes in-cluster PostgreSQL, RabbitMQ, and Redis; the first two use persistent single-replica storage and Redis is ephemeral. AWS Secrets Manager feeds External Secrets. Python model training stays outside Kubernetes. GitHub Actions only validates and builds local images.
