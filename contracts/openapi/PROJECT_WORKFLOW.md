# NEXORA API — initial project workflow

Base path: `/v1`.

## POST /projects

Accepts a project brief and enqueues it for processing.

Request JSON:

```json
{
  "name": "Market research",
  "description": "Prepare a market research report for ...",
  "formats": ["DOCX", "PDF"]
}
```

Validation:
- `name`: 1–120 characters.
- `description`: 10–12,000 characters.
- `formats`: one or more of DOCX, PPTX, XLSX, PDF, ZIP.

Returns HTTP 202 with a project job object containing `id`, `status`, `message`, selected formats and creation timestamp.

## GET /projects/{id}

Returns the latest state of the job. Current states:
- `queued`: accepted by the API and placed in Redis.
- `awaiting_provider`: worker validated the request; an AI provider is not configured yet.
- `failed`: worker could not validate/process the request.

## Operational notes

Redis stores job metadata and the queue. The API does not expose provider keys to Android. This initial workflow does not claim that files have been generated: connecting an AI provider, generation stages, artifact storage and download URLs is a later block.
