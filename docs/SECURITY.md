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

- Redis-backed fixed-window limits: 10 project creation requests/minute, 5 new-version requests/minute, 120 project status reads/minute and 30 artifact URL requests/minute per direct client connection address.
- Rate-limit counter increment and expiry are executed atomically in Redis.
- Rate-limit keys contain a SHA-256 fingerprint rather than a raw client address.
- The API returns HTTP 429 with `Retry-After: 60` when a limit is exceeded and fails closed with HTTP 503 if Redis rate limiting is unavailable.
- Project status and artifact download routes accept only canonical UUID identifiers.
- Artifact download URL requests are limited to 30/minute.
- Project creation limits the number of requested output formats to the supported format set.

## Still required before public launch

- User authentication and account/session lifecycle.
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
- Project list, detail, version creation, version history, version activation and artifact URL routes verify the authenticated account against the stored project owner ID.
- Each generation is stored under a distinct job/version ID. Owner-authorized project detail responses may include structured source content only when the worker stored it within the 250 KB bound; edited-content submissions are limited to 250 KB and validated as JSON objects before enqueueing. Restoring a version only updates the owner-checked active pointer; it does not mutate prior artifact records.
- The worker advances the active version pointer only after successful artifact upload. A Redis Lua compare-and-set prevents an older, slower generation from overwriting a newer completed version. Non-owned and unknown projects both return 404.
- Project responses expose artifact names only, not S3 object keys or pre-generated signed URLs.
- Artifact URLs are minted on demand by the worker after the API authorizes the project owner. They expire after five minutes. The resulting URL remains a bearer link during that period.
- The worker signing endpoint requires a shared internal API token and validates the project artifact key shape.
- Android stores the opaque session token encrypted with AES-GCM using a key held by Android Keystore; the app now provides bilingual registration, login and logout screens.

## Remaining authentication and authorization work

- Email verification and verified-account enforcement.
- Password reset and account recovery with single-use, short-lived tokens.
- Refresh-token rotation and device/session management.
- Account export and deletion workflows.
- Persistent project/job records in PostgreSQL and a migration framework.
- Replace the five-minute bearer URL with a fully authenticated streaming download proxy or single-use owner-bound grant if stronger link non-transferability is required.
- Per-account quotas, billing entitlements and abuse detection.
- Server-side integration tests for registration/login/session revocation and owner-isolation, plus production monitoring.
- Production secret management, TLS, trusted proxy configuration, audit events and security monitoring.

The current implementation is a development authentication baseline, not a production security certification.
