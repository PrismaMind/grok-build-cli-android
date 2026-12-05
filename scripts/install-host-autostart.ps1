#Requires -Version 7.0
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\bridge-ctl.ps1"

$Root = Split-Path -Parent $PSScriptRoot
$Cmd = Join-Path $PSScriptRoot 'run-host.cmd'
$TaskName = 'GrokBuildPhoneHost'
$cfg = Get-LocalBridgeConfig -Root $Root
$HostPort = [int]$cfg.hostPort

if (-not (Test-Path $Cmd)) { throw "missing $Cmd" }

Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false -ErrorAction SilentlyContinue

$action = New-ScheduledTaskAction -Execute $Cmd -WorkingDirectory $PSScriptRoot
$trigger = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
$trigger.Delay = 'PT10S'

$settings = New-ScheduledTaskSettingsSet `
    -AllowStartIfOnBatteries `
    -DontStopIfGoingOnBatteries `
    -StartWhenAvailable `
    -RestartCount 5 `
    -RestartInterval (New-TimeSpan -Minutes 1) `
    -ExecutionTimeLimit ([TimeSpan]::Zero) `
    -MultipleInstances IgnoreNew
$settings.Hidden = $true
$settings.Priority = 8

$principal = New-ScheduledTaskPrincipal `
    -UserId $env:USERNAME `
    -LogonType Interactive `
    -RunLevel Limited

Register-ScheduledTask `
    -TaskName $TaskName `
    -Action $action `
    -Trigger $trigger `
    -Settings $settings `
    -Principal $principal `
    -Description "Start the Grok phone agent host on 127.0.0.1:$HostPort, 10s after logon." |
    Out-Null

Write-Output "TASK=$TaskName registered (AtLogOn + 10s)"
