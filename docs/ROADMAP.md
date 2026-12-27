# Roadmap

1. Foundation — repository, Android shell, API and worker health endpoints, Docker and CI. **Initial scaffold complete.**
2. Design system — brand tokens, navigation and reusable UI states. **Initial Android UI complete; iterative refinement remains.**
3. Accounts and projects — authentication, sessions, ownership and access control. **Development baseline implemented:** PostgreSQL accounts, BCrypt passwords, opaque 30-day sessions, Android Keystore storage, registration/login/logout and owner checks for project status. Email verification, recovery, refresh rotation, project listing is implemented using an owner-scoped Redis index; owner-authorized five-minute artifact URL issuance is implemented; authenticated streaming downloads remain.
4. AI gateway — provider adapters, structured output validation and usage budgets. **Initial OpenAI-compatible gateway and deterministic tests complete; live provider integration and usage metering remain.**
5. DOCX/PDF — canonical document schema, renderer, conversion and validation. **Basic editable DOCX/PDF generation implemented; layout and validation improvements remain.**
6. PPTX — slide schema, templates, images, charts and speaker notes. **Basic editable PPTX generation implemented; richer layouts and charts remain.**
7. XLSX — workbook schema, formulas, sheets and charts. **Basic editable XLSX generation implemented; formula/chart coverage remains.**
8. Research and images — source verification and license-aware image metadata. **Not implemented.**
9. Android integration — create flow, job status, previews, downloads and sharing. **Create/status/download flow and account UI implemented; project library is implemented with loading, empty and error states; project details, bounded text previews, generation-state history, immutable version history, comparison, new-version creation, restoration, an in-app title/summary/report-text editor with provider-independent rebuilds, and protected download-link issuance are implemented; in-app document rendering, rich layout editing, direct slide/sheet editing, sharing and authenticated streaming downloads remain.**
10. ZIP and versioning — artifact manifests and immutable versions. **Basic ZIP bundle and immutable generation versions implemented:** new version jobs, owner-scoped version history, version comparison UI, completed-version restoration and race-safe active-version promotion; richer file-level diffing and persistent database-backed version metadata remain.
11. Billing — Play Billing, server-side verification, credits ledger and refunds. **Not implemented.**
12. Release candidate — security, accessibility, localization and integration tests. **Not ready; deployment and end-to-end validation required.**
