#Requires -Version 7.0
# Schedule a bridge restart and return immediately.
# The phone agent is a grok.exe child of the bridge. Killing that tree from
# inside it aborts this script before a new node exists. Task Scheduler
# starts apply-bridge-restart.ps1 outside that tree.
param(
    [int]$DelaySeconds = 20,
    [switch]$Force,
    [switch]$Prepare
)
$ErrorActionPreference = 'Stop'

if ($DelaySeconds -lt 5) { $DelaySeconds = 5 }
if ($DelaySeconds -gt 120) { $DelaySeconds = 120 }

$Root = Split-Path -Parent $PSScriptRoot
$Apply = Join-Path $PSScriptRoot 'apply-bridge-restart.ps1'
$TaskName = 'GrokBuildPhoneBridgeRestart'
$Pwsh = (Get-Command pwsh -ErrorAction Stop).Source

$existing = Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
if ($existing -and [string]$existing.State -eq 'Running') {
    Write-Output 'RESTART_ALREADY_PENDING'
    exit 0
}

$action = New-ScheduledTaskAction -Execute $Pwsh -Argument "-NoProfile -WindowStyle Hidden -File `"$Apply`"" -WorkingDirectory $Root
# Register-ScheduledTask wants a trigger. This one does not fire; the task runs only via Start-ScheduledTask.
$trigger = New-ScheduledTaskTrigger -Once -At ((Get-Date).AddYears(10))
$settings = New-ScheduledTaskSettingsSet `
    -AllowStartIfOnBatteries `
    -DontStopIfGoingOnBatteries `
    -StartWhenAvailable `
    -MultipleInstances IgnoreNew `
    -ExecutionTimeLimit (New-TimeSpan -Hours 24)
$settings.Hidden = $true
$principal = New-ScheduledTaskPrincipal -UserId $env:USERNAME -LogonType Interactive -RunLevel Limited
Register-ScheduledTask `
    -TaskName $TaskName `
    -Action $action `
    -Trigger $trigger `
    -Settings $settings `
    -Principal $principal `
    -Force `
    -Description 'On-demand restart of the Grok phone bridge. Runs outside the bridge process tree.' |
    Out-Null

if ($Prepare) {
    Write-Output 'TASK_READY'
    exit 0
}

$request = Join-Path $Root 'bridge\restart.request.json'
@{
    delaySeconds = $DelaySeconds
    requestedAt = (Get-Date).ToString('o')
    force = [bool]$Force
} | ConvertTo-Json -Compress | Set-Content -LiteralPath $request -Encoding utf8

Start-ScheduledTask -TaskName $TaskName
Write-Output 'RESTART_SCHEDULED'
Write-Output "DELAY_SEC=$DelaySeconds"
exit 0
