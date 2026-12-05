# AGENTS.md

Operational guide for AI coding agents (Grok Build CLI, Antigravity, Claude Code, Codex, Cursor, etc.) setting up, running, or modifying **grok-build-cli-android**.

This project was built end-to-end with AI coding agents and is structured so an agent can handle first-time setup, builds, tests, and customizations directly on the user's PC.

## First-Time Setup & Startup

All scripts in `scripts/` require **PowerShell 7 (`pwsh`)** (`#Requires -Version 7.0`).

1. **Bootstrap configuration, token, dependencies, and services** (ask the user which projects folder they want, or default to `~/projects`):
   ```powershell
   pwsh -NoProfile -File scripts/setup.ps1 `
     -ProjectsDir "$env:USERPROFILE\projects" `
     -WriteLocalProperties `
     -Start `
     -NonInteractive
   ```
   Add `-InstallAutostart` if the user wants Windows Task Scheduler logon autostart (`GrokBuildPhoneHost` + `GrokBuildPhoneBridge`).
2. **Start or stop both Host (`127.0.0.1:8788`) and Bridge (`0.0.0.0:8787`) anytime:**
   ```powershell
   pwsh -NoProfile -File scripts/start.ps1
   pwsh -NoProfile -File scripts/stop.ps1
   ```
   Configuration precedence is `env var > bridge/config.json > default` (`bridge/local-config.mjs`). `setup.ps1 -WriteLocalProperties` also auto-detects and writes `sdk.dir` to `local.properties` for Gradle builds.
3. **Restart the bridge after editing `bridge/`** without dropping active sessions owned by `bridge/host.mjs`:
   ```powershell
   pwsh -NoProfile -File scripts/restart-bridge.ps1
   ```

## Build & Verification

- **Bridge unit tests (33 files):**
  ```powershell
  Set-Location bridge
  npm test
  ```
- **Prebuilt APK alternative:** If the user only wants to run the app without installing Android Studio / Android SDK, they can download the prebuilt APK from GitHub Releases and configure host/port/token in the app's **Settings** screen; only PC setup (`scripts/setup.ps1` + `scripts/start.ps1`) is required locally.
- **Android unit tests + debug APK build** (set `JAVA_HOME` to JDK 17+, e.g. Android Studio's JBR; ensure `sdk.dir` is in `local.properties` or `ANDROID_HOME` is set):
  ```powershell
  $env:JAVA_HOME = 'C:\Program Files\Android\Android Studio\jbr'
  .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
  ```
- **Publish in-app OTA APK drop** (`dist/phone-update/latest.json` + `.apk`, served at `GET /api/update/latest` with Bearer auth, installed from phone **Settings** via Shizuku):
  ```powershell
  pwsh -NoProfile -File scripts/publish-phone-update.ps1
  ```
- **Live WebSocket smoke test** (spends 1 minimal Grok prompt):
  ```powershell
  node bridge/smoke-ws.mjs
  ```

## Phone Automation (`/api/device`)

When the Android app is connected and Shizuku is running on the phone, inspect or drive the device via:

```powershell
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action status
```

See [docs/DEVICE_CONTROL.md](docs/DEVICE_CONTROL.md) for all actions (`command`, `script`, `screenshot`, `download`, `upload`, `install`, `elements`, `tap`, `type`, `key`, `gesture`, `wait`).

- Actions run sequentially behind a bridge mutex.
- For multi-line shell commands or complex quoting, write a `.sh` file and pass `-Action script -Path <file>`.
- A built-in safety lock blocks installing/uninstalling `ai.grokbuild.phone` and `moe.shizuku.privileged.api` through `/api/device`; update `ai.grokbuild.phone` via the in-app OTA drop (`scripts/publish-phone-update.ps1`) or USB `adb`.

## Repository Layout & Rules

- `bridge/` — Node.js HTTP/WS bridge (`server.mjs`), persistent session host (`host.mjs`), ACP client (`agent.mjs`), local config (`local-config.mjs`), sandboxed files (`files.mjs`), device queue (`device.mjs`), OTA (`update.mjs`), and `*.test.mjs`.
- `app/src/main/java/ai/grokbuild/phone/` — Jetpack Compose UI (`ui/`), pure Kotlin domain logic (`net/`), Shizuku device executor (`device/`), OTA installer (`update/`), and TTS (`tts/`).
- **Wire compatibility:** Keep internal `/api/device` JSON wire keys between `bridge/device.mjs` and `app/.../device/` in sync when modifying device commands.
- **Never commit:** `bridge/token.txt`, `bridge/config.json`, `local.properties`, `*.keystore`, `*.jks`, `*.apk`, `dist/`, `app/build/`, or runtime logs (`bridge/*.log`, `bridge/bridge.jsonl`).
