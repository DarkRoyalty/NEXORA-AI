# NEXORA API — account and project workflow

Base path: `/v1`. JSON requests and responses use UTF-8. All project endpoints require HTTPS outside local development.

## Authentication

### POST /auth/register

Creates an account and a 30-day bearer session.

Request JSON:

```json
{
  "email": "person@example.com",
  "password": "a-long-unique-password"
}
```

Password policy: at least 12 characters and no more than 72 UTF-8 bytes (BCrypt compatibility). Email addresses are trimmed and lowercased before storage.

Returns HTTP 201:

```json
{
  "accessToken": "opaque-session-token",
  "userId": "uuid",
  "email": "person@example.com",
  "expiresIn": 2592000
}
```

Duplicate email returns HTTP 409. Invalid registration input returns HTTP 400. Registration is rate limited.

### POST /auth/login

Accepts the same `email` and `password` shape. Returns the same session response on success. Invalid credentials return HTTP 401 without revealing whether the email exists. Login is rate limited.

### POST /auth/logout

Requires `Authorization: Bearer <accessToken>`. Revokes the presented session. Returns HTTP 204.

Session tokens are random opaque values. Only SHA-256 token hashes are persisted in PostgreSQL. Passwords are stored as BCrypt hashes; plaintext passwords and session tokens are not stored.

## Project endpoints

All project endpoints require:

`Authorization: Bearer <accessToken>`

### POST /projects

Accepts a project brief and enqueues it for processing.

Request JSON:

```json
{
  "name": "Market research",
  "description": "Prepare a market research report for a small business.",
  "formats": ["DOCX", "PDF"]
}
```

Validation:
- `name`: 1–120 characters.
- `description`: 10–12,000 characters.
- `formats`: one or more of DOCX, PPTX, XLSX, PDF, ZIP.

Returns HTTP 202 with a project job object containing `id`, `status`, `message`, selected formats and creation timestamp. The authenticated account ID is persisted as the project owner and included in the internal worker queue payload, not exposed as a client-controlled field.

### GET /projects

Returns the latest 50 projects owned by the authenticated account, newest first. The response is a JSON array of project job objects. An empty account returns `[]`; project owner IDs are never included in the response. The endpoint is rate limited.

### GET /projects/{id}

Returns the latest project details, including the brief, status, formats, artifact names, a bounded text preview and the latest 50 generation-state events, only when the authenticated account owns it. An unknown project and a project belonging to another account both return HTTP 404. Invalid UUIDs return HTTP 400.

### POST /projects/{id}/versions

Creates a new immutable version of an existing project. Request JSON contains `description` (10–12,000 characters), `formats` (one or more supported output formats), and optional `editedContent` (a JSON object with string `title` and `summary`, optional `sections`, `slides`, `sheets`, `tables` and `style`; maximum 250 KB. The Android editor serializes slide title/bullet blocks, workbook sheets as tab-separated rows (formula strings are passed to XLSX generation), document tables, and bold/italic body style). When `editedContent` is supplied, the worker validates and rebuilds files directly from that content without calling the AI provider. Otherwise, it generates a revised document using the prior version as context. The project name and owner are inherited from the project. The response is HTTP 202 with a new version job ID, `rootProjectId`, `versionNumber` and `sourceVersionId`. The previous version is not overwritten. The Android editor currently supports title, summary and report text; existing presentation slides and spreadsheet sheets are preserved but are not directly editable in the app yet. New versions are limited to five creation requests per minute per client address.

### GET /projects/{id}/versions

Returns up to the latest 100 versions, newest first. Each item includes its immutable version ID, version number, status, message, timestamp and whether it is the active version.

### POST /projects/{id}/versions/{versionId}/activate

Makes an existing completed version active without rewriting its files or content. The version must belong to the authenticated owner and the specified root project. Non-owned, missing, or incomplete versions return HTTP 404.

The active version pointer advances automatically only after a generation completes successfully. A compare-and-set Lua operation prevents a slower older generation from replacing a newer completed version. Restoring an older completed version explicitly updates both the active ID and version number.

### GET /projects/{id}/artifacts/{index}/download-url

Checks the authenticated account and project ownership before asking the internal worker to mint a five-minute S3-compatible signed URL for the selected artifact. The response is `{"downloadUrl":"https://...","expiresIn":300}`. Stored object keys and pre-generated URLs are not exposed in project responses. The returned URL is still a bearer link while valid and should not be shared.

Current states include `queued`, `awaiting_provider`, `generating_content`, `creating_files`, `completed` and `failed`. The history is newest first and records state, message and timestamp. Completed jobs include artifact names only; object keys and signed URLs are not returned in project responses.

## Rate limits

Current development limits per direct client connection address:
- Registration: 5 requests/minute.
- Login: 10 requests/minute.
- Project creation: 10 requests/minute.
- New version creation: 5 requests/minute.
- Project list and status reads: 120 requests/minute.
- Artifact URL requests: 30 requests/minute.

Exceeding a limit returns HTTP 429 and `Retry-After: 60`. If Redis is unavailable, rate-limited operations fail closed.

## Operational and security notes

PostgreSQL stores account and session records. Redis stores project job metadata, owner-scoped project indexes, immutable version indexes, the active version pointer and the worker queue. The API does not expose provider keys to Android. The current authentication implementation is a development baseline. Email verification, password reset, refresh-token rotation, durable project records, account quotas and billing remain future work. Owner-authorized short-lived download URL issuance is implemented; the signed URL itself remains a bearer link for five minutes.
