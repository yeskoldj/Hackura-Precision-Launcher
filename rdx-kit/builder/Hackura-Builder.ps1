# Hackura Builder - public-release setup tool (OFFLINE SCAFFOLD).
# Builds one owner's copy of Hackura from material extracted from THEIR OWN car. The app is never distributed with this
# material (see tools/hackura-builder/DESIGN.md and the release plan). Windows PowerShell 5.1 / PowerShell 7, ASCII only.
#
# STATUS: offline scaffold. The live car pull (Get-CarInputs -Live) is a LIVE STEP and needs explicit per-step
# authorization; it is stubbed/guarded here. Build and test against FAKE fixtures only. Never read, print or copy real
# extracted material (platform.creds, *.p12, the real .so, private-test-material/).
param(
    [ValidateSet('Gui','Check','Extract','Build','All')][string]$Action = 'Gui',
    [string]$CredsSource = '',   # a decompiled PlatformCertKeysImpl.java (fixture offline; from the pulled APK on a live run)
    [string]$NativeLib = '',     # libautoreceiver_jni.so (fixture offline; pulled from the car on a live run)
    [string]$OutDir = '',
    [string]$Serial = '',        # adb device serial (live only); blank = the single attached device
    [switch]$Live,               # a real car pull - refused unless the operator passes -IAuthorizeLiveStep too
    [switch]$IAuthorizeLiveStep,
    [switch]$EngineOnly,         # load the functions only (tests)
    # Tester Kit portability: build from a bundled source tree with the tester's own toolchain. Defaults = repo behavior.
    [string]$ProjectRoot = '',   # source tree root (the kit's app-source); passed to the reference build
    [string]$JavaHome = '',      # the tester's JDK 17 home
    [string]$Sdk = '',           # the tester's Android SDK root (overrides dexdump/adb/build tools)
    [string]$BuildScript = '',   # path to Build-RdxUsbHelper.ps1 (the kit ships its own copy)
    [string]$KeyDir = ''         # persistent owner signing-key dir (reused across builds; default = <OutDir>\key)
)
$ErrorActionPreference = 'Stop'
$exe = if ($IsLinux -or $IsMacOS) { '' } else { '.exe' }

$Bx = @{
    Here = $PSScriptRoot
    Pkg  = 'com.rdx.fullscreen.usbhelper'
    # The three platform credential fields, in the exact order the app's loader expects them packed.
    CredFields = @('ROOT_CERTIFICATE', 'CLIENT_CERTIFICATE', 'PRIVATE_KEY')
    # Honda Android Auto sink package on the car; the creds + native lib are pulled from it (read only).
    AaPkg = 'com.honda.androidauto.projection.sink'
    # Toolchain (same locations the reference build scripts/Build-RdxUsbHelper.ps1 use).
    Sdk = 'C:/Program Files (x86)/Android/android-sdk'
    Dexdump = "C:/Program Files (x86)/Android/android-sdk/build-tools/32.0.0/dexdump$exe"
    Adb = "C:/Program Files (x86)/Android/android-sdk/platform-tools/adb$exe"
    # Default head-unit profile + button map (today's RDX codes); the live button capture refines these per car.
    Profile = 'acura-rdx-2021-D.1.6.4'
}
# Tester Kit: point dexdump + adb at the tester's own SDK when one is supplied.
if ($Sdk) {
    $Bx.Sdk = $Sdk
    $Bx.Dexdump = "$Sdk/build-tools/32.0.0/dexdump$exe"
    $Bx.Adb = "$Sdk/platform-tools/adb$exe"
}

function Say([ValidateSet('INFO','STEP','OK','WARN','ERROR','DONE')][string]$Level, [string]$Text) {
    $p = @{ INFO = '   '; STEP = '>  '; OK = 'OK '; WARN = '!  '; ERROR = 'X  '; DONE = '** ' }[$Level]
    Write-Host ($p + $Text)
}

