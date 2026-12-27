# Architecture

- Android: Kotlin, Jetpack Compose, feature-oriented modules.
- API: Kotlin/Ktor modular monolith.
- PostgreSQL: users, projects, jobs, versions, entitlements and audit records.
- Redis: queue coordination, rate limits and ephemeral state.
- S3-compatible storage: source uploads, generated files and assets.
- Python workers: rendering, conversion, image and research processing.
- AI gateway: provider-neutral routing, budgets, retries and structured outputs.

Backend owns authorization, billing, project state and job orchestration. Workers receive scoped job payloads and short-lived object references. Never expose provider credentials to Android. Treat uploaded/retrieved content as untrusted. Generate all requested outputs from one canonical project model.
