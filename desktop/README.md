# NEXORA AI Desktop (Local)

Windows 10 x64 local desktop prototype. The desktop client runs without Docker, PostgreSQL, Redis, a remote backend, or a paid AI API.

## Runtime design

- UI: Python 3.11+ / Tkinter (standard library).
- Inference: external `llama-server.exe` from a Vulkan-enabled llama.cpp build.
- Model: local GGUF file (initial target: Qwen3 4B Instruct, Q4_K_M).
- Local endpoint: `http://127.0.0.1:8081/v1/chat/completions`.
- Persistence: SQLite under `%LOCALAPPDATA%\\NexoraAI\\nexora.sqlite3`.
- Settings: `%LOCALAPPDATA%\\NexoraAI\\settings.json`.

The app binds inference to loopback only. It does not expose a LAN or public endpoint. Model files and llama.cpp binaries are not committed to this repository.

## Hardware profile

Target test machine: Ryzen 7 2700X, Radeon RX 580 8 GB, 16 GB RAM. Start with GPU layers set to 0 for a known-good CPU baseline. After verifying that the installed llama.cpp build detects the RX 580 through Vulkan, raise GPU layers gradually (for example 10, 20, then 30) while monitoring system RAM and VRAM. Do not assume all layers fit in VRAM: context/KV cache and Windows also consume memory.

Recommended initial context: 4096 tokens; one generation at a time. Streaming uses the llama.cpp OpenAI-compatible SSE chat-completions endpoint. A stop request closes the local response stream; the partial answer is kept in the chat history.

## Setup

1. Install 64-bit Python 3.11 or newer.
2. Download a Windows Vulkan build of llama.cpp from its official releases and extract it, keeping `llama-server.exe` and its runtime DLLs together.
3. Download a compatible Qwen3 4B Instruct GGUF quantization (Q4_K_M) from a trusted model publisher. Check the model card and license before redistribution.
4. Start `run-local.ps1` from this folder, or run `python nexora_desktop.py`.
5. In Settings, select the path to `llama-server.exe`. Open **Модели → Импортировать GGUF** to add a model to the local library, then activate it. The import is local: the source file is kept and a managed copy is placed under `%LOCALAPPDATA%\\NexoraAI\\models`.
6. Leave GPU layers at 0 for the first test, then test Vulkan offload incrementally.

No API key is required. No account is required. No request leaves the local machine; the client calls only 127.0.0.1. Optional document parsers can be installed with `python -m pip install pypdf python-docx` when PDF/DOCX support is needed. TXT and Markdown need no extra packages.

## Current prototype scope

- Local model process lifecycle.
- Loopback-only OpenAI-compatible chat request.
- SQLite chat/message persistence.
- Basic chat UI and runtime settings.
- Server-sent event token streaming with a stop-generation control.
- Local GGUF model library: import/copy, SHA-256 fingerprint, model switching, and license/source metadata fields (license is not inferred automatically).
- User-managed persistent memory stored in SQLite: add, edit, enable/disable, delete, and inject enabled entries into the local model's system context.
- Local document library: import TXT/MD directly, PDF via optional `pypdf`, DOCX via optional `python-docx`; preview, remove local index, and attach selected document text to the next question (up to 16,000 characters). Original source files are never modified. Scanned PDFs without a text layer are not OCR-processed.
- No cloud sync, user accounts, telemetry, billing, or remote API. Persistent memory is opt-in and managed manually by the user; it is not automatically extracted from conversations.

This is an early prototype, not a signed installer or production release.