# ---------------------------------------------------------------- credentials
# Extract the three base64 credential constants from a decompiled PlatformCertKeysImpl source. Same field pattern the
# reference build uses (scripts/Build-RdxUsbHelper.ps1). Returns @{ ROOT_CERTIFICATE = byte[]; ... }.
# NOTE: on a live run the input is a Honda Android Auto APK pulled from the car; extracting the constants from its dex
# (baksmali / dexdump of PlatformCertKeysImpl) is the LIVE-STEP TODO, validated against the operator's own car first.
function Get-PlatformCreds([string]$SourcePath) {
    if (-not (Test-Path -LiteralPath $SourcePath)) { throw "Credentials source not found: $SourcePath" }
    $text = Get-Content -LiteralPath $SourcePath -Raw
    $out = [ordered]@{}
    foreach ($field in $Bx.CredFields) {
        $m = [regex]::Match($text, '\b' + $field + '\s*=\s*new String\(Base64\.decode\("([^"\r\n]+)"\s*,\s*0\)\)')
        if (-not $m.Success) { throw "Credential field $field not found in $SourcePath" }
        $encoded = $m.Groups[1].Value.Replace('\n', "`n").Replace('\r', "`r")
        $out[$field] = [Convert]::FromBase64String($encoded)
    }
    return $out
}

# Pack creds into platform.creds EXACTLY as scripts/Build-RdxUsbHelper.ps1 does: for each field in order, a 4-byte
# big-endian length, then the bytes. The app's asset loader reads this format; the byte layout must match exactly.
function Write-PlatformCreds([hashtable]$Creds, [string]$OutFile) {
    $fs = [IO.File]::Create($OutFile)
    try {
        foreach ($field in $Bx.CredFields) {
            if (-not $Creds.Contains($field)) { throw "Missing credential field $field" }
            $bytes = [byte[]]$Creds[$field]
            $len = [BitConverter]::GetBytes([int]$bytes.Length)
            [Array]::Reverse($len)   # big-endian
            $fs.Write($len, 0, 4)
            $fs.Write($bytes, 0, $bytes.Length)
        }
    } finally { $fs.Dispose() }
}
# Inverse of Write-PlatformCreds, for tests: read back the length-prefixed blobs into a hashtable.
function Read-PlatformCreds([string]$File) {
    $bytes = [IO.File]::ReadAllBytes($File)
    $out = [ordered]@{}; $i = 0
    foreach ($field in $Bx.CredFields) {
        if ($i + 4 -gt $bytes.Length) { throw "platform.creds truncated reading $field length" }
        $lenBytes = $bytes[$i..($i + 3)]; [Array]::Reverse($lenBytes); $len = [BitConverter]::ToInt32($lenBytes, 0); $i += 4
        if ($len -lt 0 -or $i + $len -gt $bytes.Length) { throw "platform.creds truncated reading $field body" }
        $out[$field] = $bytes[$i..($i + $len - 1)]; $i += $len
    }
    if ($i -ne $bytes.Length) { throw "platform.creds has trailing bytes" }
    return $out
}

