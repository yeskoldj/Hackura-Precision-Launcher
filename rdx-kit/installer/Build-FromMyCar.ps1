#Requires -Version 5.1
# Build Hackura from YOUR car and stage it for the installer. Parked, car connected by USB. Optional command-line
# alternative to the installer's "Build from car" button; this script lives in the installer\ folder.
# Prereqs: JDK 17 and the Android SDK (build-tools 32.0.0 + platform-tools). Pass their locations or edit build-config.json.
param(
    [switch]$SkipCompat,    # skip the compatibility check (not recommended on a new car)
    [string]$JavaHome = '', # optional override: JDK 17 home (auto-detected if blank)
    [string]$Sdk = ''       # optional override: Android SDK root with build-tools 32.0.0 (auto-detected if blank)
)
$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$installer = Join-Path $here 'Hackura-Installer.ps1'
# Optional overrides: write them into build-config.json so the installer's "Build from car" uses them. Otherwise the
# installer auto-detects JDK 17 (JAVA_HOME / Program Files / Android Studio's JDK) and the Android SDK (ANDROID_HOME /
# the default Android Studio SDK), so there is normally nothing to set by hand.
if ($JavaHome -or $Sdk) {
    $cfgFile = Join-Path $here 'build-config.json'
    $cfg = Get-Content $cfgFile -Raw | ConvertFrom-Json
    if ($JavaHome) { $cfg.javaHome = $JavaHome }
    if ($Sdk) { $cfg.sdk = $Sdk }
    $cfg | ConvertTo-Json | Set-Content $cfgFile
}
# 1. Compatibility first (the installer auto-detects the single connected car).
if (-not $SkipCompat) {
    Write-Host 'Checking compatibility...' -ForegroundColor Cyan
    & $installer -Action Compat
    Write-Host 'If the car is NOT a match above, stop and send the report to the Hackura developer.' -ForegroundColor Yellow
}
# 2. Build from the car and stage it. The installer finds JDK 17 + the Android SDK automatically, pulls the car's
#    material read-only, compiles, keeps the owner signing key in owner-key\ (across builds), and stages app\ so the
#    installer becomes a full installer instead of check-only.
Write-Host 'Building Hackura from your car...' -ForegroundColor Cyan
& $installer -Action Build
Write-Host ''
Write-Host 'If it built, run Hackura-Installer.cmd in the kit folder and click Install / Update.' -ForegroundColor Green
Write-Host 'work\ (car credentials + app) and owner-key\ (your signing key) are LOCAL ONLY - never share them.' -ForegroundColor Yellow
