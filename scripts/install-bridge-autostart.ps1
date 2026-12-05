#Requires -Version 7.0
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\bridge-ctl.ps1"

$Root = Split-Path -Parent $PSScriptRoot
$Cmd = Join-Path $PSScriptRoot 'run-bridge.cmd'
$TaskName = 'GrokBuildPhoneBridge'
$Node = Get-NodeExecutable
$cfg = Get-LocalBridgeConfig -Root $Root
$Port = [int]$cfg.port

if (-not (Test-Path $Cmd)) { throw "missing $Cmd" }
if (-not (Test-Path (Join-Path $Root 'bridge\token.txt'))) {
    throw "missing bridge\token.txt (run scripts/setup.ps1 first)"
}

Unregister-ScheduledTask -TaskName $TaskName -Confirm:$false -ErrorAction SilentlyContinue

$action = New-ScheduledTaskAction -Execute $Cmd -WorkingDirectory $PSScriptRoot
$trigger = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
$trigger.Delay = 'PT30S'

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
    -Description "Start Grok Build phone bridge (:$Port) 30s after logon so the Android APK can connect over Tailscale." |
    Out-Null

Write-Output "TASK=$TaskName registered (AtLogOn + 30s, user=$($env:USERNAME))"

try {
    $existing = Get-NetFirewallRule -DisplayName 'Grok Build phone bridge' -ErrorAction SilentlyContinue
    if (-not $existing) {
        New-NetFirewallRule `
            -DisplayName 'Grok Build phone bridge' `
            -Direction Inbound `
            -Protocol TCP `
            -LocalPort $Port `
            -Action Allow `
            -Profile Any `
            -ErrorAction Stop | Out-Null
        Write-Output "FIREWALL=inbound TCP $Port allowed"
    } else {
        Write-Output 'FIREWALL=already present'
    }
} catch {
    Write-Output "FIREWALL_SKIP $($_.Exception.Message)"
}

$info = Get-ScheduledTask -TaskName $TaskName
Write-Output "STATE=$($info.State)"
Write-Output 'After the next PC reboot, wait ~30s past Windows logon, then open the APK.'