# Extract the three credential constants from a Honda AA sink APK pulled from the car. The fields are
# `new String(Base64.decode("<base64>",0))` static initializers in PlatformCertKeysImpl; in the dex each field's
# base64 const-string immediately precedes its sput-object into that field, so dexdump -d pairs them unambiguously.
# Never prints the values; returns @{ FIELD = byte[] } exactly like Get-PlatformCreds so Write-PlatformCreds packs it.
function Get-PlatformCredsFromApk([string]$ApkPath) {
    if (-not (Test-Path -LiteralPath $ApkPath)) { throw "APK not found: $ApkPath" }
    if (-not (Test-Path -LiteralPath $Bx.Dexdump)) { throw "dexdump not found: $($Bx.Dexdump)" }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $tmp = Join-Path ([IO.Path]::GetTempPath()) ('hb-dex-' + [guid]::NewGuid().ToString('N'))
    New-Item -ItemType Directory -Force -Path $tmp | Out-Null
    try {
        $zip = [IO.Compression.ZipFile]::OpenRead($ApkPath)
        try {
            foreach ($e in $zip.Entries) {
                if ($e.FullName -match '^classes\d*\.dex$') {
                    [IO.Compression.ZipFileExtensions]::ExtractToFile($e, (Join-Path $tmp $e.FullName), $true)
                }
            }
        } finally { $zip.Dispose() }
        $found = [ordered]@{}
        # dexdump wraps long string literals (the real certs are PEM with embedded newlines), so capture each
        # const-string across line breaks up to dexdump's `" // string@<idx>` end-marker, then pair the last string
        # before each target sput-object to its field. Singleline so (.*?) crosses the wrapped lines.
        $rx = [regex]::new(
            'const-string(?:/jumbo)? v\d+, "(.*?)" // string@[0-9a-f]+' +
            '|sput-object v\d+, L[^;]*PlatformCertKeysImpl;\.(ROOT_CERTIFICATE|CLIENT_CERTIFICATE|PRIVATE_KEY):Ljava/lang/String;',
            [Text.RegularExpressions.RegexOptions]::Singleline)
        foreach ($dex in (Get-ChildItem -LiteralPath $tmp -Filter 'classes*.dex')) {
            if ($found.Count -eq $Bx.CredFields.Count) { break }
            $text = (& $Bx.Dexdump -d $dex.FullName 2>$null) -join "`n"
            $last = $null
            foreach ($m in $rx.Matches($text)) {
                if ($m.Groups[1].Success) { $last = $m.Groups[1].Value }
                elseif ($m.Groups[2].Success -and $null -ne $last) {
                    $f = $m.Groups[2].Value
                    if (-not $found.Contains($f)) { $found[$f] = $last }
                }
            }
        }
        foreach ($f in $Bx.CredFields) { if (-not $found.Contains($f)) { throw "Credential field $f not found in the APK dex ($ApkPath)" } }
        $out = [ordered]@{}
        foreach ($f in $Bx.CredFields) {
            $encoded = $found[$f].Replace('\n', "`n").Replace('\r', "`r")
            $out[$f] = [Convert]::FromBase64String($encoded)
        }
        return $out
    } finally { Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue }
}

# ---------------------------------------------------------------- native library
# The vendor native lib is copied verbatim into lib/armeabi-v7a/. On a live run it is pulled from the car at
# /system/app/AndroidAuto/lib/arm/libautoreceiver_jni.so. Offline it is a fake fixture of the right shape.
function Test-NativeLib([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) { throw "Native library not found: $Path" }
    $len = (Get-Item -LiteralPath $Path).Length
    if ($len -lt 1024) { throw "Native library looks too small ($len bytes) - wrong file?" }
    return @{ Path = $Path; Bytes = $len; Sha256 = (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash }
}

# ---------------------------------------------------------------- live pull (guarded)
function Resolve-Adb {
    if (Test-Path -LiteralPath $Bx.Adb) { return $Bx.Adb }
    $c = Get-Command adb -ErrorAction SilentlyContinue
    if ($c) { return $c.Source }
    throw 'adb not found (expected in the Android SDK platform-tools or on PATH).'
}
function Invoke-Adb([string[]]$ArgList) {
    $adb = Resolve-Adb
    $a = @(); if ($Serial) { $a += @('-s', $Serial) }; $a += $ArgList
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $out = & $adb @a 2>&1
        $rc = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prev
    }
    return @{ Code = $rc; Out = ($out | Out-String) }
}

# Read-only pull of the car-specific inputs: the Honda AA sink APK (holds the three creds) and the vendor native lib.
# A live step - refused unless the operator authorized it for this session. Nothing is uploaded, and nothing is printed.
function Get-CarInputs([string]$Out) {
    if (-not $Live) { throw 'Offline scaffold: pass -CredsSource and -NativeLib fixtures, or -Live to pull from a car.' }
    if (-not $IAuthorizeLiveStep) {
        throw 'A live car pull is a live step. Re-run with -Live -IAuthorizeLiveStep once you have authorized it for this session.'
    }
    New-Item -ItemType Directory -Force -Path $Out | Out-Null
    Say STEP 'Locating the Honda Android Auto app on the car (read only)...'
    $p = Invoke-Adb @('shell', 'pm', 'path', $Bx.AaPkg)
    $apkRemote = ([regex]::Match($p.Out, 'package:(\S+\.apk)')).Groups[1].Value
    if (-not $apkRemote) { throw "Could not find $($Bx.AaPkg) on the car. pm path said: $($p.Out.Trim())" }
    $apkDir = $apkRemote -replace '/[^/]+\.apk\s*$', ''
    $libRemote = "$apkDir/lib/arm/libautoreceiver_jni.so"
    $apkLocal = Join-Path $Out 'aa-sink.apk'
    $libLocal = Join-Path $Out 'libautoreceiver_jni.so'
    Say STEP "Pulling the AA app ($apkRemote)..."
    $r1 = Invoke-Adb @('pull', $apkRemote, $apkLocal)
    if ($r1.Code -or -not (Test-Path -LiteralPath $apkLocal)) { throw "adb pull of the AA APK failed: $($r1.Out)" }
    Say STEP "Pulling the vendor native library ($libRemote)..."
    $r2 = Invoke-Adb @('pull', $libRemote, $libLocal)
    if ($r2.Code -or -not (Test-Path -LiteralPath $libLocal)) { throw "adb pull of the native library failed: $($r2.Out)" }
    Say OK ("Pulled AA app (" + (Get-Item $apkLocal).Length + " bytes) and native lib (" + (Get-Item $libLocal).Length + " bytes).")
    return @{ Apk = $apkLocal; NativeLib = $libLocal }
}

