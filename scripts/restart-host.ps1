#Requires -Version 7.0
# Schedule a host restart outside the host process tree.
param(
    [switch]$Force,
    [switch]$Prepare
)
$ErrorActionPreference = 'Stop'

$Root = Split-Path -Parent $PSScriptRoot
$Apply = Join-Path $PSScriptRoot 'apply-host-restart.ps1'
$TaskName = 'GrokBuildPhoneHostRestart'
$Pwsh = (Get-Command pwsh -ErrorAction Stop).Source

$existing = Get-ScheduledTask -TaskName $TaskName -ErrorAction SilentlyContinue
if ($existing -and [string]$existing.State -eq 'Running') {
    Write-Output 'HOST_RESTART_ALREADY_PENDING'
    exit 0
}

$action = New-ScheduledTaskAction -Execute $Pwsh -Argument "-NoProfile -WindowStyle Hidden -File `"$Apply`"" -WorkingDirectory $Root
$trigger = New-ScheduledTaskTrigger -Once -At ((Get-Date).AddYears(10))
$settings = New-ScheduledTaskSettingsSet `
    -AllowStartIfOnBatteries `
    -DontStopIfGoingOnBatteries `
    -StartWhenAvailable `
    -MultipleInstances IgnoreNew `
    -ExecutionTimeLimit (New-TimeSpan -Hours 24)
$settings.Hidden = $true
$principal = New-ScheduledTaskPrincipal -UserId $env:USERNAME -LogonType Interactive -RunLevel Limited
Register-ScheduledTask -TaskName $TaskName -Action $action -Trigger $trigger -Settings $settings -Principal $principal -Force |
    Out-Null

if ($Prepare) {
    Write-Output 'TASK_READY'
    exit 0
}

$request = Join-Path $Root 'bridge\host-restart.request.json'
@{
    requestedAt = (Get-Date).ToString('o')
    force = [bool]$Force
} | ConvertTo-Json -Compress | Set-Content -LiteralPath $request -Encoding utf8

Start-ScheduledTask -TaskName $TaskName
Write-Output 'HOST_RESTART_SCHEDULED'
exit 0
