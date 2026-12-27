# Hackura Precision Edition (0.9-T400-mirror35 + Hackura Launcher v5.6.6) - Windows PowerShell CLI Installer
# Supported vehicles: Acura RDX (2019-2021) & Acura TLX (2021-2023)
# Core Hackura by bustinjon: https://github.com/bustinjon/RDX-ReverseEngineering-public
# Precision Launcher, Hackura Launcher & Windows CLI by: Yeremi Rosa (@yeskoldj)
# Works on Windows PowerShell 5.1 (built into Windows) and PowerShell 7+. Pure CLI, no GUI.
# ASCII-only file so Windows PowerShell 5.1 parses cleanly without a BOM.
param(
    [Parameter(Position = 0)]
    [string]$Command = '',
    [switch]$AllowUntested
)

$ErrorActionPreference = 'Stop'

$RootDir = $PSScriptRoot
$RdxKit = Join-Path $RootDir 'rdx-kit'
$VehicleInstaller = Join-Path $RdxKit 'installer\Hackura-Installer.ps1'
$PhoneDir = Join-Path $RootDir 'phone-app'
$PhoneApk = Join-Path $PhoneDir 'HackuraLauncher.apk'
$PhonePkg = 'com.ysk.hackuracast'

function Find-Adb {
    $candidates = @(
        (Join-Path $RdxKit 'installer\adb\adb.exe'),
        (Join-Path $RdxKit 'prereqs\android-sdk\platform-tools\adb.exe'),
        (Join-Path $env:USERPROFILE 'HackuraKit-T400\prereqs\android-sdk\platform-tools\adb.exe')
    )
    foreach ($c in $candidates) {
        if ($c -and (Test-Path -LiteralPath $c)) { return $c }
    }
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    return ''
}

function Find-Jdk17 {
    $candidates = @(
        (Join-Path $RdxKit 'prereqs\jdk17'),
        $env:JAVA_HOME,
        (Join-Path $env:USERPROFILE 'HackuraKit-T400\prereqs\jdk17')
    )
    foreach ($c in $candidates) {
        if (-not $c) { continue }
        $javac = Join-Path $c 'bin\javac.exe'
        if (Test-Path -LiteralPath $javac) {
            $ver = (& $javac -version 2>&1) -join ' '
            if ($ver -match 'javac\s+17(\.|\s|$)') { return $c }
        }
    }
    return ''
}

function Find-AndroidSdk {
    $candidates = @(
        (Join-Path $RdxKit 'prereqs\android-sdk'),
        $env:ANDROID_HOME,
        $env:ANDROID_SDK_ROOT,
        (Join-Path $env:LOCALAPPDATA 'Android\Sdk'),
        (Join-Path $env:USERPROFILE 'HackuraKit-T400\prereqs\android-sdk')
    )
    foreach ($c in $candidates) {
        if (-not $c) { continue }
        $aapt = Join-Path $c 'build-tools\32.0.0\aapt.exe'
        $jar = Join-Path $c 'platforms\android-33\android.jar'
        if ((Test-Path -LiteralPath $aapt) -and (Test-Path -LiteralPath $jar)) { return $c }
    }
    return ''
}

function Invoke-VehicleAction {
    param(
        [Parameter(Mandatory = $true)][string]$Action,
        [switch]$PassAllowUntested
    )
    if (-not (Test-Path -LiteralPath $VehicleInstaller)) {
        throw "Vehicle installer script not found: $VehicleInstaller"
    }
    $adb = Find-Adb
    $invokeArgs = @{ Action = $Action }
    if ($adb) { $invokeArgs['AdbPath'] = $adb }
    if ($PassAllowUntested -and $AllowUntested) { $invokeArgs['AllowUntested'] = $true }
    & $VehicleInstaller @invokeArgs
    return $LASTEXITCODE
}

function Invoke-VehicleStepCaptured {
    param(
        [Parameter(Mandatory = $true)][string]$Action,
        [switch]$PassAllowUntested
    )
    $adb = Find-Adb
    $psExe = (Get-Process -Id $PID).Path
    $argList = @('-NoLogo', '-NoProfile', '-ExecutionPolicy', 'Bypass', '-File', $VehicleInstaller, '-Action', $Action)
    if ($adb) { $argList += @('-AdbPath', $adb) }
    if ($PassAllowUntested -and $AllowUntested) { $argList += '-AllowUntested' }

    $lines = New-Object System.Collections.ArrayList
    & $psExe @argList 2>&1 | ForEach-Object {
        $s = $_.ToString()
        [void]$lines.Add($s)
        Write-Host $s
    }
    return @{
        ExitCode = $LASTEXITCODE
        Output   = ($lines -join "`n")
    }
}

