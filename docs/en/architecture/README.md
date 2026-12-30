# Architecture

## Overview

Auronix is a layered Spring Boot backend. Controllers receive HTTP/SSE requests, services enforce business rules, Spring Data repositories persist state in PostgreSQL, the transactional outbox records domain events in the same commit as business changes, RabbitMQ transports events, idempotent consumers apply side effects, and Redis Pub/Sub distributes realtime notifications across replicas.

```mermaid
flowchart TD
    Client[Client] --> Controllers[REST and SSE controllers]
    Controllers --> Services[Domain services]
    Services --> Repositories[Spring Data repositories]
    Repositories --> Postgres[(PostgreSQL)]
    Services --> Outbox[(outbox_events)]
    Outbox --> Publisher[Scheduled outbox publisher]
    Publisher --> Rabbit[(RabbitMQ direct exchange)]
    Rabbit --> Consumers[RabbitMQ consumers]
    Consumers --> Idempotency[(processed_events)]
    Consumers --> Services
    Consumers --> Notifications[Notification service]
    Notifications --> Redis[(Redis Pub/Sub)]
    Redis --> Replicas[Auronix replicas]
    Replicas --> SSE[Local SSE emitters]
    SSE --> Client
```

The runtime components and the offline model job use separate paths:

```mermaid
flowchart LR
    Browser[Browser] -->|REST and SSE| Angular[Angular client]
    Angular -->|API calls| Spring[Spring Boot API and consumers]
    Angular -->|Request-bound WebAuthn assertion| Spring
    Spring <--> PostgreSQL[(PostgreSQL: financial state, outbox, idempotency, model registry)]
    Spring <--> RabbitMQ[(RabbitMQ: durable queues and domain events)]
    Spring <--> Redis[(Redis: SSE metadata and Pub/Sub)]
    RabbitMQ --> Spring
    Spring -->|SSE| Angular
    Python[Offline Python CLI: generate, validate, train, evaluate, publish] -->|inactive candidate / promotion| PostgreSQL
    PostgreSQL -->|active parameters| Spring
```

The Python CLI runs as an explicit bounded job outside Kubernetes and never scores a live request. Spring Boot loads validated active parameters and performs inference in Java. RabbitMQ consumers are designed for at-least-once delivery with idempotent effects, not exactly-once delivery. Redis Pub/Sub fans live notifications across replicas but does not retain disconnected-client events for replay; PostgreSQL-backed HTTP reads remain the recovery path.

## Transfer Flow

```mermaid
sequenceDiagram
    participant C as Client
    participant API as Spring Boot API
    participant PG as PostgreSQL
    participant OB as outbox_events
    participant PUB as Outbox publisher
    participant MQ as RabbitMQ
    participant CON as Fraud / transfer consumer
    participant REDIS as Redis Pub/Sub
    participant SSE as SSE replicas
    C->>API: POST /transaction
    API->>PG: Validate request and persist PENDING_EVALUATION
    API->>OB: Persist transfer.create in the same transaction
    PUB->>OB: Claim batch with FOR UPDATE SKIP LOCKED
    PUB->>MQ: Publish transfer.create
    MQ->>CON: Deliver message
    alt Model unavailable
        CON->>PG: Set TECHNICAL_FAILURE and enqueue state update
    else Model loaded
        CON->>PG: Read active model and prior attempt features
        alt Score requires review
            CON->>PG: Set UNDER_REVIEW and enqueue state update in outbox
        else Score permits settlement
            CON->>PG: Idempotency check and lock both accounts
            alt Balance or settlement revalidation fails
                CON->>PG: Set REJECTED and enqueue state update
            else Settlement succeeds
                CON->>PG: Recheck balance, update balances, save ledger
                CON->>PG: Set COMPLETED and enqueue transaction.completed
            end
        end
    end
    PUB->>MQ: Publish completion or transfer-state notification
    MQ->>REDIS: Notification consumer publishes to Redis Pub/Sub
    REDIS->>SSE: Fan out to subscribed replicas
    SSE-->>C: Local emitter sends event when connected there
```

