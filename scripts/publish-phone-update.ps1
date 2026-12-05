#Requires -Version 7.0
<#
.SYNOPSIS
    Copy the debug APK into dist/phone-update and write latest.json.

.DESCRIPTION
    The phone settings button reads latest.json from the bridge.
    Shizuku downloads and installs this drop over HTTP. Optional ADB fallback can be configured via GROK_PHONE_UPDATE_INSTALL_PS1.
#>
[CmdletBinding()]
param(
    [string]$Apk = '',
    [string]$Metadata = ''
)

$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
if (-not $Apk) {
    $Apk = Join-Path $Root 'app\build\outputs\apk\debug\app-debug.apk'
}
if (-not $Metadata) {
    $Metadata = Join-Path $Root 'app\build\outputs\apk\debug\output-metadata.json'
}
if (-not (Test-Path -LiteralPath $Apk)) { throw "missing apk: $Apk" }
if (-not (Test-Path -LiteralPath $Metadata)) { throw "missing metadata: $Metadata" }

$meta = Get-Content -LiteralPath $Metadata -Raw | ConvertFrom-Json
$element = $meta.elements | Select-Object -First 1
if (-not $element) { throw "output-metadata.json has no elements" }
$versionCode = [int]$element.versionCode
$versionName = [string]$element.versionName
if ($versionCode -lt 1 -or -not $versionName) { throw "bad version in metadata" }

$destDir = Join-Path $Root 'dist\phone-update'
New-Item -ItemType Directory -Force -Path $destDir | Out-Null
$apkName = "grok-build-phone-$versionName.apk"
$dest = Join-Path $destDir $apkName
Copy-Item -LiteralPath $Apk -Destination $dest -Force
$item = Get-Item -LiteralPath $dest
$hash = (Get-FileHash -LiteralPath $dest -Algorithm SHA256).Hash.ToLowerInvariant()
$manifest = [ordered]@{
    package     = 'ai.grokbuild.phone'
    versionCode = $versionCode
    versionName = $versionName
    size        = [int64]$item.Length
    sha256      = $hash
    apkName     = $apkName
}
$jsonPath = Join-Path $destDir 'latest.json'
$manifest | ConvertTo-Json | Set-Content -LiteralPath $jsonPath -Encoding utf8
Write-Output "UPDATE_DROP=$dest"
Write-Output "UPDATE_JSON=$jsonPath"
Write-Output "UPDATE_VERSION=$versionName"
Write-Output "UPDATE_CODE=$versionCode"
Write-Output "UPDATE_BYTES=$($item.Length)"
