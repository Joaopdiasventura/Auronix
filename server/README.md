# Auronix server

This module contains the Java 25 / Spring Boot API, persistence layer, RabbitMQ consumers and outbox publisher, Redis-backed notification fan-out, and PostgreSQL integration tests.

Run `./mvnw test` from this directory. From the repository root, `bash server/scripts/validate-testcontainers.sh` requires the PostgreSQL integration suite to execute without skips. Start the complete local environment with `make up` from the root. See [architecture and transfer consistency](../docs/en/architecture/README.md), [application endpoints](../docs/en/application/README.md), and the [English documentation index](../docs/en/README.md).
