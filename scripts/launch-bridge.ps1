#Requires -Version 7.0
# Starts node detached. Used by WMI breakaway so the new bridge is not a
# child of the phone grok.exe or of the short restart task.
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\bridge-ctl.ps1"
$Root = Split-Path -Parent $PSScriptRoot
$started = Start-BridgeProcess -Root $Root
Write-Output "BRIDGE_PID=$($started.Id)"
exit 0
