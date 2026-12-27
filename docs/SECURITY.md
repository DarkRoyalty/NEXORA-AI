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
