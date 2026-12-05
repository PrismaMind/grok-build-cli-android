#Requires -Version 7.0
<#
.SYNOPSIS
    First-run setup for Grok Build CLI — Android Remote Workbench.

.DESCRIPTION
    Configures your PC projects directory, bridge/host ports, auth token,
    Node.js dependencies, optional Android local.properties defaults, and
    optional Windows Task Scheduler autostart. Works both interactively for
    humans and non-interactively (-NonInteractive) for coding agents.
#>
[CmdletBinding()]
param(
    [string]$ProjectsDir = '',
    [int]$Port = 0,
    [int]$HostPort = 0,
    [string]$TailscaleHost = '',
    [string]$TtsLang = 'en',
    [switch]$WriteLocalProperties,
    [switch]$InstallAutostart,
    [switch]$Start,
    [switch]$ForceNewToken,
    [switch]$SkipNpmInstall,
    [switch]$NonInteractive
)

$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\bridge-ctl.ps1"

$Root = Split-Path -Parent $PSScriptRoot
$Bridge = Join-Path $Root 'bridge'
$ConfigPath = Join-Path $Bridge 'config.json'
$TokenPath = Join-Path $Bridge 'token.txt'
$LocalPropsPath = Join-Path $Root 'local.properties'

function Read-DefaultPrompt([string]$Prompt, [string]$Default) {
    $answer = Read-Host "$Prompt [$Default]"
    if ([string]::IsNullOrWhiteSpace($answer)) { return $Default }
    return $answer.Trim()
}

function Read-YesNo([string]$Prompt, [bool]$DefaultYes) {
    $hint = if ($DefaultYes) { 'Y/n' } else { 'y/N' }
    $answer = Read-Host "$Prompt [$hint]"
    if ([string]::IsNullOrWhiteSpace($answer)) { return $DefaultYes }
    return $answer.Trim() -match '^(y|yes)$'
}

function Format-JavaPropertyPath([string]$RawPath) {
    return ($RawPath -replace '\\', '\\' -replace ':', '\:')
}

function Find-AndroidSdk {
    foreach ($candidate in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, (Join-Path $env:LOCALAPPDATA 'Android\Sdk'))) {
        if ($candidate -and (Test-Path -LiteralPath $candidate)) { return $candidate }
    }
    return ''
}

function Set-PropertiesKey([string]$Path, [hashtable]$Updates) {
    $lines = if (Test-Path -LiteralPath $Path) {
        @(Get-Content -LiteralPath $Path -Encoding UTF8)
    } else {
        @()
    }
    $seen = @{}
    $out = New-Object System.Collections.Generic.List[string]
    foreach ($line in $lines) {
        if ($line -match '^\s*([^#=\s]+)\s*=') {
            $k = $Matches[1]
            if ($Updates.ContainsKey($k)) {
                $out.Add("$k=$($Updates[$k])")
                $seen[$k] = $true
                continue
            }
        }
        $out.Add($line)
    }
    foreach ($k in $Updates.Keys) {
        if (-not $seen.ContainsKey($k)) {
            $out.Add("$k=$($Updates[$k])")
        }
    }
    [System.IO.File]::WriteAllText($Path, ($out -join "`n") + "`n", (New-Object System.Text.UTF8Encoding($false)))
}

Write-Output '=== Grok Build CLI — Android Setup ==='

# 1. Prerequisite checks
$nodeExe = Get-NodeExecutable
$nodeVer = (& $nodeExe --version 2>$null).Trim()
Write-Output "OK   Node.js: $nodeVer ($nodeExe)"

$grokBin = ''
$grokCmd = Get-Command grok -ErrorAction SilentlyContinue
if ($grokCmd -and $grokCmd.Source) {
    $grokBin = $grokCmd.Source
} elseif (Test-Path -LiteralPath (Join-Path $env:USERPROFILE '.grok\bin\grok.exe')) {
    $grokBin = Join-Path $env:USERPROFILE '.grok\bin\grok.exe'
}
if ($grokBin) {
    $grokVer = (& $grokBin --version 2>$null | Select-Object -First 1)
    Write-Output "OK   Grok CLI: $grokVer ($grokBin)"
} else {
    Write-Output 'WARN Grok CLI not found in PATH or ~/.grok/bin/grok.exe (install and sign in to Grok Build CLI before creating sessions).'
}

