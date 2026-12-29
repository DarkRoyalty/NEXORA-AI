# Generation pipeline

## Implemented worker flow

The asynchronous worker currently performs this sequence:

1. Validate the queued project request and requested output formats.
2. If the job is a revision, load the saved source version context from Redis.
3. When the request is research-oriented, retrieve DOI-backed metadata from Crossref.
4. Call the configured OpenAI-compatible provider from the worker using server-side credentials.
5. Reject malformed provider output and validate the structured Office content against the same bounded schema used for edited content.
6. Build a preview and persist the canonical source content and preview in Redis.
7. Render the requested editable DOCX, PPTX, XLSX, PDF and/or ZIP artifacts.
8. Upload generated files to the S3-compatible artifact store.
9. Persist artifact keys and metadata, mark the job completed, and update the current project version.
10. Issue short-lived download URLs on demand through the authenticated API and internal signing endpoint.

The worker does not silently substitute mock AI content. If the provider is not configured, new AI-generation jobs remain in `awaiting_provider`. Edited-content rebuilds can run without an AI provider.

## AI gateway configuration

The gateway is configured only in the worker environment:

- `AI_PROVIDER=openai_compatible`
- `AI_BASE_URL=https://your-provider.example/v1`
- `AI_MODEL=your-model-id`
- `AI_API_KEY` supplied only through the worker's secret environment

The gateway requests JSON-object output. Provider credentials must never be embedded in the Android application, committed to the repository, or returned by API endpoints.

## Remaining production-hardening work

The current worker flow does not yet implement the complete commercial workflow described below. These items remain separate work:

- Pre-generation cost estimates and explicit user confirmation.
- Idempotent job creation and credit reservation/settlement.
- Per-stage actionable error details exposed safely to the client.
- Retry policy and cleanup/refund handling for partially completed jobs.
- A formal artifact manifest and integrity verification across every output format.
- End-to-end tests that exercise the configured provider, queue, Redis metadata, object storage, signed download and Android client together.
- Operational limits, provider usage accounting, observability and alerting.

Do not describe these remaining items as implemented until their code and tests are present.