# Configuration

## Application Properties

Runtime configuration is read from environment variables with defaults in `src/main/resources/application.properties`.

| Variable                              | Purpose                           | Default                                    |
| ------------------------------------- | --------------------------------- | ------------------------------------------ |
| `PORT`                                | HTTP port                         | `8080`                                     |
| `SERVER_SHUTDOWN`                     | Spring shutdown mode              | `graceful`                                 |
| `SHUTDOWN_TIMEOUT`                    | Per-shutdown-phase timeout        | `30s`                                      |
| `DATABASE_URL`                        | PostgreSQL JDBC URL               | `jdbc:postgresql://localhost:5432/auronix` |
| `DATABASE_USERNAME`                   | PostgreSQL user                   | `postgres`                                 |
| `DATABASE_PASSWORD`                   | PostgreSQL password               | `postgres`                                 |
| `JPA_DDL_AUTO`                        | Hibernate schema strategy         | `validate`                                 |
| `JPA_SHOW_SQL`                        | SQL logging                       | `true`                                     |
| `JPA_FORMAT_SQL`                      | SQL formatting                    | `true`                                     |
| `SQL_INIT_MODE`                       | SQL initialization                | `never`                                    |
| `RABBITMQ_URL`                        | RabbitMQ AMQP URL                 | `amqp://localhost:5672/`                   |
| `RABBITMQ_USERNAME`                   | RabbitMQ user                     | `user`                                     |
| `RABBITMQ_PASSWORD`                   | RabbitMQ password                 | `user`                                     |
| `RABBITMQ_RETRY_ENABLED`              | Listener retry switch             | `true`                                     |
| `RABBITMQ_RETRY_INITIAL_INTERVAL`     | Initial listener retry interval   | `1000`                                     |
| `RABBITMQ_RETRY_MAX_ATTEMPTS`         | Maximum listener retry attempts   | `3`                                        |
| `RABBITMQ_RETRY_MAX_INTERVAL`         | Maximum listener retry interval   | `10000`                                    |
| `RABBITMQ_RETRY_MULTIPLIER`           | Listener retry multiplier         | `2`                                        |
| `REDIS_URL`                           | Redis URL                         | `redis://localhost:6379`                   |
| `REDIS_CONNECT_TIMEOUT`               | Redis connection timeout          | `2s`                                       |
| `REDIS_TIMEOUT`                       | Redis command timeout             | `2s`                                       |
| `MANAGEMENT_HEALTH_PROBES_ENABLED`    | Enables liveness/readiness groups | `false`                                    |
| `MANAGEMENT_HEALTH_LIVENESS_INCLUDE`  | Liveness indicators               | `livenessState`                            |
| `MANAGEMENT_HEALTH_READINESS_INCLUDE` | Readiness indicators              | `readinessState,db,rabbit,redis`           |
| `APP_INSTANCE_ID`                     | Replica id stored in SSE metadata | random UUID                                |
| `CLIENT_URLS`                         | Semicolon-separated CORS origins  | `http://localhost:4200`                    |
| `JWT_SECRET`                          | JWT HMAC signing secret           | `auronix`                                  |
| `JWT_EXPIRES_IN_MINUTES`              | JWT expiration duration           | `120`                                      |
| `COOKIE_SECURE`                       | HTTPS-only auth cookie flag       | `false`                                    |
| `COOKIE_SAME_SITE`                    | Auth cookie SameSite policy       | `Strict`                                   |
| `LOGIN_RATE_LIMIT_ACCOUNT_MAX_ATTEMPTS` | Login attempts per normalized account | `5` per configured window                  |
| `LOGIN_RATE_LIMIT_ACCOUNT_WINDOW`      | Login account counter window      | `15m`                                      |
| `LOGIN_RATE_LIMIT_IP_MAX_ATTEMPTS`     | Login attempts per client IP      | `30` per configured window                 |
| `LOGIN_RATE_LIMIT_IP_WINDOW`           | Login IP counter window           | `15m`                                      |
| `ACCOUNT_CREATION_RATE_LIMIT_IP_MAX_ATTEMPTS` | Account creations per client IP | `10` per configured window                |
| `ACCOUNT_CREATION_RATE_LIMIT_IP_WINDOW` | Account creation IP counter window | `1h`                                     |
| `TRUSTED_PROXY_CIDRS`                  | Comma-separated trusted proxy CIDRs for `X-Forwarded-For` | empty; forwarded headers ignored |
| `WEBAUTHN_RP_ID`                      | WebAuthn relying-party domain          | `localhost`                                |
| `WEBAUTHN_RP_NAME`                    | Authenticator display name             | `Auronix`                                  |
| `WEBAUTHN_ORIGINS`                    | Comma-separated exact browser origins  | `http://localhost:4200`                    |

