# NEXORA AI

AI Office & Document Generation Platform.

## Product scope
- Android-first client with Russian and English UI
- Kotlin/Ktor API and Redis-backed project queue
- Python worker with a server-side OpenAI-compatible provider gateway
- Editable DOCX, PPTX, XLSX, PDF and ZIP artifact generation
- S3-compatible SeaweedFS storage with on-demand five-minute signed download links
- PostgreSQL, Redis and SeaweedFS local infrastructure

## Repository layout
- `android/` — Android application
- `backend/` — Kotlin API and container build
- `workers/` — Python AI gateway, document generators and queue worker
- `contracts/` — API and JSON schemas
- `docs/` — product, architecture, security and generation specifications
- `desktop/` — Windows local-first desktop prototype (no Docker or remote AI API required)

## Run the Windows local AI desktop prototype

The `desktop/` client is a separate local-first path for Windows 10 x64. It uses Python/Tkinter, a local GGUF model through `llama-server.exe`, and SQLite under `%LOCALAPPDATA%\\NexoraAI`. It binds the model API to `127.0.0.1` only and does not require the Kotlin API, Docker, PostgreSQL, Redis, MinIO, user accounts, or a paid provider. Setup instructions and the current prototype limitations are documented in [`desktop/README.md`](desktop/README.md). The existing Android/server stack below is retained for a future public multi-user release; it is not required by the desktop prototype.

## Run the local API stack (server development path)

The repository includes a local Docker Compose stack: PostgreSQL, Redis, SeaweedFS (S3-compatible), the Kotlin API and the Python worker. Authentication works without an AI provider.

On Windows, with Docker Desktop running, start PowerShell in the repository and run:

```powershell
.\scripts\dev-up.ps1
```

The script creates a private `.env` with fresh local secrets on first run, builds the containers and waits for the API health endpoint. The `.env` file is ignored by Git. To start manually instead, copy `.env.example` to `.env`, replace the local passwords and internal token with strong random values, then run `docker compose up --build -d`.

Local endpoints:
- API health: `http://localhost:8080/health`
- Worker health: `http://localhost:8090/health`
- S3 object API: `http://localhost:9000`
- SeaweedFS master/admin UI: `http://localhost:9333` (local machine only)

The Android debug build defaults to `http://10.0.2.2:8080`, which reaches the host computer from the Android emulator. For a physical phone on the same Wi-Fi, build with the computer's LAN address, for example:

```powershell
gradle :android:app:assembleDebug -PnexoraDebugApiBaseUrl=http://192.168.1.20:8080
```

Replace the example address with the computer's actual LAN IP and allow inbound connections to the API port in the local firewall. For a remote deployment, use HTTPS and set `-PnexoraDebugApiBaseUrl=https://your-api-host` (or `NEXORA_DEBUG_API_BASE_URL`). Release builds can be configured with `-PnexoraApiBaseUrl=https://your-api-host` or `NEXORA_API_BASE_URL`.

AI generation remains disabled by default (`AI_PROVIDER=none`), so registration, login and local office-file editing can be tested without provider credentials. To enable generation, configure `AI_PROVIDER=openai_compatible`, `AI_BASE_URL`, `AI_MODEL` and `AI_API_KEY` in the server-side `.env` only. Never put provider credentials in Android or source control.

For artifact downloads, `S3_PUBLIC_ENDPOINT` defaults to `http://10.0.2.2:9000` for the Android emulator. For a physical phone, set it to the computer's LAN address; for deployment, use a public HTTPS endpoint reachable by the client.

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
- `GET /v1/projects/{id}/artifacts/{index}/download` — streams a manifest-verified artifact through the owner-authenticated API (up to 100 MiB), without exposing an S3 URL to the client.
- `GET /v1/projects/{id}/artifacts/{index}/download-url` — checks the bearer session and project owner, then asks the internal worker to mint a five-minute signed S3 URL for compatible clients.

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

## Research library

