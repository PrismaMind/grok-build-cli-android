#Requires -Version 7.0
<#
.SYNOPSIS
    Stop both the phone bridge (server.mjs) and the session host (host.mjs).

.DESCRIPTION
    Reads the configured bridge and host ports from bridge/config.json (or
    GROK_PHONE_PORT / GROK_PHONE_HOST_PORT) and stops those listeners cleanly.
#>
[CmdletBinding()]
param()

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\bridge-ctl.ps1"

$Root = Split-Path -Parent $PSScriptRoot
$cfg = Get-LocalBridgeConfig -Root $Root
$port = [int]$cfg.port
$hostPort = [int]$cfg.hostPort

$stoppedBridge = @(Stop-BridgeListener -Port $port | ForEach-Object { $_ })
$stoppedHost = @(Stop-HostListener -Port $hostPort | ForEach-Object { $_ })

if ($stoppedBridge.Count -gt 0) {
    Write-Output "BRIDGE_STOPPED pids=$($stoppedBridge -join ',') port=$port"
} else {
    Write-Output "BRIDGE_NOT_RUNNING port=$port"
}
if ($stoppedHost.Count -gt 0) {
    Write-Output "HOST_STOPPED pids=$($stoppedHost -join ',') port=$hostPort"
} else {
    Write-Output "HOST_NOT_RUNNING port=$hostPort"
}
exit 0