$detectedTs = ''
if (Get-Command tailscale -ErrorAction SilentlyContinue) {
    $detectedTs = (& tailscale ip -6 2>$null | Select-Object -First 1)
    if (-not $detectedTs) { $detectedTs = (& tailscale ip -4 2>$null | Select-Object -First 1) }
    if ($detectedTs) { $detectedTs = $detectedTs.Trim() }
}
if ($detectedTs) {
    Write-Output "OK   Tailscale IP: $detectedTs"
} else {
    Write-Output 'WARN Tailscale IP not detected (install/connect Tailscale on both PC and Android phone).'
}

# 2. Load existing config defaults
$existing = Get-LocalBridgeConfig -Root $Root
$chosenProjects = if ($ProjectsDir) { $ProjectsDir } else { $existing.projectsDir }
$chosenPort = if ($Port -gt 0) { $Port } else { [int]$existing.port }
$chosenHostPort = if ($HostPort -gt 0) { $HostPort } else { [int]$existing.hostPort }
$chosenHost = if ($TailscaleHost) { $TailscaleHost } else { $detectedTs }

if (-not $NonInteractive) {
    $chosenProjects = Read-DefaultPrompt 'Projects folder on this PC (browsable from phone)' $chosenProjects
    $chosenPort = [int](Read-DefaultPrompt 'Bridge HTTP/WebSocket port' "$chosenPort")
    $chosenHostPort = [int](Read-DefaultPrompt 'Local session host port (127.0.0.1)' "$chosenHostPort")
    $chosenHost = Read-DefaultPrompt 'Tailscale IP or MagicDNS name for APK build defaults (blank to enter on phone)' $chosenHost
}

if ($chosenPort -lt 1 -or $chosenPort -gt 65535) { throw "Invalid port: $chosenPort" }
if ($chosenHostPort -lt 1 -or $chosenHostPort -gt 65535) { throw "Invalid hostPort: $chosenHostPort" }
if ($chosenPort -eq $chosenHostPort) { throw "Bridge port ($chosenPort) and host port ($chosenHostPort) must be different." }

$chosenProjects = [System.IO.Path]::GetFullPath($chosenProjects)
if (-not (Test-Path -LiteralPath $chosenProjects)) {
    $createDir = if ($NonInteractive) { $true } else { Read-YesNo "Folder '$chosenProjects' does not exist. Create it now?" $true }
    if ($createDir) {
        New-Item -ItemType Directory -Path $chosenProjects -Force | Out-Null
        Write-Output "CREATED $chosenProjects"
    }
}

# 3. Write bridge/config.json (gitignored)
$configObj = [ordered]@{
    projectsDir = $chosenProjects
    port        = $chosenPort
    hostPort    = $chosenHostPort
    host        = '0.0.0.0'
    ttsLang     = $TtsLang
}
if ($grokBin) { $configObj.grokBin = $grokBin }
$configJson = $configObj | ConvertTo-Json -Depth 4
[System.IO.File]::WriteAllText($ConfigPath, $configJson + "`n", (New-Object System.Text.UTF8Encoding($false)))
Write-Output "CONFIG_WRITTEN=$ConfigPath"

