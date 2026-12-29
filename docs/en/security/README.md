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

## Secrets

Local development uses ignored `.env` values and local-only Kubernetes placeholders. Staging/production runtime values are stored in AWS Secrets Manager and synced by External Secrets using an IRSA role scoped to the exact runtime secret ARN. Terraform receives the ARN and role policy, not secret values. Model publisher credentials stay in a separate least-privilege secret and role for the external Python publisher and are not synced into Kubernetes. Keep the EKS API, PostgreSQL, RabbitMQ, and Redis private; use VPC/VPN/SSM access for operator tasks.

## WebAuthn step-up

WebAuthn is an additional proof for one transfer request in `UNDER_REVIEW`; it is not a login method or a session upgrade. The server creates a cryptographically random challenge and stores it durably with a three-minute expiry, the authenticated payer, exact request ID, and immutable transfer fingerprint. Challenge consumption, status transition, authorization audit, and outbox records share PostgreSQL transactions and row locks across server instances. The Yubico server library verifies the response structure, signature, origin, RP ID, credential ownership, and required user verification. Revoked credentials and replayed or expired challenges are rejected.

The server stores only credential IDs, public COSE keys, stable non-email user handles, signature and backup metadata, and timestamps. Never store biometric templates, PINs, or authenticator private keys. The browser must use a secure context (HTTPS, or `localhost` for development). Configure exact `WEBAUTHN_ORIGINS` and the matching `WEBAUTHN_RP_ID`; don't allow arbitrary ports or subdomains. If no passkey is available, the reviewed transfer remains blocked until the user registers a credential or gets support; there is no fallback authorization path.

The current JWT cookie session can enroll or revoke passkeys. The project does not yet implement a separate recent-password or existing-passkey reauthentication ceremony for credential management, so production account-recovery and credential-management policies should be reviewed before broad deployment.

## Operational Considerations

- CSRF is disabled in the observed Spring Security configuration.
- For HTTPS deployments, set `COOKIE_SECURE=true`.
- Keep `CLIENT_URLS` limited to trusted client origins.
- Health endpoints are public because Kubernetes and container checks need unauthenticated access.
- PostgreSQL and RabbitMQ are single replicas; PVC persistence does not provide HA or automatic backup. Keep encrypted/versioned PostgreSQL backups and test restores through an authorized VPC runner.