# ---------------------------------------------------------------- button map (captured during setup, for the mapping menu)
# Today's RDX button codes (match InputEvents in the app). Each owner's capture refines these per car.
function Get-DefaultButtonMap([string]$Profile) {
    return [ordered]@{
        schema  = 2
        profile = $Profile
        # Per-car physical codes captured by button learning (action -> { code (Android keyCode), scan (scanCode) }).
        # Home/Back are standard Android keys and rarely differ; skip + zones are the ones that vary between cars.
        keys = [ordered]@{
            media_next = [ordered]@{ code = 139; scan = 67 }   # skip-forward (tap); a long hold = day/night
            media_prev = [ordered]@{ code = 138; scan = 66 }   # skip-back
            zone_down  = [ordered]@{ code = 38;  scan = 36 }   # touchpad bottom-edge swipe
            zone_up    = [ordered]@{ code = 39;  scan = 37 }   # touchpad top-edge swipe
            home       = [ordered]@{ code = 3;   scan = 0 }    # KEYCODE_HOME
            back       = [ordered]@{ code = 4;   scan = 0 }    # KEYCODE_BACK
        }
        # What each physical button DOES. Keyed to the app's AppSettings keys so the installer writes them verbatim.
        # Defaults mirror the app (options default on; the two features default off). Labels/meanings: BUTTON-MAPPING-SPEC.md.
        actions = [ordered]@{
            b_home           = $true    # Home button: on = Honda Home, off = return to Hackura
            b_back_hold      = $true    # Hold Back: on = Honda screen, off = minimize Hackura
            b_side_hold      = $true    # Hold side panel: on = open Hackura Settings
            b_night_hold     = $true    # Hold skip-forward: on = cycle Day/Night map colours
            b_skip           = $true    # Console & wheel skip (next/previous track)
            b_play           = $true    # Knob & power button: play / pause
            f_side_return    = $true    # Side-panel press: return to AA (back to Hackura)
            f_side_assistant = $false   # Side-panel press: open Gemini instead (off; mutually exclusive with return)
            f_talk_voice     = $true    # Talk button: open Gemini and close Honda voice
            f_talk_hold      = $false   # Hold talk button: open Gemini (off by default)
            f_absolute_touch = $true    # Touchpad cursor: follows finger (absolute) vs arrow-key stepping
            f_media_source   = $true    # Steering-wheel track buttons via Honda audio source
        }
    }
}
# Authoritative capture source: the app's own log (exact code+scan InputEvents keys on), once Hackura is installed.
function ConvertFrom-RawKeyLog([string[]]$Lines) {
    # The app logs INPUT_RAW_KEY / INPUT_MEDIA_RAW / INPUT_BZONE_RAW with "code=<n> scan=<n>".
    $hits = @()
    foreach ($l in $Lines) {
        $m = [regex]::Match($l, 'INPUT_\S+ code=(\d+) scan=(\d+)')
        if ($m.Success) { $hits += @{ code = [int]$m.Groups[1].Value; scan = [int]$m.Groups[2].Value } }
    }
    return ,$hits
}
# Fallback source before the app is installed: raw kernel `getevent -lt` EV_KEY lines (evdev code ~= Android scanCode).
function ConvertFrom-GetEvent([string[]]$Lines) {
    $hits = @()
    foreach ($l in $Lines) {
        $m = [regex]::Match($l, 'EV_KEY\s+(\S+)\s+(DOWN|UP|\d+)')
        if ($m.Success) { $hits += @{ key = $m.Groups[1].Value; value = $m.Groups[2].Value } }
    }
    return ,$hits
}
function Write-ButtonMap($Map, [string]$OutFile) {
    ($Map | ConvertTo-Json -Depth 8) | Set-Content -LiteralPath $OutFile -Encoding ascii
}
# Guided live capture: for each key-event action, clear the log, ask the operator to press it, read it back. Refines the
# default map in place and writes button-map.json. Needs Hackura installed and running (its log is the capture source).
function Get-CarButtonMap([string]$OutFile, [string]$Profile) {
    if (-not ($Live -and $IAuthorizeLiveStep)) { throw 'Button capture reads the car live; needs -Live -IAuthorizeLiveStep.' }
    $map = Get-DefaultButtonMap $Profile
    $actions = @(
        @('media_next', 'the Next / skip-forward button'),
        @('media_prev', 'the Previous / skip-back button'),
        @('zone_down',  'a downward swipe on the touchpad edge'),
        @('zone_up',    'an upward swipe on the touchpad edge'),
        @('night_hold', 'the day/night button (hold about one second)')
    )
    foreach ($a in $actions) {
        $null = Invoke-Adb @('logcat', '-c')
        $null = Read-Host ("Press " + $a[1] + ", then press Enter here")
        $log = (Invoke-Adb @('logcat', '-d')).Out -split "`r?`n"
        $hits = ConvertFrom-RawKeyLog $log
        if ($hits.Count) {
            $map.keys[$a[0]] = [ordered]@{ code = $hits[-1].code; scan = $hits[-1].scan }
            Say OK ($a[0] + " -> code=" + $hits[-1].code + " scan=" + $hits[-1].scan)
        } else {
            Say WARN ($a[0] + ": no key captured; keeping the default.")
        }
    }
    Write-ButtonMap $map $OutFile
    Say OK ("Button map written: " + $OutFile)
    return $OutFile
}

