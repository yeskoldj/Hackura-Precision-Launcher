## Build USB Helper APK — combines usb-helper/source/ + src/ (helper takes precedence on dupes)
## Package: com.rdx.fullscreen.usbhelper
## Usage: .\scripts\Build-RdxUsbHelper.ps1 [-Version "v6h"]
## Hackura Builder (per-owner) may override the car-derived inputs and the signing key. All of these are OPTIONAL;
## when none are passed the build is byte-for-byte the existing one (car-bundle builds are unaffected).
param(
    [string]$Version,
    [string]$CredsFile = '',       # a prebuilt platform.creds (from the owner's car) instead of the decompiled source
    [string]$NativeLibPath = '',   # the owner's libautoreceiver_jni.so instead of the pinned evidence copy (hash check skipped)
    [string]$Keystore = '',        # a per-owner signing keystore (PKCS12) instead of the shared development key
    [string]$KeystorePass = '',
    [string]$KeyAlias = '',
    [string]$KeyDname = '',
    [string]$OutApk = '',          # if set, the signed APK is also copied here
    # Portability (Tester Kit): override the source tree and the toolchain locations. Defaults keep the exact repo
    # behavior, so car-bundle builds are byte-for-byte unaffected; a kit points these at its bundled source + the
    # tester's own JDK/SDK. On a kit build CredsFile + NativeLibPath are always supplied, so no decompiled source or
    # pinned evidence copy is ever read.
    [string]$ProjectRoot = '',     # source tree root (holds usb-helper/source, src, usb-helper/AndroidManifest.xml, res)
    [string]$JavaHome = '',        # JDK 17 home
    [string]$Sdk = ''              # Android SDK root (build-tools/32.0.0 + platforms/android-33)
)

$ErrorActionPreference = 'Stop'
$exe = if ($IsLinux -or $IsMacOS) { '' } else { '.exe' }
$project = if ($ProjectRoot) { (Resolve-Path -LiteralPath $ProjectRoot).Path } else { (Resolve-Path './analysis/parallel-aa-receiver').Path }
$javaHome = if ($JavaHome) { $JavaHome } else { 'C:/Program Files/Eclipse Adoptium/jdk-17.0.20.101-hotspot' }
$sdk = if ($Sdk) { $Sdk } else { 'C:/Program Files (x86)/Android/android-sdk' }
# Toolchain versions. The repo build (no -Sdk) pins build-tools 32.0.0 + android-33 so car-bundle builds stay
# byte-for-byte. A portable / Tester-Kit build (-Sdk supplied) tolerates whatever recent tools the tester has:
# it prefers the pinned versions when present, else the newest build-tools (major >= 32) and platform (API >= 33).
function Resolve-SdkDir([string]$parent, [string]$prefer, [int]$minMajor, [string]$needs) {
    if (-not (Test-Path -LiteralPath $parent)) { throw "SDK folder not found: $parent" }
    $pinned = Join-Path $parent $prefer
    if (Test-Path -LiteralPath (Join-Path $pinned $needs)) { return $pinned }
    $best = $null; $bestMajor = -1
    foreach ($d in (Get-ChildItem -LiteralPath $parent -Directory -ErrorAction SilentlyContinue)) {
        if (-not (Test-Path -LiteralPath (Join-Path $d.FullName $needs))) { continue }
        $m = [regex]::Match($d.Name, '(\d+)'); if (-not $m.Success) { continue }
        $major = [int]$m.Groups[1].Value
        if ($major -ge $minMajor -and $major -gt $bestMajor) { $best = $d.FullName; $bestMajor = $major }
    }
    if (-not $best) { throw "No '$needs' under $parent at '$prefer' or newer (need major >= $minMajor). Install it in the Android SDK Manager." }
    return $best
}
if ($Sdk) {
    $tools = Resolve-SdkDir "$sdk/build-tools" '32.0.0' 32 "aapt$exe"
    $android = (Resolve-SdkDir "$sdk/platforms" 'android-33' 33 'android.jar') + '/android.jar'
    Write-Host "  Toolchain: build-tools $(Split-Path $tools -Leaf), platform $(Split-Path (Split-Path $android) -Leaf)" -ForegroundColor DarkGray
} else {
    $tools = "$sdk/build-tools/32.0.0"
    $android = "$sdk/platforms/android-33/android.jar"
}

