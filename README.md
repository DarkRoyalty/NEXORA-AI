# NEXORA AI

AI Office & Document Generation Platform.

## v1 scope
- Android client: Kotlin + Jetpack Compose
- Backend: Kotlin + Ktor modular monolith
- Python workers for document rendering and processing
- PostgreSQL, Redis and S3-compatible object storage
- Editable DOCX, PPTX, XLSX, PDF and ZIP outputs

## Repository layout
- `android/` — Android application
- `backend/` — Kotlin API
- `workers/` — Python processing workers
- `contracts/` — API and generation schemas
- `infrastructure/` — local development and deployment
- `docs/` — product and architecture specifications
- `tests/` — automated tests

## Local development
Copy `.env.example` to `.env`, configure local-only credentials, then run `docker compose up -d`.

Never commit provider API keys, production credentials, or personal data.

## Status
Initial scaffold. This repository does not yet represent a release-ready product; features and CI must be implemented and verified.