# ---------------------------------------------------------------- orchestration (offline parts only)
function Invoke-Extract([string]$Out) {
    if (-not $Out) { throw 'Specify -OutDir.' }
    New-Item -ItemType Directory -Force -Path $Out | Out-Null
    if ($Live) {
        $pulled = Get-CarInputs $Out
        Say STEP 'Extracting platform credentials from the pulled AA app...'
        $creds = Get-PlatformCredsFromApk $pulled.Apk
        $NativeLib = $pulled.NativeLib
    } else {
        if (-not $CredsSource) { throw 'Specify -CredsSource (offline fixture) or -Live (pull from the car).' }
        Say STEP 'Extracting platform credentials...'
        $creds = Get-PlatformCreds $CredsSource
    }
    $credFile = Join-Path $Out 'platform.creds'
    Write-PlatformCreds $creds $credFile
    # Prove the packed file round-trips to the same bytes before we rely on it.
    $back = Read-PlatformCreds $credFile
    foreach ($f in $Bx.CredFields) {
        if (@(Compare-Object $creds[$f] $back[$f] -SyncWindow 0).Count) { throw "platform.creds round-trip mismatch for $f" }
    }
    Say OK ("Credentials packed and verified (" + (Get-Item $credFile).Length + " bytes).")
    Say STEP 'Checking the native library...'
    $nl = Test-NativeLib $NativeLib
    Say OK ("Native library ok (" + $nl.Bytes + " bytes).")
    return @{ Creds = $credFile; NativeLib = $nl.Path }
}

# ---------------------------------------------------------------- build (reuses the parameterized reference build)
function Get-ProjectRoot { (Resolve-Path (Join-Path $Bx.Here '../..')).Path }

