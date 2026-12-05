#Requires -Version 7.0
<#
.SYNOPSIS
    Start both the session host (host.mjs) and the phone bridge (server.mjs).

.DESCRIPTION
    Single entry point for manual or agent startup. Reads settings from
    bridge/config.json (created by scripts/setup.ps1) with environment variable
    overrides. Leaves already-running host/bridge processes untouched.
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\bridge-ctl.ps1"

$Root = Split-Path -Parent $PSScriptRoot
$Bridge = Join-Path $Root 'bridge'
$tokenFile = Join-Path $Bridge 'token.txt'

$token = if ($env:GROK_PHONE_TOKEN) {
    $env:GROK_PHONE_TOKEN.Trim()
} elseif (Test-Path -LiteralPath $tokenFile) {
    (Get-Content -LiteralPath $tokenFile -Raw -Encoding UTF8).Trim()
} else {
    ''
}
if (-not $token) {
    throw "Missing auth token. Run 'pwsh -NoProfile -File scripts/setup.ps1' first (or set GROK_PHONE_TOKEN)."
}

if (-not (Test-Path -LiteralPath (Join-Path $Bridge 'node_modules\ws'))) {
    Push-Location $Bridge
    try {
        npm ci --no-fund --no-audit
        if ($LASTEXITCODE -ne 0) { throw "npm ci failed with exit code $LASTEXITCODE" }
    } finally {
        Pop-Location
    }
}

$cfg = Get-LocalBridgeConfig -Root $Root
$port = [int]$cfg.port
$hostPort = [int]$cfg.hostPort

# Ensure both child processes see explicit values if overridden via env
$env:GROK_PHONE_TOKEN = $token
$env:GROK_PHONE_PORT = "$port"
$env:GROK_PHONE_HOST_PORT = "$hostPort"
$env:GROK_PHONE_HOST = $cfg.host
$env:GROK_PROJECTS_DIR = $cfg.projectsDir

# 1. Start session host if not already listening
$hostPids = @(Get-HostListenerPids -Port $hostPort)
if ($hostPids.Count -eq 0) {
    $hostProc = Start-HostProcess -Root $Root
    Write-Output "HOST_STARTED pid=$($hostProc.Id) port=$hostPort"
    $hostStatus = Wait-HostReady -Root $Root -HostPort $hostPort
    if (-not $hostStatus) {
        Get-Content (Join-Path $Bridge 'host.log'), (Join-Path $Bridge 'host.err.log') -ErrorAction SilentlyContinue | Select-Object -Last 30
        throw "Host failed to become ready on 127.0.0.1:$hostPort"
    }
} else {
    Write-Output "HOST_ALREADY_RUNNING pid=$($hostPids[0]) port=$hostPort"
}

# 2. Start phone bridge if not already listening
$bridgePids = @(Get-BridgeListenerPids -Port $port)
if ($bridgePids.Count -eq 0) {
    $bridgeProc = Start-BridgeProcess -Root $Root
    Write-Output "BRIDGE_STARTED pid=$($bridgeProc.Id) port=$port"
    $health = Wait-BridgeHealth -Port $port
    if (-not $health) {
        Get-Content (Join-Path $Bridge 'bridge.log'), (Join-Path $Bridge 'node.err.log') -ErrorAction SilentlyContinue | Select-Object -Last 30
        throw "Bridge failed health check on 127.0.0.1:$port"
    }
} else {
    $health = Wait-BridgeHealth -Port $port -Tries 8
    Write-Output "BRIDGE_ALREADY_RUNNING pid=$($bridgePids[0]) port=$port"
}

$ts = ''
if (Get-Command tailscale -ErrorAction SilentlyContinue) {
    $ts = (& tailscale ip -6 2>$null | Select-Object -First 1)
    if (-not $ts) { $ts = (& tailscale ip -4 2>$null | Select-Object -First 1) }
}
$ts = if ($ts) { $ts.Trim() } else { '127.0.0.1' }
$urlHost = if ($ts -match ':') { "[$ts]" } else { $ts }

Write-Output "PROJECTS_DIR=$($cfg.projectsDir)"
Write-Output "HEALTH=$health"
Write-Output "PHONE_HOST=$ts"
Write-Output "PHONE_PORT=$port"
Write-Output "PHONE_HTTP=http://${urlHost}:$port"
exit 0