If the model cannot be loaded, the request is recorded as `TECHNICAL_FAILURE`; the request is not automatically approved. A review decision stops before settlement, and a settlement failure is recorded as `REJECTED`. The client receives state updates without the score or internal reason codes. The outbox couples PostgreSQL changes to publish intent, while RabbitMQ can still redeliver if a process fails between broker acceptance and marking an outbox row published.

The deterministic lock order matters because concurrent transfers may need the same pair of accounts from opposite directions. Sorting account IDs before acquiring `PESSIMISTIC_WRITE` locks makes competing transactions request locks in the same order, reducing predictable deadlock cycles. The balance is checked again inside the locked transaction because the earlier HTTP validation can become stale before the consumer settles the transfer.

When the model routes a request to review, the asynchronous consumer stops before settlement. The authenticated payer can inspect only their own request and start the request-bound WebAuthn flow:

```mermaid
sequenceDiagram
    participant C as Angular client
    participant API as Spring Boot API
    participant PG as PostgreSQL
    participant OB as Transactional outbox
    participant PUB as Outbox publisher
    participant MQ as RabbitMQ
    participant W as Transfer worker
    participant REDIS as Redis Pub/Sub
    participant SSE as SSE registry
    C->>API: GET /transaction/requests?status=UNDER_REVIEW
    API->>PG: Query by authenticated payer, status and created time
    C->>API: POST request-specific WebAuthn options
    API->>PG: Store random challenge, payer, request, fingerprint, expiry
    API-->>C: PublicKeyCredentialRequestOptions
    C->>C: navigator.credentials.get() with user verification required
    C->>API: POST assertion and challenge ID
    API->>PG: Lock challenge, request, and credential, then verify current state and fingerprint
    API->>PG: Consume challenge, store audit, and set AUTHORIZED_FOR_SETTLEMENT
    API->>OB: Enqueue state update and transfer.create in same transaction
    PUB->>MQ: Publish authorized transfer event
    MQ->>W: Deliver (at-least-once)
    W->>PG: Idempotency check, then revalidate request and lock accounts/balance
    W->>PG: Persist ledger and COMPLETED, or rejection/failure state
    PUB->>MQ: Publish outbox-backed state update
    MQ->>REDIS: Notification consumer publishes state update
    REDIS->>SSE: Fan out to subscribed server replicas
    SSE-->>C: Local emitter notifies connected client
```

Each challenge is single-use, expires after three minutes, and is scoped to the payer and exact transfer fingerprint. The database row locks and outbox transaction work across server replicas. WebAuthn proves user presence/verification for this request only; the worker still revalidates the persisted payer, payee, amount, available balance, and request status. RabbitMQ remains at-least-once, with `processed_events` preventing duplicate settlement effects. SSE is only a refresh signal; clients recover current state from HTTP.

## Transactional Outbox

`OutboxService.enqueue` requires an existing transaction through `Propagation.MANDATORY`. That means a business change and its event row commit or roll back together in PostgreSQL. The application does not use a distributed transaction between PostgreSQL and RabbitMQ.

Outbox rows use these statuses:

- `PENDING`: ready to publish when `next_attempt_at` is due.
- `PROCESSING`: claimed by a publisher. The claim sets `next_attempt_at` to five minutes in the future so abandoned work can be retried later.
- `PUBLISHED`: RabbitMQ send completed and `published_at` was set.

`OutboxPublisher` runs on a fixed delay of `app.outbox.publish-delay-ms` with default `1000` ms and claims up to `app.outbox.batch-size`, default `50`. The repository query selects `PENDING` and timed-out `PROCESSING` rows ordered by `created_at` with `FOR UPDATE SKIP LOCKED`, so multiple replicas can publish concurrently without claiming the same rows in the same batch. On send failure, the row returns to `PENDING`, `attempts` increments, and the next attempt is delayed by exponential backoff capped at 300 seconds.

