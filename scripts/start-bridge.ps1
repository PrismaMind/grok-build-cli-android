#Requires -Version 7.0
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\bridge-ctl.ps1"

# A phone session is a grok.exe under this node. Killing that tree from
# inside it stops the script before Start-Process. Hand the work to Task
# Scheduler and return; the replacement reads server.mjs from disk.
if (Test-DescendedFromBridge) {
    & "$PSScriptRoot\restart-bridge.ps1"
    exit $LASTEXITCODE
}

$Root = Split-Path -Parent $PSScriptRoot
$Bridge = Join-Path $Root 'bridge'
$tokenFile = Join-Path $Bridge 'token.txt'
if (-not (Test-Path $tokenFile)) { throw "missing $tokenFile" }

Push-Location $Bridge
try {
    if (-not (Test-Path (Join-Path $Bridge 'node_modules\ws'))) {
        npm install --no-fund --no-audit
    }
} finally {
    Pop-Location
}

$cfg = Get-LocalBridgeConfig -Root $Root
$env:GROK_PHONE_TOKEN = (Get-Content $tokenFile -Raw).Trim()
$env:GROK_PHONE_PORT = "$($cfg.port)"
$env:GROK_PHONE_HOST = $cfg.host
$env:GROK_PHONE_HOST_PORT = "$($cfg.hostPort)"
$env:GROK_PROJECTS_DIR = $cfg.projectsDir

# Get-NetTCPConnection hangs for minutes on this PC. netstat -ano does not.
# Drop the previous listener and only the grok.exe children it spawned.
# A desktop TUI is not a child of this node process and stays up.
$port = [int]$env:GROK_PHONE_PORT
if (@(Get-BridgeListenerPids -Port $port).Count -gt 0) {
    & "$PSScriptRoot\restart-bridge.ps1"
    exit $LASTEXITCODE
}
Stop-BridgeListener -Port $port | Out-Null
if (-not (Wait-PortFree -Port $port)) { throw "port $port still listening" }

$started = Start-BridgeProcess -Root $Root
Write-Output "BRIDGE_PID=$($started.Id)"

$health = Wait-BridgeHealth -Port $port
if (-not $health) {
    $log = Join-Path $Bridge 'bridge.log'
    $err = Join-Path $Bridge 'node.err.log'
    Get-Content $log -ErrorAction SilentlyContinue | Select-Object -Last 40
    Get-Content $err -ErrorAction SilentlyContinue | Select-Object -Last 40
    Write-Output 'HEALTH_FAIL'
    exit 1
}
Write-Output "HEALTH $health"

$ts = ''
if (Get-Command tailscale -ErrorAction SilentlyContinue) {
    $ts = (& tailscale ip -6 2>$null | Select-Object -First 1)
    if (-not $ts) { $ts = (& tailscale ip -4 2>$null | Select-Object -First 1) }
}
$ts = if ($ts) { $ts.Trim() } else { '127.0.0.1' }
$urlHost = if ($ts -match ':') { "[$ts]" } else { $ts }
$token = $env:GROK_PHONE_TOKEN
Write-Output "PHONE_HTTP=http://${urlHost}:$($env:GROK_PHONE_PORT)"
Write-Output "PHONE_WS=ws://${urlHost}:$($env:GROK_PHONE_PORT)/ws?token=$token"
exit 0
