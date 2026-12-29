# Application

## Project Structure

Application code lives under `src/main/java/dev/joaopdias/auronix`.

- `config`: Spring Security, CORS, RabbitMQ topology, and Redis Pub/Sub configuration.
- `core.user`: registration, login, token refresh, profile update, deletion, DTOs, entity, and repository.
- `core.account`: account creation and lookup, JPA entity, DTO, and repository with pessimistic locking queries.
- `core.transaction`: transfer validation, asynchronous settlement, ledger entity, events, outbox-backed producer, RabbitMQ consumer, DTOs, and repository.
- `core.fraud`: persisted transfer request states, schema-versioned Java feature assembly and scoring, active PostgreSQL model loading, and fraud decision audit fields.
- `core.webauthn`: passkey enrollment and revocation, persisted single-use challenges, and request-bound step-up verification for reviewed transfers.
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
| `GET` | `/transaction/requests?status=UNDER_REVIEW&page=0&size=10` | Return the authenticated payer's own requests awaiting step-up, paginated | Cookie |
| `GET` | `/webauthn/credentials` | List the authenticated user's active passkeys without exposing key material | Cookie |
| `POST` | `/webauthn/registration/options` | Start passkey enrollment for the authenticated user | Cookie |
| `POST` | `/webauthn/registration/verify` | Verify and persist a passkey enrollment response | Cookie |
| `DELETE` | `/webauthn/credentials/{credentialId}` | Revoke an owned passkey | Cookie |
| `POST` | `/transaction/request/{id}/webauthn/options` | Start a user-verification-required challenge bound to one reviewed request | Cookie |
| `POST` | `/transaction/request/{id}/webauthn/verify` | Verify the assertion and authorize only that request for settlement | Cookie |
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

## Fraud detection

The complete offline training, evaluation, publication, promotion, Java scoring, schema, and limitation details live in the canonical [fraud-model lifecycle guide](../fraud-model.md). This API module persists customer-safe transfer request state at `GET /transaction/request/{id}`; it never returns the internal score, threshold, active model version, or fraud reason codes.

### Reviewed transfer step-up

Only requests currently in `UNDER_REVIEW` can start the WebAuthn flow. The authenticated principal supplies the payer identity; the API does not accept a payer ID from the client. Challenges are generated by Yubico's maintained `java-webauthn-server` library, stored in PostgreSQL for three minutes, and bound to the payer, request ID, and a SHA-256 fingerprint of amount, payer account, and payee account. Verification checks the stored request, current status, challenge expiry and single-use state, credential ownership/revocation, WebAuthn signature, exact configured origin and RP ID, and required user verification.

On success, the API writes `AUTHORIZED_FOR_SETTLEMENT`, an audit record, a customer-safe state notification, and a fresh settlement event to the transactional outbox in one database transaction. The existing worker then applies the same idempotency key and account-lock/balance checks before completion. WebAuthn does not approve the user's general session and cannot skip settlement checks. Credential rows store credential IDs, COSE public keys, user handles, counters, backup flags, and timestamps only; biometric data, PINs, and private keys are never stored.

The browser flow requires WebAuthn in a secure context: HTTPS in deployed environments or `localhost` for local development. `WEBAUTHN_RP_ID` must be the relying-party domain and `WEBAUTHN_ORIGINS` must list exact browser origins. A request without an enrolled credential stays blocked; the UI links to profile credential management and does not offer a weaker fallback.
