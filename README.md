# NEXORA AI

AI Office & Document Generation Platform.

## Product scope
- Android-first client with Russian and English UI
- Kotlin/Ktor API and Redis-backed project queue
- Python worker with a server-side OpenAI-compatible provider gateway
- Editable DOCX, PPTX, XLSX, PDF and ZIP artifact generation
- S3-compatible MinIO storage with one-hour signed download links
- PostgreSQL, Redis and MinIO local infrastructure foundations

## Repository layout
- `android/` — Android application
- `backend/` — Kotlin API and container build
- `workers/` — Python AI gateway, document generators and queue worker
- `contracts/` — API and JSON schemas
- `docs/` — product, architecture, security and generation specifications

## Run the local API stack

1. Copy `.env.example` to `.env` and change local development passwords.
2. Configure an OpenAI-compatible provider in the worker environment:
   - `AI_PROVIDER=openai_compatible`
   - `AI_BASE_URL=https://your-provider.example/v1`
   - `AI_MODEL=your-model-name`
   - `AI_API_KEY=your-server-side-secret`
3. Keep the provider key only in the server environment. Never add it to Android, source control, or client-visible configuration.
4. Run `docker compose up --build`.
5. API health: `http://localhost:8080/health`.
6. Worker health: `http://localhost:8090/health`.
7. MinIO console: `http://localhost:9001` (local development credentials are configured in `.env`).

For local Android emulator downloads, `S3_PUBLIC_ENDPOINT` defaults to `http://localhost:9000`; for a physical device or deployment, set it to an endpoint reachable by that client.

The Android debug build targets the Android emulator host at `http://10.0.2.2:8080`. A physical device needs a reachable API host configured through the Android build configuration.

## Project API

- `POST /v1/auth/register` — creates an account and returns a one-time opaque bearer session token.
- `POST /v1/auth/login` — verifies credentials and creates a new bearer session.
- `POST /v1/auth/logout` — revokes the bearer session.
- `POST /v1/projects` — requires a bearer token, validates a project brief, stores its owner ID and enqueues it.
- `GET /v1/projects` — requires a bearer token and returns the latest 50 projects owned by that account, newest first.
- `GET /v1/projects/{id}` — requires a bearer token and returns a project only to its owner, including artifact metadata and signed download URLs.

Initial abuse controls: Redis-backed per-client limits of 5 registrations/minute, 10 login attempts/minute, 10 project-creation requests/minute and 120 project list/status reads per minute. Account passwords are BCrypt-hashed; session tokens are random opaque values and only their SHA-256 hashes are stored in PostgreSQL. Sessions expire after 30 days and can be revoked by logout. Project list membership is indexed per account in Redis; list results are re-checked against the stored owner ID. Project status reads enforce owner matching and return 404 for another user's project. Client addresses are SHA-256 fingerprinted before being used in rate-limit keys.

Registration and login accept JSON with `email` and `password`. Passwords must contain at least 12 characters and no more than 72 UTF-8 bytes (BCrypt limit). The returned `accessToken` must be sent as `Authorization: Bearer <token>` for project endpoints. The token is a secret and must be stored only in secure client storage.

Project creation example:

```json
{
  "name": "Market research",
  "description": "Prepare a market research report for a small business.",
  "formats": ["DOCX", "PDF"]
}
```

## Generation pipeline

1. The worker validates the queued project.
2. The configured AI provider produces structured document content (title, report sections, presentation slides and spreadsheet data).
3. The generation pipeline creates editable DOCX, PPTX and XLSX files, a PDF report, and/or a ZIP bundle.
4. Files are uploaded to MinIO/S3-compatible storage.
5. The job is marked `completed`; the API returns signed links that expire after one hour.

The generator creates office file structures from AI output; it does not yet include advanced layout editing, charts/diagrams, source verification or web research retrieval. Research output must not invent sources, DOI identifiers or citations. Those capabilities require separate verified retrieval and validation stages.

## Current limitations and security

- Provider access requires operator-supplied server-side credentials; no provider key is bundled in the APK.
- Authentication and project ownership are now implemented as a development baseline, but the API is not yet production-ready. Email verification, password reset, refresh-token rotation, account recovery/deletion, per-account quotas, billing enforcement, durable database-backed job records, artifact lifecycle policies, download authorization beyond owner-only status responses, and production observability remain outstanding.
- Signed links are currently one hour long. Configure `S3_PUBLIC_ENDPOINT` to a host reachable by the user downloading the file.
- This is not a public production service until deployed and secured.

See [the roadmap](docs/ROADMAP.md) and [the project workflow contract](contracts/openapi/PROJECT_WORKFLOW.md).
