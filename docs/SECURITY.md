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