$timestamp = Get-Date -Format 'yyyyMMdd-HHmmss-fff'
$buildDir = "$project/usb-helper/build/$timestamp"
foreach ($part in "$buildDir/classes", "$buildDir/dex", "$project/libs/armeabi-v7a",
         "$project/assets/private-test-material", "$project/signing") {
    [IO.Directory]::CreateDirectory($part) | Out-Null
}

function Check-Exit([string]$operation) {
    if ($LASTEXITCODE -ne 0) { throw "$operation failed (exit $LASTEXITCODE)" }
}

# Run a native build tool, capturing ALL of its output to $log, and judge success ONLY by the process exit code.
# These tools (javac, aapt, zipalign, keytool, apksigner) print notes/warnings to stderr even on a successful run
# (e.g. JDK 17's "Note: Some input files use or override a deprecated API."). Under $ErrorActionPreference='Stop',
# non-interactive PowerShell (powershell.exe -File, how the installer runs this) turns ANY native stderr line into a
# terminating NativeCommandError -> the build dies at exit 1 despite compiling fine, and no redirection (*> or 2>&1)
# prevents it. Relaxing the preference to Continue for just the native call is the only reliable fix; Check-Exit then
# enforces real failures via the exit code.
function Invoke-Native([string]$operation, [string]$log, [scriptblock]$command) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & $command *> $log } finally { $ErrorActionPreference = $prev }
    Check-Exit $operation
}

Write-Host "=== USB Helper Build ===" -ForegroundColor Cyan

# --- Credentials (same as receiver build) ---
$credsAsset = "$project/assets/private-test-material/platform.creds"
if ($CredsFile) {
    # Per-owner build: use the platform.creds the Hackura Builder already packed from the owner's car.
    if (-not (Test-Path -LiteralPath $CredsFile)) { throw "CredsFile not found: $CredsFile" }
    Copy-Item -LiteralPath $CredsFile -Destination $credsAsset -Force
    Write-Host "  Credentials supplied (per-owner platform.creds)" -ForegroundColor Green
} else {
    $source = './decompiled/AndroidAuto-current/sources/com/honda/androidauto/projection/sink/common/PlatformCertKeysImpl.java'
    $text = Get-Content -LiteralPath $source -Raw
    $creds = @(foreach ($field in 'ROOT_CERTIFICATE', 'CLIENT_CERTIFICATE', 'PRIVATE_KEY') {
        $match = [regex]::Match($text, '\b' + $field + '\s*=\s*new String\(Base64.decode\("([^"\r\n]+)"\s*,\s*0\)\)')
        if (-not $match.Success) { throw "Credential field $field not found" }
        $encoded = $match.Groups[1].Value.Replace('\n', "`n").Replace('\r', "`r")
        , [Convert]::FromBase64String($encoded)
    })
    $asset = [IO.File]::Create($credsAsset)
    try {
        foreach ($cred in $creds) {
            $length = [BitConverter]::GetBytes([int]$cred.Length)
            [Array]::Reverse($length)
            $asset.Write($length, 0, 4)
            $asset.Write($cred, 0, $cred.Length)
        }
    } finally { $asset.Dispose() }
    Write-Host "  Credentials packed" -ForegroundColor Green
}

# --- Native library ---
if ($NativeLibPath) {
    # Per-owner build: the library pulled from the owner's own car (its hash differs from the pinned evidence copy).
    if (-not (Test-Path -LiteralPath $NativeLibPath)) { throw "NativeLibPath not found: $NativeLibPath" }
    $native = $NativeLibPath
    $nativeHash = (Get-FileHash -LiteralPath $native).Hash
    Write-Host "  Native lib supplied (per-owner)" -ForegroundColor Green
} else {
    $native = "$project/evidence/device/libautoreceiver_jni.so"
    $nativeHash = (Get-FileHash -LiteralPath $native).Hash
    if ($nativeHash -ne '031797DD4B0AECCA007A3AD7AF31C365BA3D47BEBDA8C94BFF13C5289F464C50') {
        throw "Unexpected native library hash: $nativeHash"
    }
    Write-Host "  Native lib copied" -ForegroundColor Green
}
Copy-Item -LiteralPath $native -Destination "$project/libs/armeabi-v7a/libautoreceiver_jni.so" -Force

