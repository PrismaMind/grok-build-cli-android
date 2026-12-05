#Requires -Version 7.0
param(
    [Parameter(Mandatory = $true)]
    [ValidateSet('status', 'command', 'script', 'screenshot', 'download', 'upload', 'install', 'elements', 'tap', 'type', 'key', 'gesture', 'wait')]
    [string]$Action,
    [int]$TimeoutSeconds = 0,
    [string]$Text = '',
    [string]$Path = '',
    [string]$Folder = '',
    [string]$SaveTo = '',
    [string[]]$Part = @(),
    [switch]$Strict,
    [switch]$Open,
    [int]$Tail = 0,
    [string]$Id = '',
    [string]$Index = '',
    [string]$Point = '',
    [string]$Target = '',
    [string]$Field = '',
    [string]$Key = '',
    [string]$Gesture = '',
    [string]$OnlyInApp = '',
    [switch]$FullTree,
    [switch]$IncludeNotificationShade,
    [switch]$Replace
)

$ErrorActionPreference = 'Stop'
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$OutputEncoding = [System.Text.Encoding]::UTF8

$actionMap = @{
    status     = 'stav'
    command    = 'prikaz'
    script     = 'skript'
    screenshot = 'snimek'
    download   = 'stahnout'
    upload     = 'nahrat'
    install    = 'instalace'
    elements   = 'prvky'
    tap        = 'klepnout'
    type       = 'psat'
    key        = 'klavesa'
    gesture    = 'gesto'
    wait       = 'cekat'
}
$wireAction = $actionMap[$Action.ToLowerInvariant()]

$keyMap = @{
    back     = 'zpet'
    home     = 'domu'
    overview = 'prehled'
    enter    = 'enter'
}

$gestureMap = @{
    up    = 'nahoru'
    down  = 'dolu'
    left  = 'doleva'
    right = 'doprava'
    drag  = 'misto'
}

function Convert-PartToken([string]$raw) {
    $parts = $raw.Split(':', 2)
    $kind = $parts[0]
    $rest = if ($parts.Length -gt 1) { $parts[1] } else { '' }
    switch ($kind) {
        'last' { return [ordered]@{ druh = 'poslednich'; pocet = [int]$rest } }
        'lines' {
            $range = $rest.Split(':', 2)
            return [ordered]@{ druh = 'radky'; od = [int]$range[0]; do = [int]$range[1] }
        }
        'contains' { return [ordered]@{ druh = 'obsahuje'; text = $rest } }
        default { throw "unknown part: $kind" }
    }
}

