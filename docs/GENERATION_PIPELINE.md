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
8. Upload generated files to the S3-compatible artifact store; verify each stored object's byte length and streamed SHA-256 digest against the local file.
9. Build a versioned artifact manifest containing each file's storage key, byte size, MIME type and SHA-256 digest; persist it with the artifact metadata.
10. Mark the job completed and update the current project version only after metadata is committed.
11. On each download request, load the matching manifest entry, ask the worker to re-read the stored object, verify its byte length and streamed SHA-256 against the manifest, and only then issue a short-lived URL through the internal signing endpoint.

The Redis list queue uses a pending list and a processing list. A worker atomically moves a message into processing before handling it, acknowledges it only after a terminal outcome is persisted, and requeues messages left in processing when the worker starts again. Completed jobs are skipped if a duplicate delivery is encountered. This recovery currently assumes one worker consumer; scale-out must use Redis Streams consumer groups with pending-entry claiming rather than having replicas reclaim one another's in-flight messages.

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
- Credit reservation/settlement and cost confirmation remain future work. API job creation and project-version creation now support request-level idempotency through the `Idempotency-Key` header. Keys are scoped to the authenticated user and operation, bound to a normalized request fingerprint, and retained for 24 hours. Reusing a key with the same payload returns the original job; reusing it with a different payload returns HTTP 409. Redis Lua scripts atomically persist the job/version metadata, enqueue the worker message and save the idempotency mapping. The Android `ProjectApi` generates one UUID per create action, sends it in the header, and reuses it for one automatic retry after a transport-level I/O failure. Other clients should likewise reuse the same key when retrying a request; without the header, each request is treated as new.
- Per-stage actionable error details exposed safely to the client.
- Retry policy and cleanup/refund handling for partially completed jobs.
- Periodic storage audits remain future work. Upload-time and download-time verification now check remote byte length and streamed SHA-256 against the generated manifest.
- End-to-end tests that exercise the configured provider, queue, Redis metadata, object storage, signed download and Android client together.
- Operational limits, provider usage accounting, observability and alerting.

Do not describe these remaining items as implemented until their code and tests are present.