@echo off
rem Foreground wrapper for Task Scheduler. Do not detach — the task stays running
rem while Node listens on the configured bridge port (bridge/config.json or 8787).
setlocal
set "BRIDGE=%~dp0..\bridge"
set "NODE="
for /f "delims=" %%I in ('where node 2^>nul') do if not defined NODE set "NODE=%%I"
if not defined NODE set "NODE=C:\Program Files\nodejs\node.exe"
if not exist "%NODE%" (
  echo missing node.exe>> "%BRIDGE%\bridge.err.log"
  exit /b 1
)
cd /d "%BRIDGE%"
rem Node stderr goes to node.err.log. bridge.err.log is rotated by server.mjs
rem and must not stay open on this process.
"%NODE%" "%BRIDGE%\server.mjs" >> "%BRIDGE%\bridge.log" 2>> "%BRIDGE%\node.err.log"
exit /b %ERRORLEVEL%