# Per-owner signing key, made on the owner's laptop and kept there (never shipped). Created once, then reused.
function Get-OwnerKey([string]$KeyDir) {
    New-Item -ItemType Directory -Force -Path $KeyDir | Out-Null
    $ks = Join-Path $KeyDir 'owner-signing.p12'
    $passFile = Join-Path $KeyDir 'owner-signing.pass'
    if (-not (Test-Path -LiteralPath $passFile)) {
        $bytes = New-Object byte[] 24; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($bytes)
        ([Convert]::ToBase64String($bytes)) | Set-Content -LiteralPath $passFile -NoNewline
    }
    if ($IsLinux -or $IsMacOS) {
        try {
            & chmod 700 $KeyDir 2>$null
            & chmod 600 $passFile 2>$null
            if (Test-Path -LiteralPath $ks) { & chmod 600 $ks 2>$null }
        } catch { }
    }
    return @{ Keystore = $ks; Pass = (Get-Content -LiteralPath $passFile -Raw); Alias = 'hackura-owner' }
}

# Build this owner's APK from the extracted inputs, by calling the reference build with per-owner overrides.
# Offline this uses the FAKE fixtures and produces a THROWAWAY APK (placeholder material) that proves the mechanics.
function Invoke-Build([string]$CredsFileArg, [string]$NativeLibArg, [string]$OutApk, [string]$KeyDir) {
    if (-not (Test-Path -LiteralPath $CredsFileArg)) { throw "platform.creds not found: $CredsFileArg (run Extract first)" }
    if (-not (Test-Path -LiteralPath $NativeLibArg)) { throw "native library not found: $NativeLibArg" }
    $root = Get-ProjectRoot
    $build = if ($BuildScript) { $BuildScript } else { Join-Path $root 'scripts/Build-RdxUsbHelper.ps1' }
    if (-not (Test-Path -LiteralPath $build)) { throw "reference build script not found: $build" }
    $key = Get-OwnerKey $KeyDir
    $outDir = Split-Path -Parent $OutApk; if ($outDir) { New-Item -ItemType Directory -Force -Path $outDir | Out-Null }
    # Tester Kit: build from the bundled source tree with the tester's toolchain (defaults keep repo behavior).
    $extra = @{}
    if ($ProjectRoot) { $extra['ProjectRoot'] = $ProjectRoot }
    if ($JavaHome)    { $extra['JavaHome']    = $JavaHome }
    if ($Sdk)         { $extra['Sdk']         = $Sdk }
    Say STEP 'Building this owner''s Hackura APK...'
    Push-Location $root
    try {
        & $build -Version 'owner' -CredsFile $CredsFileArg -NativeLibPath $NativeLibArg `
            -Keystore $key.Keystore -KeystorePass $key.Pass -KeyAlias $key.Alias `
            -KeyDname 'CN=Hackura Owner Build, OU=Owner, O=Hackura' -OutApk $OutApk @extra | Out-Null
    } finally { Pop-Location }
    if (-not (Test-Path -LiteralPath $OutApk)) { throw 'Build did not produce an APK.' }
    Say OK ("APK built (" + (Get-Item $OutApk).Length + " bytes).")
    return $OutApk
}

# Verify the built APK: right package, signed, and the car-derived pieces are actually inside it.
function Test-BuiltApk([string]$ApkPath) {
    $root = Get-ProjectRoot
    # Honor the tester's configured SDK (D4): the hardcoded default made a valid build fail verification
    # on any laptop whose SDK lives elsewhere.
    $aapt = "$($Bx.Sdk)/build-tools/32.0.0/aapt$exe"
    $r = [ordered]@{ Apk = $ApkPath }
    if (Test-Path -LiteralPath $aapt) {
        $prev = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            $dump = & $aapt dump badging $ApkPath 2>&1 | Out-String
        } finally {
            $ErrorActionPreference = $prev
        }
        $r.Package = ([regex]::Match($dump, "package: name='([^']+)'")).Groups[1].Value
        $r.VersionName = ([regex]::Match($dump, "versionName='([^']+)'")).Groups[1].Value
    }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [IO.Compression.ZipFile]::OpenRead($ApkPath)
    try {
        $names = @($zip.Entries | ForEach-Object { $_.FullName })
        $r.HasCreds = $names -contains 'assets/private-test-material/platform.creds'
        $r.HasNativeLib = $names -contains 'lib/armeabi-v7a/libautoreceiver_jni.so'
        $r.Signed = @($names | Where-Object { $_ -match '^META-INF/.*\.(RSA|EC|DSA)$' }).Count -gt 0
    } finally { $zip.Dispose() }
    return [pscustomobject]$r
}

