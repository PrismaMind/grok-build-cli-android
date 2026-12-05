# Grok Build CLI — Android Remote Workbench

A native Android (Jetpack Compose) client and Node.js PC bridge for **[Grok Build CLI](https://grok.com)** (`grok agent stdio`) over **Tailscale**. No Termux, no remote desktop, no Linux VM on the phone.

> **Built with AI coding agents — and designed to be run and extended by one.**
> This entire project (Android Jetpack Compose app, Node.js ACP bridge, Shizuku device controller, tests, and scripts) was built with AI coding agents. You don't have to wire everything up by hand: clone the repo, open it in **Grok Build CLI** (or any coding agent on your PC), and ask the agent to configure your projects folder, start the host & bridge, build/install the APK, or customize features for your own workflow. See [`AGENTS.md`](AGENTS.md) for the agent operating guide.

```text
Android phone (Wi-Fi / 5G)
  └── Tailscale (WireGuard) ──▶ PC Bridge (:8787) ──▶ Host (:8788) ──▶ grok agent stdio (ACP)
                                       │                                    │
                                       ├── /api/fs      (PC file browser)   └── ~/.grok/sessions
                                       └── /api/device  (Phone control via Shizuku)
```

## Why not just SSH or a remote terminal?

Instead of a one-way mobile terminal, this app combines three workflows in a single native Android workbench:

1. **Phone → PC (`grok agent stdio` over ACP):** Browse, create, and resume Grok Build sessions (plus optional fork/rewind when supported by the connected CLI); stream responses with folded tool runs; approve permission and plan cards; queue follow-up prompts; monitor context-window usage; listen via Android or Grok TTS; and self-update the APK over HTTP.
2. **PC Agent → Phone (`/api/device` via Shizuku):** Let your Grok Build agent on the PC inspect UI trees, tap/type/swipe, capture screenshots, run shell commands/scripts, read logcat, and install/test *other* Android apps on your physical phone over Tailscale (even on 5G, without USB or wireless ADB).
3. **Built-in PC File Browser & Two-Way Transfer (`/api/fs`):** Browse project directories under `GROK_PROJECTS_DIR`, preview Markdown/HTML/images directly on the phone, create folders, and upload/download files between phone and PC without leaving the app.

## Screenshots

| Live Chat (`grok-4.7`) | PC File Browser | Built-in Markdown Preview |
| :---: | :---: | :---: |
| ![Live Chat](docs/screenshots/chat.png) | ![PC File Browser](docs/screenshots/files.png) | ![Markdown Preview](docs/screenshots/preview.png) |

## Requirements

- **PC (Windows):**
  - Authenticated [Grok Build CLI](https://grok.com) (`grok` binary in `~/.grok/bin` or `GROK_BIN`; verified on `grok 1.0.77`)
  - Node.js (tested on `v24.14.1`; uses ESM, built-in `fetch`, and `node:test`)
  - PowerShell 7 (`pwsh`) for Windows helper scripts (`scripts/*.ps1`) and Task Scheduler autostart
  - Optional (only if building the APK from source instead of using [GitHub Releases](https://github.com/PrismaMind/grok-build-cli-android/releases)): JDK 17+ & Android SDK (AGP `9.1.1`, Gradle `9.3.1`, JVM target `17`; tested with Android Studio JBR / OpenJDK `25.0.4` on Windows 11)
  - [Tailscale](https://tailscale.com) running on both PC and phone
- **Android phone:**
  - Configured with `compileSdk = 36`, `targetSdk = 36`, `minSdk = 26`; tested on **Pixel 10 Pro (arm64, Android 17 and 18)** (older API levels down to 26 are configured in Gradle but not verified; the bundled `libgrokorder.so` helper is `arm64-v8a` only)
  - Tailscale connected to the same tailnet
  - Optional: [Shizuku](https://shizuku.rikka.app/) (or Shizuku-Next, `moe.shizuku.privileged.api`) for `/api/device` automation and in-app OTA APK self-updates

## Quick Start

### Option A — Let your AI coding agent set it up

Open this repository in Grok Build CLI (or another coding agent on your PC) and ask:

> *"Read `AGENTS.md`, run `scripts/setup.ps1` with my projects folder `C:\path\to\projects`, start the host and bridge, and build the Android debug APK."*

The agent can also customize the UI, add slash commands, adjust bridge defaults, run the test suites, and publish OTA updates for you.

### Option B — Manual setup (2 commands)

### 1. First-run setup (interactive or agent-friendly)

Run the bootstrap script on your PC to pick your projects folder, configure ports, generate an auth token (`bridge/token.txt`), install Node dependencies, and optionally populate `local.properties` or Windows logon autostart:

```powershell
pwsh -NoProfile -File scripts/setup.ps1
```

Or run non-interactively (e.g. from a coding agent):

```powershell
pwsh -NoProfile -File scripts/setup.ps1 `
  -ProjectsDir "$env:USERPROFILE\projects" `
  -WriteLocalProperties `
  -Start `
  -NonInteractive
```

This writes your local settings to `bridge/config.json` (gitignored), which both the session host and bridge read automatically — whether started manually or via Task Scheduler.

### 2. Start or stop Host + Bridge anytime

```powershell
pwsh -NoProfile -File scripts/start.ps1
pwsh -NoProfile -File scripts/stop.ps1
```

`scripts/start.ps1` ensures both `bridge/host.mjs` (`127.0.0.1:8788`) and `bridge/server.mjs` (`0.0.0.0:8787`) are running and passes a live health check.

*(Optional: register Windows logon autostart so Host + Bridge start automatically after reboot with `scripts/install-host-autostart.ps1` and `scripts/install-bridge-autostart.ps1`, or answer yes during `scripts/setup.ps1`.)*

### 3. Install the Android APK

#### Option 1 — Download prebuilt APK (no Android SDK required)

Download the latest universal APK from **[GitHub Releases](https://github.com/PrismaMind/grok-build-cli-android/releases/latest)** (`grok-build-cli-android-<version>-debug.apk`), verify its checksum against `SHA256SUMS.txt` if desired, and install it on your Android phone.

> **Signing note:** Prebuilt APKs on GitHub Releases are debug-signed for sideloading and contain empty host/token defaults (`DEFAULT_HOST = ""`, `DEFAULT_TOKEN = ""`). If you later switch to an APK built on your own PC, uninstall the release APK first because Android requires matching signatures for upgrades.

#### Option 2 — Build from source

If you enabled `local.properties` during `setup.ps1`, your Tailscale host, port, token, and Android SDK path (`sdk.dir`) are written automatically for debug builds. Otherwise set `ANDROID_HOME` (or `sdk.dir` in `local.properties`) and enter host/port/token in the app's **Settings** screen.

Build the debug APK (from PowerShell):

```powershell
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat :app:assembleDebug
```

Install over USB (`adb install -r app\build\outputs\apk\debug\app-debug.apk`) or publish an in-app OTA drop:

```powershell
pwsh -NoProfile -File scripts/publish-phone-update.ps1
```

Open the app, go to **Settings**, verify your PC's Tailscale IPv6/IPv4/MagicDNS host, port (`8787`), and token (from `bridge/token.txt`), and tap **Save & connect**.

## Configuration Reference

Precedence for PC bridge & host settings: **environment variable > `bridge/config.json` > default**.

### PC Bridge & Host settings (`bridge/config.json` / env vars)

| Env variable | `bridge/config.json` key | Default | Purpose |
|--------------|--------------------------|---------|---------|
| `GROK_PHONE_TOKEN` | *(file: `bridge/token.txt`)* | — | Shared Bearer / query / cookie auth token (required) |
| `GROK_PROJECTS_DIR` | `projectsDir` | `~/projects` | Sandboxed root for `/api/fs` file browser, uploads, and mkdir |
| `GROK_PHONE_PORT` | `port` | `8787` | Bridge HTTP + WebSocket port |
| `GROK_PHONE_HOST_PORT` | `hostPort` | `8788` | Localhost NDJSON RPC port for `bridge/host.mjs` |
| `GROK_PHONE_HOST` | `host` | `0.0.0.0` | Bridge bind address |
| `GROK_HOME` | `grokHome` | `~/.grok` | Grok CLI home directory (`sessions/`, `config.toml`, `auth.json`) |
| `GROK_BIN` | `grokBin` | `~/.grok/bin/grok(.exe)` | Path to the `grok` CLI binary |
| `GROK_TTS_LANG` | `ttsLang` | `en` | Language code for optional server-side TTS endpoint |
| `GROK_PHONE_UPDATE_DIR` | — | `dist/phone-update` | Directory holding `latest.json` and OTA `.apk` |
| `GROK_PHONE_UPDATE_INSTALL_PS1` | — | *(unset)* | Optional custom ADB install fallback script when Shizuku is unavailable |

### Android build properties (`local.properties` or env)

| `local.properties` key | Env fallback | Default |
|------------------------|--------------|---------|
| `grok.bridge.host` | `GROK_BRIDGE_HOST` | `""` |
| `grok.bridge.port` | `GROK_BRIDGE_PORT` | `8787` |
| `grok.bridge.token` | `GROK_BRIDGE_TOKEN` | reads `bridge/token.txt` if present, else `""` |

## Tests

```powershell
# PC bridge unit tests (33 test files)
Set-Location bridge
npm test

# Android unit tests + debug APK build (from repo root)
$env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

## Security Notes

- **Tailscale only — never expose `:8787` to the public internet.** The Android app uses cleartext HTTP/WebSocket inside your private WireGuard-encrypted Tailscale tailnet (`network_security_config.xml`). Do not port-forward `:8787` on a public router.
- **Keep your token private.** Never commit `bridge/token.txt` or `local.properties`.
- **Shizuku `/api/device` scope.** Enabling device control lets your PC bridge run `shell`-level commands and UI actions on the phone over the authenticated WebSocket. A built-in package lock blocks installing or uninstalling `ai.grokbuild.phone` and `moe.shizuku.privileged.api` through `/api/device`.
- **Bundled native helper (`libgrokorder.so`).** `app/src/main/assets/libgrokorder.so` is a tiny arm64 C library compiled from [`app/src/main/cpp/libgrokorder.c`](app/src/main/cpp/libgrokorder.c) via [`scripts/build-order-lib.ps1`](scripts/build-order-lib.ps1) to preserve interleaved stdout/stderr order when running Shizuku shell commands. You can audit the C source and rebuild it yourself with Android NDK.

## Documentation

- [Agent Operating Guide (`AGENTS.md`)](AGENTS.md) — setup, build, test, and customization instructions for AI coding agents
- [Architecture Overview](docs/ARCHITECTURE.md) — bridge/host separation, ACP session lifecycle, file sandboxing, and native helper
- [Phone Device Control (`/api/device`)](docs/DEVICE_CONTROL.md) — driving the phone and testing Android apps from your PC via `scripts/phone-agent.ps1`

## License

[MIT](LICENSE)