# --- Gather sources: usb-helper/source/ takes precedence over src/ ---
$helperSources = @(Get-ChildItem "$project/usb-helper/source" -Recurse -Filter '*.java' |
    ForEach-Object { $_.FullName })
$helperNames = @(Get-ChildItem "$project/usb-helper/source" -Recurse -Filter '*.java' |
    ForEach-Object { $_.Name })
$sharedSources = @(Get-ChildItem "$project/src" -Recurse -Filter '*.java' |
    Where-Object { $helperNames -notcontains $_.Name } |
    ForEach-Object { $_.FullName })
$allSources = $helperSources + $sharedSources
$sourceHashes = @($allSources | ForEach-Object { Get-FileHash -LiteralPath $_ -Algorithm SHA256 })
Write-Host "  Sources: $($helperSources.Count) helper + $($sharedSources.Count) shared = $($allSources.Count) total" -ForegroundColor Green

# --- Compile ---
# -nowarn -Xlint:-options trims JDK 17's obsolete-source/options warnings from the log; the mandatory "deprecated API"
# note still goes to stderr, which is why this (and every native tool below) runs through Invoke-Native. source/target 7
# is intentional for the API 22 (Android 5.1) runtime and does not affect the emitted bytecode (the APK stays byte-for-byte).
Invoke-Native 'javac' "$buildDir/javac.log" {
    & "$javaHome/bin/javac$exe" -encoding UTF-8 -source 7 -target 7 -nowarn -Xlint:-options `
        -bootclasspath $android -d "$buildDir/classes" @allSources
}
Write-Host "  Compiled" -ForegroundColor Green

# --- DEX ---
Invoke-Native 'jar' "$buildDir/jar.log" {
    & "$javaHome/bin/jar$exe" cf "$buildDir/classes.jar" -C "$buildDir/classes" .
}
Invoke-Native 'D8' "$buildDir/d8.log" {
    & "$javaHome/bin/java$exe" -cp "$tools/lib/d8.jar" com.android.tools.r8.D8 `
        --min-api 21 --lib $android --output "$buildDir/dex" "$buildDir/classes.jar"
}
Write-Host "  DEXed" -ForegroundColor Green

# --- Package (uses usb-helper manifest + resources) ---
Invoke-Native 'aapt' "$buildDir/aapt.log" {
    & "$tools/aapt$exe" package -f `
        -M "$project/usb-helper/AndroidManifest.xml" `
        -I $android `
        -S "$project/usb-helper/res" `
        -A "$project/assets" `
        -F "$buildDir/base.apk"
}

# --- Assemble APK ---
# Windows PowerShell 5.1 does not auto-load the base System.IO.Compression assembly (ZipArchive/ZipArchiveMode); only
# .FileSystem (ZipFile/ZipFileExtensions). PowerShell 7 had both, so this was invisible until the build dropped to 5.1.
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$unsigned = "$buildDir/unsigned.apk"
Copy-Item -LiteralPath "$buildDir/base.apk" -Destination $unsigned
$zip = [IO.Compression.ZipFile]::Open($unsigned, [IO.Compression.ZipArchiveMode]::Update)
try {
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
        $zip, "$buildDir/dex/classes.dex", 'classes.dex',
        [IO.Compression.CompressionLevel]::Optimal) | Out-Null
    [IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
        $zip, "$project/libs/armeabi-v7a/libautoreceiver_jni.so",
        'lib/armeabi-v7a/libautoreceiver_jni.so',
        [IO.Compression.CompressionLevel]::Optimal) | Out-Null
} finally { $zip.Dispose() }

# --- Align ---
$aligned = "$buildDir/aligned.apk"
Invoke-Native 'zipalign' "$buildDir/zipalign.log" {
    & "$tools/zipalign$exe" -f 4 $unsigned $aligned
}

# --- Sign ---
# Per-owner build: a local key made on the owner's laptop; otherwise the shared development key.
# Note: PowerShell variable names are case-insensitive, so the local must NOT be named $keystore (it would alias the
# $Keystore parameter and flip the per-owner checks below). $ksFile is a distinct name.
$ksFile = if ($Keystore) { $Keystore } else { "$project/signing/rdx-parallel-development.p12" }
$password = if ($Keystore) { $KeystorePass } else { 'rdx-parallel-LOCAL-TEST-ONLY' }
$alias = if ($Keystore) { $KeyAlias } else { 'rdx-parallel-development' }
$dname = if ($KeyDname) { $KeyDname } else { 'CN=RDX Parallel Receiver DEVELOPMENT ONLY, OU=Local research, O=RDX Test' }
if (-not (Test-Path -LiteralPath $ksFile)) {
    Invoke-Native 'keytool' "$buildDir/keytool.log" {
        & "$javaHome/bin/keytool$exe" -genkeypair -alias $alias `
            -keyalg RSA -keysize 2048 -validity 3650 -storetype PKCS12 `
            -keystore $ksFile -storepass $password -keypass $password `
            -dname $dname
    }
}

