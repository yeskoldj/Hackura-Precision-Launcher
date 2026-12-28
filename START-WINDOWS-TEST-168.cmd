@echo off
setlocal
title Hackura Precision Launcher v5.6.6 / mirror35 - Experimental Firmware 168 Test
cd /d "%~dp0"

:menu
cls
echo ===========================================================================
echo   Hackura Precision Launcher v5.6.6 / mirror35 (EXPERIMENTAL TEST: inc 168)
echo   2021 Acura RDX (DENSO gen1CBD_HS, incremental 168) - PARKED TESTING ONLY
echo ===========================================================================
echo.
echo   This package uses the official Universal Zero-OEM mirror35 APK with an
echo   explicit experimental compat profile for incremental 168. All safety
echo   checks remain enabled. Do NOT treat as confirmed until parked testing
echo   completes.
echo.
echo   Before running:
echo     - Park the car with ignition ON and unplug your phone.
echo     - Enable USB Mode = ADB on the car and plug in your laptop USB cable.
echo.
echo   [1] Full Guided Install (Vehicle mirror35 + Phone App v5.6.6)
echo   [2] Install Vehicle Only (Check -^> Compat -^> StageUniversal -^> Install)
echo   [3] Compatibility Check Only (Read-Only, installs nothing)
echo   [4] Collect Car Logs (saves to rdx-kit\installer\car-logs\)
echo   [5] Optional: Save Read-Only OEM Hash Check (no binaries copied)
echo   [6] ROLLBACK: Uninstall Hackura + Save Car Logs (returns car to stock)
echo   [0] Exit
echo.
set /p choice=Select an option [0-6]: 

if "%choice%"=="1" goto do_auto
if "%choice%"=="2" goto do_vehicle
if "%choice%"=="3" goto do_compat
if "%choice%"=="4" goto do_logs
if "%choice%"=="5" goto do_hashes
if "%choice%"=="6" goto do_uninstall
if "%choice%"=="0" goto end
echo Invalid choice.
pause
goto menu

:do_auto
echo.
powershell -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0install-hackura-launcher.ps1" auto
echo.
echo REMINDER: Unplug your laptop, then power the car OFF and back ON.
echo (Power-cycling automatically exits ADB and restores CarPlay/Android Auto USB mode.)
pause
goto menu

:do_vehicle
echo.
powershell -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0install-hackura-launcher.ps1" vehicle
echo.
echo REMINDER: Unplug your laptop, then power the car OFF and back ON.
echo (Power-cycling automatically exits ADB and restores CarPlay/Android Auto USB mode.)
pause
goto menu

:do_compat
echo.
powershell -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0rdx-kit\installer\Hackura-Installer.ps1" -Action Compat
echo.
pause
goto menu

:do_logs
echo.
powershell -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0rdx-kit\installer\Hackura-Installer.ps1" -Action SaveLogs
echo.
echo Car logs saved under: %~dp0rdx-kit\installer\car-logs\
pause
goto menu

:do_hashes
echo.
set "ADB=%~dp0rdx-kit\installer\adb\adb.exe"
set "OUT=%~dp0rdx-kit\installer\reports\inc168-oem-hashes.txt"
if not exist "%~dp0rdx-kit\installer\reports" mkdir "%~dp0rdx-kit\installer\reports"
echo Running read-only metadata/hash check (no OEM files are pulled)...
(
  echo === Hackura Read-Only OEM Hash Check (incremental 168) ===
  "%ADB%" shell getprop ro.build.fingerprint
  "%ADB%" shell getprop ro.build.display.id
  "%ADB%" shell getprop ro.build.version.incremental
  echo --- libautoreceiver_jni.so target ---
  "%ADB%" shell ls -la /system/lib/libautoreceiver_jni.so
  "%ADB%" shell md5 /system/lib/libautoreceiver_jni.so
  echo --- AndroidAuto.apk ---
  "%ADB%" shell ls -la /system/app/AndroidAuto/AndroidAuto.apk
  "%ADB%" shell md5 /system/app/AndroidAuto/AndroidAuto.apk
  echo --- Key Honda Framework JARs ---
  "%ADB%" shell md5 /system/framework/com.honda.auto.navigation.jar /system/framework/honda-lib.jar /system/framework/honda-manager.jar
) > "%OUT%" 2>&1
type "%OUT%"
echo.
echo Saved to: %OUT%
pause
goto menu

:do_uninstall
echo.
echo Starting safe rollback (saves car logs first, then uninstalls Hackura and restores settings)...
powershell -NoLogo -NoProfile -ExecutionPolicy Bypass -File "%~dp0rdx-kit\installer\Hackura-Installer.ps1" -Action Uninstall -SaveLogs
echo.
echo Rollback finished. Unplug your laptop and power-cycle the vehicle.
pause
goto menu

:end
endlocal
exit /b 0