if ($EngineOnly) { return }

switch ($Action) {
    'Extract' { $null = Invoke-Extract $OutDir; Say DONE 'Inputs prepared.' }
    'Check'   { if ($CredsSource) { $null = Get-PlatformCreds $CredsSource; Say OK 'Credentials source parses.' } if ($NativeLib) { $null = Test-NativeLib $NativeLib; Say OK 'Native library ok.' } }
    'Build'   {
        if (-not $OutDir) { throw 'Specify -OutDir.' }
        $keyDir = if ($KeyDir) { $KeyDir } else { Join-Path $OutDir 'key' }
        $inputs = Invoke-Extract $OutDir
        $apk = Invoke-Build $inputs.Creds $inputs.NativeLib (Join-Path $OutDir 'hackura-owner.apk') $keyDir
        $v = Test-BuiltApk $apk
        Say INFO ("Package: $($v.Package)  Version: $($v.VersionName)  creds=$($v.HasCreds) lib=$($v.HasNativeLib) signed=$($v.Signed)")
        if (-not ($v.HasCreds -and $v.HasNativeLib -and $v.Signed -and $v.Package -eq $Bx.Pkg)) { throw 'Built APK failed verification.' }
        # Seed the per-car button map with the profile defaults so the installer's Button Mapping page has data to show;
        # the live button capture (Get-CarButtonMap, after install) refines it with this car's actual codes.
        $bm = Join-Path $OutDir 'button-map.json'
        Write-ButtonMap (Get-DefaultButtonMap $Bx.Profile) $bm
        Say OK ("Button map seeded with $($Bx.Profile) defaults: $bm")
        Say DONE 'Owner APK built and verified.'
    }
    'All'     {
        if (-not ($Live -and $IAuthorizeLiveStep)) { throw 'The full pipeline pulls from the car; re-run with -Live -IAuthorizeLiveStep once authorized, or use -Action Build with fixtures offline.' }
        if (-not $OutDir) { throw 'Specify -OutDir.' }
        $keyDir = if ($KeyDir) { $KeyDir } else { Join-Path $OutDir 'key' }
        $inputs = Invoke-Extract $OutDir
        $apk = Invoke-Build $inputs.Creds $inputs.NativeLib (Join-Path $OutDir 'hackura-owner.apk') $keyDir
        $v = Test-BuiltApk $apk
        Say INFO ("Package: $($v.Package)  Version: $($v.VersionName)  creds=$($v.HasCreds) lib=$($v.HasNativeLib) signed=$($v.Signed)")
        if (-not ($v.HasCreds -and $v.HasNativeLib -and $v.Signed -and $v.Package -eq $Bx.Pkg)) { throw 'Built APK failed verification.' }
        $bmPath = Join-Path $OutDir 'button-map.json'
        Write-ButtonMap (Get-DefaultButtonMap $Bx.Profile) $bmPath
        Say DONE 'Owner APK built from the car and verified.'
        # Hand off to the installer package - the owner installs THROUGH the installer, which runs the full post-install
        # setup (secure-settings grant, accessibility auto-accept, start-without-laptop). A bare `adb install` skips that
        # and leaves Home-return dead with USB popups (car, 2026-11-16).
        Say INFO 'Next, package it into the installer (do NOT bare adb install):'
        Say INFO ("  pwsh " + (Join-Path (Get-ProjectRoot) 'tools/hackura-installer/New-InstallerPackage.ps1') + " -ApkPath `"$apk`" -ButtonMap `"$bmPath`" -Label `"$($v.VersionName)`" -Out `"<installer folder>`"")
        Say INFO 'Then run Hackura-Installer.cmd there and click Install.'
    }
    'Gui'     {
        Say INFO 'Hackura Builder. Offline: -Action Build -CredsSource <PlatformCertKeysImpl.java> -NativeLib <.so> -OutDir <dir>.'
        Say INFO 'From a car (authorized live step): -Action All -Live -IAuthorizeLiveStep -OutDir <dir> [-Serial <adb-serial>].'
    }
}
