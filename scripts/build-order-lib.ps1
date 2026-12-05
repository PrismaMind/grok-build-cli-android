# Rebuild app/src/main/assets/libgrokorder.so from app/src/main/cpp/libgrokorder.c.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$ndk = Get-ChildItem "$env:LOCALAPPDATA\Android\Sdk\ndk" -Directory | Sort-Object Name -Descending | Select-Object -First 1
if (-not $ndk) { throw 'Android NDK is not installed' }
$clang = Join-Path $ndk.FullName 'toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android24-clang.cmd'
$src = Join-Path $root 'app\src\main\cpp\libgrokorder.c'
$out = Join-Path $root 'app\src\main\assets\libgrokorder.so'
& $clang -shared -fPIC -O2 -ldl -o $out $src
if ($LASTEXITCODE -ne 0) { throw "clang exited $LASTEXITCODE" }
Get-Item -LiteralPath $out | Select-Object FullName, Length
