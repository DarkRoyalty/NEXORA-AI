# Test strategy

- Unit: Kotlin domain and Python rendering helpers.
- Contract: OpenAPI and JSON Schema compatibility.
- Integration: API with PostgreSQL, Redis and object storage.
- Artifact: independently open DOCX/PPTX/XLSX; inspect PDF pages/text; verify ZIP manifests and checksums.
- Security: authorization boundaries, malicious uploads, prompt injection in source documents, rate limits and idempotent billing.
- Android: navigation, state restoration, upload/download and error handling.