function Test-TransferPart {
    $partUsed = @($Part | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
    return ($partUsed.Count -gt 0 -or $Tail -gt 0)
}

function Test-Filled([string]$value) {
    return -not [string]::IsNullOrWhiteSpace($value)
}

$screenActions = @('prvky', 'klepnout', 'psat', 'klavesa', 'gesto', 'cekat')
$isScreenControl = $screenActions -contains $wireAction

if ($wireAction -eq 'snimek') {
    $partUsed = @($Part | Where-Object { -not [string]::IsNullOrWhiteSpace($_) })
    $misused = -not [string]::IsNullOrWhiteSpace($Text) -or
        -not [string]::IsNullOrWhiteSpace($Path) -or
        -not [string]::IsNullOrWhiteSpace($SaveTo) -or
        $partUsed.Count -gt 0 -or
        $Tail -gt 0
    if ($misused) {
        Write-Output 'Screenshot does not accept -Text, -Path, -SaveTo, -Part, or -Tail. Try again without them.'
        exit 1
    }
}

$transferSentences = $null
if ($wireAction -eq 'instalace') {
    $sentencePath = Join-Path (Split-Path -Parent $PSScriptRoot) 'bridge\device-sentences.json'
    $transferSentences = Get-Content -LiteralPath $sentencePath -Raw -Encoding UTF8 | ConvertFrom-Json
    $row = $transferSentences.instalace
    $bad = -not [string]::IsNullOrWhiteSpace($Text) -or
        -not [string]::IsNullOrWhiteSpace($Folder) -or
        -not [string]::IsNullOrWhiteSpace($SaveTo) -or
        [bool]$Strict -or
        (Test-TransferPart)
    if ($bad) {
        Write-Output $row.badParam
        exit 1
    }
    if ([string]::IsNullOrWhiteSpace($Path)) {
        Write-Output $row.missingPath
        exit 1
    }
    $installPath = $Path
    if (-not [System.IO.Path]::IsPathRooted($installPath)) {
        $full = [System.IO.Path]::GetFullPath((Join-Path (Get-Location) $installPath))
        if (Test-Path -LiteralPath $full) { $installPath = $full }
    }
    if (-not (Test-Path -LiteralPath $installPath)) {
        Write-Output $row.missingFile
        exit 1
    }
    if ((Get-Item -LiteralPath $installPath).PSIsContainer) {
        Write-Output $row.isFolder
        exit 1
    }
    $Path = $installPath
}
if ($wireAction -eq 'stahnout' -or $wireAction -eq 'nahrat') {
    $sentencePath = Join-Path (Split-Path -Parent $PSScriptRoot) 'bridge\device-sentences.json'
    $transferSentences = Get-Content -LiteralPath $sentencePath -Raw -Encoding UTF8 | ConvertFrom-Json
    $row = $transferSentences.$wireAction
    if ($wireAction -eq 'stahnout') {
        $bad = -not [string]::IsNullOrWhiteSpace($Text) -or
            -not [string]::IsNullOrWhiteSpace($Folder) -or
            [bool]$Strict -or
            (Test-TransferPart)
        if ($bad) {
            Write-Output $row.badParam
            exit 1
        }
        if ([string]::IsNullOrWhiteSpace($Path)) {
            Write-Output $row.missingPath
            exit 1
        }
    } else {
        $bad = -not [string]::IsNullOrWhiteSpace($Text) -or
            -not [string]::IsNullOrWhiteSpace($SaveTo) -or
            (Test-TransferPart)
        if ($bad) {
            Write-Output $row.badParam
            exit 1
        }
        if ([string]::IsNullOrWhiteSpace($Path)) {
            Write-Output $row.missingPath
            exit 1
        }
        if ([string]::IsNullOrWhiteSpace($Folder)) {
            Write-Output $row.missingFolderParam
            exit 1
        }
    }
}

$deviceSentences = $null
$wireKey = ''
$wireGesture = ''
if ($isScreenControl) {
    $sentencePath = Join-Path (Split-Path -Parent $PSScriptRoot) 'bridge\device-sentences.json'
    $deviceSentences = Get-Content -LiteralPath $sentencePath -Raw -Encoding UTF8 | ConvertFrom-Json
    $row = $deviceSentences.$wireAction
    $words = $deviceSentences.ovladani
    $partCount = @($Part | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }).Count
    if ($Tail -gt 0) { $partCount += 1 }
    $bad = $false
    switch ($wireAction) {
        'prvky' {
            $bad = (Test-Filled $Text) -or (Test-Filled $Path) -or (Test-Filled $Folder) -or (Test-Filled $Id) -or
                (Test-Filled $Index) -or (Test-Filled $Point) -or (Test-Filled $Target) -or (Test-Filled $Field) -or
                (Test-Filled $Key) -or (Test-Filled $Gesture) -or $Open -or $Strict
        }
        'klepnout' {
            $bad = (Test-Filled $Path) -or (Test-Filled $Folder) -or (Test-Filled $SaveTo) -or $partCount -gt 0 -or
                $FullTree -or (Test-Filled $Field) -or (Test-Filled $Key) -or (Test-Filled $Gesture) -or
                (Test-Filled $Target) -or $Open -or $Strict
        }
        'psat' {
            $bad = (Test-Filled $Path) -or (Test-Filled $Folder) -or (Test-Filled $SaveTo) -or $partCount -gt 0 -or
                $FullTree -or (Test-Filled $Id) -or (Test-Filled $Index) -or (Test-Filled $Point) -or
                (Test-Filled $Target) -or (Test-Filled $Key) -or (Test-Filled $Gesture) -or $Open -or $Strict
        }
        'klavesa' {
            $bad = (Test-Filled $Text) -or (Test-Filled $Path) -or (Test-Filled $Folder) -or (Test-Filled $SaveTo) -or
                $partCount -gt 0 -or $FullTree -or (Test-Filled $Id) -or (Test-Filled $Index) -or
                (Test-Filled $Point) -or (Test-Filled $Target) -or (Test-Filled $Field) -or (Test-Filled $Gesture) -or
                $Open -or $Strict
        }
        'gesto' {
            $bad = (Test-Filled $Text) -or (Test-Filled $Path) -or (Test-Filled $Folder) -or (Test-Filled $SaveTo) -or
                $partCount -gt 0 -or $FullTree -or (Test-Filled $Id) -or (Test-Filled $Index) -or
                (Test-Filled $Field) -or (Test-Filled $Key) -or $Open -or $Strict
        }
        'cekat' {
            $bad = (Test-Filled $Path) -or (Test-Filled $Folder) -or (Test-Filled $SaveTo) -or $partCount -gt 0 -or
                $FullTree -or (Test-Filled $Id) -or (Test-Filled $Index) -or (Test-Filled $Point) -or
                (Test-Filled $Target) -or (Test-Filled $Field) -or (Test-Filled $Key) -or (Test-Filled $Gesture) -or
                $Open -or $Strict
        }
    }
    if ($bad) {
        Write-Output $row.badParam
        exit 1
    }
    if ($wireAction -eq 'prvky' -and $partCount -gt 1) {
        Write-Output $deviceSentences.prikaz.twoParts
        exit 1
    }
    if ($wireAction -eq 'klepnout') {
        $ways = @()
        if (Test-Filled $Text) { $ways += 'text' }
        if (Test-Filled $Id) { $ways += 'id' }
        if (Test-Filled $Index) { $ways += 'poradi' }
        if (Test-Filled $Point) { $ways += 'misto' }
        if ($ways.Count -eq 0) {
            Write-Output $row.needsOne
            exit 1
        }
        if ($ways.Count -gt 1) {
            Write-Output $row.oneWay
            exit 1
        }
    }
    if ($wireAction -eq 'psat' -and -not (Test-Filled $Text)) {
        Write-Output $words.emptyText
        exit 1
    }
    if ($wireAction -eq 'klavesa') {
        if (-not (Test-Filled $Key)) {
            Write-Output $row.badParam
            exit 1
        }
        $normalizedKey = $Key.Trim().ToLowerInvariant()
        if (-not $keyMap.ContainsKey($normalizedKey)) {
            Write-Output $words.unknownKey
            exit 1
        }
        $wireKey = $keyMap[$normalizedKey]
    }
    if ($wireAction -eq 'gesto') {
        if (-not (Test-Filled $Gesture)) {
            Write-Output $row.badParam
            exit 1
        }
        $normalizedGesture = $Gesture.Trim().ToLowerInvariant()
        if (-not $gestureMap.ContainsKey($normalizedGesture)) {
            Write-Output $words.unknownGesture
            exit 1
        }
        $wireGesture = $gestureMap[$normalizedGesture]
        if ($wireGesture -eq 'misto' -and (-not (Test-Filled $Point) -or -not (Test-Filled $Target))) {
            Write-Output $words.needsEnds
            exit 1
        }
    }
    if ($wireAction -eq 'cekat' -and -not (Test-Filled $Text)) {
        Write-Output $row.needsText
        exit 1
    }
}

