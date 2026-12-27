# NEXORA AI

AI Office & Document Generation Platform.

## Product scope
- Android-first client with Russian and English UI
- Kotlin/Ktor API and Redis-backed project queue
- Python worker with a server-side OpenAI-compatible provider gateway
- Editable DOCX, PPTX, XLSX, PDF and ZIP artifact generation
- S3-compatible MinIO storage with on-demand five-minute signed download links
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

For local Android emulator downloads, `S3_PUBLIC_ENDPOINT` defaults to `http://10.0.2.2:9000` for the Android emulator; use the host LAN address for a physical device and a public HTTPS endpoint in deployment; for a physical device or deployment, set it to an endpoint reachable by that client.

The Android debug build targets the Android emulator host at `http://10.0.2.2:8080`. A physical device needs a reachable API host configured through the Android build configuration.

## Project API

- `POST /v1/auth/register` — creates an account and returns a one-time opaque bearer session token.
- `POST /v1/auth/login` — verifies credentials and creates a new bearer session.
- `POST /v1/auth/logout` — revokes the bearer session.
- `POST /v1/projects` — requires a bearer token, validates a project brief, stores its owner ID and enqueues it.
- `GET /v1/projects` — requires a bearer token and returns the latest 50 projects owned by that account, newest first.
- `GET /v1/projects/{id}` — returns one immutable project version, including its brief, preview and generation timeline.
- `POST /v1/projects/{id}/versions` — creates a new immutable version from an updated brief or structured user-edited content (`editedContent`).
- `GET /v1/projects/{id}/versions` — lists the project's version history.
- `POST /v1/projects/{id}/versions/{versionId}/activate` — restores a completed version as the active project version.
- `GET /v1/projects/{id}/artifacts/{index}/download-url` — checks the bearer session and project owner, then asks the internal worker to mint a five-minute signed S3 URL.

Initial abuse controls: Redis-backed per-client limits of 5 registrations/minute, 10 login attempts/minute, 10 project-creation requests/minute and 120 project list/status reads per minute and 30 artifact URL requests per minute. Account passwords are BCrypt-hashed; session tokens are random opaque values and only their SHA-256 hashes are stored in PostgreSQL. Sessions expire after 30 days and can be revoked by logout. Project list membership is indexed per account in Redis; list results are re-checked against the stored owner ID. Project detail and artifact URL routes enforce owner matching and return 404 for another user's project. The API does not expose stored S3 keys or pre-generated URLs in project responses. Client addresses are SHA-256 fingerprinted before being used in rate-limit keys.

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
5. The worker stores a bounded text preview and appends status events to the generation timeline. The job is marked `completed`; artifact metadata stores object keys only. After an owner-authorized request, the worker creates a signed URL valid for five minutes.

The Android project detail screen shows a bounded text preview, generation-state history, immutable version history, side-by-side summary comparison, new-version creation and restoration of completed versions. For completed generations with stored structured source content, the in-app Office editor allows changes to title, summary and report text, bold/italic styling, document tables, presentation slide titles and bullets, and workbook sheets using tab-separated cells. Saving creates a separate version and rebuilds the requested files without requiring an AI provider. Existing speaker notes are retained when slides are edited; spreadsheet formulas beginning with `=` are passed through to XLSX generation. Each generation is stored as a separate version; the active version pointer advances only when a generation completes successfully, and late completion of an older job cannot replace a newer completed version. The generator creates office file structures from AI output; it does not yet include in-app office/PDF rendering, in-app PDF/DOCX rendering, advanced page-layout editing, visual cell-grid editing, charts/diagrams, source verification or web research retrieval. Research output must not invent sources, DOI identifiers or citations. Those capabilities require separate verified retrieval and validation stages.

## Current limitations and security

- Provider access requires operator-supplied server-side credentials; no provider key is bundled in the APK.
- Authentication and project ownership are now implemented as a development baseline, but the API is not yet production-ready. Email verification, password reset, refresh-token rotation, account recovery/deletion, per-account quotas, billing enforcement, durable database-backed job records, artifact lifecycle policies, fully authenticated streaming downloads, and production observability remain outstanding.
- Signed links are minted on demand and expire after five minutes. They remain bearer links during that short window, so do not share them. `INTERNAL_API_TOKEN` must be a strong random secret shared only by the API and worker containers. Configure `S3_PUBLIC_ENDPOINT` to a host reachable by the user downloading the file.
- This is not a public production service until deployed and secured.

See [the roadmap](docs/ROADMAP.md) and [the project workflow contract](contracts/openapi/PROJECT_WORKFLOW.md).
