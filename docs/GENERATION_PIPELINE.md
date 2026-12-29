# Generation pipeline

## Implemented worker flow

The asynchronous worker currently performs this sequence:

1. Validate the queued project request and requested output formats.
2. If the job is a revision, load the saved source version context from Redis.
3. When the request is research-oriented, retrieve DOI-backed metadata from Crossref.
4. Enforce the worker-side prompt character ceiling (AI_MAX_PROMPT_CHARS, default 180,000; accepted configuration range 10,000–500,000) and output-token ceiling (AI_MAX_OUTPUT_TOKENS, default 8,192; accepted configuration range 256–32,768), then call the configured OpenAI-compatible provider from the worker using server-side credentials.
5. Reject malformed provider output and validate the structured Office content against the same bounded schema used for edited content.
6. Build a preview and persist the canonical source content and preview in Redis.
7. Render the requested editable DOCX, PPTX, XLSX, PDF and/or ZIP artifacts.
8. Upload generated files to the S3-compatible artifact store; verify each stored object's byte length and streamed SHA-256 digest against the local file.
9. Build a versioned artifact manifest containing each file's storage key, byte size, MIME type and SHA-256 digest; persist it with the artifact metadata.
10. Mark the job completed and update the current project version only after metadata is committed.
11. On each download request, load the matching manifest entry, ask the worker to re-read the stored object, verify its byte length and streamed SHA-256 against the manifest, and only then issue a short-lived URL through the internal signing endpoint.

The Redis list queue uses a pending list and a processing list. A worker atomically moves a message into processing before handling it, acknowledges it only after a terminal outcome is persisted, and requeues messages left in processing when the worker starts again. Completed jobs are skipped if a duplicate delivery is encountered. This recovery currently assumes one worker consumer; scale-out must use Redis Streams consumer groups with pending-entry claiming rather than having replicas reclaim one another's in-flight messages.

Docker Compose explicitly passes the prompt ceiling, output-token ceiling, selected output-token parameter and HTTP timeout into the worker container; the Backend Stack workflow asserts those values are present at runtime. The worker does not silently substitute mock AI content. If the provider is not configured, new AI-generation jobs remain in `awaiting_provider`. Edited-content rebuilds can run without an AI provider.

## Retry and failure behavior

Transient network/provider timeouts, provider HTTP 408/425/429/5xx responses, Redis connectivity errors, and transient S3 failures are retried up to three total attempts. Retry delivery is scheduled with a bounded 2-second then 4-second delay; the current single worker pauses during that short backoff. A Redis Lua script atomically removes the current processing delivery, queues the next attempt, and records the retry state so a crash cannot lose the job between acknowledgement and requeue.

Permanent request/provider validation errors and non-retryable provider or storage rejections fail without retry. The worker stores a safe `errorCode`, attempt count, and user-facing message; raw exception text, provider response bodies, credentials, and internal endpoints are not exposed. The authenticated project-status response exposes the error code and attempt count, and history retains the retry/failure event. On terminal failure, any artifact objects already recorded for that job are deleted and their manifest metadata is cleared. Already-terminal deliveries are acknowledged safely after recovery. An authenticated `GET /internal/metrics` endpoint reports pending/processing queue depth, completed/failed/retried totals, bounded error-code counters, and the configured maximum attempts. It requires the worker's internal token and does not expose prompts, project identifiers, provider responses, or secrets.

## AI gateway configuration

The gateway is configured only in the worker environment:

- `AI_PROVIDER=openai_compatible`
- `AI_BASE_URL=https://your-provider.example/v1`
- `AI_MODEL=your-model-id`
- `AI_API_KEY` supplied only through the worker's secret environment
- `AI_MAX_OUTPUT_TOKENS=8192`
- `AI_OUTPUT_TOKEN_PARAMETER=max_tokens` (or `max_completion_tokens` when required by the configured provider)
- `AI_TIMEOUT_SECONDS=90`

