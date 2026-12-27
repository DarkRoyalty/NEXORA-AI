# NEXORA AI — Android Design System

## Visual direction

Premium dark workspace: graphite surfaces, restrained violet light, subtle borders and high-contrast typography. The interface should feel like a focused office product rather than a chat client.

## Color tokens

| Token | Value | Purpose |
|---|---|---|
| Canvas | #0D0B13 | App background |
| Panel | #171320 | Cards and input surfaces |
| Panel Raised | #211A2D | Elevated cards and controls |
| Accent | #B58AFF | Primary action |
| Accent Bright | #D1B5FF | Highlight and selected states |
| Text Primary | #F7F2FF | Main text |
| Text Muted | #AAA1B8 | Supporting text |
| Stroke | #393047 | Borders and separators |

## Navigation

- Home — product overview, AI Office formats and recent projects.
- Projects — user's project workspace.
- Templates — reusable starting structures.
- Profile — account placeholder and language selection.

The create-project flow is opened from Home or Templates and offers DOCX, PPTX, XLSX, PDF and ZIP output selections.

## Interaction and product truth

- Russian and English are available in the initial shell; language selection is available from the header and Profile.
- Project brief and output-format selection are local UI state only.
- The current "Prepare project plan" action is explicitly a prototype interaction. It does not submit data to the backend or claim that a document has been generated.
- Real generation, authentication, persistence, billing and file previews must be connected in later implementation blocks.

## Component rules

- Use rounded cards with a restrained 1dp border.
- Keep primary actions visually distinct and full-width on narrow screens.
- Use muted secondary text and avoid pure black/white surfaces.
- Keep all generated office formats editable; previews must not replace the original downloadable files.
