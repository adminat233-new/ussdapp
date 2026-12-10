@echo off
setlocal
set CSC=C:\Windows\Microsoft.NET\Framework64\v4.0.30319\csc.exe
if not exist "%CSC%" set CSC=C:\Windows\Microsoft.NET\Framework\v4.0.30319\csc.exe
if not exist "%TEMP%" set TEMP=%LOCALAPPDATA%\Temp
if not exist "%TMP%" set TMP=%TEMP%

powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0sync_crypto.ps1"
if errorlevel 1 (
    echo CRYPTO SYNC FAILED
    exit /b 1
)

echo Compiling headless relay with %CSC% ...
"%CSC%" /nologo /target:exe /platform:anycpu /optimize+ ^
  /out:"%~dp0ussd-relayd.exe" ^
  /r:System.dll /r:System.Core.dll /r:System.Security.dll /r:System.Numerics.dll ^
  "%~dp0Program.cs" "%~dp0Shims.cs" "%~dp0VoipCrypto.g.cs" ^
  "%~dp0..\Csharp\CallServer.cs" ^
  "%~dp0..\Csharp\Security.cs" ^
  "%~dp0..\Csharp\NumberLease.cs"
if errorlevel 1 (
    echo BUILD FAILED
    exit /b 1
)
echo BUILD OK: %~dp0ussd-relayd.exe
