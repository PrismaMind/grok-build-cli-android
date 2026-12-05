@echo off
rem Foreground wrapper for Task Scheduler. The task stays up while the host listens.
setlocal
set "BRIDGE=%~dp0..\bridge"
set "NODE="
for /f "delims=" %%I in ('where node 2^>nul') do if not defined NODE set "NODE=%%I"
if not defined NODE set "NODE=C:\Program Files\nodejs\node.exe"
set "GROK_PHONE_ROLE=host"
if not exist "%NODE%" (
  echo missing node.exe>> "%BRIDGE%\host.err.log"
  exit /b 1
)
cd /d "%BRIDGE%"
"%NODE%" "%BRIDGE%\host.mjs" >> "%BRIDGE%\host.log" 2>> "%BRIDGE%\host.err.log"
exit /b %ERRORLEVEL%
