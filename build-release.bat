@echo off
rem ==========================================================================
rem  OmniChat - one-click signed release build for Windows.
rem  Double-click this file. Everything else (JDK/SDK detection, signing key,
rem  checks, build, verification, publication to dist\) is automatic.
rem
rem  Optional switches:
rem    /nopause   do not wait for a key press at the end (automation)
rem    /install   also install dist\app-release.apk on the connected phone (adb install -r)
rem    /dev       debug build, install and launch on the connected phone
rem ==========================================================================
setlocal EnableExtensions DisableDelayedExpansion
pushd "%~dp0" || exit /b 1
set "RC=1"
set "NO_PAUSE=0"
set "MODE=release"

:parse
if "%~1"=="" goto parsed
if /I "%~1"=="/nopause" set "NO_PAUSE=1"
if /I "%~1"=="/install" set "MODE=install"
if /I "%~1"=="/dev" set "MODE=dev"
if /I "%~1"=="/help" goto usage
if /I "%~1"=="/?" goto usage
shift
goto parse

:parsed
if not exist "scripts\build-release.ps1" (
    echo ERROR: Project delivery is incomplete: missing scripts\build-release.ps1.
    goto done
)
"%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe" -NoLogo -NoProfile -NonInteractive -ExecutionPolicy Bypass -File "scripts\build-release.ps1" -Mode %MODE%
set "RC=%ERRORLEVEL%"
goto done

:usage
echo Usage: build-release.bat [/nopause] [/install ^| /dev]
set "RC=0"

:done
if not "%RC%"=="0" (
    echo.
    echo BUILD FAILED - read the message above. Full log: .build-local\logs
)
popd
if "%NO_PAUSE%"=="0" pause
exit /b %RC%