$apkName = if ($Version) { "rdx-usb-helper-$Version.apk" } else {
    "rdx-usb-helper-0.1.0-usb-helper-development.apk"
}
$signed = "$buildDir/$apkName"
Invoke-Native 'apksigner sign' "$buildDir/sign.log" {
    & "$javaHome/bin/java$exe" -jar "$tools/lib/apksigner.jar" sign `
        --ks $ksFile --ks-key-alias $alias `
        --ks-pass "pass:$password" --min-sdk-version 21 `
        --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled false `
        --out $signed $aligned
}

# --- Verify ---
Invoke-Native 'API22 signature verify' "$buildDir/signature-verification.txt" {
    & "$javaHome/bin/java$exe" -jar "$tools/lib/apksigner.jar" verify `
        --min-sdk-version 22 --max-sdk-version 22 --verbose --print-certs $signed
}
Invoke-Native 'signed APK alignment verify' "$buildDir/alignment-verification.txt" {
    & "$tools/zipalign$exe" -c 4 $signed
}

# --- Report ---
$apkInfo = Get-Item -LiteralPath $signed
$apkHash = (Get-FileHash -LiteralPath $signed).Hash
foreach ($inputHash in $sourceHashes) {
    if ((Get-FileHash -LiteralPath $inputHash.Path -Algorithm SHA256).Hash -ne $inputHash.Hash) {
        throw 'Java input changed during build; candidate provenance rejected'
    }
}
[ordered]@{
    harness = 'usb-helper'
    version = '0.1.0-usb-helper'
    versionCode = '1'
    candidateLabel = $Version
    utc = [DateTime]::UtcNow.ToString('o')
    apk = $signed
    sha256 = $apkHash
    build = $buildDir
    minSdk = 21
    targetSdk = 22
    signatureVerifiedAPI22 = $true
    alignmentVerified = $true
    staticAudit = 'PENDING'
    sourceHashes = $sourceHashes
    manifestSHA256 = (Get-FileHash -LiteralPath "$project/usb-helper/AndroidManifest.xml").Hash
    nativeSHA256 = $nativeHash
    provenanceScope = 'Recorded Java inputs, manifest and native library; not a complete reproducible-build audit'
} | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath "$buildDir/build-report.json" -Encoding utf8
"$buildDir" | Set-Content "$project/usb-helper/latest-build.txt"
if ($OutApk) {
    $outDir = Split-Path -Parent $OutApk
    if ($outDir -and -not (Test-Path -LiteralPath $outDir)) { New-Item -ItemType Directory -Force -Path $outDir | Out-Null }
    Copy-Item -LiteralPath $signed -Destination $OutApk -Force
    Write-Host "  Copied signed APK to $OutApk"
}

Write-Host "`n=== BUILD COMPLETE ===" -ForegroundColor Green
Write-Host "  APK: $signed"
Write-Host "  Size: $($apkInfo.Length) bytes"
Write-Host "  SHA256: $apkHash"
Write-Host "  Sources: $($allSources.Count) Java files"
Write-Host "  latest-build.txt updated"
