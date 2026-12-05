# Architecture

## Process Topology

```text
Android APK (ai.grokbuild.phone)
  │  HTTP + WebSocket (Bearer token / ?token= / cookie)
  ▼
bridge/server.mjs  (0.0.0.0:8787)
  ├── Static/API routes (bridge/routes.mjs)
  │     ├── /health, /api/sessions (GET/POST), /api/projects, /api/commands
  │     ├── /api/fs, /api/fs/raw, /api/fs/upload, /api/fs/mkdir, /view/*
  │     ├── /api/update/latest, /api/update/apk, /api/update/install (POST, optional fallback)
  │     ├── /api/bridge/restart (POST)
  │     ├── /api/tts (POST), /api/tts/voices (GET)
  │     └── /api/device (POST) ──▶ WebSocket round-trip to Android app (Shizuku)
  │
  └── NDJSON RPC client (bridge/host-client.mjs) ──▶ 127.0.0.1:8788
                                                           ▼
                                                     bridge/host.mjs
                                                           │
                                                           ▼
                                                     bridge/pool.mjs
                                                           │  ACP JSON-RPC 2.0 stdio
                                                           ▼
                                                     grok agent --always-approve [--no-leader|--leader] stdio
```

### Why Bridge (`:8787`) and Host (`:8788`) are split

- **`bridge/host.mjs` (`127.0.0.1:8788`)** owns the running `grok agent stdio` child processes, per-session queues, and pending permission/plan cards.
- **`bridge/server.mjs` (`:8787`)** owns the HTTP/WebSocket edge for the phone.
- This allows restarting or updating `bridge/server.mjs` (`scripts/restart-bridge.ps1`) **without killing active Grok Build sessions**.

## ACP Session Lifecycle

- **Session discovery:** `bridge/sessions.mjs` reads `~/.grok/sessions` metadata and active turn journals, sorting active sessions ahead of idle ones.
- **History replay:** `bridge/history.mjs` coalesces streamed `updates.jsonl` chunks, tool calls, thoughts, and compaction notices into compact phone-friendly chat items.
- **Live streaming:** `bridge/agent.mjs` drives `session/new`, `session/load`, `session/resume`, `session/prompt`, `session/cancel`, `session/set_config_option`, `session/set_model`, and `session/request_permission`, plus optional `x.ai/session/fork` (`bridge/fork.mjs`) and `rewind/to` (`bridge/rewind.mjs`) which auto-hide in the UI if the CLI returns JSON-RPC `-32601`.
- **Context & usage:** `bridge/context.mjs` resolves model context windows and compaction thresholds from `~/.grok/config.toml` and `~/.grok/models_cache.json`. `bridge/usage.mjs` tracks account quota updates.

## File Browser Sandboxing (`bridge/files.mjs`)

- Every `/api/fs`, `/api/fs/raw`, `/api/fs/upload`, `/api/fs/mkdir`, and `/view/*` request is resolved through `resolveUnderRoot(PROJECTS_DIR, target)` (with `PROJECTS_DIR` defaulting to `~/projects` or `GROK_PROJECTS_DIR`).
- Path traversal (`..`), Windows reserved device names, and directory junctions/symlinks escaping `PROJECTS_DIR` are rejected.
- Large binary/archive/video extensions (`.mp4`, `.mkv`, `.webm`, `.avi`, `.mov`, `.zip`, `.7z`, `.exe`, `.dll`, `.apk`) are blocked by `BLOCKED_EXT`, and raw transfers enforce a 64 MiB cap (`RAW_MAX_BYTES = 64 * 1024 * 1024`).

## Native Stdout/Stderr Ordering Helper (`libgrokorder.so`)

- Source: [`app/src/main/cpp/libgrokorder.c`](../app/src/main/cpp/libgrokorder.c)
- Prebuilt arm64 asset: `app/src/main/assets/libgrokorder.so`
- Rebuild script: [`scripts/build-order-lib.ps1`](../scripts/build-order-lib.ps1)

When executing shell commands via Shizuku, stdout and stderr arrive on separate pipes and can otherwise reorder relative to each other. `ShizukuShell.kt` extracts `libgrokorder.so` into cache / `/data/local/tmp/libgrokorder.so` and uses `LD_PRELOAD` to stamp stdout/stderr writes in true chronological order.

## Key Modules

| Path | Responsibility |
|------|----------------|
| `bridge/agent.mjs` | ACP JSON-RPC 2.0 stdio client over `grok agent stdio` |
| `bridge/server.mjs` & `bridge/routes.mjs` | HTTP/WebSocket server, auth, routing |
| `bridge/host.mjs` & `bridge/pool.mjs` | Persistent session host and per-session process pool |
| `bridge/files.mjs` & `bridge/markdown.mjs` | Sandboxed PC file browser, preview renderer, and transfers |
| `bridge/device.mjs` & `bridge/device-sentences.json` | `/api/device` mutex queue, command locks, and user-facing responses |
| `bridge/update.mjs` | OTA APK manifest verification (`latest.json`, SHA-256) |
| `app/src/main/java/ai/grokbuild/phone/AppViewModel.kt` | Android UI state & WebSocket orchestration |
| `app/src/main/java/ai/grokbuild/phone/net/` | Pure Kotlin business logic (host formatting, file links, permissions, plans, queues, folder creation) |
| `app/src/main/java/ai/grokbuild/phone/ui/` | Jetpack Compose screens (`SessionListScreen`, `ChatScreen`, `FilesScreen`, `SettingsScreen`, `MarkdownView`) |
| `app/src/main/java/ai/grokbuild/phone/device/` | On-device Shizuku executor (`Prikaz.kt`) and UI automation (`Ovladani.kt`) |
| `app/src/main/java/ai/grokbuild/phone/update/` | Shizuku shell wrapper (`ShizukuShell.kt`) and in-app OTA installer (`ShizukuUpdate.kt`) |
