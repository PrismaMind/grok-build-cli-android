#Requires -Version 7.0
# Start the shared Grok leader outside the phone bridge process tree.
# A bridge restart must not take this process down.
$ErrorActionPreference = 'Stop'

function Get-LeaderProcess {
    Get-CimInstance Win32_Process -Filter "Name = 'grok.exe'" |
        Where-Object { $_.CommandLine -match 'agent leader ' }
}

if (Get-LeaderProcess) { exit 0 }

$grok = Join-Path $env:USERPROFILE '.grok\bin\grok.exe'
if (-not (Test-Path -LiteralPath $grok)) { throw "Grok not found: $grok" }
Start-Process -FilePath $grok -ArgumentList @(
    'agent', 'leader', '--no-auto-update', '--no-exit-on-disconnect'
) -WindowStyle Hidden

$deadline = (Get-Date).AddSeconds(8)
do {
    Start-Sleep -Milliseconds 200
} while (-not (Get-LeaderProcess) -and (Get-Date) -lt $deadline)
if (-not (Get-LeaderProcess)) { throw 'Shared leader failed to start' }