`app.outbox.enabled`, `app.outbox.batch-size`, `app.outbox.publish-delay-ms`, and `app.realtime.redis-subscribe-enabled` are also read by components, with defaults in code when absent.

The defaults allow 5 login attempts per normalized account identifier in 15 minutes, 30 login attempts per client IP in 15 minutes, and 10 account creations per client IP in one hour. The account identifier is trimmed and lowercased before it is counted. Redis scripts atomically check and increment all relevant counters across replicas. A blocked request returns `429` with `Retry-After`; Redis failures return `503` with `Retry-After: 5` and do not bypass the limit. `TRUSTED_PROXY_CIDRS` must list only the real proxy networks allowed to supply `X-Forwarded-For`. With the default empty value, the server uses the socket peer address. See [Security](../security/README.md) for the complete CSRF and proxy flow.

## Docker Compose

Compose provides local development values:

- `DATABASE_URL=jdbc:postgresql://db:5432/auronix`
- `RABBITMQ_URL=amqp://queue:5672/`
- `REDIS_URL=redis://cache:6379`
- `MANAGEMENT_HEALTH_PROBES_ENABLED=true`
- Hibernate schema validation after Flyway migrations.

These values are not production settings.

The Compose server exposes Redis timeouts and rate-limit defaults through the `AURONIX_REDIS_*`, `AURONIX_LOGIN_RATE_LIMIT_*`, `AURONIX_ACCOUNT_CREATION_RATE_LIMIT_*`, and `AURONIX_TRUSTED_PROXY_CIDRS` entries in `.env`. Redis is shared by all server replicas. Keep it reachable; login and account creation fail closed with `503` when it is unavailable.

Compose maps `AURONIX_WEBAUTHN_RP_ID` and `AURONIX_WEBAUTHN_ORIGINS` to the server. `localhost` is a secure context for WebAuthn. For Kubernetes, set `WEBAUTHN_RP_ID` to the browser-facing domain and `WEBAUTHN_ORIGINS` to the exact `https://` origin. Do not include `/api`, paths, wildcard subdomains, or a trailing slash in an origin. Browser ceremonies fail closed when the configured RP ID or origin does not match.

## Kubernetes

`auronix-config` contains non-sensitive runtime settings. Local overlays use local-only placeholder Secrets. Staging and production omit those placeholders and use External Secrets to populate `auronix-secrets` and `auronix-db-bootstrap` from an AWS Secrets Manager JSON secret. Terraform stores the secret ARN and IAM policy only. Model publisher credentials stay in a separate Secrets Manager secret for the external CLI and are not copied into Kubernetes. PostgreSQL, RabbitMQ, and Redis use internal Services; production CORS allows only the configured HTTPS client host and the client Nginx proxies `/api` to the server Service. `JPA_DDL_AUTO=validate` remains enabled.

The base ConfigMap carries the Redis timeouts and safe rate-limit defaults and the server Deployment passes them to every replica. Set `TRUSTED_PROXY_CIDRS` in the overlay/ConfigMap only after identifying the actual ingress proxy source networks; forwarded headers from other peers are ignored. An empty value can cause all requests behind an untrusted proxy to share the proxy's socket IP bucket.

## Tests

`src/test/resources/application.properties` uses H2 in PostgreSQL compatibility mode for most tests, disables RabbitMQ listeners and Rabbit/Redis health checks, points RabbitMQ/Redis to invalid endpoints, disables the outbox publisher, disables Redis subscription, and uses test-only security values.