The outbox gives transactional consistency between business state and the intent to publish. It does not guarantee single RabbitMQ delivery. If RabbitMQ accepts a message and the process dies before `PUBLISHED` is stored, the event can be published again.

## Idempotent Consumers

RabbitMQ delivery is treated as at-least-once. `IdempotentMessageService.process` inserts `eventId` into `processed_events` using `on conflict (event_id) do nothing`. A unique constraint named `uk_processed_events_event_id` enforces one successful insert per event.

The insert and the business effect run in one Spring transaction. If the action fails, the transaction rolls back and the `eventId` record rolls back with it, allowing a later redelivery to retry the work. If the same message is delivered again after success, the insert affects zero rows, the action is skipped, and `rabbitmq_duplicate_messages_total` increments.

This is not exactly-once delivery. It is at-least-once delivery with idempotent effects for consumers that use the shared wrapper.

## Financial Invariants

Application validation rejects invalid transfer amounts, self-transfers, missing accounts, and insufficient balance before enqueueing the transfer. The settlement transaction repeats critical validation while holding locks.

PostgreSQL-level invariants currently declared through JPA check constraints include:

- `accounts.balance >= 0`.
- `ledger_transactions.amount > 0`.
- `ledger_transactions` payer/payee balance snapshots are non-negative.
- `payment_requests.value > 0`.
- `payment_requests.expires_at > payment_requests.created_at`.

Application validation improves user feedback and avoids unnecessary work. Database constraints are the final guard for persisted state.

## Realtime Across Replicas

```mermaid
flowchart TD
    MQ[RabbitMQ transaction.completed] --> Consumer[NotificationConsumer]
    Consumer --> Service[NotificationService]
    Service --> Redis[(Redis Pub/Sub topic auronix.realtime.notifications)]
    Redis --> A[Replica A subscriber]
    Redis --> B[Replica B subscriber]
    A --> EA[Local SseEmitters]
    B --> EB[Local SseEmitters]
```

`SseEmitter` objects are never shared through Redis. Each replica keeps active emitters in local memory. `SseRegistryService` writes connection metadata to Redis with a 30-minute TTL, and `NotificationService` publishes realtime payloads to Redis Pub/Sub. Every subscribed replica receives the message; only replicas with matching local emitters send the SSE event.

Redis Pub/Sub is not durable replay storage. If a user is disconnected during publication, the durable state remains in PostgreSQL and the client must recover through HTTP reads.

## Reliability Metrics

Micrometer counters currently used in code:

| Metric | Incremented by | Meaning |
| --- | --- | --- |
| `outbox_published_total` | `OutboxPublisher` | Outbox messages successfully sent to RabbitMQ and marked published |
| `outbox_publish_failures_total` | `OutboxPublisher` | RabbitMQ send attempts that failed and were scheduled for retry |
| `rabbitmq_messages_processed_total` | `IdempotentMessageService` | Messages whose `eventId` was first seen and whose action completed |
| `rabbitmq_duplicate_messages_total` | `IdempotentMessageService` | Redelivered or duplicate messages skipped by idempotency |

The repository configures counters in code, but does not currently include Prometheus, Grafana, or dashboards.

## Failure Modes

- Failure before PostgreSQL commit: the business change and outbox row roll back together.
- Failure after commit but before RabbitMQ publish: the outbox row remains recoverable for a later publisher cycle.
- Failure after RabbitMQ publish but before marking `PUBLISHED`: the event may be republished, and idempotent consumers must handle duplicates.
- RabbitMQ redelivery: consumers using `IdempotentMessageService` skip already processed `eventId` values.
- Two concurrent transfers: deterministic pessimistic locking plus in-transaction balance revalidation protects financial invariants.
- Multiple outbox publishers: `FOR UPDATE SKIP LOCKED` lets replicas claim different rows concurrently.
- SSE connection on another replica: Redis Pub/Sub broadcasts to all replicas so the one with the local emitter can send.
- Pod restart: graceful shutdown, Kubernetes probes, outbox persistence, and idempotency records reduce lost work, but in-flight non-durable Redis Pub/Sub notifications can still be missed.
