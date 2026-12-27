# Generation pipeline

1. Validate request and entitlement.
2. Estimate model, image, research and rendering cost.
3. Show estimate and obtain user confirmation.
4. Create an idempotent job and reserve credits.
5. Plan document, slide and workbook structure.
6. Retrieve and verify sources when research is enabled.
7. Generate structured content in bounded sections.
8. Run consistency, citation and policy checks.
9. Render requested formats from the canonical project model.
10. Validate OOXML/PDF integrity and required elements.
11. Create ZIP bundle and manifest.
12. Persist artifact metadata and settle the credit ledger.
13. Notify the client.

Failures must produce actionable stage errors and release/refund unused reserved credits according to billing policy.