$repo = Split-Path -Parent $PSScriptRoot
$cfgPort = '8787'
$cfgPath = Join-Path $repo 'bridge\config.json'
if (Test-Path -LiteralPath $cfgPath) {
    try {
        $cfgJson = Get-Content -LiteralPath $cfgPath -Raw -Encoding UTF8 | ConvertFrom-Json
        if ($cfgJson.port) { $cfgPort = [string]$cfgJson.port }
    } catch {}
}
$port = if ($env:GROK_PHONE_PORT) { $env:GROK_PHONE_PORT.Trim() } else { $cfgPort }
$token = if ($env:GROK_PHONE_TOKEN) {
    $env:GROK_PHONE_TOKEN.Trim()
} else {
    $tokenPath = Join-Path $repo 'bridge\token.txt'
    (Get-Content -LiteralPath $tokenPath -Raw).Trim()
}
if (-not $token) { throw 'bridge token is empty' }

$body = [ordered]@{ akce = $wireAction }
if ($wireAction -eq 'prikaz' -or $wireAction -eq 'skript') {
    if ($Path) {
        if ([System.IO.Path]::IsPathRooted($Path)) { $body.cesta = $Path }
        else { $body.cesta = [System.IO.Path]::GetFullPath((Join-Path (Get-Location) $Path)) }
    } else { $body.text = $Text }
}
if ($wireAction -eq 'stahnout' -and $Path) { $body.cesta = $Path }
if ($wireAction -eq 'nahrat') {
    if ($Path) {
        if ([System.IO.Path]::IsPathRooted($Path)) { $body.cesta = $Path }
        else { $body.cesta = [System.IO.Path]::GetFullPath((Join-Path (Get-Location) $Path)) }
    }
    if ($Folder) { $body.slozka = $Folder }
}
if ($wireAction -eq 'instalace') {
    $body.cesta = $Path
    if ($Open) { $body.otevrit = $true }
}
if ($isScreenControl) {
    if (Test-Filled $Text) { $body.text = $Text }
    if (Test-Filled $Id) { $body.id = $Id }
    if (Test-Filled $Index) { $body.poradi = $Index }
    if (Test-Filled $Point) { $body.misto = $Point }
    if (Test-Filled $Target) { $body.cil = $Target }
    if (Test-Filled $Field) { $body.pole = $Field }
    if (Test-Filled $wireKey) { $body.klavesa = $wireKey }
    if (Test-Filled $wireGesture) { $body.gesto = $wireGesture }
    if (Test-Filled $OnlyInApp) { $body.jenVAplikaci = $OnlyInApp }
    if ($FullTree) { $body.celyStrom = $true }
    if ($IncludeNotificationShade) { $body.vcetneOznamovaciListy = $true }
    if ($wireAction -eq 'psat' -and $Replace) { $body.nahradit = $true }
}
if ($TimeoutSeconds -gt 0) { $body.casSekund = $TimeoutSeconds }
if ($SaveTo -and $wireAction -ne 'nahrat') { $body.ulozitDo = $SaveTo }
$screenLimit = @('prvky', 'klepnout', 'psat', 'klavesa', 'gesto') -contains $wireAction
$limit = if ($TimeoutSeconds -gt 0) { $TimeoutSeconds } elseif ($wireAction -eq 'stav') { 15 } elseif ($wireAction -eq 'snimek' -or $screenLimit) { 30 } elseif ($wireAction -eq 'cekat') { 10 } elseif ($wireAction -eq 'stahnout' -or $wireAction -eq 'nahrat' -or $wireAction -eq 'instalace') { 300 } else { 60 }
# Internal timeout test hooks (not agent parameters).
if ($wireAction -eq 'snimek' -and $env:GROK_PHONE_SNIMEK_ZKOUSKA -eq '1') { $body.zkouskaCekatSekund = $limit + 5 }
if (($wireAction -eq 'stahnout' -or $wireAction -eq 'nahrat') -and $env:GROK_PHONE_PRENOS_ZKOUSKA -eq '1') { $body.zkouskaCekatSekund = $limit + 5 }
if ($wireAction -eq 'instalace' -and $env:GROK_PHONE_INSTALACE_ZKOUSKA -eq '1') { $body.zkouskaCekatSekund = $limit + 5 }
if ($isScreenControl -and $env:GROK_PHONE_OVLADANI_ZKOUSKA -eq '1') { $body.zkouskaCekatSekund = $limit + 5 }
if ($wireAction -eq 'skript' -and $Strict) { $body.strict = $true }
$json = $body | ConvertTo-Json -Compress -Depth 6
$partItems = @($Part)
if ($Tail -gt 0) { $partItems += "last:$Tail" }
if ($partItems.Count -gt 0) {
    $pieces = foreach ($partItem in $partItems) {
        (Convert-PartToken $partItem) | ConvertTo-Json -Compress -Depth 5
    }
    $json = $json.TrimEnd('}') + ',"cast":[' + ($pieces -join ',') + ']}'
}