function Install-Vehicle {
    Write-Host '=== [Acura RDX / TLX] Installing Hackura Precision Launcher 0.9-T400-mirror35 ==='
    Write-Host 'Guarded flow: 1. Check -> 2. Compat -> 3. Build -> 4. Install'
    Write-Host ''

    Write-Host '>>> [Step 1/4] Checking vehicle connection (RDX / TLX)...'
    $r1 = Invoke-VehicleStepCaptured -Action 'Check'
    if ($r1.ExitCode -ne 0 -or ($r1.Output -notmatch 'Car connected:')) {
        Write-Host 'AUTO STOPPED at Step 1/4 (Check car): vehicle not connected or not authorized over ADB.' -ForegroundColor Red
        return $false
    }

    Write-Host ''
    Write-Host '>>> [Step 2/4] Verifying head unit compatibility (RDX / TLX)...'
    $r2 = Invoke-VehicleStepCaptured -Action 'Compat'
    if (-not $AllowUntested) {
        if ($r2.ExitCode -ne 0 -or ($r2.Output -notmatch 'This head unit matches a tested head unit')) {
            Write-Host 'AUTO STOPPED at Step 2/4 (Compatibility): head unit did NOT match a tested RDX/TLX profile.' -ForegroundColor Red
            Write-Host 'Check the report inside rdx-kit\installer\reports\ before proceeding.' -ForegroundColor Yellow
            return $false
        }
    }

    Write-Host ''
    Write-Host '>>> [Step 3/4] Preparing Hackura 0.9-T400-mirror35 (Universal Zero-OEM fast path)...'
    $r3u = Invoke-VehicleStepCaptured -Action 'StageUniversal'
    if ($r3u.ExitCode -ne 0) {
        Write-Host 'AUTO STOPPED at Step 3/4 (Universal staging failed).' -ForegroundColor Red
        return $false
    }
    if ($r3u.Output -notmatch 'UNIVERSAL_STAGED_READY') {
        Write-Host '>>> [Step 3/4] Building legacy per-owner Hackura 0.9-T400-mirror35 from your vehicle...'
        $r3 = Invoke-VehicleStepCaptured -Action 'Build'
        if ($r3.ExitCode -ne 0) {
            Write-Host 'AUTO STOPPED at Step 3/4 (Build failed).' -ForegroundColor Red
            return $false
        }
    }

    Write-Host ''
    Write-Host '>>> [Step 4/4] Installing Hackura 0.9-T400-mirror35 onto Acura head unit...'
    $r4 = Invoke-VehicleStepCaptured -Action 'Install' -PassAllowUntested
    if ($r4.ExitCode -ne 0) {
        Write-Host 'AUTO STOPPED at Step 4/4 (Install failed).' -ForegroundColor Red
        return $false
    }

    Write-Host ''
    Write-Host '**  Vehicle install complete (Hackura 0.9-T400-mirror35 for Acura RDX / TLX).' -ForegroundColor Green
    return $true
}

