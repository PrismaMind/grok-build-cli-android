#Requires -Version 7.0
# Shared by start-bridge.ps1 and apply-bridge-restart.ps1.
# Dot-source only. Running this file does not stop or start anything.

function Get-ProcessIdChain {
    param([int]$ProcessId = $PID, [int]$MaxDepth = 16)
    $chain = @()
    $current = $ProcessId
    for ($i = 0; $i -lt $MaxDepth; $i++) {
        $proc = Get-CimInstance Win32_Process -Filter "ProcessId=$current" -ErrorAction SilentlyContinue
        if (-not $proc) { break }
        $chain += [int]$proc.ProcessId
        $parent = [int]$proc.ParentProcessId
        if ($parent -le 0 -or $parent -eq $current) { break }
        $current = $parent
    }
    return $chain
}

function Test-ListenerScript {
    param($Proc, [string]$Script)
    if (-not $Proc -or $Proc.Name -ne 'node.exe') { return $false }
    $cli = Join-Path $PSScriptRoot '..\bridge\listener-pids.mjs'
    & node $cli --match $Proc.CommandLine $Script
    return $LASTEXITCODE -eq 0
}

function Test-BridgeProcess {
    param($Proc)
    return Test-ListenerScript $Proc 'server.mjs'
}

function Test-HostProcess {
    param($Proc)
    return Test-ListenerScript $Proc 'host.mjs'
}

function Test-DescendedFromBridge {
    param([int]$ProcessId = $PID)
    foreach ($id in @(Get-ProcessIdChain -ProcessId $ProcessId)) {
        $proc = Get-CimInstance Win32_Process -Filter "ProcessId=$id" -ErrorAction SilentlyContinue
        if (Test-BridgeProcess $proc) { return $true }
    }
    return $false
}

function Get-BridgeListenerPids {
    param([int]$Port = 8787)
    $listeners = @(netstat -ano | Where-Object { $_ -match ":$Port\s+" -and $_ -match 'LISTENING' } | ForEach-Object {
        if ($_ -match '(\d+)\s*$') { [int]$Matches[1] }
    } | Where-Object { $_ -and $_ -ne 0 } | Select-Object -Unique)
    $matched = @()
    foreach ($procId in $listeners) {
        $owner = Get-CimInstance Win32_Process -Filter "ProcessId=$procId" -ErrorAction SilentlyContinue
        if (Test-BridgeProcess $owner) { $matched += [int]$procId }
    }
    return $matched
}

function Get-HostListenerPids {
    param([int]$Port = 8788)
    $listeners = @(netstat -ano | Where-Object { $_ -match ":$Port\s+" -and $_ -match 'LISTENING' } | ForEach-Object {
        if ($_ -match '(\d+)\s*$') { [int]$Matches[1] }
    } | Where-Object { $_ -and $_ -ne 0 } | Select-Object -Unique)
    $matched = @()
    foreach ($procId in $listeners) {
        $owner = Get-CimInstance Win32_Process -Filter "ProcessId=$procId" -ErrorAction SilentlyContinue
        if (Test-HostProcess $owner) { $matched += [int]$procId }
    }
    return $matched
}

function Stop-HostListener {
    param([int]$Port = 8788)
    $protected = @(Get-ProcessIdChain -ProcessId $PID)
    $stopped = @()
    foreach ($procId in @(Get-HostListenerPids -Port $Port)) {
        if ($protected -contains $procId) { continue }
        $children = @(Get-CimInstance Win32_Process -Filter "ParentProcessId=$procId" -ErrorAction SilentlyContinue)
        foreach ($child in $children) {
            if ($child.Name -ne 'grok.exe') { continue }
            if ($protected -contains [int]$child.ProcessId) { continue }
            $keepNative = $PSNativeCommandUseErrorActionPreference
            $PSNativeCommandUseErrorActionPreference = $false
            & cmd.exe /c "taskkill /PID $($child.ProcessId) /T /F >NUL 2>&1"
            $PSNativeCommandUseErrorActionPreference = $keepNative
        }
        Stop-Process -Id $procId -Force -ErrorAction SilentlyContinue
        $stopped += [int]$procId
    }
    Write-Output -NoEnumerate $stopped
}

function Stop-BridgeListener {
    param([int]$Port = 8787)
    # Never kill the process that is performing the restart, even if the
    # listener walk is wrong. A phone grok.exe is a child of node, and
    # taskkill /T on that grok also kills the shell running underneath it.
    $protected = @(Get-ProcessIdChain -ProcessId $PID)
    $stopped = @()
    foreach ($procId in @(Get-BridgeListenerPids -Port $Port)) {
        if ($protected -contains $procId) { continue }
        $children = @(Get-CimInstance Win32_Process -Filter "ParentProcessId=$procId" -ErrorAction SilentlyContinue)
        foreach ($child in $children) {
            if ($child.Name -ne 'grok.exe') { continue }
            if ($protected -contains [int]$child.ProcessId) { continue }
            $keepNative = $PSNativeCommandUseErrorActionPreference
            $PSNativeCommandUseErrorActionPreference = $false
            & cmd.exe /c "taskkill /PID $($child.ProcessId) /T /F >NUL 2>&1"
            $PSNativeCommandUseErrorActionPreference = $keepNative
        }
        Stop-Process -Id $procId -Force -ErrorAction SilentlyContinue
        $stopped += [int]$procId
    }
    Write-Output -NoEnumerate $stopped
}

