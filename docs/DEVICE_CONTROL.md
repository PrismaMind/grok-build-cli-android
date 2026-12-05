# Phone Device Control (`/api/device`)

When the Android app is connected to your PC bridge and **Shizuku** is running on the phone, your PC (or a Grok Build agent running on your PC) can inspect, test, and automate the phone over Tailscale using `scripts/phone-agent.ps1` (which posts to `POST http://127.0.0.1:<port>/api/device`, default port `8787` or the port configured in `bridge/config.json` / `GROK_PHONE_PORT`).

Actions execute sequentially behind a bridge mutex so concurrent agent commands do not collide on the phone.

## Prerequisites

1. PC host and bridge running (`scripts/start.ps1`) with `bridge/token.txt` (or `GROK_PHONE_TOKEN`).
2. Android app connected to the bridge over Tailscale.
3. **Shizuku** running on the phone and permission granted to Grok Build.
4. For screen automation (`elements`, `tap`, `type`, `key`, `gesture`, `wait`), enable **Screen control** in the app's **Settings** screen.

## CLI Usage (`scripts/phone-agent.ps1`)

Requires PowerShell 7 (`pwsh`).

### Check phone & Shizuku status

```powershell
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action status
```

### Run shell commands or scripts

```powershell
# Single command
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action command -Text "dumpsys battery"

# Filter long output (last:N, lines:A:B, or contains:TEXT)
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action command -Text "logcat -d" -Tail 50
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action command -Text "logcat -d" -Part "contains:AndroidRuntime"

# Run a multi-line script file from PC (avoids PowerShell quoting issues)
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action script -Path .\check.sh -Strict
```

### Capture a screenshot

```powershell
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action screenshot
```

Screenshots and truncated command outputs are saved automatically under `~/.grok/phone-agent-output/` (for `command`, `script`, and `download`, you can also specify `-SaveTo <path>`).

### Transfer files between PC and phone

```powershell
# Download from phone to PC
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action download -Path /sdcard/Download/log.txt -SaveTo .\log.txt

# Upload from PC to phone folder
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action upload -Path .\sample.json -Folder /sdcard/Download
```

### Install & launch another APK under test

```powershell
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action install -Path .\my-other-app-debug.apk -Open
```

> **Safety lock:** Installing or uninstalling `ai.grokbuild.phone` itself or `moe.shizuku.privileged.api` is blocked by both `bridge/device.mjs` and the Android app. Update `ai.grokbuild.phone` via the in-app **Settings** OTA flow instead.

### UI Automation (inspect, tap, type, key, gesture, wait)

```powershell
# List interactive UI elements currently on screen
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action elements

# Tap by exact text, resource id, element index, or coordinates/point token
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action tap -Text "Sign in"
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action tap -Id "com.example:id/submit"
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action tap -Index 3
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action tap -Point "540,1200"

# Type into focused or named field (use -Replace to clear first)
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action type -Text "hello" -Field "Search" -Replace

# Navigation keys: Back, Home, Overview, Enter
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action key -Key Back

# Gestures: up, down, left, right, or drag (-Point + -Target)
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action gesture -Gesture up
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action gesture -Gesture drag -Point "500,1600" -Target "500,400"

# Wait for exact text to appear on screen
pwsh -NoProfile -File scripts/phone-agent.ps1 -Action wait -Text "Saved" -TimeoutSeconds 15
```

### Common flags

- `-TimeoutSeconds <n>`: override default per-action timeout (`status` 15 s, UI/screenshot 30 s, `wait` 10 s, `command`/`script` 60 s, transfers/install 300 s).
- `-OnlyInApp <package>`: fail safely if another app is in the foreground.
- `-FullTree`: include non-interactive nodes in `-Action elements`.
- `-IncludeNotificationShade`: allow inspecting or interacting with the notification shade.
