# Security baseline

- TLS for external traffic.
- Modern password hashing; never store plaintext passwords.
- Short-lived access tokens and rotating refresh tokens.
- Object-level authorization on every project/file endpoint.
- Private buckets and short-lived signed download URLs.
- Upload size/type limits, malware scanning and archive-bomb protection.
- Isolated conversion workers with CPU, memory, time and filesystem limits.
- No secrets in APK, Git, logs or generated artifacts.
- Redact prompts, tokens and personal data from telemetry.
- Data export/deletion, retention policies, backups and restore tests.
- GDPR privacy notices and processor agreements.


## Implemented in the development API

- Redis-backed fixed-window limits: 10 project creation requests/minute and 120 project status reads/minute per direct client connection address.
- Rate-limit counter increment and expiry are executed atomically in Redis.
- Rate-limit keys contain a SHA-256 fingerprint rather than a raw client address.
- The API returns HTTP 429 with `Retry-After: 60` when a limit is exceeded and fails closed with HTTP 503 if Redis rate limiting is unavailable.
- Project status routes accept only canonical UUID identifiers.
- Project creation limits the number of requested output formats to the supported format set.

## Still required before public launch

- User authentication and account/session lifecycle.
- Object-level authorization so only a project owner can read its prompt, status and artifacts. UUID validation and rate limiting do not provide ownership protection.
- Trusted-proxy configuration before relying on forwarded client IP headers. The current API uses the direct connection address and intentionally does not trust arbitrary `X-Forwarded-For` values.
- Per-account quotas, billing enforcement, abuse monitoring and operational alerting.
- Integration tests against the deployed reverse-proxy and Redis topology.


## Account and project ownership baseline

- Accounts are stored in PostgreSQL with unique normalized email addresses.
- Passwords are hashed with BCrypt (cost 12); plaintext passwords are never persisted.
- Login and registration return random 256-bit opaque bearer tokens. Only SHA-256 token hashes are persisted in the sessions table.
- Sessions expire after 30 days and can be revoked using the logout endpoint.
- Registration and login have separate Redis-backed per-client rate limits.
- Project creation requires a valid bearer session and persists the account owner ID with the Redis job metadata and queue payload.
- Project status and artifact metadata are returned only when the authenticated account ID matches the stored project owner ID. Non-owned and unknown projects both return 404.
- Android stores the opaque session token encrypted with AES-GCM using a key held by Android Keystore; the app now provides bilingual registration, login and logout screens.

## Remaining authentication and authorization work

- Email verification and verified-account enforcement.
- Password reset and account recovery with single-use, short-lived tokens.
- Refresh-token rotation and device/session management.
- Account export and deletion workflows.
- Persistent project/job records in PostgreSQL and a migration framework.
- Authorization for direct artifact download, including short-lived owner-bound download grants or an authenticated download proxy. Current S3 URLs are signed links and possession of a link grants access until expiry.
- Per-account quotas, billing entitlements and abuse detection.
- Server-side integration tests for registration/login/session revocation and owner-isolation, plus production monitoring.
- Production secret management, TLS, trusted proxy configuration, audit events and security monitoring.

The current implementation is a development authentication baseline, not a production security certification.