$timeout = if ($wireAction -eq 'snimek' -or $wireAction -eq 'stahnout' -or $wireAction -eq 'nahrat' -or $wireAction -eq 'instalace') { $limit + 300 } else { $limit + 60 }
$screenRunning = $null
if ($wireAction -eq 'stahnout' -or $wireAction -eq 'nahrat' -or $wireAction -eq 'instalace' -or $isScreenControl) {
    $deviceJs = ((Join-Path $repo 'bridge\device.mjs') -replace '\\', '/')
    $label = & node --input-type=module -e "import { formatLimit } from 'file:///$deviceJs'; process.stdout.write(formatLimit($limit))"
    if (-not $label) { throw 'limit label is empty' }
    if ($isScreenControl) {
        $screenRunning = $deviceSentences.ovladani.running.Replace('{limit}', $label)
    } else {
        $running = $transferSentences.$wireAction.running.Replace('{limit}', $label)
        [Console]::Error.WriteLine($running)
    }
}
$bytes = [System.Text.Encoding]::UTF8.GetBytes($json)

$response = Invoke-RestMethod `
    -Method Post `
    -Uri "http://127.0.0.1:$port/api/device" `
    -Headers @{ Authorization = "Bearer $token" } `
    -ContentType 'application/json; charset=utf-8' `
    -Body $bytes `
    -TimeoutSec $timeout

