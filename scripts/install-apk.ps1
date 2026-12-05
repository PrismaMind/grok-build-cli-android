#Requires -Version 7.0
param(
    [switch]$SkipBuild,
    [string]$Serial = '',
    [string]$Adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
)
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
if (-not (Test-Path $Adb)) { throw "adb not found: $Adb" }

$adbArgs = @()
if ($Serial) { $adbArgs += @('-s', $Serial) }
elseif ($env:ANDROID_SERIAL) { $adbArgs += @('-s', $env:ANDROID_SERIAL) }

if (-not $SkipBuild) {
    $env:JAVA_HOME = if ($env:JAVA_HOME) { $env:JAVA_HOME } else { 'C:\Program Files\Android\Android Studio\jbr' }
    Push-Location $Root
    try {
        & .\gradlew.bat :app:assembleDebug --quiet
        if ($LASTEXITCODE -ne 0) { throw "gradle failed: $LASTEXITCODE" }
    } finally {
        Pop-Location
    }
}

$apk = Join-Path $Root 'app\build\outputs\apk\debug\app-debug.apk'
if (-not (Test-Path $apk)) { throw "missing $apk" }

& (Join-Path $PSScriptRoot 'publish-phone-update.ps1') -Apk $apk

& $Adb @adbArgs install -r -t --user 0 $apk
if ($LASTEXITCODE -ne 0) {
    Write-Output 'retry without --user 0'
    & $Adb @adbArgs install -r -t $apk
    if ($LASTEXITCODE -ne 0) { throw "adb install failed" }
}

& $Adb @adbArgs shell am start -n ai.grokbuild.phone/.MainActivity
Write-Output "INSTALLED $apk"
