# Product Specification — NEXORA AI 1.0

NEXORA AI is an AI-powered office and document-generation platform for individuals, education, professionals and businesses.

## Primary workflow
1. User describes a deliverable and selects output formats.
2. System estimates scope, cost and processing limits.
3. User confirms the generation plan.
4. Orchestrator creates a project and asynchronous generation job.
5. Research/content stages produce a structured project model.
6. Dedicated renderers create DOCX/PPTX/XLSX/PDF.
7. Validators inspect output integrity and required content.
8. Bundle service creates ZIP when requested.
9. User previews, downloads, edits or regenerates versions.

## v1 outputs
DOCX, PPTX, PDF, XLSX and ZIP. Office files must be genuine editable OOXML files.

## Guardrails
- Never fabricate references, DOI values, authors or citations.
- Mark unverifiable claims and sources.
- Preserve image source, author/provider and license metadata.
- Users review and approve generated deliverables.
- Do not market academic work as guaranteed submission-ready.
