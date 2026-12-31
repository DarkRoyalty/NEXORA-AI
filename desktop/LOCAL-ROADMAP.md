# Local desktop implementation checklist

## Prototype foundation
- [x] Windows-only local desktop entry point (Python/Tkinter).
- [x] llama.cpp server process management.
- [x] Loopback-only binding (127.0.0.1).
- [x] SQLite persistence for chats and messages.
- [x] Configurable model/server paths, context, GPU layers and output length.
- [ ] Verify on the target RX 580 driver and Vulkan runtime.
- [x] Add local GGUF import/library UX, model switching, SHA-256 fingerprint and license/source metadata display.
- [ ] Add trusted-source model downloads with explicit model-card/license review.
- [x] Add streaming token output and cancellation.
- [x] Add local document extraction and per-question file context for TXT/MD; optional PDF/DOCX parsers, local preview and index removal.
- [ ] Add OCR for scanned PDFs and richer document chunking/retrieval.
- [x] Add local persistent memory with user-managed add/edit/enable/disable/delete controls.
- [ ] Add prompt presets and editable system instructions.
- [ ] Add export/import of conversations.
- [ ] Package as a signed Windows installer.

## Target hardware defaults
- CPU: Ryzen 7 2700X.
- GPU: Radeon RX 580 8 GB.
- RAM: 16 GB.
- Initial context: 4096.
- Initial GPU layers: 0 (CPU baseline); Vulkan offload is opt-in and must be benchmarked.
- One active generation at a time.
