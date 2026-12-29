# Application

## Project Structure

Application code lives under `src/main/java/dev/joaopdias/auronix`.

- `config`: Spring Security, CORS, RabbitMQ topology, and Redis Pub/Sub configuration.
- `core.user`: registration, login, token refresh, profile update, deletion, DTOs, entity, and repository.
- `core.account`: account creation and lookup, JPA entity, DTO, and repository with pessimistic locking queries.
- `core.transaction`: transfer validation, asynchronous settlement, ledger entity, events, outbox-backed producer, RabbitMQ consumer, DTOs, and repository.
- `core.fraud`: persisted transfer request states, schema-versioned Java feature assembly and scoring, active PostgreSQL model loading, and fraud decision audit fields.
- `core.paymentrequest`: payment request creation, active lookup, delayed expiration event, outbox-backed producer, RabbitMQ consumer, entity, DTOs, and repository.
- `shared.outbox`: transactional event storage, claiming, publishing, retry, and RabbitMQ message creation.
- `shared.messaging`: processed-event table and idempotent consumer wrapper.
- `shared.notification`: SSE registry, Redis Pub/Sub notification fan-out, RabbitMQ notification consumer, controller, and DTOs.
- `shared.security` and `shared.services`: JWT cookie authentication, principal, Argon2 password hashing, and JWT handling.

## Runtime Responsibilities

The API handles authentication, account lookup, transfer initiation, asynchronous financial settlement, payment request lifecycle management, and realtime transaction notifications. Monetary values are represented as integer minor units in the observed DTOs and entities.

## Endpoints

| Method | Path | Purpose | Authentication |
| --- | --- | --- | --- |
| `POST` | `/user` | Create user, create account, set auth cookie | Public |
| `POST` | `/user/login` | Authenticate and set auth cookie | Public |
| `POST` | `/user/logout` | Clear auth cookie | Public |
| `GET` | `/user` | Decode and refresh token, return user | Cookie |
| `PATCH` | `/user` | Update authenticated user | Cookie |
| `DELETE` | `/user` | Delete authenticated user | Cookie |
| `GET` | `/account` | Return authenticated user's account | Cookie |
| `GET` | `/account/email` | Return account id by user email query parameter | Cookie |
| `POST` | `/transaction` | Validate and enqueue transfer creation | Cookie |
| `GET` | `/transaction` | Return pageable transactions for authenticated user | Cookie |
| `GET` | `/transaction/{id}` | Return one transaction visible to the user | Cookie |
| `GET` | `/transaction/request/{id}` | Return the owning payer's transfer evaluation and settlement state | Cookie |
| `POST` | `/payment-request` | Create payment request | Cookie |
| `GET` | `/payment-request/{id}` | Return active payment request | Cookie |
| `GET` | `/notifications/stream` | Open SSE notification stream | Cookie |
| `GET` | `/actuator/health` | Aggregate health endpoint | Public |
| `GET` | `/actuator/health/liveness` | Kubernetes/container liveness health when probes are enabled | Public |
| `GET` | `/actuator/health/readiness` | Readiness health including configured dependencies when probes are enabled | Public |

## Messaging

RabbitMQ uses the durable direct exchange `auronix.transaction.exchange`.

| Queue | Routing key | Role |
| --- | --- | --- |
| `auronix.transfer.create.queue` | `transfer.create` | Asynchronous transfer settlement trigger |
| `auronix.transaction.completed.queue` | `transaction.completed` | Transaction completion notification trigger |
| `auronix.payment-request.expiration.delay.queue` | `payment-request.expiration.delay` | Ten-minute delayed payment request expiration |
| `auronix.payment-request.expiration.queue` | `payment-request.expiration` | Expired payment request cleanup |

Domain services do not send RabbitMQ messages directly. Producers write `OutboxEvent` rows, and the scheduled outbox publisher later sends JSON messages with `messageId`, `eventId`, `eventType`, and `aggregateId` metadata.