# 4. Create bridge/token.txt if missing (or forced)
if ($ForceNewToken -or -not (Test-Path -LiteralPath $TokenPath) -or -not (Get-Content -LiteralPath $TokenPath -Raw -ErrorAction SilentlyContinue).Trim()) {
    $bytes = New-Object byte[] 24
    [System.Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
    $token = ([System.BitConverter]::ToString($bytes) -replace '-', '').ToLowerInvariant()
    [System.IO.File]::WriteAllText($TokenPath, $token + "`n", (New-Object System.Text.UTF8Encoding($false)))
    Write-Output "TOKEN_CREATED=$TokenPath"
} else {
    $token = (Get-Content -LiteralPath $TokenPath -Raw -Encoding UTF8).Trim()
    Write-Output "TOKEN_KEPT=$TokenPath"
}

# 5. Install Node dependencies if missing
if (-not $SkipNpmInstall -and -not (Test-Path -LiteralPath (Join-Path $Bridge 'node_modules\ws'))) {
    Push-Location $Bridge
    try {
        npm ci --no-fund --no-audit
        if ($LASTEXITCODE -ne 0) { throw "npm ci failed ($LASTEXITCODE)" }
    } finally {
        Pop-Location
    }
    Write-Output 'NPM_DEPENDENCIES=installed'
} else {
    Write-Output 'NPM_DEPENDENCIES=ready'
}

# 6. Optional local.properties defaults for APK build
$doLocalProps = if ($WriteLocalProperties) { $true }
    elseif ($NonInteractive) { $false }
    else { Read-YesNo 'Write host/port/token defaults to local.properties for APK builds?' ($chosenHost -ne '') }

if ($doLocalProps) {
    $updates = @{
        'grok.bridge.port'  = "$chosenPort"
        'grok.bridge.token' = $token
    }
    if ($chosenHost) { $updates['grok.bridge.host'] = $chosenHost }
    $hasSdkDir = (Test-Path -LiteralPath $LocalPropsPath) -and ((Get-Content -LiteralPath $LocalPropsPath -Raw -Encoding UTF8) -match '(?m)^\s*sdk\.dir\s*=')
    if (-not $hasSdkDir) {
        $sdkPath = Find-AndroidSdk
        if ($sdkPath) {
            $updates['sdk.dir'] = Format-JavaPropertyPath $sdkPath
            Write-Output "OK   Android SDK: $sdkPath"
        } else {
            Write-Output 'WARN Android SDK not found (set ANDROID_HOME or sdk.dir in local.properties before building APK).'
        }
    }
    Set-PropertiesKey -Path $LocalPropsPath -Updates $updates
    Write-Output "LOCAL_PROPERTIES_UPDATED=$LocalPropsPath"
}

# 7. Optional Windows Task Scheduler autostart
$doAutostart = if ($InstallAutostart) { $true }
    elseif ($NonInteractive) { $false }
    else { Read-YesNo 'Register Windows Task Scheduler autostart for Host + Bridge at logon?' $false }

if ($doAutostart) {
    & (Join-Path $PSScriptRoot 'install-host-autostart.ps1')
    & (Join-Path $PSScriptRoot 'install-bridge-autostart.ps1')
}

# 8. Optional immediate start of Host + Bridge
$doStart = if ($Start) { $true }
    elseif ($NonInteractive) { $false }
    else { Read-YesNo 'Start Host + Bridge now?' $true }

if ($doStart) {
    & (Join-Path $PSScriptRoot 'start.ps1')
}

Write-Output ''
Write-Output '=== Setup complete ==='
Write-Output "Projects folder : $chosenProjects"
Write-Output "Bridge port     : $chosenPort (host port: $chosenHostPort)"
if ($chosenHost) { Write-Output "Tailscale host  : $chosenHost" }
Write-Output "Auth token file : $TokenPath"
Write-Output ''
Write-Output 'Next steps:'
Write-Output '  1. Start Host + Bridge anytime:  pwsh -NoProfile -File scripts/start.ps1'
Write-Output '  2. Stop Host + Bridge anytime:   pwsh -NoProfile -File scripts/stop.ps1'
Write-Output '  3. Build Android APK (JDK 17+):  $env:JAVA_HOME = ''C:\Program Files\Android\Android Studio\jbr''; .\gradlew.bat :app:assembleDebug'
Write-Output '  4. Enter Tailscale host, port, and token in the Android app Settings.'
exit 0
