#Requires -Version 7.0
# Runs under Task Scheduler, never under the phone grok.exe.
# Waits until /health says the restart is ready twice, five seconds apart,
# then replaces the :8787 node and only the grok.exe children that node spawned.
# Ending before that leaves the bridge and restart.request.json in place.
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\bridge-ctl.ps1"

$Root = Split-Path -Parent $PSScriptRoot
$BridgeDir = Join-Path $Root 'bridge'
$RequestPath = Join-Path $BridgeDir 'restart.request.json'
$ResultPath = Join-Path $BridgeDir 'restart.result.json'
$OwnerTask = 'GrokBuildPhoneBridge'
$Port = 8787

function Write-RestartResult($Fields) {
    $Fields | ConvertTo-Json -Compress | Set-Content -LiteralPath $ResultPath -Encoding utf8
}

if (Test-DescendedFromBridge) {
    Write-Output 'APPLY_INSIDE_BRIDGE'
    Write-RestartResult @{ ok = $false; error = 'apply ran inside the bridge tree'; at = (Get-Date).ToString('o') }
    exit 2
}

$StepScript = Join-Path $BridgeDir 'restart-step.mjs'
$startedAt = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
$readyAt = $null
$deadline = (Get-Date).AddHours(23)
$step = $null

function Invoke-RestartStep {
    $requestText = $null
    if (Test-Path -LiteralPath $RequestPath) {
        $requestText = Get-Content -LiteralPath $RequestPath -Raw
    }
    $health = $null
    try {
        $resp = Invoke-WebRequest -Uri "http://127.0.0.1:$Port/health" -UseBasicParsing -TimeoutSec 5
        $health = $resp.Content | ConvertFrom-Json
    } catch {
        $health = $null
    }
    $workingCount = $null
    $tokenFile = Join-Path $BridgeDir 'token.txt'
    if (Test-Path -LiteralPath $tokenFile) {
        try {
            $token = (Get-Content -LiteralPath $tokenFile -Raw).Trim()
            $sessions = Invoke-WebRequest -Uri "http://127.0.0.1:$Port/api/sessions" -Headers @{ Authorization = "Bearer $token" } -UseBasicParsing -TimeoutSec 10
            $parsed = $sessions.Content | ConvertFrom-Json
            $workingCount = @($parsed.sessions | Where-Object { $_.working -eq $true }).Count
        } catch {
            $workingCount = $null
        }
    }
    $portFree = @(Get-BridgeListenerPids -Port $Port).Count -eq 0
    $payload = @{
        health = $health
        requestText = $requestText
        portFree = [bool]$portFree
        workingCount = $workingCount
        readyAt = $readyAt
        now = [DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
        startedAt = $startedAt
    }
    $tmp = Join-Path $env:TEMP "grok-restart-step-$PID.json"
    [System.IO.File]::WriteAllText($tmp, ($payload | ConvertTo-Json -Compress -Depth 8))
    try {
        $out = & node $StepScript $tmp
        if ($LASTEXITCODE -ne 0) { throw "restart step exit $LASTEXITCODE" }
        return $out | ConvertFrom-Json
    } finally {
        Remove-Item -LiteralPath $tmp -Force -ErrorAction SilentlyContinue
    }
}

while ((Get-Date) -lt $deadline) {
    if (Test-DescendedFromBridge) {
        Write-Output 'APPLY_INSIDE_BRIDGE'
        Write-RestartResult @{ ok = $false; error = 'apply ran inside the bridge tree'; phase = 'waiting'; at = (Get-Date).ToString('o') }
        exit 2
    }
    try {
        $step = Invoke-RestartStep
    } catch {
        Write-RestartResult @{
            ok = $false
            phase = 'waiting'
            error = [string]$_.Exception.Message
            at = (Get-Date).ToString('o')
        }
        Start-Sleep -Seconds 2
        continue
    }
    if ($null -ne $step.readyAt) { $readyAt = $step.readyAt } else { $readyAt = $null }
    if ($step.action -eq 'cancel') {
        Write-RestartResult @{ ok = $false; phase = 'cancelled'; at = (Get-Date).ToString('o') }
        exit 0
    }
    if ($step.action -eq 'replace') { break }
    Write-RestartResult @{
        ok = $false
        phase = 'waiting'
        busyCount = $step.busyCount
        at = (Get-Date).ToString('o')
    }
    Start-Sleep -Seconds 2
}

if ($null -eq $step -or $step.action -ne 'replace') {
    Write-RestartResult @{
        ok = $false
        phase = 'waiting'
        error = 'waiter ended before ready'
        at = (Get-Date).ToString('o')
    }
    exit 0
}

if (Test-DescendedFromBridge) {
    Write-Output 'APPLY_INSIDE_BRIDGE'
    Write-RestartResult @{ ok = $false; error = 'apply ran inside the bridge tree'; at = (Get-Date).ToString('o') }
    exit 2
}

$old = @()
$how = $null
$newPid = $null
$bootedAt = $null
try {
    $old = @(Stop-BridgeListener -Port $Port)
    if (-not (Wait-PortFree -Port $Port)) { throw 'port busy' }

    $task = Get-ScheduledTask -TaskName $OwnerTask -ErrorAction SilentlyContinue
    $how = 'breakaway'
    if ($task) {
        Stop-ScheduledTask -TaskName $OwnerTask -ErrorAction SilentlyContinue
        for ($i = 0; $i -lt 40; $i++) {
            $state = [string](Get-ScheduledTask -TaskName $OwnerTask -ErrorAction SilentlyContinue).State
            if ($state -ne 'Running') { break }
            Start-Sleep -Milliseconds 250
        }
        Start-ScheduledTask -TaskName $OwnerTask
        $how = 'scheduled-task'
    } else {
        Start-BridgeBreakaway -Root $Root | Out-Null
    }

    $health = Wait-BridgeHealth -Port $Port
    if (-not $health -and $how -eq 'scheduled-task') {
        if (Wait-PortFree -Port $Port -Tries 8) {
            Start-BridgeBreakaway -Root $Root | Out-Null
            $how = 'breakaway'
            $health = Wait-BridgeHealth -Port $Port
        }
    }

    $newPid = $null
    $bootedAt = $null
    $healthy = $false
    if ($health -match '"ok"\s*:\s*true') { $healthy = $true }
    if ($health -match '"pid"\s*:\s*(\d+)') { $newPid = [int]$Matches[1] }
    if ($health -match '"bootedAt"\s*:\s*"([^"]+)"') { $bootedAt = $Matches[1] }
    if (-not $newPid) {
        $listeners = @(Get-BridgeListenerPids -Port $Port)
        if ($listeners.Count -gt 0) { $newPid = [int]$listeners[0] }
    }

    $flatOld = @()
    foreach ($item in @($old)) {
        foreach ($inner in @($item)) {
            if ($inner -match '^\d+$') { $flatOld += [int]$inner }
        }
    }
    $old = $flatOld

    $freshBoot = $false
    if ($bootedAt) {
        $age = (Get-Date) - [datetime]$bootedAt
        $freshBoot = $age.TotalSeconds -ge -5 -and $age.TotalSeconds -lt 180
    }
    $pidChanged = @($old).Count -eq 0 -or @($old) -notcontains $newPid
    $replaced = $healthy -and $newPid -and ($pidChanged -or $freshBoot)
    if (-not $replaced) { throw 'health did not come back on a new process' }
} catch {
    Write-Output "RESTART_FAIL $($_.Exception.Message)"
    Write-RestartResult @{
        ok = $false
        error = [string]$_.Exception.Message
        how = $how
        oldPids = @($old)
        newPid = $newPid
        at = (Get-Date).ToString('o')
    }
    exit 1
}

Write-Output "RESTART_OK how=$how pid=$newPid"
Write-RestartResult @{
    ok = $true
    phase = 'done'
    how = $how
    oldPids = @($old)
    newPid = $newPid
    bootedAt = $bootedAt
    at = (Get-Date).ToString('o')
}
exit 0