function Build-PhoneApk {
    $jdk = Find-Jdk17
    $sdk = Find-AndroidSdk
    if (-not $jdk -or -not $sdk) {
        Write-Host 'ERROR: JDK 17 and Android SDK (android-33 + build-tools 32.0.0) are required to rebuild phone-app.' -ForegroundColor Red
        Write-Host '       Tip: run ".\install-hackura-launcher.ps1 vehicle" first (it auto-downloads prereqs into rdx-kit\prereqs\),' -ForegroundColor Yellow
        Write-Host '       or use the prebuilt signed phone-app\HackuraLauncher.apk directly with ".\install-hackura-launcher.ps1 phone".' -ForegroundColor Yellow
        return $false
    }

    $javac = Join-Path $jdk 'bin\javac.exe'
    $jar = Join-Path $jdk 'bin\jar.exe'
    $java = Join-Path $jdk 'bin\java.exe'
    $keytool = Join-Path $jdk 'bin\keytool.exe'
    $bt = Join-Path $sdk 'build-tools\32.0.0'
    $aapt = Join-Path $bt 'aapt.exe'
    $zipalign = Join-Path $bt 'zipalign.exe'
    $d8Jar = Join-Path $bt 'lib\d8.jar'
    $apksignerJar = Join-Path $bt 'lib\apksigner.jar'
    $androidJar = Join-Path $sdk 'platforms\android-33\android.jar'

    $buildDir = Join-Path $PhoneDir 'build'
    if (Test-Path -LiteralPath $buildDir) { Remove-Item -LiteralPath $buildDir -Recurse -Force }
    $classesDir = Join-Path $buildDir 'classes'
    $dexDir = Join-Path $buildDir 'dex'
    New-Item -ItemType Directory -Path $classesDir -Force | Out-Null
    New-Item -ItemType Directory -Path $dexDir -Force | Out-Null

    $javaFiles = Get-ChildItem -LiteralPath (Join-Path $PhoneDir 'src\com\ysk\hackuracast') -Filter '*.java' | ForEach-Object { $_.FullName }

    Write-Host '=== 1/5 Compiling Hackura Launcher Java sources (JDK 17 -> Android API 29-33) ==='
    & $javac -encoding UTF-8 --release 8 -nowarn '-Xlint:-options' -classpath $androidJar -d $classesDir @javaFiles
    if ($LASTEXITCODE -ne 0) { return $false }

    Write-Host '=== 2/5 DEXing with D8 ==='
    $classesJar = Join-Path $buildDir 'classes.jar'
    & $jar cf $classesJar -C $classesDir .
    if ($LASTEXITCODE -ne 0) { return $false }
    & $java -cp $d8Jar com.android.tools.r8.D8 --min-api 29 --lib $androidJar --output $dexDir $classesJar
    if ($LASTEXITCODE -ne 0) { return $false }

    Write-Host '=== 3/5 Packaging APK with aapt ==='
    $baseApk = Join-Path $buildDir 'base.apk'
    $unsignedApk = Join-Path $buildDir 'unsigned.apk'
    & $aapt package -f -M (Join-Path $PhoneDir 'AndroidManifest.xml') -S (Join-Path $PhoneDir 'res') -A (Join-Path $PhoneDir 'assets') -I $androidJar -F $baseApk
    if ($LASTEXITCODE -ne 0) { return $false }
    Copy-Item -LiteralPath $baseApk -Destination $unsignedApk -Force

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::Open($unsignedApk, [System.IO.Compression.ZipArchiveMode]::Update)
    try {
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, (Join-Path $dexDir 'classes.dex'), 'classes.dex', [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    } finally {
        $zip.Dispose()
    }

    Write-Host '=== 4/5 Aligning & signing HackuraLauncher.apk ==='
    $alignedApk = Join-Path $buildDir 'aligned.apk'
    & $zipalign -f 4 $unsignedApk $alignedApk
    if ($LASTEXITCODE -ne 0) { return $false }

    $ks = Join-Path $PhoneDir 'hackuracast-signing.p12'
    $passFile = Join-Path $PhoneDir 'hackuracast-signing.pass'
    if (-not (Test-Path -LiteralPath $ks)) {
        if (-not (Test-Path -LiteralPath $passFile)) {
            $rngBytes = New-Object byte[] 24
            [System.Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($rngBytes)
            $genPass = [Convert]::ToBase64String($rngBytes)
            Set-Content -LiteralPath $passFile -Value $genPass -NoNewline -Encoding ASCII
        }
        $ksPass = (Get-Content -LiteralPath $passFile -Raw).Trim()
        & $keytool -genkeypair -alias hackuracast -keyalg RSA -keysize 2048 -validity 3650 -storetype PKCS12 `
            -keystore $ks -storepass $ksPass -keypass $ksPass -dname 'CN=Hackura Cast, OU=Local, O=YSK'
        if ($LASTEXITCODE -ne 0) { return $false }
    }
    $ksPass = (Get-Content -LiteralPath $passFile -Raw).Trim()
    & $java -jar $apksignerJar sign --ks $ks --ks-key-alias hackuracast --ks-pass ("pass:" + $ksPass) `
        --min-sdk-version 29 --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true `
        --out $PhoneApk $alignedApk
    if ($LASTEXITCODE -ne 0) { return $false }

    Write-Host '=== 5/5 Verifying APK signature & alignment ==='
    & $java -jar $apksignerJar verify --verbose --print-certs $PhoneApk | Select-Object -First 8
    & $zipalign -c 4 $PhoneApk
    if ($LASTEXITCODE -ne 0) { return $false }
    Write-Host "**  Built and verified $PhoneApk" -ForegroundColor Green
    return $true
}

function Find-PhoneSerial {
    param([Parameter(Mandatory = $true)][string]$Adb)
    $raw = & $Adb devices 2>$null
    $phones = New-Object System.Collections.ArrayList
    $unauth = New-Object System.Collections.ArrayList
    foreach ($line in $raw) {
        if (-not $line -or $line.StartsWith('List')) { continue }
        $parts = $line.Trim() -split '\s+'
        if ($parts.Length -lt 2) { continue }
        $serial = $parts[0]
        $state = $parts[1]
        if ($state -eq 'unauthorized' -or $state -eq 'offline') {
            [void]$unauth.Add("$serial ($state)")
            continue
        }
        if ($state -ne 'device') { continue }
        # Skip the Honda/Acura head unit so we never install the phone app onto the car.
        $hondaCheck = (& $Adb -s $serial shell pm path com.honda.settings 2>$null) -join "`n"
        if ($hondaCheck -match '^package:') { continue }
        [void]$phones.Add($serial)
    }

    if ($phones.Count -eq 0) {
        if ($unauth.Count -gt 0) {
            Write-Host ("WARN: Device detected but not authorized: " + ($unauth -join ', ')) -ForegroundColor Yellow
            Write-Host "      Unlock your phone and tap 'Allow USB debugging' (Always allow)." -ForegroundColor Yellow
        }
        return ''
    }
    if ($phones.Count -eq 1) { return $phones[0] }

    Write-Host 'Multiple Android phones detected:'
    for ($i = 0; $i -lt $phones.Count; $i++) {
        $model = ((& $Adb -s $phones[$i] shell getprop ro.product.model 2>$null) -join '').Trim()
        Write-Host ("  {0}) {1} ({2})" -f ($i + 1), $phones[$i], $(if ($model) { $model } else { 'Android' }))
    }
    $pick = Read-Host ("Choose phone [1-{0}]" -f $phones.Count)
    $n = 0
    if ([int]::TryParse($pick, [ref]$n) -and $n -ge 1 -and $n -le $phones.Count) {
        return $phones[$n - 1]
    }
    Write-Host 'ERROR: Invalid selection.' -ForegroundColor Red
    return ''
}

function Install-Phone {
    $adb = Find-Adb
    if (-not $adb) {
        Write-Host 'ERROR: adb.exe not found in rdx-kit\installer\adb\ or PATH.' -ForegroundColor Red
        return $false
    }
    if (-not (Test-Path -LiteralPath $PhoneApk)) {
        if (-not (Build-PhoneApk)) { return $false }
    }
    if (-not (Test-Path -LiteralPath $PhoneApk)) {
        Write-Host "ERROR: HackuraLauncher.apk not found at $PhoneApk" -ForegroundColor Red
        return $false
    }

    Write-Host '=== [Phone] Installing Hackura Launcher v5.6.6 onto your Android phone ==='
    & $adb start-server 2>$null | Out-Null

    $serial = Find-PhoneSerial -Adb $adb
    if (-not $serial) {
        Write-Host 'No Android phone detected yet (Acura/Honda head unit is skipped automatically).'
        Write-Host '1. Plug your Android phone into this PC via USB (USB debugging enabled).'
        Write-Host "2. Unlock the phone and tap 'Allow' on the USB debugging prompt."
        Read-Host 'Press Enter once your phone is connected (or Ctrl+C to cancel)' | Out-Null
        & $adb kill-server 2>$null | Out-Null
        & $adb start-server 2>$null | Out-Null
        Start-Sleep -Seconds 1
        $serial = Find-PhoneSerial -Adb $adb
        if (-not $serial) {
            Write-Host 'ERROR: Phone still not found or unauthorized over ADB.' -ForegroundColor Red
            return $false
        }
    }

    $model = ((& $adb -s $serial shell getprop ro.product.model 2>$null) -join '').Trim()
    $androidVer = ((& $adb -s $serial shell getprop ro.build.version.release 2>$null) -join '').Trim()
    $tail = if ($serial.Length -gt 4) { $serial.Substring($serial.Length - 4) } else { $serial }
    Write-Host ("[OK]   Phone detected: {0} (Android {1}, serial ...{2})" -f $(if ($model) { $model } else { 'Android' }), $(if ($androidVer) { $androidVer } else { '?' }), $tail)
    Write-Host '[STEP] Installing Hackura Launcher v5.6.6...'
    $installOut = (& $adb -s $serial install -r $PhoneApk 2>&1) -join "`n"
    if ($LASTEXITCODE -ne 0) {
        Write-Host '[ERROR] adb install failed:' -ForegroundColor Red
        Write-Host $installOut -ForegroundColor Red
        return $false
    }

    $pkgCheck = (& $adb -s $serial shell pm path $PhonePkg 2>$null) -join "`n"
    if ($pkgCheck -match '^package:') {
        Write-Host ("[OK]   Hackura Launcher v5.6.6 ({0}) installed and verified on {1}." -f $PhonePkg, $(if ($model) { $model } else { 'your phone' })) -ForegroundColor Green
        return $true
    }
    Write-Host "[ERROR] Install finished but $PhonePkg was not found on the phone." -ForegroundColor Red
    return $false
}

function Invoke-FullAuto {
    Write-Host '================================================================='
    Write-Host ' Hackura Precision Edition - Full Guided Install (RDX/TLX + Phone)'
    Write-Host '================================================================='
    Write-Host 'Stage 1/2: Install Hackura 0.9-T400-mirror35 on Acura RDX / TLX (ADB mode)'
    Write-Host 'Stage 2/2: Install Hackura Launcher v5.6.6 on your Android phone'
    Write-Host ''

    Write-Host '>>> [Stage 1/2] Acura RDX / TLX Head Unit (0.9-T400-mirror35)'
    Write-Host 'Make sure the car is parked, phone UNPLUGGED, USB Mode = ADB, and laptop connected to the car.'
    Read-Host 'Press Enter when your PC is connected to the vehicle' | Out-Null
    if (-not (Install-Vehicle)) {
        Write-Host 'AUTO STOPPED at Stage 1/2 (Vehicle install failed or Compat did not match).' -ForegroundColor Red
        exit 1
    }

    Write-Host ''
    Write-Host '>>> [Stage 2/2] Android Phone (Hackura Launcher v5.6.6)'
    Write-Host '1. Unplug your PC from the car (and switch car USB Mode back from ADB to CARPLAY).'
    Write-Host '2. Plug your Android phone into this PC with USB debugging enabled.'
    Read-Host 'Press Enter when your Android phone is connected' | Out-Null
    if (-not (Install-Phone)) {
        Write-Host 'AUTO STOPPED at Stage 2/2 (Phone APK install failed).' -ForegroundColor Red
        exit 1
    }

    Write-Host ''
    Write-Host '================================================================='
    Write-Host ' ALL DONE! Acura RDX/TLX (0.9-T400-mirror35) & Phone (v5.6.6) are ready.'
    Write-Host '================================================================='
    Write-Host 'Next steps in the car:'
    Write-Host '  1. Confirm car USB Mode is back on CARPLAY, then power the car off and back on.'
    Write-Host "  2. Open Hackura Launcher on your phone -> tap 'Connect Hands-Free Standby'."
    Write-Host '  3. Use Precision Launcher on your RDX/TLX to switch between Android Auto, YouTube, Plex, Spotify & more.'
    Write-Host '  4. Side Panel toggles between Android Auto and Precision Launcher anytime.'
}

function Show-VehicleToolsMenu {
    while ($true) {
        Write-Host ''
        Write-Host '=== Acura RDX / TLX Tools Menu (CLI) ==='
        Write-Host '1) Check vehicle connection'
        Write-Host '2) Verify compatibility (RDX / TLX)'
        Write-Host '3) Build Hackura APK from vehicle'
        Write-Host '4) Install / Update Hackura on vehicle'
        Write-Host '5) Save vehicle logs to laptop'
        Write-Host '6) Manage paired phones (Devices)'
        Write-Host '7) Uninstall Hackura from vehicle'
        Write-Host '0) Back'
        Write-Host ''
        $pick = Read-Host 'Choose an option [0-7]'
        switch ($pick) {
            '1' { Invoke-VehicleAction -Action 'Check' | Out-Null }
            '2' { Invoke-VehicleAction -Action 'Compat' | Out-Null }
            '3' { Invoke-VehicleAction -Action 'Build' | Out-Null }
            '4' { Invoke-VehicleAction -Action 'Install' -PassAllowUntested | Out-Null }
            '5' { Invoke-VehicleAction -Action 'SaveLogs' | Out-Null }
            '6' { Invoke-VehicleAction -Action 'Devices' | Out-Null }
            '7' { Invoke-VehicleAction -Action 'Uninstall' | Out-Null }
            '0' { return }
            ''  { continue }
            default { Write-Host "Invalid option: $pick" -ForegroundColor Yellow }
        }
        Write-Host ''
        Read-Host 'Press Enter to continue' | Out-Null
    }
}

function Show-Usage {
    Write-Host @'
Hackura Precision Edition (0.9-T400-mirror35 + Hackura Launcher v5.6.6) - Windows PowerShell CLI
Supported vehicles: Acura RDX (2019-2021) & Acura TLX (2021-2023)
Upstream: https://github.com/bustinjon/RDX-ReverseEngineering-public

Usage:
  .\install-hackura-launcher.ps1 auto           Full guided install: Acura RDX/TLX -> Android Phone
  .\install-hackura-launcher.ps1 vehicle        Guarded RDX/TLX install: Check -> Compat -> Build -> Install
                                                (aliases: car, rdx, tlx)
  .\install-hackura-launcher.ps1 phone          Install Hackura Launcher v5.6.6 onto connected Android phone
  .\install-hackura-launcher.ps1 build-phone    Rebuild HackuraLauncher.apk from phone-app\ source
  .\install-hackura-launcher.ps1 vehicle-menu   Open RDX/TLX console tools menu (Check/Compat/Uninstall/Logs)
                                                (alias: rdx-menu)
  .\install-hackura-launcher.ps1                Open interactive CLI menu

Tip (if Windows blocks running local scripts):
  powershell -ExecutionPolicy Bypass -File .\install-hackura-launcher.ps1 auto
'@
}

if (-not $Command) {
    while ($true) {
        Write-Host ''
        Write-Host '=== Hackura Precision Edition (Acura RDX / TLX + Phone) - Windows CLI ==='
        Write-Host '1) Full Auto Install       (Acura RDX/TLX 0.9-T400-mirror35 -> Phone v5.6.6)'
        Write-Host '2) Install Vehicle Only    (Check -> Compat -> Build -> Install on Acura RDX / TLX)'
        Write-Host '3) Install Phone Only      (Install Hackura Launcher v5.6.6 on Android phone via ADB)'
        Write-Host '4) Rebuild Phone APK       (Compile & sign HackuraLauncher.apk from source)'
        Write-Host '5) Vehicle Tools Menu      (Check, Compat, Uninstall, Car Logs, Devices)'
        Write-Host '0) Exit'
        Write-Host ''
        $choice = Read-Host 'Choose an option [0-5]'
        Write-Host ''
        switch ($choice) {
            '1' { Invoke-FullAuto }
            '2' { Install-Vehicle | Out-Null }
            '3' { Install-Phone | Out-Null }
            '4' { Build-PhoneApk | Out-Null }
            '5' { Show-VehicleToolsMenu }
            '0' { exit 0 }
            ''  { continue }
            default { Write-Host "Invalid option: $choice" -ForegroundColor Yellow }
        }
        Write-Host ''
        Read-Host 'Press Enter to return to the menu' | Out-Null
    }
}

switch ($Command.ToLowerInvariant()) {
    'auto'         { Invoke-FullAuto }
    'vehicle'      { if (-not (Install-Vehicle)) { exit 1 } }
    'car'          { if (-not (Install-Vehicle)) { exit 1 } }
    'rdx'          { if (-not (Install-Vehicle)) { exit 1 } }
    'tlx'          { if (-not (Install-Vehicle)) { exit 1 } }
    'phone'        { if (-not (Install-Phone)) { exit 1 } }
    'build-phone'  { if (-not (Build-PhoneApk)) { exit 1 } }
    'vehicle-menu' { Show-VehicleToolsMenu }
    'rdx-menu'     { Show-VehicleToolsMenu }
    '-h'           { Show-Usage }
    '--help'       { Show-Usage }
    'help'         { Show-Usage }
    default {
        Write-Host "Unknown command: $Command" -ForegroundColor Red
        Show-Usage
        exit 1
    }
}