The authenticated Research module searches DOI-backed bibliographic metadata through Crossref. Users can save records into their account library, filter by title, author, year, journal, DOI or collection, assign saved publications to named collections, select multiple records for bulk moves or deletion, and merge named collections. Collection assignments are stored per account in Redis. Each editor save embeds its selected source metadata in the immutable `editedContent` snapshot for that project version; later library changes do not rewrite older versions.

The Research library supports BibTeX and RIS import/export:
- Import accepts pasted BibTeX or RIS text, extracts DOI identifiers, and re-resolves each DOI through Crossref before saving. Imported author/title/year text is not trusted as verified metadata.
- Export copies the currently filtered library records to the clipboard in BibTeX or RIS form.
- Up to 50 DOI records are processed per import action.

Research endpoints require an authenticated bearer session:
- `POST /v1/research/search` — search Crossref metadata.
- `POST /v1/research/sources` — resolve a DOI through Crossref and save its metadata to the account library.
- `GET /v1/research/sources` — list saved metadata and collection labels.
- `PUT /v1/research/sources/collection` — assign or clear a collection for a saved DOI.
- `PUT /v1/research/sources/collections` — move up to 100 saved DOI records into or out of a collection in one request.
- `POST /v1/research/collections/merge` — merge up to 10 named source collections into one destination collection.
- `POST /v1/research/sources/delete` — remove up to 100 saved DOI records and their collection assignments.

Crossref confirms that a bibliographic metadata record and DOI exist; it does not certify peer-review status, scientific quality or the truth of a publication's conclusions. DOI-backed metadata is not a substitute for reading and evaluating the underlying research.

## Generation pipeline

1. The worker validates the queued project.
2. The configured AI provider produces structured document content (title, report sections, presentation slides and spreadsheet data).
3. The generation pipeline creates editable DOCX, PPTX and XLSX files, a PDF report, and/or a ZIP bundle.
4. Files are uploaded to SeaweedFS/S3-compatible storage.
5. The worker stores a bounded text preview and appends status events to the generation timeline. The job is marked `completed`; artifact metadata stores object keys only. After an owner-authorized request, the worker creates a signed URL valid for five minutes.

The Android project detail screen shows a bounded text preview, generation-state history, immutable version history, side-by-side summary comparison, new-version creation and restoration of completed versions. For completed generations with stored structured source content, the in-app Office editor allows changes to title, summary and report text, bold/italic styling, document tables, presentation slide titles and bullets, and workbook sheets using tab-separated cells. Saving creates a separate version and rebuilds the requested files without requiring an AI provider. Existing speaker notes are retained when slides are edited; spreadsheet formulas beginning with `=` are passed through to XLSX generation. Each generation is stored as a separate version; the active version pointer advances only when a generation completes successfully, and late completion of an older job cannot replace a newer completed version. The generator creates office file structures from AI output; it does not yet include in-app office/PDF rendering, in-app PDF/DOCX rendering, advanced page-layout editing and full spreadsheet formula calculation. Research metadata retrieval is available through Crossref; its verification scope is limited to bibliographic record metadata and does not establish peer-review status or scientific validity. Inline citations and generated bibliographies use only source DOI records attached to the project version.

## Current limitations and security

- Provider access requires operator-supplied server-side credentials; no provider key is bundled in the APK.
- Authentication and project ownership are now implemented as a development baseline, but the API is not yet production-ready. Email verification, password reset, refresh-token rotation, account recovery/deletion, per-account quotas, billing enforcement, durable database-backed job records, artifact lifecycle policies, production deployment validation, operational observability and lifecycle policies remain outstanding.
- Signed links are minted on demand and expire after five minutes. They remain bearer links during that short window, so do not share them. `INTERNAL_API_TOKEN` must be a strong random secret shared only by the API and worker containers. Configure `S3_PUBLIC_ENDPOINT` to a host reachable by the user downloading the file.
- This is not a public production service until deployed and secured.

See [the roadmap](docs/ROADMAP.md) and [the project workflow contract](contracts/openapi/PROJECT_WORKFLOW.md).