The gateway requests JSON-object output and sends the configured output-token ceiling using the field selected by `AI_OUTPUT_TOKEN_PARAMETER` (`max_tokens` by default, or `max_completion_tokens` for providers that require that variant). This is an explicit operator setting; the worker does not guess capabilities from model names or silently retry without a cap. Providers that reject the selected field surface a provider error. When a provider reports a truncation finish reason (`length`, `max_tokens`, or `max_output_tokens`), the worker rejects the incomplete response with the safe `provider_output_limit_reached` error instead of validating or saving partial JSON. The output usage reported by the provider is still recorded for that failed attempt when available. `AI_TIMEOUT_SECONDS` controls the HTTP timeout (default 90; accepted range 10–300). The token ceiling bounds requested completion tokens, not monetary spend, and does not guarantee a provider will honor it. The API already applies request rate limits to project creation (10/minute per client IP), version creation (5/minute per client IP), and research search (20/minute per authenticated user); these limits are distinct from billing or credit controls. The worker remains a single consumer, so concurrent generation throughput is intentionally constrained. The worker stores provider-reported token usage only when the response includes valid usage fields (prompt_tokens/input_tokens, completion_tokens/output_tokens, and/or total_tokens). Missing usage is explicitly recorded as unavailable; it is never estimated from character counts. Usage is accumulated atomically per job across provider retries, while aggregate reported token counters are included in the internal metrics endpoint. No monetary cost is calculated because provider/model pricing is not configured as trusted data. Provider credentials must never be embedded in the Android application, committed to the repository, or returned by API endpoints.

## Remaining production-hardening work

The current worker flow does not yet implement the complete commercial workflow described below. These items remain separate work:

- Pre-generation cost estimates and explicit user confirmation.
- Credit reservation/settlement and cost confirmation remain future work. API job creation and project-version creation now support request-level idempotency through the `Idempotency-Key` header. Keys are scoped to the authenticated user and operation, bound to a normalized request fingerprint, and retained for 24 hours. Reusing a key with the same payload returns the original job; reusing it with a different payload returns HTTP 409. Redis Lua scripts atomically persist the job/version metadata, enqueue the worker message and save the idempotency mapping. The Android `ProjectApi` generates one UUID per create action, sends it in the header, and reuses it for one automatic retry after a transport-level I/O failure. Other clients should likewise reuse the same key when retrying a request; without the header, each request is treated as new.
- Stage-specific UI guidance and operator diagnostics beyond the safe status/error codes and retry history now exposed by the API.
- Credit reservation, settlement and refunds remain future work because no credit ledger is implemented yet.
- Periodic storage audits remain future work. Upload-time and download-time verification now check remote byte length and streamed SHA-256 against the generated manifest.
- A deterministic worker pipeline test exercises an OpenAI-compatible mock HTTP response through provider parsing, schema validation, real DOCX rendering, upload handoff, provider-usage persistence and SHA-256 manifest creation. Backend Stack CI also submits an edited-content version through the API, waits for the real Redis queue worker to render and upload a DOCX to SeaweedFS, obtains the authenticated API's manifest-verified signed URL, downloads the object, and independently downloads it through the owner-authenticated streaming API route. The test compares both byte streams and checks the DOCX contents; separate integration assertions verify rejection after stored-object corruption. A live external-provider-to-production-Android download test remains future work.
- The version-creation Redis Lua transaction preserves the serialized queued JSON instead of decoding and re-encoding it with Redis `cjson`. This matters because empty JSON arrays can be re-encoded as objects; the live stack fixture deliberately includes empty `slides`, `sheets` and `tables` arrays and confirms the worker completes a real DOCX generation and download.
- Provider token usage capture and aggregate counters are implemented when the provider returns usage metadata; character-based token estimates and monetary estimates are intentionally not fabricated.
- Operator-configurable prompt-size and requested output-token ceilings are implemented, including explicit selection between the two common OpenAI-compatible output-token parameter names and a bounded request timeout. The output-token setting is a request cap; provider-specific capability verification and price-based spend guardrails still require explicit provider capability/pricing configuration.
- End-to-end tests that exercise the configured provider, queue, Redis metadata, object storage, signed download and Android client together.
- Operational alerting and a durable billing/usage ledger remain future work.

Do not describe these remaining items as implemented until their code and tests are present.

Provider-reported usage is attached to the specific generation job/version. The authenticated project-version list includes `usageAvailable` and `providerUsage` for each version, and terminal generation-history events (`completed` or `failed`) carry the same job-scoped usage metadata. The Android client displays these values beside the matching version and terminal history event; it does not copy usage from the currently selected version onto older or unrelated entries. Older records and providers that omit usage remain explicitly unavailable.
