@echo off
setlocal EnableExtensions
title Hackura Precision Launcher - Windows Installer

set "SCRIPT_DIR=%~dp0"
set "PS_SCRIPT=%SCRIPT_DIR%install-hackura-launcher.ps1"

if not exist "%PS_SCRIPT%" (
    echo [ERROR] Could not find install-hackura-launcher.ps1 next to this launcher.
    echo         Make sure you extracted the entire ZIP archive before running.
    echo.
    pause
    exit /b 1
)

rem Locate PowerShell cleanly: prefer built-in Windows PowerShell 5.1, fallback to PowerShell 7 (pwsh).
set "PS_EXE=%SystemRoot%\System32\WindowsPowerShell\v1.0\powershell.exe"
if not exist "%PS_EXE%" (
    for /f "delims=" %%I in ('where pwsh.exe 2^>nul') do if not defined PS_FOUND (
        set "PS_EXE=%%I"
        set "PS_FOUND=1"
    )
)
if not exist "%PS_EXE%" (
    for /f "delims=" %%I in ('where powershell.exe 2^>nul') do if not defined PS_FOUND (
        set "PS_EXE=%%I"
        set "PS_FOUND=1"
    )
)
if not exist "%PS_EXE%" (
    echo [ERROR] Neither Windows PowerShell nor PowerShell 7 was found on this PC.
    echo.
    pause
    exit /b 1
)

rem Detect double-click launch safely even if folder path contains spaces, parentheses, or ampersands.
set "SHOULD_PAUSE=0"
setlocal EnableDelayedExpansion
set "LC=!CMDCMDLINE!"
set "LC=!LC:"=!"
if /i not "!LC:/c=!"=="!LC!" (
    endlocal & set "SHOULD_PAUSE=1"
) else (
    endlocal
)

rem Default to automatic installation when double-clicked or run with no arguments.
if "%~1"=="" (
    echo ===========================================================================
    echo   Hackura Precision Launcher - Windows Installer
    echo   Launching guided installation ^(Vehicle -^> Phone^)...
    echo ===========================================================================
    echo.
    "%PS_EXE%" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%PS_SCRIPT%" auto
) else (
    "%PS_EXE%" -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%PS_SCRIPT%" %*
)

set "RC=%ERRORLEVEL%"

if "%RC%"=="1" (
    echo.
    echo [INFO] If Windows blocked script execution due to a corporate/enterprise Group Policy
    echo        ^(which overrides -ExecutionPolicy Bypass^), run from an allowed machine or contact
    echo        your IT administrator. No permanent system policy settings were modified.
)

if "%SHOULD_PAUSE%"=="1" (
    echo.
    pause
)

endlocal & exit /b %RC%
