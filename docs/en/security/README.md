# Security

## Authentication

Authentication is based on an HttpOnly cookie named `access_token`. User creation and login create a JWT and set the cookie. Logout clears the cookie. `GET /user` decodes the current token and issues a refreshed cookie.

JWTs are signed with HMAC SHA-256 using `JWT_SECRET`. The payload includes subject, issued-at, and expiration timestamps. Passwords are hashed with Spring Security's Argon2 password encoder defaults.

## Authorization

Spring Security permits:

- `/actuator/health`
- `/actuator/health/**`, including liveness and readiness groups
- `POST /user`
- `POST /user/login`
- `POST /user/logout`
- all `OPTIONS` requests

All other routes require authentication through the JWT filter.

## Cookies and CORS

The authentication cookie is HttpOnly, path `/`, and configurable through:

- `COOKIE_SECURE`
- `COOKIE_SAME_SITE`

CORS origins are configured through `CLIENT_URLS`, separated by semicolons. The configured methods are `GET`, `POST`, `PUT`, `PATCH`, `DELETE`, and `OPTIONS`; credentials are allowed; exposed headers are `Authorization` and `Content-Disposition`.

## CSRF Protection

Spring Security validates a CSRF token on every state-changing request, including account creation, login, logout, and authenticated writes. Those routes remain available without an access-token cookie where appropriate, but none are exempt from CSRF validation.

Before its first `POST`, `PUT`, `PATCH`, or `DELETE`, the Angular client requests `GET /csrf` with credentials. The server returns `{ "token": "..." }` with `Cache-Control: no-store` and sets a separate `XSRF-TOKEN` cookie. The cookie is HttpOnly and uses the configured `COOKIE_SECURE` and `COOKIE_SAME_SITE` settings. Angular sends the returned token in `X-XSRF-TOKEN` while the browser sends the cookie. This works with the client’s absolute development/production API URLs and its same-origin `/api` Kubernetes URL. The CSRF cookie is separate from the HttpOnly `access_token` cookie.

After account creation, login, logout, or `GET /user` token refresh, the server clears the CSRF cookie and Angular discards its cached token. The next state-changing request bootstraps a fresh token. Keep the SPA and API on HTTPS in deployed environments and keep the existing exact-origin credentialed CORS allowlist.

## Passkey Enrollment

Creating a passkey requires the authenticated customer’s current account password. The client sends it in the HTTPS request body to `POST /webauthn/registration/options`; the server checks it against the stored Argon2 hash before creating or saving a registration challenge. The raw password is used only for that verification and is not persisted or logged. An incorrect password returns the same generic authentication failure text used by login and creates no challenge. The client clears the password from component state as soon as the options request is sent and after all outcomes. The client refuses to send this password if the configured API URL is not HTTPS. Existing passkey revocation behavior is unchanged.

## Login and Account-Creation Rate Limits

The server uses atomic Redis scripts so every replica shares the same fixed-window counters. Limits run before password verification, account lookups for login, and account creation work. Login is limited by both the trimmed, lowercased account identifier and client IP; account creation is limited by client IP. Stored Redis keys contain SHA-256 hashes rather than raw email addresses or IP addresses.

Defaults are:

| Scope | Limit | Window |
| --- | ---: | --- |
| Login per normalized account identifier | 5 attempts | 15 minutes |
| Login per client IP | 30 attempts | 15 minutes |
| Account creation per client IP | 10 attempts | 1 hour |

An exceeded limit returns HTTP `429` and a `Retry-After` value in seconds. Unknown-user and incorrect-password login failures remain generic and use the same status and message. When Redis cannot evaluate a limit, login and account creation fail closed with HTTP `503` and `Retry-After: 5`; they are never allowed through without a counter. Redis connect and command timeouts default to two seconds so a failed store does not leave these requests waiting indefinitely.

`X-Forwarded-For` is ignored unless the immediate TCP peer matches one of the CIDRs in `TRUSTED_PROXY_CIDRS`. When trusted, the resolver walks the forwarded chain from the nearest proxy toward the client and stops at the first untrusted address. The default is empty, so the socket peer is used. Configure only the actual reverse-proxy networks; do not use a public or overly broad range. If a reverse proxy is not configured as trusted, requests may share its socket address and hit the same IP bucket.

## Secrets

Local development uses ignored `.env` values and local-only Kubernetes placeholders. Staging/production runtime values are stored in AWS Secrets Manager and synced by External Secrets using an IRSA role scoped to the exact runtime secret ARN. Terraform receives the ARN and role policy, not secret values. Model publisher credentials stay in a separate least-privilege secret and role for the external Python publisher and are not synced into Kubernetes. Keep the EKS API, PostgreSQL, RabbitMQ, and Redis private; use VPC/VPN/SSM access for operator tasks.

## WebAuthn step-up

WebAuthn is an additional proof for one transfer request in `UNDER_REVIEW`; it is not a login method or a session upgrade. The server creates a cryptographically random challenge and stores it durably with a three-minute expiry, the authenticated payer, exact request ID, and immutable transfer fingerprint. Challenge consumption, status transition, authorization audit, and outbox records share PostgreSQL transactions and row locks across server instances. The Yubico server library verifies the response structure, signature, origin, RP ID, credential ownership, and required user verification. Revoked credentials and replayed or expired challenges are rejected.

The server stores only credential IDs, public COSE keys, stable non-email user handles, signature and backup metadata, and timestamps. Never store biometric templates, PINs, or authenticator private keys. The browser must use a secure context (HTTPS, or `localhost` for development). Configure exact `WEBAUTHN_ORIGINS` and the matching `WEBAUTHN_RP_ID`; don't allow arbitrary ports or subdomains. If no passkey is available, the reviewed transfer remains blocked until the user registers a credential or gets support; there is no fallback authorization path.

The current JWT cookie session can revoke passkeys. Enrollment now requires the current account password in addition to the session. Revocation remains unchanged and does not prompt for the current password.

## Operational Considerations

- For HTTPS deployments, set `COOKIE_SECURE=true`.
- Keep `CLIENT_URLS` limited to trusted client origins.
- Keep Redis available to all server replicas; authentication and registration fail closed when rate-limit storage is unavailable.
- Set `TRUSTED_PROXY_CIDRS` only to the networks of the proxy that writes `X-Forwarded-For`; with the default empty value, forwarded headers are ignored.
- Health endpoints are public because Kubernetes and container checks need unauthenticated access.
- PostgreSQL and RabbitMQ are single replicas; PVC persistence does not provide HA or automatic backup. Keep encrypted/versioned PostgreSQL backups and test restores through an authorized VPC runner.
