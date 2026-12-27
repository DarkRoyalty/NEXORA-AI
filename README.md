# NEXORA AI

AI Office & Document Generation Platform.

## Product scope
- Android-first client with Russian and English UI
- Kotlin/Ktor API and Redis-backed project queue
- Python worker service for queued project validation and processing
- PostgreSQL, Redis and S3-compatible object storage foundations
- Planned editable outputs: DOCX, PPTX, XLSX, PDF and ZIP

## Repository layout
- `android/` — Android application
- `backend/` — Kotlin API and container build
- `workers/` — Python queue worker and processing service
- `contracts/` — API and JSON schemas
- `docs/` — product, architecture, security and generation specifications

## Run the local API stack

1. Copy `.env.example` to `.env` and change local development passwords.
2. Run `docker compose up --build`.
3. API health: `http://localhost:8080/health`.
4. Worker health: `http://localhost:8090/health`.

The Android debug build targets the Android emulator host at `http://10.0.2.2:8080`. A physical device needs a reachable API host configured through the Android build configuration.

## Project API

- `POST /v1/projects` — validates a project brief, stores its metadata in Redis and enqueues it.
- `GET /v1/projects/{id}` — returns the latest queue status.

Request example:

```json
{
  "name": "Market research",
  "description": "Prepare a market research report for a small business.",
  "formats": ["DOCX", "PDF"]
}
```

The worker validates queued requests and reports `awaiting_provider` until a server-side provider is configured. A provider-neutral OpenAI-compatible gateway adapter is now included; configure `AI_PROVIDER=openai_compatible`, `AI_BASE_URL`, `AI_MODEL` and `AI_API_KEY` in the worker environment. The API key is consumed only by the worker and must never be embedded in the Android app. Even when configured, the job reports `awaiting_pipeline`: document generation, artifact storage and authorized downloads are not yet connected. The application must not claim that files exist until those stages are implemented and verified.

## Security

- Provider API keys must remain server-side and must never be embedded in the APK.
- Use only local development credentials in `.env`.
- The current project endpoints are an early development scaffold; authentication, authorization, rate limits, durable project ownership and billing checks are required before public deployment.

## Project status

The project creation UI is connected to the initial API and queue contract. This is not a release-ready product yet. See [the roadmap](docs/ROADMAP.md) and [the project workflow contract](contracts/openapi/PROJECT_WORKFLOW.md).