if ($null -eq $response.text) { throw 'device response has no text' }
if ($isScreenControl -and $response.text.StartsWith('Screen control timed out.') -and $screenRunning) {
    [Console]::Error.WriteLine($screenRunning)
}
Write-Output $response.text
if ($wireAction -eq 'snimek') {
    if ($response.text.StartsWith('Screenshot saved.')) { exit 0 }
    exit 1
}
if ($wireAction -eq 'stahnout') {
    if ($response.text.StartsWith('File downloaded.')) { exit 0 }
    exit 1
}
if ($wireAction -eq 'nahrat') {
    if ($response.text.StartsWith('File is on the phone.')) { exit 0 }
    exit 1
}
if ($wireAction -eq 'instalace') {
    if ($response.text.StartsWith('App installed.')) { exit 0 }
    exit 1
}
if ($isScreenControl) {
    if ($wireAction -eq 'prvky') {
        $failed = $response.text.StartsWith('Screen control did not run.') -or
            $response.text.StartsWith('Screen control timed out.') -or
            $response.text.StartsWith('Specify only one output filter.') -or
            $response.text.StartsWith('Phone is connected. Shizuku-Next is running. The screen is locked.') -or
            $response.text.StartsWith('The notification shade is open. Pass') -or
            $response.text.StartsWith('A different app is in the foreground.') -or
            $response.text.StartsWith('Elements does not accept')
        if ($failed) { exit 1 }
        exit 0
    }
    $ok = $response.text.StartsWith('Tapped.') -or
        $response.text.StartsWith('Text entered.') -or
        $response.text.StartsWith('Key pressed.') -or
        $response.text.StartsWith('Gesture completed.') -or
        $response.text.StartsWith('Text is on screen.')
    if ($ok) { exit 0 }
    exit 1
}