## Observed Technical Decisions

- User creation also creates an account.
- Transfer creation performs synchronous validation, then stores a `transfer.create` event in the outbox.
- Transfer settlement is asynchronous and revalidates all critical financial checks in the consumer transaction.
- Account rows use JPA `@Version`; settlement also uses `PESSIMISTIC_WRITE` locks in deterministic account-id order.
- Payment requests expire through a RabbitMQ delay queue and dead-letter routing.
- SSE emitters are process-local; Redis stores connection metadata and distributes realtime notifications through Pub/Sub.

## Fraud Detection Lifecycle

The offline module in `models/` creates and validates synthetic JSONL attempts. It trains logistic regression with a temporal split, selects a review-only threshold from validation data, evaluates on a held-out test interval, and publishes an inactive JSON candidate to PostgreSQL. The Python job is run as a bounded CLI or container task. It does not expose a scoring API.

Flyway is the only schema writer; Hibernate uses `validate` and never creates, updates, or drops schema objects. Production has one migration at `src/main/resources/db/migration/V1__initial_schema.sql`. It creates the complete application schema, including financial, outbox, idempotency, fraud registry, transfer-decision, view, index, identity, and promotion-function objects. Fresh PostgreSQL databases run V1 automatically at application startup. The migration also safely seeds transfer-attempt history from completed ledger rows if any are present after the schema tables are created.

The V1-only migration set is intended for fresh databases. Databases that already applied V2 or V3 must not be pointed at this set: Flyway history validation and schema state require a deliberate migration-history and data strategy. The repository does not provide an upgrade path for those databases. Do not rewrite or delete applied migration history in persistent or deployed databases. For disposable local development only, the root README documents the explicit command to remove the named PostgreSQL volume and initialize it from V1; that command must not be used for persistent data.

Configure `FLYWAY_DATABASE_USERNAME` and `FLYWAY_DATABASE_PASSWORD` for the migration owner separately from the application `DATABASE_USERNAME` and `DATABASE_PASSWORD`. The model publisher role can insert candidates and call an audited promotion function. The application role reads `fraud_active_model` and writes transfer request decisions; it cannot publish or promote models. Candidate activation is atomic and the partial unique index prevents more than one active model. Java checks the model payload SHA-256, algorithm, feature schema, and ordered feature allowlist before replacing the in-memory active model.

`POST /transaction` persists a `PENDING_EVALUATION` request and its `transfer.create` outbox event in one transaction. The migration backfills earlier completed ledger transfers into attempt history. The consumer calculates features before entering settlement's account-lock transaction. It uses persisted transfer requests from every state as attempt history, the same 1-hour, 24-hour, and 30-day windows as the simulator, and a 5,000 minor-unit median fallback. Above-threshold decisions move to `UNDER_REVIEW`; they do not settle or automatically decline. Missing model and processing failures move to `TECHNICAL_FAILURE`. For a low score, settlement retains the existing deterministic account locks, balance revalidation, ledger insert, and completed-event outbox. A failed balance revalidation becomes `REJECTED`.

`GET /transaction/request/{id}` returns only customer-facing state, amount, and timestamps to the owning payer. It does not return score, threshold, model version, or internal reason codes. Review, rejection, completion, and technical failure state changes use an outbox event and idempotent RabbitMQ consumer before SSE delivery. The transfer request screen refreshes from that event.

Feature schema version 1 and the Java/Python scoring contract are tested with a fixed vector at absolute score tolerance `1e-12`. The features are amount in minor units, account age, prior outgoing attempt counts, minutes since the prior attempt, first transfer to the beneficiary in 30 days, and the count of prior attempts to that beneficiary. Counts include attempts that were later reviewed, rejected, or failed. Synthetic scenarios are labels for evaluation only and never model features.

Synthetic metrics only measure how well the model recovers patterns built into this simulator. They do not prove real-world fraud performance, and the review threshold does not authorize automatic transaction blocking.
