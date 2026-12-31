# Local desktop implementation checklist

## Prototype foundation
- [x] Windows-only local desktop entry point (Python/Tkinter).
- [x] llama.cpp server process management.
- [x] Loopback-only binding (127.0.0.1).
- [x] SQLite persistence for chats and messages.
- [x] Configurable model/server paths, context, GPU layers and output length.
- [ ] Verify on the target RX 580 driver and Vulkan runtime.
- [ ] Add robust model download/import UX and model metadata/license display.
- [x] Add streaming token output and cancellation.
- [ ] Add document extraction and local file analysis.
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
