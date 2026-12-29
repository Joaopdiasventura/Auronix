# Auronix Client

Portuguese (Brazil) version: [client application in Portuguese](../pt-br/client-application.md).

<a id="en-top"></a>

## Table of Contents

- [Project Overview](#en-project-overview)
- [System Architecture](#en-system-architecture)
- [Tech Stack](#en-tech-stack)
- [Domain & Core Concepts](#en-domain-core-concepts)
- [Implementation Details](#en-implementation-details)
- [Engineering Decisions & Trade-offs](#en-engineering-decisions--trade-offs)
- [Performance Considerations](#en-performance-considerations)
- [Security Considerations](#en-security-considerations)
- [Scalability & Reliability](#en-scalability--reliability)
- [Development Setup](#en-development-setup)
- [Running the Project](#en-running-the-project)
- [Testing Strategy](#en-testing-strategy)
- [Observability](#en-observability)
- [API Reference](#en-api-reference)
- [Roadmap / Future Improvements](#en-roadmap--future-improvements)
- [Português (Brasil)](../pt-br/client-application.md)

<a id="en-project-overview"></a>

## Project Overview

Auronix Client is a browser-based financial workspace for authenticated account holders. It concentrates the client-side flows required to create an account, restore a protected session, inspect balance and recent activity, issue payment requests, authorize transfers, and interact with transfer entry points delivered as direct links or QR codes.

From an architectural standpoint, the application is a feature-sliced single-page application that behaves as a modular frontend monolith. Each route group owns a bounded slice of behavior, while shared concerns such as session state, notification streaming, DTO contracts, formatting utilities, and UI primitives remain centralized and reusable.

**Core value proposition**

- Unifies account access, transfer authorization, payment request issuance, and QR flows in a single client.
- Keeps the browser as a thin orchestration layer while the backend remains the source of truth for identity, balances, transfers, and payment requests.
- Prioritizes fast transactional feedback through server-sent events, signal-driven state, and explicit loading/error/empty states.

**Primary use cases**

- Authenticate or create an account and restore the session from a server-issued cookie.
- Review account balance and a recent transfer window from the dashboard or the paginated transfer ledger.
- Create payment requests, validate request details, and convert them into locked transfer authorizations.
- Accept transfer targets via email, request identifiers, deep links, or QR scans.
- Receive real-time balance and transfer status updates while navigating the protected workspace.

<a id="en-system-architecture"></a>

## System Architecture

The client is structured as a modular SPA with lazy-loaded route groups backed by resource-oriented services. The top-level shell owns navigation, session-aware presentation, and notification orchestration; feature pages remain thin and delegate transport and state persistence to services under `src/app/core/services`.

The architectural style is best described as a **feature-sliced SPA / modular frontend monolith**:

- **Single deployment unit**: one Angular application built and served as static assets.
- **Modular route boundaries**: `user`, `transfer`, `payment-request`, and `qr` are split through lazy feature routes.
- **Shared cross-cutting layer**: authentication, transport, formatting, reusable UI components, and DTO contracts live outside individual route groups.

```mermaid
flowchart LR
  Browser[Browser Session]
  Router[Angular Router\nlazy feature entry points]
  Shell[App Shell\nnavigation + balance + notifications]
  Shared[Shared UI / utils / DTOs]
  Backend[(Backend API)]
  BrowserAPIs[Browser APIs\nNotification / Camera / Clipboard]

  Browser --> Router
  Router --> Shell
  Shell --> Home[Home / Dashboard]
  Shell --> Transfer[Transfer Feature]
  Shell --> Payment[Payment Request Feature]
  Shell --> Profile[Profile Feature]
  Shell --> QR[QR Feature]
  Shell --> User[User Feature]

  Home --> Shared
  Transfer --> Shared
  Payment --> Shared
  Profile --> Shared
  QR --> Shared
  User --> Shared

  Transfer --> TransferSvc[TransferService]
  Payment --> PaymentSvc[PaymentRequestService]
  Profile --> UserSvc[UserService]
  User --> UserSvc
  Shell --> AuthSvc[AuthService]
  Shell --> NotificationSvc[NotificationService]
  QR --> QrSvc[QrService]

  TransferSvc --> Backend
  PaymentSvc --> Backend
  UserSvc --> Backend
  NotificationSvc --> Backend
  QrSvc --> BrowserAPIs
```

| Component                 | Responsibility                                                                                            |
| ------------------------- | --------------------------------------------------------------------------------------------------------- |
| App shell                 | Protected navigation, balance display, notification routing, browser notification fallback                |
| Auth guard + auth service | Session restoration, in-memory authenticated user state, redirect-to-login flow                           |
| Resource services         | HTTP access to `/user`, `/account`, `/transaction`, `/payment-request`, and `/notifications/stream` |
| Feature pages             | Route-owned orchestration for dashboard, profile, transfer, payment request, QR display, and auth flows   |
| Shared layer              | UI components, skeleton states, input primitives, formatting, route key parsing, DTOs                     |

<details>
<summary>Architecture rationale</summary>

This structure favors low-friction delivery for a bounded client domain. A global state framework would add ceremony without clear benefit for the current scope, while a micro-frontend split would increase deployment and runtime complexity for flows that still share a tight transactional context, common navigation shell, and the same backend contracts.

</details>

<a id="en-tech-stack"></a>

## Tech Stack

| Layer                 | Technology                                                      | Role in the system                                                               | Why this choice fits the current architecture                                                                  |
| --------------------- | --------------------------------------------------------------- | -------------------------------------------------------------------------------- | -------------------------------------------------------------------------------------------------------------- |
| UI framework          | Angular 21 standalone APIs                                      | Application shell, routing, dependency injection, templates, `OnPush` components | Strong composition model for route-sliced UIs with built-in DI, hydration-ready primitives, and mature tooling |
| Language              | TypeScript 5.9 with strict mode                                 | Compile-time correctness and DTO discipline                                      | Helps keep API contracts explicit and catches template/service integration errors early                        |
| Local state and forms | Angular signals and `@angular/forms/signals`                    | Signal-backed view state, derived state, and form validation                     | Lower ceremony than store-heavy alternatives for a medium-sized SPA with mostly local interaction state        |
| Routing               | Angular Router with lazy `loadChildren`                         | Route segmentation by feature                                                    | Keeps transfer, QR, payment request, and auth code paths isolated and reduces initial bundle pressure          |
| Transport             | Angular `HttpClient` with `withFetch()` and request interceptor | Credentialed REST access                                                         | Centralizes cookie-aware HTTP behavior and uses the modern fetch-based backend                                 |
| Event streaming       | Native `EventSource`                                            | Server-sent transfer/balance notifications                                       | Efficient one-way push channel for status updates without WebSocket session management                         |
| QR generation         | `qrcode`                                                        | Generates downloadable/displayable QR payloads                                   | Fast path for rendering transfer entry QR codes                                                                |
| QR scanning fallback  | `jsqr` + `BarcodeDetector` when available                       | Camera-driven QR decoding                                                        | Progressive enhancement: browser-native detector first, canvas fallback second                                 |
| Styling               | SCSS                                                            | Global and component-scoped styling                                              | Sufficient for the current component model without introducing a CSS-in-JS runtime                             |
| Testing               | Vitest via Angular unit-test builder                            | Service, route, component, and utility tests                                     | Fast feedback loop and straightforward integration with Angular TestBed                                        |
| Accessibility testing | `axe-core` + `vitest-axe`                                       | Automated accessibility regression checks                                        | Provides structural accessibility assertions directly in component tests                                       |
| Package management    | Yarn 1.22                                                       | Dependency installation and scripts                                              | Matches the checked-in lockfile and existing scripts                                                           |

<a id="en-domain-core-concepts"></a>

## Domain & Core Concepts

| Concept            | Current representation                                     | Notes                                                                               |
| ------------------ | ---------------------------------------------------------- | ----------------------------------------------------------------------------------- |
| User               | `User` model                                               | Server-owned identity, email, display name, balance, and timestamps                 |
| Transfer           | `Transfer` ledger model and `TransferRequest`               | The asynchronous request has evaluation/review/authorized-for-settlement/rejection/completion/technical-failure states; settled ledger rows represent completed transfers |
| Payment request    | `PaymentRequest` model                                     | Transfer precursor carrying an immutable requested amount and originating user      |
| Transfer key       | `resolveTransferKey()` result                              | Canonicalized entry mechanism that accepts email, request UUID, or first-party link |
| Transaction page   | `PageDto<Transfer>`                                           | Spring Data page-based navigation for the transaction history                       |
| Notification event | `NotificationStreamEvent` keyed by `NotificationEventType` | Real-time backend signal used to refresh balance and transfer views                 |

**Important invariants**

- Monetary values are handled as integer minor units (`number` in cents), not floating-point currency strings.
- A transfer target must resolve to exactly one canonical input: email or payment request identifier. Mixed or empty inputs are rejected.
- Absolute URLs are only accepted as transfer keys when they belong to the current origin; cross-origin deep links are treated as invalid.
- Payment-request-driven transfers lock the requested amount and beneficiary identity on the client to avoid manual tampering in the authorization step.
- Self-directed transfers are blocked in the UI for both direct email targeting and payment requests owned by the current user.
- Session state is ephemeral in the browser and derived from the backend via cookie-backed session decoding; credentials are not persisted in `localStorage` or `sessionStorage`.

```mermaid
flowchart TD
  Input["Raw transfer input"]
  Parse["resolveTransferKey()"]
  Url{"Is first-party URL?"}
  UrlType{"URL type"}
  Email{"Valid email?"}
  Request{"Valid request UUID?"}
  Invalid["Reject input"]
  CanonicalEmail["Canonical email target"]
  CanonicalRequest["Canonical payment request target"]
  Authorization["Transfer authorization page"]

  Input --> Parse
  Parse --> Url

  Url -->|Yes| UrlType
  Url -->|No| Email

  UrlType -->|Email URL| CanonicalEmail
  UrlType -->|Request URL| CanonicalRequest

  Email -->|Yes| CanonicalEmail
  Email -->|No| Request

  Request -->|Yes| CanonicalRequest
  Request -->|No| Invalid

  CanonicalEmail --> Authorization
  CanonicalRequest --> Authorization
```

<a id="en-implementation-details"></a>

## Implementation Details

### Folder structure

```text
src/
  app/
    core/
      enums/
      guards/
      models/
      services/
    features/
      home-page/
      payment-request/
      profile-page/
      qr/
      transfer/
      user/
    shared/
      components/
      dto/
      utils/
      view-models/
  main.ts
  styles.scss
public/
  favicon.ico
  icon.png
  icon.svg
angular.json
package.json
```

### Route surface

| Route                     | Access model | Purpose                                                     |
| ------------------------- | ------------ | ----------------------------------------------------------- |
| `/`                       | Guarded      | Dashboard with balance, metrics, and recent transfer window |
| `/profile`                | Guarded      | Profile management and logout                               |
| `/user/login`             | Public       | Credential-based session creation                           |
| `/user/create`            | Public       | Account creation                                            |
| `/transfer`               | Guarded      | Page-based transfer ledger                                  |
| `/transfer/key`           | Guarded      | Manual or deep-link transfer target resolution              |
| `/transfer/scan`          | Guarded      | Camera-driven QR ingestion                                  |
| `/transfer/create`        | Guarded      | Transfer authorization and submission                       |
| `/transfer/request/:id`   | Guarded      | Evaluation and settlement request state                     |
| `/transfer/review`        | Guarded      | Paginated requests owned by the current user that await WebAuthn step-up |
| `/transfer/review/:requestId` | Guarded   | Review details and request-bound WebAuthn authorization      |
| `/transfer/:id`           | Guarded      | Settled ledger transaction detail                           |
| `/payment-request/create` | Guarded      | Payment request issuance and sharing                        |
| `/payment-request/:id`    | Guarded      | Payment request validation/details                          |
| `/qr`                     | Guarded      | QR display for account or payment request payloads          |

### Important implementation patterns

| Pattern                          | Where it appears                                          | Why it matters                                                           |
| -------------------------------- | --------------------------------------------------------- | ------------------------------------------------------------------------ |
| Standalone components + `OnPush` | Across feature pages and shared components                | Keeps component registration local and change detection predictable      |
| Signal-backed view state         | Feature pages, `AuthService`, `ToastService` consumers    | Minimizes imperative synchronization between async results and templates |
| Resource-oriented services       | `UserService`, `TransferService`, `PaymentRequestService` | Keeps transport concerns isolated from route orchestration               |
| Lazy feature routing             | `app.routes.ts` and per-feature route files               | Reduces initial bundle scope and keeps features independently evolvable  |
| Explicit page states             | Skeleton, empty, success, info, danger variants           | Preserves UX clarity in asynchronous transactional flows                 |
| DTO-first transport typing       | `shared/dto/**` and `core/models/**`                      | Documents consumed backend contracts in code, not only in prose          |

### Data flow and request lifecycle

1. A public auth page or a guarded route is requested.
2. `AuthGuard` checks the in-memory session and, when necessary, calls `UserService.decodeToken()` to restore it from the backend.
3. The target page loads domain data through a resource service and exposes the result through signals.
4. The shell subscribes to `NotificationService.connect()` and updates balance or triggers targeted reloads when notification events arrive.
5. Shared formatters and UI primitives render a stable transactional interface with explicit empty/loading/error states.

```mermaid
sequenceDiagram
  participant U as User
  participant K as Transfer Key / Create Page
  participant T as TransferService
  participant API as Backend API
  participant SSE as Notification Stream
  participant A as App Shell

  U->>K: Submit email, request ID, deep link, or QR payload
  K->>K: Canonicalize target with resolveTransferKey()
  K->>API: GET /account/email?email=... or GET /payment-request/:id
  API-->>K: Target account or payment request details
  U->>K: Confirm transfer
  K->>T: create({ payeeAccountId, amount })
  T->>API: POST /transaction
  API-->>K: Transfer request id and initial state
  K-->>U: Navigate to /transfer/request/:id
  API-->>SSE: transaction.completed / transfer.request.updated
  SSE-->>A: EventSource message
  A->>A: Update balance and raise toast/browser notification
  A->>API: Refresh affected dashboard or detail views
```

<a id="en-engineering-decisions--trade-offs"></a>

## Engineering Decisions & Trade-offs

| Decision                                    | Benefit                                                                        | Cost / trade-off                                                                                 |
| ------------------------------------------- | ------------------------------------------------------------------------------ | ------------------------------------------------------------------------------------------------ |
| Signals instead of a global state framework | Lower ceremony, local reasoning, small API surface                             | Cross-feature coordination remains manual and event-driven rather than centrally modeled         |
| Thin feature pages plus transport services  | Easy-to-trace request ownership and test seams                                 | Repeated subscription/error-handling patterns can emerge without higher-level query abstractions |
| Cookie-backed auth with server decoding     | Avoids token storage in the browser and keeps session authority on the backend | Requires coordinated server cookie, CORS, and deployment configuration                           |
| SSE for notifications                       | Efficient one-way real-time updates for transfer status                        | Less flexible than duplex channels and currently lacks explicit client-side reconnect strategy   |
| Spring Data page-based transaction history  | Familiar page/size/sort requests                                                | Concurrent inserts can change page boundaries between reads                                    |
| Named Angular API build configurations     | Local development, existing production API, or same-origin Kubernetes routing | Nginx needs the correct runtime `API_UPSTREAM` service name                                     |
| `BarcodeDetector` plus `jsqr` fallback      | Best-effort camera support across browsers                                     | Adds CommonJS optimization warnings and some runtime decoding overhead                           |

<details>
<summary>Alternatives and why they are not the current shape</summary>

- **NgRx or a larger client store**: justified for broader cross-page workflows, optimistic updates, or offline queues, but currently heavier than the application’s state surface.
- **Offset pagination**: simpler to reason about, but weaker under active ledgers where new transfers can shift the window between requests.
- **WebSockets**: better for bidirectional workflows, but unnecessary for the current one-way notification stream.
- **Runtime environment files**: not needed for the API origin because the browser uses `/api` and Nginx selects the backend upstream at container startup.
- **Pure browser-native QR scanning**: not portable enough because `BarcodeDetector` availability still varies by browser.

</details>

<a id="en-performance-considerations"></a>

## Performance Considerations

The target posture is a low-latency SPA where the browser only keeps the minimum state required for interaction while authoritative financial state remains server-side. The current implementation already aligns with that direction in several important ways.

| Concern                     | Current posture                                                          | Operational implication                                                                  |
| --------------------------- | ------------------------------------------------------------------------ | ---------------------------------------------------------------------------------------- |
| Initial load size           | Feature routes are lazy-loaded                                           | Transfer, QR, payment request, and auth code paths do not all land in the initial bundle |
| View updates                | Signals + `OnPush` change detection                                      | Updates stay scoped to affected signals rather than broad template invalidation          |
| Transfer history navigation | Spring Data page/size/sort API                                           | Familiar pagination; concurrent inserts can shift page boundaries                        |
| Real-time freshness         | SSE-driven refreshes instead of polling                                  | Reduces request churn while keeping balance/status views responsive                      |
| Caching                     | Intentionally shallow and in-memory                                      | Keeps stale financial state risk low, but increases repeat fetches across sessions       |
| Camera scanning             | Browser detector first, `jsqr` fallback second                           | Preserves compatibility at the cost of additional CPU work in fallback mode              |
| Build optimization          | Production build succeeds with CommonJS warnings for `qrcode` and `jsqr` | Bundle optimization can be improved further by migrating to ESM-capable QR libraries     |

**Backend-facing performance expectations**

- `/transaction` uses Spring Data page, size, and sort parameters; its repository query should have indexes aligned with the chosen sort and payer/payee filters.
- `/transaction/{id}`, `/transaction/request/{id}`, `/payment-request/{id}`, and `/account/email` should remain direct lookups.
- Notification fan-out should be efficient enough that the client does not fall back to active polling.

<a id="en-security-considerations"></a>

## Security Considerations

Production deployment should treat the client as an untrusted edge participant and keep authorization decisions on the backend. The current frontend already follows a number of security-positive patterns, but some controls remain deployment- or server-dependent by design.

| Area                    | Current client behavior                                                                              | Expected production posture                                                                           |
| ----------------------- | ---------------------------------------------------------------------------------------------------- | ----------------------------------------------------------------------------------------------------- |
| Authentication          | REST calls are forced to `withCredentials`; session restoration happens through `GET /user` decoding | Backend should enforce secure, `HttpOnly`, and correctly scoped cookies                               |
| Session persistence     | No token storage in `localStorage` / `sessionStorage`                                                | Preserve server-owned session authority and avoid client-side secret storage                          |
| Authorization           | Guarded routes require an active or restorable session                                               | Backend remains the source of truth for all access checks                                             |
| Input validation        | Email, payment request IDs, amounts, and transfer keys are validated before submission               | Backend must revalidate all client-submitted data                                                     |
| QR/deep-link safety     | Cross-origin absolute URLs are rejected during transfer key resolution                               | Limits accidental trust in external transfer payloads                                                 |
| Notification permission | Browser notification permission is requested only when needed                                        | Minimizes unnecessary permission prompts                                                              |
| SSE channel             | Consumed via native `EventSource`                                                                    | Simplest and safest when frontend and backend are deployed under a compatible origin/session strategy |

**Security notes**

- The client calls the same-origin `/api` path. Nginx proxies it to the server and forwards SSE without buffering, keeping cookie and CORS behavior on one browser origin.
- CSRF protection, cookie flags, CORS rules, and rate limiting remain backend/deployment concerns. The server owns fraud decisions, request authorization, and final settlement checks; the client cannot approve a reviewed request by changing UI state.
- The client prevents obvious self-payment scenarios, but final transactional enforcement must remain server-side.

### Reviewed requests and WebAuthn

The Transfers area keeps `/transfer` as the settled ledger history and adds an **Under review** tab for the payer's own `UNDER_REVIEW` requests. The list is paginated, shows recipient/amount/timestamps/status, and reloads after the existing `transfer.request.updated` SSE event. Opening a row shows amount and recipient before the prominent risk notice. The UI does not display fraud score, threshold, feature values, or internal reason codes.

The user starts the browser ceremony intentionally. The client first requests a request-bound challenge, then calls native `navigator.credentials.get()` and sends the serialized assertion to the server. Passkey enrollment from Profile uses `navigator.credentials.create()`; credentials can be revoked there. ArrayBuffer fields are encoded as base64url for JSON and decoded from server options before calling the browser API. Unsupported browser, insecure context, cancellation, missing credential, expired challenge, and server rejection are shown as blocked/error states. No fallback button is available. The backend alone changes state to authorized and starts settlement.

<a id="en-scalability--reliability"></a>

## Scalability & Reliability

The frontend build itself is stateless and scales horizontally as static assets. Reliability therefore depends less on client replication and more on predictable backend contracts, bounded browser state, and graceful degradation when optional capabilities are unavailable.

| Aspect                | Current behavior                                                                | Reliability impact                                                        |
| --------------------- | ------------------------------------------------------------------------------- | ------------------------------------------------------------------------- |
| Static deployment     | Angular build emits static browser assets under `dist/auronix/browser/`         | Easy CDN or edge distribution                                             |
| Session bootstrap     | Guard can restore session on navigation                                         | Reduces hard failures after refresh or direct deep links                  |
| Notification handling | Shell updates balance and falls back from browser notifications to in-app toast | Preserves user feedback even when platform APIs are unavailable           |
| Camera capture        | Uses browser-native detector when available and fallback QR decoding otherwise  | Maintains functionality across a broader browser/device matrix            |
| Request race control  | Transfer creation flow ignores stale target responses after route changes       | Prevents out-of-order async results from corrupting the active form state |
| Failure states        | Dedicated error, empty, info, and skeleton states across major pages            | Degrades predictably under latency or backend errors                      |


<a id="en-development-setup"></a>

## Development Setup

### Prerequisites

| Tool        | Verified version | Notes                                             |
| ----------- | ---------------- | ------------------------------------------------- |
| Node.js     | `24.11.1`        | Local verification was executed with this version |
| Yarn        | `1.22.22`        | Matches `packageManager` and lockfile             |
| Angular CLI | `21.2.11`        | Resolved by the checked-in Yarn lockfile          |

### Local setup

1. Start the local Spring Boot backend and its PostgreSQL, RabbitMQ, and Redis dependencies.
2. Install client dependencies.
3. Start the Angular development server, which calls the backend directly at `http://localhost:8080`.
4. Authenticate through `/user/login` or create a new account through `/user/create`.

```bash
# From the repository root:
# Ensure the root .env has been created from .env.example as described in the root README.
docker compose up -d --build --wait db queue cache server

# In a second terminal:
cd client
yarn install --frozen-lockfile
npm start
```

### Environment and configuration

Angular has three explicit API targets. Each service keeps its existing resource path (such as `/user`, `/transaction`, `/payment-request`, or `/notifications/stream`) and appends it to the selected base URL. Backend route semantics are unchanged.

| Target | Build configuration | API base URL | Use |
| --- | --- | --- | --- |
| Development | `development` | `http://localhost:8080` | `npm start` / `ng serve` on the developer machine |
| Production | `production` | `https://api-auronix.joaopdias.dev.br` | `yarn build` or `yarn build --configuration=production` |
| Kubernetes | `kubernetes` | `/api` | Docker image used behind Kubernetes Nginx/Ingress |

The Kubernetes and Compose client images compile the same-origin `/api` path. Nginx resolves `API_UPSTREAM` when the container starts and proxies `/api/...` to the internal server service. Compose sets it to `server:<configured port>`; Kubernetes reads it from the `auronix-config` ConfigMap. Only the client is exposed through the public Kubernetes Ingress.

If the internal backend service name changes, update the runtime `API_UPSTREAM` value. For local Compose, its default is:

```json
API_UPSTREAM=server:8080
```

## Running the Project

| Goal                                | Command                   | Result                                                    |
| ----------------------------------- | ------------------------- | --------------------------------------------------------- |
| Start a local dev server            | `npm start`               | Runs `ng serve` using the development build configuration |
| Continuous build during development | `yarn watch`              | Runs `ng build --watch --configuration development`       |
| Produce a production build          | `yarn build`              | Uses `https://api-auronix.joaopdias.dev.br`                |
| Produce a Kubernetes build          | `yarn build --configuration=kubernetes` | Compiles the same-origin `/api` path              |
| Run the test suite                  | `yarn test --watch=false` | Executes the checked-in Vitest suite in non-watch mode    |

For production deployment, this repository currently provides the frontend build only. The expected workflow is:

```bash
yarn install
yarn build --configuration=production
```

The production Angular build retains the existing production API endpoint. The Dockerfile builds the separate Kubernetes configuration so Nginx can proxy `/api` internally. `make validate-angular` builds all three configurations and checks that each emitted bundle contains only its intended API base URL.

<a id="en-testing-strategy"></a>

## Testing Strategy

The repository currently emphasizes fast feedback through unit and component-level tests rather than browser-driven end-to-end automation.

| Test layer          | Current coverage                                                    | Tooling                   |
| ------------------- | ------------------------------------------------------------------- | ------------------------- |
| Route configuration | Guarding and lazy route registration                                | Angular TestBed + Vitest  |
| Services            | Resource transport contracts, auth state, QR utilities, SSE parsing | Angular TestBed + Vitest  |
| Feature pages       | Form validation, async states, navigation, error handling           | Angular TestBed + Vitest  |
| Shared components   | Rendering logic and UI contract behavior                            | Angular TestBed + Vitest  |
| Accessibility       | Representative page/component axe assertions                        | `axe-core` + `vitest-axe` |

Run `yarn test --watch=false` to execute the current suite and `make validate-angular` from the repository root to build and verify all three API targets.

<a id="en-observability"></a>

## Observability

The intended observability model for this client is operationally lightweight: surface domain state clearly to the user, make asynchronous failures explicit during development, and leave authoritative telemetry aggregation to platform-level tooling once it exists.

| Layer         | Current signal                                                                     | What it provides                                                              |
| ------------- | ---------------------------------------------------------------------------------- | ----------------------------------------------------------------------------- |
| Build-time    | Strict TypeScript, Angular budgets, local build verification                       | Early detection of type drift and oversized bundles                           |
| Test-time     | Vitest + accessibility assertions                                                  | Regression detection for behavior, route contracts, and UI semantics          |
| Runtime UX    | Skeletons, empty states, inline errors, toast notifications, browser notifications | User-visible feedback for loading, failure, and background status transitions |
| Domain events | SSE notification stream                                                            | Real-time transfer lifecycle and balance updates                              |

<a id="en-api-reference"></a>

## API Reference

The client uses the backend routes below. Backend contract details are documented in the [application guide](application/README.md); service paths append to the selected Angular API base URL.

| Endpoint | Method | Use |
| --- | --- | --- |
| /user | POST | Create an account |
| /user/login | POST | Start a session |
| /user/logout | POST | End a session |
| /user | GET, PATCH, DELETE | Read, update, or delete the current user |
| /account | GET | Read the current account |
| /account/email?email=... | GET | Resolve a transfer beneficiary account |
| /transaction | POST | Create an asynchronous transfer request |
| /transaction | GET | Read a pageable transaction list |
| /transaction/{id} | GET | Read a settled ledger transaction |
| /transaction/request/{id} | GET | Read a transfer request state |
| /transaction/requests?status=UNDER_REVIEW&page=0&size=10 | GET | Read the current user's review requests |
| /webauthn/credentials | GET | List active passkeys |
| /webauthn/registration/options | POST | Start passkey enrollment |
| /webauthn/registration/verify | POST | Finish passkey enrollment |
| /webauthn/credentials/{credentialId} | DELETE | Revoke an owned passkey |
| /transaction/request/{id}/webauthn/options | POST | Create a request-bound step-up challenge |
| /transaction/request/{id}/webauthn/verify | POST | Verify the assertion and authorize the request |
| /payment-request | POST | Create a payment request |
| /payment-request/{id} | GET | Read a payment request |
| /notifications/stream | GET (SSE) | Receive transfer and request-state events |

The client submits a CreateTransferDto with payeeAccountId and amount, both in integer minor units. The response includes request id, state, amount, recipient name/email, createdAt, and updatedAt. The request states include PENDING_EVALUATION, UNDER_REVIEW, AUTHORIZED_FOR_SETTLEMENT, REJECTED, COMPLETED, and TECHNICAL_FAILURE. The customer-facing request endpoint does not expose score, threshold, active model version, or internal reason codes.

The pageable transaction endpoint uses Spring Data page, size, and sort parameters. A ledger Transfer has payer/payee account summaries, amount, before/after balance snapshots, and createdAt. A payment request has id, value, account summary, and createdAt.

### Notification stream contract

The client subscribes to named SSE events transaction.completed and transfer.request.updated. The latter includes requestId, state, updatedAt, and type; the app refreshes the request state through HTTP. SSE is an update signal, not durable replay storage: if an event is missed during disconnect, read current state from the HTTP endpoint.