function Get-NodeExecutable {
    $cmd = Get-Command node -ErrorAction SilentlyContinue
    if ($cmd -and $cmd.Source) { return $cmd.Source }
    $fallback = 'C:\Program Files\nodejs\node.exe'
    if (Test-Path -LiteralPath $fallback) { return $fallback }
    throw 'Node.js was not found on PATH or at C:\Program Files\nodejs\node.exe. Install Node.js 22+ first.'
}

function Get-LocalBridgeConfig {
    param([Parameter(Mandatory)][string]$Root)
    $cfgPath = Join-Path $Root 'bridge\config.json'
    $file = $null
    if (Test-Path -LiteralPath $cfgPath) {
        $file = Get-Content -LiteralPath $cfgPath -Raw -Encoding UTF8 | ConvertFrom-Json
    }
    $defaultProjects = Join-Path $env:USERPROFILE 'projects'
    $projectsDir = if ($env:GROK_PROJECTS_DIR) { $env:GROK_PROJECTS_DIR }
        elseif ($file -and $file.projectsDir) { [string]$file.projectsDir }
        else { $defaultProjects }
    $port = if ($env:GROK_PHONE_PORT) { [int]$env:GROK_PHONE_PORT }
        elseif ($file -and $file.port) { [int]$file.port }
        else { 8787 }
    $hostPort = if ($env:GROK_PHONE_HOST_PORT) { [int]$env:GROK_PHONE_HOST_PORT }
        elseif ($file -and $file.hostPort) { [int]$file.hostPort }
        else { 8788 }
    $bindHost = if ($env:GROK_PHONE_HOST) { $env:GROK_PHONE_HOST }
        elseif ($file -and $file.host) { [string]$file.host }
        else { '0.0.0.0' }
    return [ordered]@{
        projectsDir = $projectsDir
        port        = $port
        hostPort    = $hostPort
        host        = $bindHost
    }
}

function Start-HostProcess {
    param([Parameter(Mandatory)][string]$Root)
    $bridge = Join-Path $Root 'bridge'
    $node = Get-NodeExecutable
    $log = Join-Path $bridge 'host.log'
    $err = Join-Path $bridge 'host.err.log'
    $hostScript = Join-Path $bridge 'host.mjs'
    return Start-Process -FilePath $node -ArgumentList @($hostScript) `
        -WorkingDirectory $bridge -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput $log -RedirectStandardError $err
}

function Wait-HostReady {
    param(
        [Parameter(Mandatory)][string]$Root,
        [int]$HostPort = 8788,
        [int]$Tries = 40
    )
    $node = Get-NodeExecutable
    $statusScript = Join-Path $Root 'bridge\host-status.mjs'
    for ($i = 0; $i -lt $Tries; $i++) {
        Start-Sleep -Milliseconds 250
        $raw = & $node $statusScript "$HostPort" 2>$null
        if ($LASTEXITCODE -eq 0 -and $raw) {
            return [string]($raw -join "`n").Trim()
        }
    }
    return $null
}

function Start-BridgeProcess {
    param([Parameter(Mandatory)][string]$Root)
    $bridge = Join-Path $Root 'bridge'
    $node = Get-NodeExecutable
    $log = Join-Path $bridge 'bridge.log'
    $err = Join-Path $bridge 'node.err.log'
    $server = Join-Path $bridge 'server.mjs'
    return Start-Process -FilePath $node -ArgumentList @($server) `
        -WorkingDirectory $bridge -PassThru -WindowStyle Hidden `
        -RedirectStandardOutput $log -RedirectStandardError $err
}

function Start-BridgeBreakaway {
    param([Parameter(Mandatory)][string]$Root)
    $launch = Join-Path $Root 'scripts\launch-bridge.ps1'
    $pwsh = (Get-Command pwsh -ErrorAction Stop).Source
    $command = "`"$pwsh`" -NoProfile -WindowStyle Hidden -File `"$launch`""
    $result = Invoke-CimMethod -ClassName Win32_Process -MethodName Create -Arguments @{
        CommandLine = $command
        CurrentDirectory = $Root
    }
    if ($result.ReturnValue -ne 0) {
        throw "bridge breakaway failed ($($result.ReturnValue))"
    }
    return [int]$result.ProcessId
}

function Wait-PortFree {
    param([int]$Port = 8787, [int]$Tries = 40)
    for ($i = 0; $i -lt $Tries; $i++) {
        $busy = @(netstat -ano | Where-Object { $_ -match ":$Port\s+" -and $_ -match 'LISTENING' })
        if ($busy.Count -eq 0) { return $true }
        Start-Sleep -Milliseconds 250
    }
    return $false
}

function Wait-BridgeHealth {
    param([int]$Port = 8787, [int]$Tries = 40)
    for ($i = 0; $i -lt $Tries; $i++) {
        Start-Sleep -Milliseconds 250
        try {
            $h = Invoke-WebRequest -Uri "http://127.0.0.1:$Port/health" -UseBasicParsing -TimeoutSec 2
            return [string]$h.Content
        } catch {
            if ($i -eq ($Tries - 1)) { return $null }
        }
    }
    return $null
}
