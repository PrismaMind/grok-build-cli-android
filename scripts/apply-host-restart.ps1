#Requires -Version 7.0
# Replace the host on 127.0.0.1:8788. Do not touch the bridge on 8787.
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\bridge-ctl.ps1"

$Root = Split-Path -Parent $PSScriptRoot
$BridgeDir = Join-Path $Root 'bridge'
$RequestPath = Join-Path $BridgeDir 'host-restart.request.json'
$ResultPath = Join-Path $BridgeDir 'host-restart.result.json'
$StepScript = Join-Path $BridgeDir 'host-restart-step.mjs'
$StatusScript = Join-Path $BridgeDir 'host-status.mjs'
$startedAt = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
$readyAt = $null
$deadline = (Get-Date).AddHours(23)
$step = $null

function Write-HostResult($Fields) {
    $Fields | ConvertTo-Json -Compress | Set-Content -LiteralPath $ResultPath -Encoding utf8
}

while ((Get-Date) -lt $deadline) {
    $pending = Test-Path -LiteralPath $RequestPath
    if (-not $pending) {
        Write-HostResult @{ ok = $false; phase = 'cancelled'; at = (Get-Date).ToString('o') }
        exit 0
    }
    $force = $false
    try {
        $req = Get-Content -LiteralPath $RequestPath -Raw | ConvertFrom-Json
        $force = [bool]$req.force
    } catch {
        $force = $false
    }
    $busyCount = $null
    $healthUp = $false
    try {
        $raw = & node $StatusScript
        if ($LASTEXITCODE -eq 0 -and $raw) {
            $status = $raw | ConvertFrom-Json
            $busyCount = $status.busyCount
            $healthUp = $true
        }
    } catch {
        $healthUp = $false
    }
    $portFree = @(Get-HostListenerPids -Port 8788).Count -eq 0
    $payload = @{
        pending = $true
        force = $force
        busyCount = $busyCount
        healthUp = $healthUp
        portFree = [bool]$portFree
        readyAt = $readyAt
        now = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        startedAt = $startedAt
    }
    $tmp = Join-Path $env:TEMP "grok-host-step-$PID.json"
    [System.IO.File]::WriteAllText($tmp, ($payload | ConvertTo-Json -Compress))
    try {
        $out = & node $StepScript $tmp
        $step = $out | ConvertFrom-Json
    } finally {
        Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue
    }
    if ($null -ne $step.readyAt) { $readyAt = $step.readyAt } else { $readyAt = $null }
    if ($step.action -eq 'cancel') {
        Write-HostResult @{ ok = $false; phase = 'cancelled'; at = (Get-Date).ToString('o') }
        exit 0
    }
    if ($step.action -eq 'replace') { break }
    Write-HostResult @{ ok = $false; phase = 'waiting'; busyCount = $busyCount; at = (Get-Date).ToString('o') }
    Start-Sleep -Seconds 2
}

if ($null -eq $step -or $step.action -ne 'replace') {
    Write-HostResult @{ ok = $false; phase = 'waiting'; error = 'waiter ended before ready'; at = (Get-Date).ToString('o') }
    exit 0
}

Stop-HostListener -Port 8788 | Out-Null
Start-ScheduledTask -TaskName 'GrokBuildPhoneHost'
Write-HostResult @{ ok = $true; phase = 'done'; at = (Get-Date).ToString('o') }
exit 0
