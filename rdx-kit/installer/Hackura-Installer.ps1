# Hackura Installer: one program that checks, installs/updates and uninstalls Hackura on the Acura head unit.
# GUI by default; -Action Check|Compat|Install|Uninstall|SaveLogs|Devices|Rename runs the same steps in the console.
# Works with Windows PowerShell 5.1 (built into Windows) and PowerShell 7. ASCII only (5.1 reads BOM-less files as ANSI).
param(
    [ValidateSet('Gui','Check','Compat','Build','StageUniversal','Install','Uninstall','SaveLogs','Devices','Rename')][string]$Action = 'Gui',
    [string]$PhoneSerial = '',
    [switch]$SaveLogs,          # Uninstall: copy Hackura's car logs to this laptop first
    [switch]$ReturnToStock,     # Uninstall: also clear Honda's "Non authorized" warning history (off by default)
    [switch]$Yes,               # console: answer every question with yes (tests)
    [string]$DeviceSerial = '', # Rename: which device
    [string]$DeviceName = '',   # Rename: the new name (empty removes it)
    [switch]$AllowUntested,     # console only, developer use: install even if the compatibility check does not match
    [string]$AdbPath = '',      # tests: a stand-in adb
    [string]$AdbPrefix = '',    # tests: arguments placed before the adb arguments
    [int]$AuthTimeoutSec = 120, # seconds to wait for RSA authorization without restarting ADB
    [switch]$EngineOnly         # GUI worker: load the functions only
)
$ErrorActionPreference = 'Stop'
$isUnix = ($IsLinux -or $IsMacOS)
$exe = if ($isUnix) { '' } else { '.exe' }

$defaultAdb = if ($isUnix) {
    $sdkAdb = Join-Path (Split-Path $PSScriptRoot -Parent) 'prereqs/android-sdk/platform-tools/adb'
    if (Test-Path -LiteralPath $sdkAdb) { $sdkAdb }
    elseif (Get-Command adb -ErrorAction SilentlyContinue) { (Get-Command adb).Source }
    else { 'adb' }
} else {
    Join-Path $PSScriptRoot 'adb\adb.exe'
}

$Rdx = @{
    Here      = $PSScriptRoot
    Pkg       = 'com.rdx.fullscreen.usbhelper'
    Adb       = $(if ($AdbPath) { $AdbPath } else { $defaultAdb })
    AdbPrefix = $AdbPrefix
    Serial    = $null
    Sync      = $null
    Yes       = [bool]$Yes
    LogFile   = $null
    Secrets   = New-Object System.Collections.ArrayList
    AuthTimeoutSec = $AuthTimeoutSec
    AuthPollMs = 1000
}
if ($env:HACKURA_ADB_AUTH_TIMEOUT_SEC -match '^\d+$') { $Rdx.AuthTimeoutSec = [int]$env:HACKURA_ADB_AUTH_TIMEOUT_SEC }
if ($env:HACKURA_ADB_POLL_MS -match '^\d+$') { $Rdx.AuthPollMs = [Math]::Max(10, [int]$env:HACKURA_ADB_POLL_MS) }
$Rdx.Me       = $Rdx.Pkg + '/' + $Rdx.Pkg + '.PermissionClickService'
$Rdx.MeShort  = $Rdx.Pkg + '/.PermissionClickService'
$Rdx.ScanKeys = @('wifi_scan_interval_p2p_connected_ms', 'wifi_supplicant_scan_interval_ms', 'wifi_framework_scan_interval_ms')
$Rdx.Quiet    = '300000'
$Rdx.Apk      = Join-Path $PSScriptRoot 'app/hackura.apk'
$Rdx.AllowUntested = [bool]$AllowUntested
$Rdx.LogDir   = Join-Path $PSScriptRoot 'logs'
# Installer self-version + where it looks for the latest. On startup the installer reads this small marker from the
# PUBLIC repo (read-only, fail-silent, no vehicle data sent) and, if a newer version is published, says so in the
# window. Bump InstallerVersion whenever the installer or its shipped files change; publish a matching marker. During
# closed beta the marker is not on GitHub yet, so the check simply finds nothing and stays quiet.
$Rdx.InstallerVersion = '1.0'
$Rdx.UpdateUrl = 'https://raw.githubusercontent.com/bustinjon/RDX-ReverseEngineering-public/main/installer-latest.json'

function Read-JsonFile([string]$Path) {
    if (-not (Test-Path -LiteralPath $Path)) { return $null }
    try { return (Get-Content -LiteralPath $Path -Raw | ConvertFrom-Json) } catch { return $null }
}
$Rdx.Build = Read-JsonFile (Join-Path $PSScriptRoot 'app/build.json')
$Rdx.Known = @(Read-JsonFile (Join-Path $PSScriptRoot 'app/known-builds.json'))
# Tester Kit only: build-config.json makes this installer able to build Hackura from the tester's own car
# (the operator copy has no build-config.json, so the Build button never appears for them).
$Rdx.BuildCfg = Read-JsonFile (Join-Path $PSScriptRoot 'build-config.json')
# Build-from-car toolchain, fetched + verified ONLY if the tester has no JDK/SDK of their own (see Install-Prereq*).
# Nothing here is redistributed: the tester's own machine downloads it from the official source, exactly as they would
# by hand. Pinned versions keep it reproducible. Adoptium publishes SHA-256 for the JDK; Google publishes only SHA-1
# for the command-line tools, after which sdkmanager verifies every package it fetches against Google's signed
# manifest. build-tools 32.0.0 is pinned because the Hackura Builder's dexdump/aapt paths expect that exact version.
$Rdx.Prereqs = @{
    JdkUrl     = 'https://github.com/adoptium/temurin17-binaries/releases/download/jdk-17.0.21.1%2B2/OpenJDK17U-jdk_x64_windows_hotspot_17.0.21.1_2.zip'
    JdkZip     = 'OpenJDK17U-jdk_x64_windows_hotspot_17.0.21.1_2.zip'
    JdkSha256  = 'eafba0944f777abdc74d5aad16049c9b5a1275b6ce99e2939ba9f7f3e6f08c87'
    JdkMb      = 182
    SdkUrl     = 'https://dl.google.com/android/repository/commandlinetools-win-17093898_latest.zip'
    SdkZip     = 'commandlinetools-win-17093898_latest.zip'
    SdkSha1    = '967ec3b35648fec8bb5720e2745b04073767a1ce'
    SdkMb      = 142
    Platform   = 'platforms;android-33'
    BuildTools = 'build-tools;32.0.0'
}

# ---------------------------------------------------------------- output
function Start-Log {
    if (-not (Test-Path -LiteralPath $Rdx.LogDir)) { New-Item -ItemType Directory -Path $Rdx.LogDir | Out-Null }
    $Rdx.LogFile = Join-Path $Rdx.LogDir ('installer-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.txt')
}
# Log files may be sent for help, so device and phone serials are masked (CODEX-INSTALLER F8).
function Protect-Text([string]$Text) {
    foreach ($v in @($Rdx.Secrets)) { if ($v -and $v.Length -ge 4) { $Text = $Text.Replace($v, '<serial>') } }
    $Text = [regex]::Replace($Text, '(?m)^(\s*)\S+(\t(device|unauthorized|offline))', '$1<serial>$2')
    $Text = [regex]::Replace($Text, '(?i)(serial[=:]\s*|phoneSerial\s+|-s\s+)[A-Za-z0-9._-]+', '$1<serial>')
    # Telematics / cellular PII in getprop dumps (phone number, ICCID/IMEI/IMSI/MEID, subscriber id): mask the value.
    $Text = [regex]::Replace($Text, '(?im)(\[[^\]]*(?:PhoneNumber|ICCID|IMEI|IMSI|MEID|msisdn|subscriberid|SerialNo)[^\]]*\]:\s*\[)[^\]]*(\])', '$1<redacted>$2')
    return $Text
}
function Write-LogOnly([string]$Text) {
    if ($Rdx.LogFile) { Add-Content -LiteralPath $Rdx.LogFile -Value (Protect-Text $Text) -Encoding UTF8 }
}
function Say([ValidateSet('INFO','STEP','OK','WARN','ERROR','DONE')][string]$Level, [string]$Text) {
    Write-LogOnly ((Get-Date -Format 'HH:mm:ss') + ' ' + $Level.PadRight(5) + ' ' + $Text)
    if ($Rdx.Sync) { $Rdx.Sync.Queue.Enqueue(@($Level, $Text)); return }
    $color = @{ INFO = 'Gray'; STEP = 'Cyan'; OK = 'Green'; WARN = 'Yellow'; ERROR = 'Red'; DONE = 'Green' }[$Level]
    Write-Host $Text -ForegroundColor $color
}
function Ask([string]$Text) {
    Write-LogOnly ('ASK   ' + $Text)
    if ($Rdx.Sync) {
        # Numbered hand-off (CODEX-INSTALLER F7): the window answers prompt N by setting AnswerId = N; nobody waits on the other side.
        $id = [int]$Rdx.Sync.PromptId + 1
        $Rdx.Sync.Answer = $null
        $Rdx.Sync.Prompt = $Text
        $Rdx.Sync.PromptId = $id
        while ([int]$Rdx.Sync.AnswerId -ne $id) { Start-Sleep -Milliseconds 150 }
        $a = [bool]$Rdx.Sync.Answer
        $Rdx.Sync.Prompt = $null
        Write-LogOnly ('ANSWER ' + $a)
        return $a
    }
    if ($Rdx.Yes) { Write-Host "$Text`n(yes: -Yes)"; return $true }
    $r = Read-Host "$Text`nType Y and press Enter to continue (anything else stops)"
    return ($r -eq 'Y' -or $r -eq 'y')
}
function Hide-Serial([string]$s) { if (-not $s) { return '' } if ($s.Length -le 2) { return '..' } return '...' + $s.Substring($s.Length - 2) }

# Get-FileHash is missing in GUI worker runspaces on Windows PowerShell 5.1, so hash with .NET directly.
function Get-Sha256([string]$Path) {
    $sha = [Security.Cryptography.SHA256]::Create()
    $fs = [IO.File]::OpenRead($Path)
    try { return ([BitConverter]::ToString($sha.ComputeHash($fs))).Replace('-', '') } finally { $fs.Dispose(); $sha.Dispose() }
}
# Same .NET route (Get-FileHash is absent in the GUI worker runspace), but for any algorithm: 'SHA256' or 'SHA1'.
function Get-FileHashHex([string]$Path, [string]$Algorithm) {
    $h = [Security.Cryptography.HashAlgorithm]::Create($Algorithm)
    if (-not $h) { throw "Unknown hash algorithm: $Algorithm" }
    $fs = [IO.File]::OpenRead($Path)
    try { return ([BitConverter]::ToString($h.ComputeHash($fs))).Replace('-', '') } finally { $fs.Dispose(); $h.Dispose() }
}

# ---------------------------------------------------------------- installer update check (startup, read-only)
# Compare two dotted versions ("1.0", "0.9-T401", "1.2.3"): -1 if a<b, 0 if equal, 1 if a>b. Non-numeric parts count 0.
function Compare-Version([string]$a, [string]$b) {
    # Each dotted/suffixed part contributes its digits ("T401" -> 401, "rc2" -> 2, pure text -> 0).
    $pa = @($a -split '[.\-+_]' | ForEach-Object { $d = [regex]::Match($_, '\d+'); if ($d.Success) { [int]$d.Value } else { 0 } })
    $pb = @($b -split '[.\-+_]' | ForEach-Object { $d = [regex]::Match($_, '\d+'); if ($d.Success) { [int]$d.Value } else { 0 } })
    $n = [Math]::Max($pa.Count, $pb.Count)
    for ($i = 0; $i -lt $n; $i++) {
        $x = if ($i -lt $pa.Count) { $pa[$i] } else { 0 }
        $y = if ($i -lt $pb.Count) { $pb[$i] } else { 0 }
        if ($x -lt $y) { return -1 }
        if ($x -gt $y) { return 1 }
    }
    return 0
}
# Read the public version marker. Returns $null on ANY failure (offline, 404, bad JSON) so startup is never blocked or
# broken. Sends no serials or vehicle data - a plain GET with a generic user-agent. $UrlOverride is for tests.
function Get-InstallerUpdate([string]$UrlOverride = '') {
    $url = if ($UrlOverride) { $UrlOverride } else { [string]$Rdx.UpdateUrl }
    if (-not $url) { return $null }
    try { [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12 } catch { }
    $json = $null
    try {
        $req = [Net.WebRequest]::Create($url)
        $req.Timeout = 4000
        if ($req -is [Net.HttpWebRequest]) { $req.UserAgent = 'Hackura-Installer'; $req.ReadWriteTimeout = 4000 }
        $resp = $req.GetResponse()
        try { $sr = New-Object IO.StreamReader($resp.GetResponseStream()); try { $json = $sr.ReadToEnd() } finally { $sr.Dispose() } } finally { $resp.Dispose() }
    } catch { return $null }
    if (-not $json) { return $null }
    try { $m = $json | ConvertFrom-Json } catch { return $null }
    if (-not $m.version) { return $null }
    $cur = [string]$Rdx.InstallerVersion
    return [pscustomobject]@{
        Current   = $cur
        Latest    = [string]$m.version
        Available = ((Compare-Version $cur ([string]$m.version)) -lt 0)
        Message   = [string]$m.message
        Url       = [string]$m.url
    }
}
# Checked once per process (GUI gates on $sync). Says a WARN line when a newer installer is published; quiet otherwise.
function Test-InstallerUpdate {
    if ($Rdx.Sync) { if ($Rdx.Sync.UpdateDone) { return }; $Rdx.Sync.UpdateDone = $true }
    $u = Get-InstallerUpdate
    if ($u -and $u.Available) {
        $msg = "A newer Hackura installer is available (you have $($u.Current); latest is $($u.Latest))."
        if ($u.Message) { $msg += ' ' + $u.Message }
        if ($u.Url) { $msg += ' ' + $u.Url }
        Say WARN $msg
    } else {
        Write-LogOnly ('UPDATE check: ' + $(if ($u) { 'current=' + $u.Current + ' latest=' + $u.Latest } else { 'no marker / offline' }))
    }
}

# ---------------------------------------------------------------- adb
function ConvertTo-WinArg([string]$a) {
    if ($a -eq '') { return '""' }
    # Quote on whitespace/quote AND on cmd.exe metacharacters (; , & | < > ( ) ^ =): when the line runs through
    # cmd /c (e.g. sdkmanager package specs like "platforms;android-33"), an unquoted ';' would be split as a token
    # separator. Double-quoting protects it at the cmd layer; it is harmless for direct-exe (CommandLineToArgvW) calls.
    if ($a -notmatch '[\s"&|<>()^;,=]') { return $a }
    $sb = New-Object Text.StringBuilder
    [void]$sb.Append('"')
    $bs = 0
    foreach ($ch in $a.ToCharArray()) {
        if ($ch -eq [char]'\') { $bs++; continue }
        if ($ch -eq [char]'"') { [void]$sb.Append(('\' * ($bs * 2 + 1)) + '"'); $bs = 0; continue }
        if ($bs) { [void]$sb.Append('\' * $bs); $bs = 0 }
        [void]$sb.Append($ch)
    }
    if ($bs) { [void]$sb.Append('\' * ($bs * 2)) }
    [void]$sb.Append('"')
    return $sb.ToString()
}
function Invoke-Adb([string[]]$AdbArgs, [int]$TimeoutSec = 60, [switch]$NoSerial) {
    if (-not $AdbPath -and -not (Test-Path -LiteralPath $Rdx.Adb)) { throw "adb is missing from the installer folder ($($Rdx.Adb))." }
    $all = @()
    if (-not $NoSerial) {
        if (-not $Rdx.Serial) { throw 'No car selected; nothing was sent.' } # never fall back to adb's default device (CODEX-INSTALLER F1)
        $all += '-s'; $all += $Rdx.Serial
    }
    $all += $AdbArgs
    $psi = New-Object Diagnostics.ProcessStartInfo
    $psi.FileName = $Rdx.Adb
    if ($isUnix -and -not $Rdx.AdbPrefix) {
        foreach ($arg in $all) { [void]$psi.ArgumentList.Add([string]$arg) }
    } else {
        $psi.Arguments = (($Rdx.AdbPrefix + ' ' + (($all | ForEach-Object { ConvertTo-WinArg $_ }) -join ' ')).Trim())
    }
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $p = [Diagnostics.Process]::Start($psi)
    $o = $p.StandardOutput.ReadToEndAsync()
    $e = $p.StandardError.ReadToEndAsync()
    if (-not $p.WaitForExit($TimeoutSec * 1000)) { try { $p.Kill() } catch { } ; throw "adb did not answer within $TimeoutSec seconds." }
    $p.WaitForExit()
    $out = $o.Result + $e.Result
    Write-LogOnly ('  adb ' + ($AdbArgs -join ' ') + "`n" + (($out.TrimEnd() -split "`r?`n" | ForEach-Object { '    ' + $_ }) -join "`n"))
    return [pscustomobject]@{ Code = $p.ExitCode; Out = $out }
}
# Shell command on the head unit. Android 5.1's adb does not pass exit codes back, so the code is echoed.
function Sh([string]$Cmd, [int]$TimeoutSec = 60) {
    $r = Invoke-Adb @('shell', ($Cmd + '; echo RDX_RC:$?')) $TimeoutSec
    $m = [regex]::Match($r.Out, 'RDX_RC:(\d+)\s*$')
    $text = ([regex]::Replace($r.Out, 'RDX_RC:\d+\s*$', '')).Trim()
    return [pscustomobject]@{ Ok = ($m.Success -and $m.Groups[1].Value -eq '0'); Out = $text }
}
function Get-Setting([string]$Ns, [string]$Key) {
    $r = Sh "settings get $Ns $Key"
    if (-not $r.Ok) { throw "Could not read the car setting $Key." }
    return $r.Out.Trim()
}

# ---------------------------------------------------------------- car identity and state
function Test-AdbDaemonError([string]$Out, [int]$Code) {
    if ($Code -ne 0) { return $true }
    if ($Out -match '(?i)List of devices attached|daemon started successfully') { return $false }
    if ($Out -match '(?i)cannot connect to daemon|failed to start daemon|protocol fault|adb server version|could not read ok from ADB Server|daemon still not running') { return $true }
    return $false
}
function Test-CarAuthCancelKey {
    if ($Rdx.Sync) { return $false }
    try {
        if (-not [Console]::IsInputRedirected -and [Console]::KeyAvailable) {
            $k = [Console]::ReadKey($true)
            if ($k.Key -eq [ConsoleKey]::Escape -or $k.Key -eq [ConsoleKey]::C -or $k.Key -eq [ConsoleKey]::Q) { return $true }
        }
    } catch { }
    return $false
}
function Get-CarAdbSnapshot {
    $Rdx.Serial = $null
    $r = Invoke-Adb @('devices') 30 -NoSerial
    if (Test-AdbDaemonError $r.Out $r.Code) {
        $detail = ($r.Out.Trim() -split "`r?`n" | Select-Object -First 2) -join ' '
        return [pscustomobject]@{ State = 'DaemonError'; Car = $null; Others = @(); Unauthorized = @(); Offline = @(); DaemonDetail = $detail }
    }
    $ids = @()
    $unauth = @()
    $offline = @()
    $noperms = @()
    foreach ($l in ($r.Out -split "`r?`n")) {
        $tr = $l.Trim()
        if ($tr -match '^(\S+)\s+.*no permissions') { [void]$Rdx.Secrets.Add($Matches[1]); $noperms += $Matches[1]; continue }
        if ($tr -match '^(\S+)\s+(device|unauthorized|offline)\s*$') { [void]$Rdx.Secrets.Add($Matches[1]) }
        if ($tr -match '^(\S+)\s+device\s*$') { $ids += $Matches[1] }
        elseif ($tr -match '^(\S+)\s+unauthorized\s*$') { $unauth += $Matches[1] }
        elseif ($tr -match '^(\S+)\s+offline\s*$') { $offline += $Matches[1] }
    }
    $cars = @()
    $others = @()
    foreach ($id in $ids) {
        $Rdx.Serial = $id
        $pm = $null
        try {
            $pm = Invoke-Adb @('shell', 'pm path com.honda.settings; echo RDX_RC:$?') 8
        } catch {
            # Post-RSA Android 5.1.1 adbd can stall briefly on the first shell command; retry once before marking offline.
            Start-Sleep -Milliseconds 500
            try { $pm = Invoke-Adb @('shell', 'pm path com.honda.settings; echo RDX_RC:$?') 8 } catch { $pm = $null }
        }
        if ($null -eq $pm) { $offline += $id }
        elseif ($pm.Out -match '(?m)^package:') { $cars += $id }
        elseif ($pm.Out -match '(?i)unauthorized') { $unauth += $id }
        elseif ($pm.Out -match '(?i)offline|not found|closed|timeout') { $offline += $id }
        elseif ($pm.Code -ne 0) { $offline += $id }
        else { $others += $id }
    }
    $Rdx.Serial = $null
    if ($cars.Count -gt 1) { throw 'More than one Honda head unit is connected. Connect only the car.' }
    if ($cars.Count -eq 1) {
        $Rdx.Serial = $cars[0]
        return [pscustomobject]@{ State = 'AuthorizedCar'; Car = $Rdx.Serial; Others = @($others); Unauthorized = @($unauth); Offline = @($offline); DaemonDetail = '' }
    }
    $st = if ($unauth.Count -gt 0) { 'Unauthorized' }
        elseif ($offline.Count -gt 0) { 'Offline' }
        elseif ($noperms.Count -gt 0) { 'NoPermissions' }
        elseif ($others.Count -gt 0) { 'OtherOnly' }
        else { 'NoDevice' }
    return [pscustomobject]@{ State = $st; Car = $null; Others = @($others); Unauthorized = @($unauth); Offline = @($offline); DaemonDetail = '' }
}
function Wait-CarAuthorization([int]$TimeoutSec = 120, [int]$PollMs = 1000, $InitialSnapshot = $null) {
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $simStep = 0
    if ($env:HACKURA_ADB_SIM_STEP_SEC -match '^\d+$') { $simStep = [int]$env:HACKURA_ADB_SIM_STEP_SEC }
    $simElapsed = 0
    $announced = $false
    $disconnectNoted = $false
    $lastPrintedRem = -1
    $pendingSnap = $InitialSnapshot

    while ($true) {
        if ($null -ne $pendingSnap) {
            $snap = $pendingSnap
            $pendingSnap = $null
        } else {
            $snap = Get-CarAdbSnapshot
        }
        if ($snap.State -eq 'AuthorizedCar') {
            if ($announced) { Say OK ('Vehicle RSA authorization accepted (' + (Hide-Serial $snap.Car) + '). Resuming...') }
            return $snap
        }
        if ($snap.State -eq 'DaemonError' -or $snap.State -eq 'Offline') {
            return $snap
        }
        if (-not $announced) {
            $announced = $true
            $uList = if ($snap.Unauthorized.Count -gt 0) { (($snap.Unauthorized | ForEach-Object { Hide-Serial $_ }) -join ', ') } else { 'USB device' }
            Say WARN ("Waiting for RSA authorization on Acura head unit ($uList) - up to ${TimeoutSec}s.")
            Say INFO 'On the Acura screen: check "Always allow from this computer" and tap "Allow".'
            Say INFO 'Do NOT unplug the USB cable or restart ADB while the prompt is open. Press C to cancel.'
        }
        if ($snap.State -eq 'NoDevice' -and -not $disconnectNoted) {
            $disconnectNoted = $true
            Say WARN 'USB device disconnected while waiting for RSA authorization; watching for reconnection...'
        } elseif ($snap.State -eq 'Unauthorized' -and $disconnectNoted) {
            $disconnectNoted = $false
            Say INFO 'USB device reconnected; still waiting for "Allow" on the Acura RSA prompt...'
        }

        $elapsed = if ($simStep -gt 0) { $simElapsed } else { [int][Math]::Floor($sw.Elapsed.TotalSeconds) }
        $rem = [Math]::Max(0, $TimeoutSec - $elapsed)
        if ($rem -le 0) {
            Say WARN ("Timed out after ${TimeoutSec}s waiting for RSA authorization on the Acura screen.")
            return [pscustomobject]@{ State = 'AuthTimeout'; Car = $null; Others = $snap.Others; Unauthorized = $snap.Unauthorized; Offline = $snap.Offline; DaemonDetail = '' }
        }
        if (Test-CarAuthCancelKey) {
            Say INFO 'RSA authorization wait cancelled by user.'
            return [pscustomobject]@{ State = 'Cancelled'; Car = $null; Others = $snap.Others; Unauthorized = $snap.Unauthorized; Offline = $snap.Offline; DaemonDetail = '' }
        }
        if ($rem -ne $lastPrintedRem -and ($rem -eq $TimeoutSec -or ($rem % 10 -eq 0) -or $rem -le 5)) {
            $lastPrintedRem = $rem
            Say INFO "Waiting for Acura RSA authorization... ${rem}s remaining (do not unplug; press C to cancel)"
        }
        Start-Sleep -Milliseconds $PollMs
        if ($simStep -gt 0) { $simElapsed += $simStep }
    }
}
function Find-Car([switch]$NoWait) {
    $snap = Get-CarAdbSnapshot
    if ($snap.State -eq 'Unauthorized' -and -not $NoWait -and $Rdx.AuthTimeoutSec -gt 0) {
        $snap = Wait-CarAuthorization -TimeoutSec $Rdx.AuthTimeoutSec -PollMs $Rdx.AuthPollMs -InitialSnapshot $snap
    } elseif ($snap.State -eq 'Offline') {
        Say WARN 'A connected ADB device reports as offline. Replug the USB data cable or re-enter ADB mode.'
    } elseif ($snap.State -eq 'DaemonError') {
        Say ERROR ("ADB daemon error: $($snap.DaemonDetail)")
    }
    return $snap
}
function Get-KnownBuild([string]$Hash) {
    foreach ($k in $Rdx.Known) { if ($k -and $k.sha256 -eq $Hash) { return $k } }
    return $null
}
function Get-InstalledApkHash {
    $p = Sh "pm path $($Rdx.Pkg)"
    if ($p.Out -notmatch '(?m)^package:(/data/app/[A-Za-z0-9_./-]+\.apk)\s*$') { return $null }
    $remote = $Matches[1]
    $tmp = Join-Path ([IO.Path]::GetTempPath()) ('hackura-installed-' + [guid]::NewGuid().ToString('N') + '.apk')
    try {
        $null = Invoke-Adb @('pull', $remote, $tmp) 180
        if (-not (Test-Path -LiteralPath $tmp)) { return 'UNREADABLE' }
        return (Get-Sha256 $tmp)
    } finally { if (Test-Path -LiteralPath $tmp) { Remove-Item -LiteralPath $tmp -Force } }
}
function Test-OwnA11y([string]$Item) { return ($Item -eq $Rdx.Me -or $Item -eq $Rdx.MeShort) }
function Get-A11yList {
    $v = Get-Setting secure enabled_accessibility_services
    if ($v -eq 'null' -or $v -eq '') { return @() }
    return @($v -split ':' | Where-Object { $_ })
}
# The car chosen at the start of an action stays the only target; if it goes away the action stops (CODEX-INSTALLER F1).
function Assert-SameCar {
    if (-not $Rdx.Serial) { throw 'No car selected; nothing was sent.' }
    $r = Invoke-Adb @('devices') 30 -NoSerial
    $here = $false
    foreach ($l in ($r.Out -split "`r?`n")) { if ($l -match '^(\S+)\s+device\s*$' -and $Matches[1] -eq $Rdx.Serial) { $here = $true } }
    if (-not $here -or (Sh 'pm path com.honda.settings').Out -notmatch '(?m)^package:') { throw 'The car disconnected. Reconnect it (ADB mode) and start again.' }
}
function Get-CarState([switch]$Pinned) {
    $s = [ordered]@{ Connected = $false; Others = @(); Unauthorized = @(); Offline = @(); AdbState = 'NoDevice'; DaemonDetail = ''; Installed = $false; Hash = $null; Label = ''; Known = $false; RestoreWifi = $false
        Granted = $false; A11y = $false; ScanChanged = @(); Leftovers = @(); WirelessRunning = $false }
    if ($Pinned) { Assert-SameCar }
    else {
        $f = Find-Car
        $s.Others = $f.Others
        $s.Unauthorized = $f.Unauthorized
        $s.Offline = $f.Offline
        $s.AdbState = $f.State
        $s.DaemonDetail = $f.DaemonDetail
        if (-not $f.Car) { return [pscustomobject]$s }
    }
    $s.Connected = $true
    $s.AdbState = 'AuthorizedCar'
    $h = Get-InstalledApkHash
    if ($h) {
        $s.Installed = $true; $s.Hash = $h
        $k = Get-KnownBuild $h
        if ($k) { $s.Known = $true; $s.Label = $k.label; $s.RestoreWifi = [bool]$k.restoreWifi }
        elseif ($h -eq 'UNREADABLE') { $s.Label = 'unknown build' }
        else { $s.Label = 'unknown build (' + $h.Substring(0, 8) + ')' }
        $d = (Sh "dumpsys package $($Rdx.Pkg)").Out
        $i = $d.IndexOf('grantedPermissions:')
        $s.Granted = ($i -ge 0 -and $d.Substring($i).Contains('android.permission.WRITE_SECURE_SETTINGS'))
        $svc = (Sh "dumpsys activity services $($Rdx.Pkg)/.WirelessProbeService").Out
        $s.WirelessRunning = ($svc -match 'ServiceRecord')
    }
    $list = @(Get-A11yList)
    $s.A11y = (@($list | Where-Object { Test-OwnA11y $_ }).Count -gt 0) -and ((Get-Setting secure accessibility_enabled) -eq '1')
    foreach ($k in $Rdx.ScanKeys) { if ((Get-Setting global $k) -eq $Rdx.Quiet) { $s.ScanChanged += $k } }
    $ls = Sh 'ls -d /data/local/tmp/rdx_* 2>/dev/null'
    foreach ($l in ($ls.Out -split "`r?`n")) { if ($l.Trim() -match '^/data/local/tmp/rdx_[0-9a-f]{32}$') { $s.Leftovers += $l.Trim() } }
    return [pscustomobject]$s
}
function Show-CarState($s) {
    if (-not $s.Connected) {
        if ($s.AdbState -eq 'DaemonError') {
            Say ERROR ("ADB daemon error: $($s.DaemonDetail)")
        } elseif ($s.AdbState -eq 'AuthTimeout' -or $s.AdbState -eq 'Unauthorized') {
            Say WARN 'Acura head unit is still awaiting RSA authorization. Tap "Allow" on the car screen and retry (do not restart ADB while the prompt is open).'
        } elseif ($s.AdbState -eq 'Cancelled') {
            Say INFO 'Vehicle check cancelled while waiting for RSA authorization.'
        } elseif ($s.AdbState -eq 'Offline') {
            Say WARN 'Vehicle ADB device is offline. Replug the USB data cable or re-enter Diagnostics USB > ADB mode.'
        } elseif ($s.AdbState -eq 'NoPermissions') {
            Say WARN 'Linux USB permission error ("no permissions"). Install android-udev rules or run: sudo adb kill-server && sudo adb start-server.'
        } else {
            Say WARN 'Car not found. On the car: Diagnostics USB menu > ADB mode, then connect this laptop''s USB cable.'
        }
        if ($s.Others.Count) { Say INFO "Another Android device is connected ($($s.Others.Count)); it is not a Honda head unit and is left alone." }
        return
    }
    Say OK ('Car connected: Honda head unit ' + (Hide-Serial $Rdx.Serial) + '.')
    if ($s.Installed) {
        Say INFO ("Hackura installed: $($s.Label).")
        Say INFO ('Start without laptop: ' + $(if ($s.Granted -and $s.A11y) { 'on' } elseif ($s.Granted) { 'permission granted; auto-accept comes back at the next car start' } else { 'off (no one-time permission)' }) + '.')
        Say INFO ('Wireless Android Auto: ' + $(if ($s.WirelessRunning) { 'running now' } else { 'not running' }) + '.')
    } else { Say INFO 'Hackura is not installed.' }
    if ($s.ScanChanged.Count) { Say INFO ("Car Wi-Fi scan settings: slowed by Hackura ($($s.ScanChanged.Count) of 3). Normal while wireless Android Auto runs; Uninstall puts them back.") }
    else { Say INFO 'Car Wi-Fi scan settings: normal.' }
    if ($s.Leftovers.Count) { Say INFO "Old test folders on the car: $($s.Leftovers.Count) (Uninstall removes them)." }
    if ($Rdx.Build) { Say INFO "This installer contains Hackura $($Rdx.Build.label)." }
}

# ---------------------------------------------------------------- logs on the car (marker = where this run's log lines start)
function Set-Marker {
    $m = 'installer-' + [guid]::NewGuid().ToString('N')
    $null = Sh "log -p i -t RDX.INSTALL $m"
    return $m
}
function Get-LinesSince([string]$Marker) {
    $r = Sh "logcat -d -v brief RDX.INSTALL:I RDX.WIRELESS:I RDX.PERSIST:I RDX.USB:I '*:S'" 90
    $lines = @($r.Out -split "`r?`n")
    $i = -1
    for ($n = $lines.Count - 1; $n -ge 0; $n--) { if ($lines[$n].Contains($Marker)) { $i = $n; break } }
    if ($i -lt 0) { return $null }                   # marker not found: the log could not be read
    if ($i -ge $lines.Count - 1) { return ,@() }     # leading comma: an empty list must not turn into $null
    return ,@($lines[($i + 1)..($lines.Count - 1)] | Where-Object { $_ })
}
# The raw log text after a marker, as one string (no array quirks). Empty string if nothing follows; $null if unreadable.
function Get-RawSince([string]$Marker) {
    $full = (Sh "logcat -d -v brief RDX.INSTALL:I RDX.WIRELESS:I RDX.PERSIST:I RDX.USB:I '*:S'" 90).Out
    $idx = $full.LastIndexOf($Marker)
    if ($idx -lt 0) { return $null }
    return $full.Substring($idx + $Marker.Length)
}
function Save-CarLogs {
    Say STEP 'Copying the logs Hackura saved on the car...'
    $src = '/sdcard/Android/data/' + $Rdx.Pkg + '/files/logs'
    $ls = Sh "ls $src"
    if (-not $ls.Ok -or -not $ls.Out) { Say INFO 'No saved Hackura logs on the car.'; return $null }
    $dest = Join-Path $Rdx.Here ('car-logs/headunit-logs-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
    New-Item -ItemType Directory -Path $dest -Force | Out-Null
    $r = Invoke-Adb @('pull', ($src + '/.'), $dest) 600
    $n = @(Get-ChildItem -LiteralPath $dest -Recurse -File).Count
    if ($n -eq 0) { Say WARN 'The car logs could not be copied (see the installer log).'; return $null }
    Say OK "Copied $n log file(s) to $dest"
    return $dest
}

# ---------------------------------------------------------------- shared steps
function Assert-Car {
    $f = Find-Car
    if (-not $f.Car) {
        if ($f.State -eq 'DaemonError') { throw "ADB daemon failed: $($f.DaemonDetail)" }
        if ($f.State -eq 'AuthTimeout' -or $f.State -eq 'Unauthorized') { throw 'Acura head unit was not authorized in time. Tap "Allow" on the car RSA prompt and retry.' }
        if ($f.State -eq 'Cancelled') { throw 'Cancelled while waiting for Acura RSA authorization.' }
        if ($f.State -eq 'Offline') { throw 'Vehicle ADB device is offline. Replug the USB data cable and retry.' }
        throw 'Car not found. On the car: Diagnostics USB menu > ADB mode, then connect this laptop''s USB cable.'
    }
    Say OK ('Car connected: Honda head unit ' + (Hide-Serial $Rdx.Serial) + '.')
}
function Send-Broadcast([string]$ActionName, [switch]$Required) {
    $r = Sh ('am broadcast -f 32 -n ' + $Rdx.Pkg + '/.BootBlockerReceiver -a ' + $ActionName)
    $ok = $r.Ok -and $r.Out -match 'Broadcast completed' -and $r.Out -notmatch '(?i)exception|denial|error'
    if (-not $ok -and $Required) { throw "The car did not accept $ActionName." }
    return $ok
}
function Remove-OwnA11y {
    $list = @(Get-A11yList)
    if (-not @($list | Where-Object { Test-OwnA11y $_ }).Count) { return }
    $rest = @($list | Where-Object { -not (Test-OwnA11y $_) })
    foreach ($item in $rest) { if ($item -notmatch '^[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+$') { throw 'The car''s accessibility list has an entry this program does not recognise; it was left unchanged.' } }
    if ($rest.Count) { $null = Sh ("settings put secure enabled_accessibility_services '" + ($rest -join ':') + "'") }
    else {
        $null = Sh 'settings delete secure enabled_accessibility_services'
        $null = Sh 'settings put secure accessibility_enabled 0'
    }
}
function Reset-ScanKeys {
    foreach ($k in $Rdx.ScanKeys) { if ((Get-Setting global $k) -eq $Rdx.Quiet) { $null = Sh "settings delete global $k" } }
    $left = @($Rdx.ScanKeys | Where-Object { (Get-Setting global $_) -eq $Rdx.Quiet })
    if ($left.Count) { throw "The car Wi-Fi scan settings could not be put back ($($left -join ', '))." }
}

# ---------------------------------------------------------------- install / update
# ---------------------------------------------------------------- compatibility (read only)
# Compares the connected head unit with the head units Hackura was tested on (compat-profiles.json). Install is allowed
# only on a full match. A check-only copy of this program (no app folder) can be sent to other owners to run this.
function Get-CompatProfiles {
    $j = Read-JsonFile (Join-Path $Rdx.Here 'compat-profiles.json')
    if (-not $j -or -not $j.profiles) { throw 'compat-profiles.json is missing from the installer folder.' }
    return @($j.profiles)
}
function Get-CarCompat {
    Assert-Car
    $props = @{}
    # .Trim() each line: adb on Windows sometimes leaves a stray CR on getprop lines (device CRLF + adb's own
    # CR), which the trailing '$' anchor would otherwise reject, parsing every property as empty and falsely
    # blocking install on a matching car (seen 2026-11-14: all 8 ro.* read ''), though getprop printed them.
    foreach ($l in ((Sh 'getprop').Out -split "`r?`n")) { if ($l.Trim() -match '^\[([^\]]+)\]: \[(.*)\]$') { $props[$Matches[1]] = $Matches[2] } }
    $screen = ''
    if ((Sh 'wm size').Out -match 'Physical size: (\d+x\d+)') { $screen = $Matches[1] }
    $best = $null
    foreach ($prof in Get-CompatProfiles) {
        $items = New-Object System.Collections.ArrayList
        foreach ($k in $prof.require.PSObject.Properties) {
            $car = [string]$props[$k.Name]
            [void]$items.Add([pscustomobject]@{ Item = $k.Name; Car = $car; Tested = [string]$k.Value; Ok = ($car -eq [string]$k.Value) })
        }
        if ($prof.screen) { [void]$items.Add([pscustomobject]@{ Item = 'screen'; Car = $screen; Tested = [string]$prof.screen; Ok = ($screen -eq [string]$prof.screen) }) }
        foreach ($pk in @($prof.packages)) {
            $has = (Sh "pm path $pk").Out -match '(?m)^package:'
            [void]$items.Add([pscustomobject]@{ Item = "app $pk"; Car = $(if ($has) { 'present' } else { 'missing' }); Tested = 'present'; Ok = [bool]$has })
        }
        $bad = @($items | Where-Object { -not $_.Ok }).Count
        $r = [pscustomobject]@{ Profile = [string]$prof.name; Items = @($items); Mismatches = $bad; Match = ($bad -eq 0) }
        if (-not $best -or $r.Mismatches -lt $best.Mismatches) { $best = $r }
    }
    return $best
}
function Show-CarCompat($c) {
    Say STEP "Compatibility with: $($c.Profile)"
    foreach ($i in $c.Items) {
        if ($i.Ok) { Say OK ("$($i.Item): $($i.Car)") }
        else { Say WARN ("$($i.Item): this car has '" + $(if ($i.Car) { $i.Car } else { 'nothing' }) + "', tested car has '$($i.Tested)'") }
    }
    if ($c.Match) { Say DONE 'This head unit matches a tested head unit. Hackura can be installed.' }
    else { Say WARN "This head unit differs from the tested one in $($c.Mismatches) item(s). Install is blocked; send the report to the Hackura developer." }
    # A report the owner can send back: no serials, only the values above.
    $dir = Join-Path $Rdx.Here 'reports'
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $f = Join-Path $dir ('compatibility-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.txt')
    $lines = @("Hackura compatibility report $(Get-Date -Format 's')", "Compared with: $($c.Profile)", "Result: $(if ($c.Match) { 'MATCH' } else { "$($c.Mismatches) difference(s)" })", '')
    $lines += @($c.Items | ForEach-Object { '{0,-4} {1}: car={2} tested={3}' -f $(if ($_.Ok) { 'OK' } else { 'DIFF' }), $_.Item, $_.Car, $_.Tested })
    Set-Content -LiteralPath $f -Value $lines
    Say INFO "Report saved: $f"
}

# ---------------------------------------------------------------- phone & devices (T340+ builds)
# Hackura lists the devices it has seen (newest plugged in first) and takes names chosen here. Names: letters, digits,
# space and . _ - ( ), at most 30 (they travel through the car's shell).
function Get-CarDevices {
    Assert-Car
    if ((Sh "pm path $($Rdx.Pkg)").Out -notmatch 'package:') { throw 'Hackura is not installed.' }
    $m = Set-Marker
    $null = Sh ("am startservice -a usb.LIST_DEVICES -n $($Rdx.Pkg)/.UsbHelperService")
    $blob = ''
    for ($i = 0; $i -lt 6; $i++) {
        Start-Sleep -Milliseconds 700
        $blob = Get-RawSince $m
        if ($blob -match 'T340_DEVICES_END') { break }
    }
    if ($blob -notmatch 'T340_DEVICES_END') { throw 'This Hackura version has no device list. Install / Update first (T340 or newer).' }
    # Scan the whole block, so odd logcat line wrapping cannot hide a device.
    $out = New-Object System.Collections.ArrayList
    foreach ($mm in [regex]::Matches($blob, 'T340_DEVICE i=(\d+) serial=(\S+) main=(true|false) product=(\S*) name=(\S*)')) {
        [void]$Rdx.Secrets.Add($mm.Groups[2].Value)
        [void]$out.Add([pscustomobject]@{ Serial = $mm.Groups[2].Value; Main = ($mm.Groups[3].Value -eq 'true'); Newest = ($mm.Groups[1].Value -eq '0')
            Product = [Uri]::UnescapeDataString($mm.Groups[4].Value); Name = [Uri]::UnescapeDataString($mm.Groups[5].Value) })
    }
    return @($out)
}
function Show-CarDevices($list) {
    if (-not @($list).Count) { Say INFO 'No devices yet: plug a phone into the car once, then look again.'; return }
    foreach ($d in $list) {
        $n = $(if ($d.Name) { $d.Name } elseif ($d.Product) { $d.Product } else { 'Device' })
        Say INFO ($n + ' (' + (Hide-Serial $d.Serial) + ')' + $(if ($d.Main) { ', main phone' } else { '' }) + $(if ($d.Newest) { ' - last plugged in' } else { '' }))
    }
}
function Set-CarDeviceName([string]$Serial, [string]$Name) {
    $Name = $Name.Trim()
    if ($Serial -notmatch '^[A-Za-z0-9._-]{1,64}$') { throw 'Unknown device.' }
    if ($Name.Length -gt 30 -or $Name -notmatch '^[A-Za-z0-9 ._()-]*$') { throw 'Names may use letters, digits, spaces and . _ - ( ) only, at most 30.' }
    Assert-Car
    $m = Set-Marker
    $null = Sh ("am startservice -a usb.RENAME_DEVICE -n $($Rdx.Pkg)/.UsbHelperService --es phoneSerial $Serial --es name '" + $Name + "'")
    Start-Sleep -Milliseconds 900
    if ((Get-RawSince $m) -notmatch 'T340_DEVICE_RENAMED saved=true') { throw 'Hackura did not save the name (see the installer log).' }
    Say OK ($(if ($Name) { "Renamed to '$Name'" } else { 'Name removed' }) + ' (' + (Hide-Serial $Serial) + ').')
}
# T400: set the main phone from the laptop (any listed device), the same way a fresh install sets it: stop Hackura so the
# setting is taken before it starts, send the main-phone command, confirm from the log. Hackura then restarts on the new phone.
function Set-CarMainPhone([string]$Serial) {
    if ($Serial -notmatch '^[A-Za-z0-9._-]{1,64}$') { throw 'Unknown device.' }
    Assert-Car
    if ((Sh "pm path $($Rdx.Pkg)").Out -notmatch 'package:') { throw 'Hackura is not installed.' }
    [void]$Rdx.Secrets.Add($Serial)
    Say STEP ('Setting the main phone (' + (Hide-Serial $Serial) + ')...')
    $configure = 'am startservice -a usb.CONFIGURE_HONDA_NEVER --es phoneSerial ' + $Serial + ' -n ' + $Rdx.Pkg + '/.UsbHelperService'
    $ok = $false
    for ($try = 1; $try -le 2 -and -not $ok; $try++) {
        $m = Set-Marker
        $null = Sh "am force-stop $($Rdx.Pkg)"   # the main-phone setting is only taken before Hackura starts
        $null = Sh $configure
        Start-Sleep -Seconds 2
        $raw = Get-RawSince $m
        $ok = ($raw -notmatch 'POLICY_REJECTED') -and ($raw -match 'HONDA_PHONE_NEVER_V1|POLICY_EXTRAS')
    }
    if (-not $ok) { throw 'Hackura did not confirm the new main phone (see the installer log).' }
    Say OK ('Main phone set (' + (Hide-Serial $Serial) + '). Hackura restarted to apply it.')
}
# T400: forget a device entirely (drops it from the car's history, name and allowed list). The main phone is refused.
function Remove-CarDevice([string]$Serial) {
    if ($Serial -notmatch '^[A-Za-z0-9._-]{1,64}$') { throw 'Unknown device.' }
    Assert-Car
    if ((Sh "pm path $($Rdx.Pkg)").Out -notmatch 'package:') { throw 'Hackura is not installed.' }
    $m = Set-Marker
    $null = Sh ("am startservice -a usb.FORGET_DEVICE -n $($Rdx.Pkg)/.UsbHelperService --es phoneSerial $Serial")
    Start-Sleep -Milliseconds 900
    $raw = Get-RawSince $m
    if ($raw -match 'T400_DEVICE_FORGET_REJECTED') {
        if ($raw -match 'main phone') { throw 'That is the main phone, so it was not removed. Make another phone the main phone first.' }
        throw 'Hackura did not accept that device (see the installer log).'
    }
    if ($raw -notmatch 'T400_DEVICE_FORGOTTEN saved=true') { throw 'Hackura did not confirm the removal (see the installer log).' }
    Say OK ('Removed (' + (Hide-Serial $Serial) + ').')
}

function Invoke-Install([string]$Phone) {
    if (-not (Test-Path -LiteralPath $Rdx.Apk) -or -not $Rdx.Build) { throw 'The Hackura app is missing from the installer folder (app\hackura.apk, app\build.json).' }
    if ((Get-Item -LiteralPath $Rdx.Apk).Length -le 0) { throw 'app\hackura.apk is empty (0 bytes). If stored in OneDrive/cloud storage, extract the ZIP locally to C:\Hackura and retry.' }
    $apkHash = (Get-Sha256 $Rdx.Apk)
    if ($apkHash -ne $Rdx.Build.sha256) { throw 'app\hackura.apk does not match app\build.json; the installer folder is damaged.' }
    $Phone = $Phone.Trim()
    if ($Phone -and $Phone -notmatch '^[A-Za-z0-9._-]{1,64}$') { throw 'The main phone serial may only contain letters, digits, dot, dash and underscore.' }
    if ($Phone) { [void]$Rdx.Secrets.Add($Phone) }
    Say STEP "Install or update Hackura $($Rdx.Build.label)"
    Assert-Car
    $compat = Get-CarCompat
    if (-not $compat.Match) {
        Show-CarCompat $compat
        if (-not $Rdx.AllowUntested) { throw 'This head unit does not match a tested head unit, so Hackura was not installed. Nothing was changed.' }
        Say WARN 'Installing on an untested head unit (developer override).'
    } else { Say OK "Head unit matches: $($compat.Profile)." }
    $s = Get-CarState -Pinned
    $onCar = [bool]$Rdx.Build.phoneOnCar   # T340+: the owner can choose the main phone on the car instead
    if (-not $Phone -and -not $s.Installed -and -not $onCar) { throw 'Type your main phone''s serial first (Find phone helps). Hackura only takes over Android Auto for that phone.' }
    # Pre-check APK signing certificate before attempting adb install -r (never silently uninstall; works with or without JDK).
    if ($s.Installed) {
        $jCheck = if ($Rdx.BuildCfg -and $Rdx.BuildCfg.javaHome) { Resolve-KitPath ([string]$Rdx.BuildCfg.javaHome) } else { '' }
        if (-not $jCheck -or -not (Test-Path -LiteralPath (Join-Path $jCheck "bin/javac$exe"))) { $jCheck = Find-Jdk17 }
        $sdkCheck = if ($Rdx.BuildCfg -and $Rdx.BuildCfg.sdk) { Resolve-KitPath ([string]$Rdx.BuildCfg.sdk) } else { '' }
        if (-not (Test-SdkComplete $sdkCheck)) { $aChk = Find-AndroidSdk; $sdkCheck = if ($aChk -and $aChk.Ok) { $aChk.Path } else { '' } }
        $instCert = Get-InstalledApkCertSha256 $jCheck $sdkCheck
        $stagedCert = Get-ApkCertSha256 $Rdx.Apk $jCheck $sdkCheck
        if ($instCert -and $stagedCert -and ($instCert -ne $stagedCert)) {
            $pDir = Get-PersistentOwnerKeyDir
            throw ("Signature mismatch detected before install (nothing on the car was modified or uninstalled).`n" +
                "  Installed on car SHA-256 : $instCert`n" +
                "  Staged APK SHA-256       : $stagedCert`n" +
                "To update WITHOUT losing your settings or phone pairing:`n" +
                "  1. Copy rdx-kit/owner-key (owner-signing.p12 and owner-signing.pass) from your previous Hackura folder into: $pDir`n" +
                "  2. Re-run Build + Install (or vehicle).`n" +
                "Only if the older signing key is permanently lost: run Uninstall explicitly (requires your confirmation; resets pairing & settings), then run Install.")
        }
    }
    $what = if ($s.Installed) { "update Hackura ($($s.Label)) to $($Rdx.Build.label), keeping its settings" } else { "install Hackura $($Rdx.Build.label)" }
    if (-not (Ask ("This will $what.`n`nBefore you continue: car parked, phone NOT plugged into the car, laptop connected in ADB mode.`n`nImportant: Honda's own Android Auto must be disabled for your phone, or it competes with Hackura. On the car: Settings > Connections > Android Auto > select your phone > Disable.`n`nContinue?"))) { Say WARN 'Stopped; nothing was changed.'; return }
    Assert-SameCar
    $marker = Set-Marker
    $probeLines = Get-LinesSince $marker
    if ($null -eq $probeLines) {
        Start-Sleep -Milliseconds 300
        $probeLines = Get-LinesSince $marker
    }
    if ($null -eq $probeLines) { throw 'The car''s log cannot be read, so the install could not be checked. Nothing was changed.' }
    # The running copy is not stopped first: if the update fails, the old Hackura keeps running and keeps its restore duty (CODEX-INSTALLER F4).
    Say STEP 'Copying the app to the car (about 30 seconds)...'
    $r = Invoke-Adb @('install', '-r', $Rdx.Apk) 600
    if ($r.Out -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE|INCONSISTENT_CERTIFICATES') {
        $pDir = Get-PersistentOwnerKeyDir
        throw ("The Hackura already installed on the car was signed with a different key (nothing was uninstalled).`n" +
            "To update WITHOUT losing settings or phone pairing: copy rdx-kit/owner-key from your older Hackura folder into '$pDir', rebuild, and install again.`n" +
            "Only if the older key is permanently lost: run Uninstall explicitly (requires confirmation), then Install.")
    }
    if ($r.Out -match 'INSTALL_FAILED_VERSION_DOWNGRADE') {
        throw 'The car already has a newer Hackura version installed than this installer folder (downgrade refused to protect settings). Download the latest release ZIP or uninstall first.'
    }
    if ($r.Out -match 'INSTALL_FAILED_INSUFFICIENT_STORAGE') {
        throw 'The Acura head unit is low on free storage. Delete old diagnostic logs or unused files on the head unit and retry.'
    }
    if ($r.Out -match 'INSTALL_FAILED_INVALID_APK') {
        throw 'The APK file appears corrupted or incomplete. Re-download and fully extract the official release ZIP locally.'
    }
    if ($r.Out -notmatch '(?m)^Success\s*$') { throw ('The car refused the app: ' + (($r.Out -split "`r?`n" | Where-Object { $_ -match 'Failure|Error' }) -join ' ')) }

    # Main phone right away, before anything else could start Hackura without it (CODEX-INSTALLER F5).
    if ($Phone) {
        Say STEP ('Setting your main phone (' + (Hide-Serial $Phone) + ')...')
        $configure = 'am startservice -a usb.CONFIGURE_HONDA_NEVER --es phoneSerial ' + $Phone + ' -n ' + $Rdx.Pkg + '/.UsbHelperService'
        $confirmed = $false
        for ($try = 1; $try -le 2 -and -not $confirmed; $try++) {
            $m = Set-Marker
            if ($try -gt 1) { $null = Sh "am force-stop $($Rdx.Pkg)" } # it had started on its own; the setting is only taken before it starts
            $r = Sh $configure
            if ($r.Out -notmatch 'Starting service') { continue }
            Start-Sleep -Seconds 2
            $lines = @(Get-LinesSince $m)
            if ($lines -match 'Attempting am force-stop|Attempting VBUS reset') { Say WARN 'Hackura started once without its phone setting (it may have closed Honda''s Android Auto for a moment). This is harmless with no phone plugged in.' }
            $confirmed = (-not ($lines -match 'POLICY_REJECTED')) -and [bool]($lines -match 'HONDA_PHONE_NEVER_V1|POLICY_EXTRAS')
        }
        if (-not $confirmed) { throw 'Hackura did not confirm the main phone. Run Install / Update again (see the installer log).' }
        Say OK 'Main phone saved.'
    } elseif ($s.Installed) { Say INFO 'Main phone unchanged (kept from the previous version).' }
    else { Say INFO 'No main phone typed: choose it on the car after the install (Hackura Settings > Phone & devices).' }

    if ((Get-InstalledApkHash) -ne $apkHash) { throw 'The installed app does not match this installer''s copy.' }
    Say OK 'App installed and verified.'

    Say STEP 'Granting the one-time permission (start without laptop, quieter car Wi-Fi scans)...'
    $null = Sh "pm grant $($Rdx.Pkg) android.permission.WRITE_SECURE_SETTINGS"
    $d = (Sh "dumpsys package $($Rdx.Pkg)").Out
    $i = $d.IndexOf('grantedPermissions:')
    if ($i -lt 0 -or -not $d.Substring($i).Contains('android.permission.WRITE_SECURE_SETTINGS')) { throw 'The car did not grant the permission.' }
    Say OK 'Permission granted.'
    # A fresh install is started by the car (Honda binds to it as a media app) before the grant exists, so wireless Android Auto
    # may already be running without quiet car Wi-Fi scans: audio glitches (car log 2026-11-12 22:11, T300_SCANS_REFUSED).
    # Stop it; the power-on start below brings it back with the permission. The car puts back its paused Wi-Fi at that start.
    $early = @(Get-LinesSince $marker)
    if (($early -match 'T300_SCANS_REFUSED|PERSIST_NO_PERMISSION') -or (Test-WirelessRunning)) {
        Say STEP 'Hackura started before it had the permission; restarting it...'
        $null = Sh "am force-stop $($Rdx.Pkg)"
    }

    Say STEP 'Turning on start without laptop...'
    $null = Send-Broadcast ($Rdx.Pkg + '.PERSISTENT_ON') -Required
    $list = @(Get-A11yList)
    foreach ($item in $list) { if ($item -notmatch '^[A-Za-z0-9_.]+/[A-Za-z0-9_.$]+$') { throw 'The car''s accessibility list has an entry this program does not recognise; it was left unchanged.' } }
    $others = @($list | Where-Object { -not (Test-OwnA11y $_) })
    # Remember whether accessibility was switched off for other services, so Uninstall can switch it back off (CODEX-INSTALLER F6).
    if ($others.Count -and (Get-Setting secure accessibility_enabled) -ne '1') { Set-Settings @{ a11yWasOff = $true } }
    if (-not @($list | Where-Object { Test-OwnA11y $_ }).Count) { $list += $Rdx.Me }
    $null = Sh ("settings put secure enabled_accessibility_services '" + ($list -join ':') + "'")
    $null = Sh 'settings put secure accessibility_enabled 1'
    if (-not @(Get-A11yList | Where-Object { Test-OwnA11y $_ }).Count -or (Get-Setting secure accessibility_enabled) -ne '1') { throw 'Auto-accept (accessibility) did not turn on.' }
    Say OK 'Start without laptop is on.'

    Say STEP 'Enabling wireless in-place vehicle updates from your phone...'
    # Remember the car's own value on a first install, before changing it, so Uninstall can put it back.
    # On an update from an installer that did not keep it, the original is unknown and stays unrecorded.
    if (-not $s.Installed) { Set-Settings @{ unknownSourcesBefore = [string](Get-Setting secure install_non_market_apps) } }
    $null = Sh 'settings put secure install_non_market_apps 1'
    if ((Get-Setting secure install_non_market_apps) -eq '1') {
        Say OK 'Phone Wi-Fi vehicle updates enabled (signed in-place updates only).'
    } else {
        Say WARN 'Could not pre-enable wireless vehicle updates; USB updates still work anytime.'
    }

    Say STEP 'Starting Hackura the way the car does at power-on...'
    $bootMarker = Set-Marker
    $booted = Send-Broadcast 'android.intent.action.BOOT_COMPLETED'
    Start-Sleep -Seconds 4
    $lines = @(Get-LinesSince $bootMarker)
    if ($booted -and ($lines -match 'BOOT_RECEIVED')) { Say OK 'Hackura is running.' }
    else { Say WARN 'Hackura will start at the next car start.' }
    if ($lines -match 'T300_SCANS_REFUSED') { Say WARN 'Hackura could not quiet the car''s Wi-Fi scans yet. Turn the car off and on once before using wireless Android Auto.' }
    if ($Phone) { Set-Settings @{ phoneSerial = $Phone } }
    Say DONE "Hackura $($Rdx.Build.label) is installed."
    Say INFO 'Next: unplug the laptop and set the USB menu back if needed. Then turn the car off and on once.'
    Say INFO 'When the car starts, Honda shows its "Non authorized" warning: tap Dismiss. Never tap "Remove all" (it uninstalls Hackura).'
    Say INFO 'Disable Honda''s own Android Auto for your phone: on the car, Settings > Connections > Android Auto > select your phone > Disable.'
    if (-not $Phone -and -not $s.Installed) { Say INFO 'Choose your main phone: plug it into the car, open Hackura Settings > Phone & devices and tap "Make main phone".' }
    Say INFO 'Hackura icon: on the car''s home screen swipe from left to right to "All apps", scroll to Hackura and add it to the home screen. Hold the icon to move it.'
}

# ---------------------------------------------------------------- uninstall
function Test-WirelessRunning { return ((Sh "dumpsys activity services $($Rdx.Pkg)/.WirelessProbeService").Out -match 'ServiceRecord') }
function Invoke-Uninstall([bool]$CopyLogs, [bool]$Stock = $false) {
    Say STEP 'Uninstall Hackura and put the car back to normal'
    Assert-Car
    $s = Get-CarState -Pinned
    $msg = if ($s.Installed) { "This removes Hackura ($($s.Label)) from the car and puts back the car settings it changed." } else { 'Hackura is not installed. This checks and cleans up anything left behind.' }
    if ($Stock) { $msg += "`n`nReturn to stock is ticked: Honda's warning history is cleared too. Only do this if you will not reinstall Hackura." }
    $msg += "`n`nAfterwards, to use Honda's own Android Auto: re-enable your phone on the car (Settings > Connections > Android Auto > select your phone > Enable)."
    if (-not (Ask ("$msg`n`nCar parked, phone NOT plugged into the car.`n`nContinue?"))) { Say WARN 'Stopped; nothing was changed.'; return }
    Assert-SameCar
    $startMarker = Set-Marker
    if ($s.Installed) {
        # Removing the app also deletes what it needs to finish putting things back, so every step is checked first (CODEX-INSTALLER F2, F3).
        if ($null -eq (Get-LinesSince $startMarker)) { throw 'The car''s log cannot be read, so the clean-up could not be checked. Nothing was removed.' }
        if ($CopyLogs) { $null = Save-CarLogs }
        # Only Hackura itself can put back the Wi-Fi networks it paused, and it does so when wireless is switched off.
        $tries = 0
        while ($true) {
            $tries++
            $ok = Ask ("On the car screen: open Hackura Settings and set 'Wireless Android Auto' to OFF.`n(This makes Hackura put the car's own Wi-Fi back.)`n`nPress OK when it shows OFF.")
            if (-not $ok) { Say WARN 'Stopped before anything was removed. Hackura is still installed.'; return }
            Start-Sleep -Seconds 3
            if (-not (Test-WirelessRunning)) { break }
            Say WARN 'Wireless Android Auto is still running on the car.'
            if ($tries -ge 3) { throw 'Wireless Android Auto is still running, so Hackura cannot put the car Wi-Fi back yet. Nothing was removed. Switch it off in Hackura Settings (or turn the car off and on), then run Uninstall again.' }
        }
        $offMarker = Set-Marker # from here on, wireless starting again would be a problem
        Say STEP 'Turning off start without laptop...'
        $null = Send-Broadcast ($Rdx.Pkg + '.PERSISTENT_OFF') -Required
        Say STEP 'Asking Hackura to put the car Wi-Fi back...'
        if ($s.RestoreWifi) { $null = Send-Broadcast ($Rdx.Pkg + '.RESTORE_WIFI') -Required }
        else { $null = Send-Broadcast 'android.intent.action.BOOT_COMPLETED' -Required } # older builds: the power-on path restores (wireless is switched off now)
        Start-Sleep -Seconds 6
        $all = Get-LinesSince $startMarker
        $since = Get-LinesSince $offMarker
        if ($null -eq $all -or $null -eq $since) { throw 'The car''s log cannot be read, so the Wi-Fi restore could not be checked. Nothing was removed.' }
        foreach ($l in $all) { if ($l -match '(T300_SCANS_RESTORE\S*|P4_STATION_RESTORE\S*|P4_5GHZ_RESET\S*|P4_STOPPED)[^\r\n]*') { Say INFO ('Car: ' + $Matches[0]) } }
        if (@($all -match 'kept for retry|RESTORE_ERROR|RESET_FAILED').Count) {
            throw 'Hackura could not put back every car Wi-Fi setting, so it was NOT removed (it keeps retrying). Turn the car off and on, then run Uninstall again.'
        }
        if (@($since -match 'P4_STATION_PAUSED|T300_SCANS_QUIETED|P4_GROUP_READY|P4_START').Count -or (Test-WirelessRunning)) {
            throw 'Wireless Android Auto started again on the car, so nothing was removed. Set it to OFF in Hackura Settings and run Uninstall again.'
        }
        $null = Sh "am force-stop $($Rdx.Pkg)"
    }
    Say STEP 'Checking the car Wi-Fi scan settings...'
    Reset-ScanKeys
    Say OK 'Car Wi-Fi scan settings are normal.'
    Say STEP 'Removing Hackura''s auto-accept (accessibility) entry...'
    Remove-OwnA11y
    if (@(Get-A11yList | Where-Object { Test-OwnA11y $_ }).Count) { throw 'Hackura''s accessibility entry could not be removed.' }
    if ((Get-Settings).a11yWasOff -and @(Get-A11yList).Count -and (Get-Setting secure accessibility_enabled) -eq '1') { $null = Sh 'settings put secure accessibility_enabled 0' }
    Say OK 'Accessibility entry removed (other entries kept).'
    Restore-UnknownSources
    if ($s.Installed) {
        Say STEP 'Removing the app...'
        $r = Sh "pm uninstall $($Rdx.Pkg)" 180
        if ($r.Out -notmatch 'Success') { throw 'The car did not remove the app.' }
        if ((Sh "pm path $($Rdx.Pkg)").Out -match 'package:') { throw 'The app is still on the car.' }
        Say OK 'App removed.'
    }
    if ($s.Leftovers.Count) {
        Say STEP "Removing $($s.Leftovers.Count) old test folder(s)..."
        foreach ($dir in $s.Leftovers) { if ($dir -match '^/data/local/tmp/rdx_[0-9a-f]{32}$') { $null = Sh "rm -rf '$dir'" } }
    }
    $after = Get-CarState -Pinned
    if ($after.Installed -or $after.ScanChanged.Count -or $after.A11y) { throw 'Final check failed (see the installer log).' }
    if ($after.Leftovers.Count) { Say WARN "$($after.Leftovers.Count) old test folder(s) could not be removed; they are harmless." }
    Set-Settings @{ a11yWasOff = $null }
    if ($Stock) { Clear-HondaWarningHistory }
    Say DONE 'Hackura is removed and the car settings it changed are back.'
    Say INFO 'Next: turn the car off and on once.'
    Say INFO 'Re-enable your phone for Honda''s own Android Auto, or it will not start: on the car, Settings > Connections > Android Auto > select your phone > Enable.'
}

# ---------------------------------------------------------------- return to stock (optional, off by default)
# Honda's detector (com.honda.maliciousdetector) remembers forever that a user app was installed and warns at every start,
# even after the app is gone (analysis/agent-reviews/todo-tests-20261103/CODEX-DETECTOR.md). Clearing its stored data is
# the only way back short of a factory reset. Done only when the owner ticks Return to stock, after Hackura is removed.
function Clear-HondaWarningHistory {
    Say STEP 'Return to stock: clearing Honda''s "Non authorized" warning history...'
    if ((Sh "pm path $($Rdx.Pkg)").Out -match 'package:') { throw 'Hackura is still installed, so the warning history was not cleared.' }
    if ((Sh 'pm path com.honda.maliciousdetector').Out -notmatch '(?m)^package:') { Say INFO 'Honda''s detector is not on this car; nothing to clear.'; return }
    $others = @(((Sh 'pm list packages -3').Out -split "`r?`n") | Where-Object { $_ -match '^package:' } | ForEach-Object { $_.Substring(8).Trim() })
    if ($others.Count) {
        Say WARN ("Other apps you installed are still on the car: " + ($others -join ', ') + ". The warning will come back because of them.")
        if (-not (Ask ("Other apps you installed are still on the car:`n" + ($others -join "`n") + "`n`nHonda's warning will keep coming back while they are installed. Clear its history anyway?"))) { Say WARN 'Warning history left as it is.'; return }
    }
    $r = Sh 'pm clear com.honda.maliciousdetector'
    if ($r.Out -notmatch 'Success') { throw 'The car did not clear Honda''s warning history (see the installer log). Hackura itself is fully removed.' }
    Say OK 'Honda''s warning history is cleared. It should not appear at the next start (installing any app again brings it back).'
}

function Restore-UnknownSources {
    Say STEP 'Restoring the unknown-sources setting...'
    $before = (Get-Settings).unknownSourcesBefore
    if ($before -eq '1') { Say OK 'Unknown sources was already on before Hackura; left on.' }
    elseif ($before -eq 'null') { $null = Sh 'settings delete secure install_non_market_apps'; Say OK 'Unknown-sources setting removed, as it was before Hackura.' }
    else { $null = Sh 'settings put secure install_non_market_apps 0'; Say OK 'Unknown-sources setting is off (0).' }
}

# ---------------------------------------------------------------- remembered settings (this laptop only)
function Get-Settings { $j = Read-JsonFile (Join-Path $Rdx.Here 'installer-settings.json'); if ($j) { return $j } return [pscustomobject]@{ phoneSerial = '' } }
function Set-Settings([hashtable]$Values) {
    # Merges into the remembered values; $null removes a value.
    $h = [ordered]@{}
    $cur = Read-JsonFile (Join-Path $Rdx.Here 'installer-settings.json')
    if ($cur) { foreach ($p in $cur.PSObject.Properties) { $h[$p.Name] = $p.Value } }
    foreach ($k in $Values.Keys) { if ($null -eq $Values[$k]) { $h.Remove($k) } else { $h[$k] = $Values[$k] } }
    try { [pscustomobject]$h | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $Rdx.Here 'installer-settings.json') -Encoding UTF8 } catch { }
}
function Find-Phone {
    $f = Find-Car
    if (-not $f.Others.Count) { return $null }
    if ($f.Others.Count -gt 1) { throw 'More than one phone is connected to the laptop; connect only yours.' }
    return $f.Others[0]
}

# ---------------------------------------------------------------- build from the car (Tester Kit only)
# Runs the Hackura Builder against the tester's own car: pulls the car's material (read only), compiles Hackura
# from the frozen source shipped in the kit, and stages the result into app\ so Install / Update can use it.
# Runs on built-in Windows PowerShell 5.1 (no PowerShell 7). Needs a JDK 17 and the Android SDK; if the tester has
# neither, the installer offers to fetch a verified copy into prereqs\ (Install-PrereqJdk / Install-PrereqSdk).
function Resolve-KitPath([string]$Relative) {
    if (-not $Relative) { return $null }
    if ($isUnix) { $Relative = $Relative.Replace('\', '/') }
    if ([IO.Path]::IsPathRooted($Relative)) { return $Relative }
    return [IO.Path]::GetFullPath((Join-Path $Rdx.Here $Relative))
}
# Auto-detect the build dependencies so a tester does not have to edit build-config.json by hand.
# Find-Jdk17 returns the path of a JDK 17 (JAVA_HOME, a common vendor install, or Android Studio's bundled JDK), or $null.
function Find-Jdk17 {
    $roots = New-Object Collections.Generic.List[string]
    if ($env:ProgramFiles) { $roots.Add($env:ProgramFiles) }
    if (${env:ProgramFiles(x86)}) { $roots.Add(${env:ProgramFiles(x86)}) }
    if ($env:LOCALAPPDATA) { $roots.Add((Join-Path $env:LOCALAPPDATA 'Programs')) }
    $globs = @('Eclipse Adoptium\jdk-17*', 'Eclipse Foundation\jdk-17*', 'Java\jdk-17*', 'Java\jdk17*',
        'Microsoft\jdk-17*', 'Zulu\zulu-17*', 'Amazon Corretto\jdk17*', 'BellSoft\LibericaJDK-17*',
        'Semeru\jdk-17*', 'AdoptOpenJDK\jdk-17*', 'Android\Android Studio\jbr', 'Android\Android Studio*\jbr')
    $homes = New-Object Collections.Generic.List[string]
    if ($env:JAVA_HOME) { $homes.Add($env:JAVA_HOME) }
    foreach ($r in $roots) {
        foreach ($g in $globs) {
            foreach ($d in (Get-ChildItem -Path (Join-Path $r $g) -Directory -ErrorAction SilentlyContinue)) { $homes.Add($d.FullName) }
        }
    }
    foreach ($h in $homes) {
        $javac = Join-Path $h "bin/javac$exe"
        if (Test-Path -LiteralPath $javac) {
            try { $v = (& $javac -version 2>&1 | Out-String) } catch { $v = '' }
            if ($v -match 'javac\s+17[\.\s]') { return $h }
        }
    }
    return $null
}
# A usable SDK needs build-tools (aapt/d8) version 32.0.0 or newer AND an Android platform API 33 or newer (android.jar
# is the compile bootclasspath; a missing platform is the classic "javac exit 3: cannot find java.lang" failure). We
# accept newer versions so a tester with, say, build-tools 34 + API 34 isn't blocked over an exact-version mismatch.
function Test-SdkHasBuildTools([string]$sdk) {
    $bt = Join-Path $sdk 'build-tools'
    if (-not (Test-Path -LiteralPath $bt)) { return $false }
    foreach ($d in (Get-ChildItem -LiteralPath $bt -Directory -ErrorAction SilentlyContinue)) {
        $m = [regex]::Match($d.Name, '(\d+)')
        if ($m.Success -and [int]$m.Groups[1].Value -ge 32 -and (Test-Path -LiteralPath (Join-Path $d.FullName "aapt$exe"))) { return $true }
    }
    return $false
}
function Test-SdkHasPlatform([string]$sdk) {
    $pl = Join-Path $sdk 'platforms'
    if (-not (Test-Path -LiteralPath $pl)) { return $false }
    foreach ($d in (Get-ChildItem -LiteralPath $pl -Directory -ErrorAction SilentlyContinue)) {
        $m = [regex]::Match($d.Name, 'android-(\d+)')
        if ($m.Success -and [int]$m.Groups[1].Value -ge 33 -and (Test-Path -LiteralPath (Join-Path $d.FullName 'android.jar'))) { return $true }
    }
    return $false
}
function Test-SdkComplete([string]$sdk) {
    if (-not $sdk) { return $false }
    return ((Test-SdkHasBuildTools $sdk) -and (Test-SdkHasPlatform $sdk))
}
# Find-AndroidSdk returns @{Path;Ok;HasBuildTools;HasPlatform}: Ok=$true only when both pieces are present; otherwise
# the first SDK found (so the caller can say exactly which piece to install), or $null if no SDK is found at all.
function Find-AndroidSdk {
    $cands = New-Object Collections.Generic.List[string]
    foreach ($e in @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT)) { if ($e) { $cands.Add($e) } }
    if ($env:LOCALAPPDATA) { $cands.Add((Join-Path $env:LOCALAPPDATA 'Android\Sdk')) }
    $cands.Add('C:\Android\Sdk'); $cands.Add('C:\Android\android-sdk')
    if (${env:ProgramFiles(x86)}) { $cands.Add((Join-Path ${env:ProgramFiles(x86)} 'Android\android-sdk')) }
    if ($env:ProgramFiles) { $cands.Add((Join-Path $env:ProgramFiles 'Android\android-sdk')) }
    $near = $null
    foreach ($c in ($cands | Select-Object -Unique)) {
        if (-not (Test-Path -LiteralPath $c)) { continue }
        $bt = Test-SdkHasBuildTools $c
        $pl = Test-SdkHasPlatform $c
        if ($bt -and $pl) { return [pscustomobject]@{ Path = $c; Ok = $true; HasBuildTools = $true; HasPlatform = $true } }
        if (-not $near -and (Test-Path -LiteralPath (Join-Path $c 'platform-tools'))) { $near = [pscustomobject]@{ Path = $c; Ok = $false; HasBuildTools = $bt; HasPlatform = $pl } }
    }
    return $near
}
# Remember detected build-tool paths in build-config.json so later runs are instant.
function Save-BuildCfg([hashtable]$Values) {
    $file = Join-Path $Rdx.Here 'build-config.json'
    $cfg = Read-JsonFile $file
    if (-not $cfg) { return }
    $h = [ordered]@{}
    foreach ($pr in $cfg.PSObject.Properties) { $h[$pr.Name] = $pr.Value }
    foreach ($k in $Values.Keys) { $h[$k] = $Values[$k] }
    try { [pscustomobject]$h | ConvertTo-Json | Set-Content -LiteralPath $file -Encoding UTF8; $Rdx.BuildCfg = [pscustomobject]$h } catch { }
}
# ---------------------------------------------------------------- build toolchain fetch (Tester Kit only)
# A one-time, verified download of a JDK 17 and the Android SDK into the installer's own prereqs\ folder, used ONLY
# when the tester has none of their own. Nothing is installed system-wide and nothing is redistributed by us: the
# tester's machine pulls each piece from its official source, and every download is checksum-verified before use.
function Get-PrereqRoot { Join-Path $Rdx.Here 'prereqs' }
# Download a file and refuse it unless it matches the pinned hash. A mismatch deletes the file and throws.
function Get-RemoteFile([string]$Url, [string]$OutFile, [string]$ExpectedHash, [string]$Algorithm = 'SHA256') {
    $dir = Split-Path -Parent $OutFile
    if ($dir -and -not (Test-Path -LiteralPath $dir)) { New-Item -ItemType Directory -Force -Path $dir | Out-Null }
    try { [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12 } catch { }
    if (Test-Path -LiteralPath $OutFile) { Remove-Item -LiteralPath $OutFile -Force }
    $wc = New-Object Net.WebClient
    try { $wc.DownloadFile($Url, $OutFile) } finally { $wc.Dispose() }
    if (-not (Test-Path -LiteralPath $OutFile)) { throw "Download produced no file: $Url" }
    $got = Get-FileHashHex $OutFile $Algorithm
    if ($got -ne $ExpectedHash.ToUpper()) {
        Remove-Item -LiteralPath $OutFile -Force -ErrorAction SilentlyContinue
        throw ("Checksum mismatch for " + (Split-Path $OutFile -Leaf) + ": expected $Algorithm " + $ExpectedHash.ToUpper() + " but got $got. The download was discarded; try Build from car again.")
    }
    return $OutFile
}
# \\?\ extended-length prefix lets the Win32 file APIs exceed the 260-char MAX_PATH limit (local-drive and UNC forms).
function ConvertTo-LongPath([string]$Path) {
    if ($Path.StartsWith('\\?\')) { return $Path }
    if ($Path.StartsWith('\\')) { return '\\?\UNC\' + $Path.Substring(2) }
    return '\\?\' + $Path
}
function Expand-ZipTo([string]$Zip, [string]$Dest) {
    if (-not ('System.IO.Compression.ZipFile' -as [type])) {
        try { [void][Reflection.Assembly]::Load('System.IO.Compression.FileSystem, Version=4.0.0.0, Culture=neutral, PublicKeyToken=b77a5c561934e089') } catch { }
    }
    if (-not ('System.IO.Compression.ZipFile' -as [type])) { Add-Type -AssemblyName System.IO.Compression.FileSystem -ErrorAction SilentlyContinue }
    if (Test-Path -LiteralPath $Dest) { Remove-Item -LiteralPath $Dest -Recurse -Force }
    $destFull = ([IO.Path]::GetFullPath($Dest)).TrimEnd('\')
    # Extract entry-by-entry with \\?\ extended-length paths so deeply nested files (notably the Android command-line
    # tools' guava listenablefuture jar) do not trip Windows' 260-char MAX_PATH when the kit sits in a deep folder.
    # Paths are built by string concat - NOT Path.GetFullPath on the long combined path, which itself throws under
    # legacy path handling - after a zip-slip guard on every entry.
    $archive = [IO.Compression.ZipFile]::OpenRead($Zip)
    try {
        [void][IO.Directory]::CreateDirectory((ConvertTo-LongPath $destFull))
        foreach ($entry in $archive.Entries) {
            $rel = $entry.FullName.Replace('/', '\').TrimStart('\')
            if (-not $rel) { continue }
            if ($rel -match '(^|\\)\.\.(\\|$)') { throw "Zip entry escapes the destination: $($entry.FullName)" }
            $target = $destFull + '\' + $rel
            if ([string]::IsNullOrEmpty($entry.Name)) { [void][IO.Directory]::CreateDirectory((ConvertTo-LongPath ($target.TrimEnd('\')))); continue }
            $parent = $target.Substring(0, $target.LastIndexOf('\'))
            [void][IO.Directory]::CreateDirectory((ConvertTo-LongPath $parent))
            $in = $entry.Open()
            try {
                $fs = [IO.File]::Create((ConvertTo-LongPath $target))
                try { $in.CopyTo($fs) } finally { $fs.Dispose() }
            } finally { $in.Dispose() }
        }
    } finally { $archive.Dispose() }
}
# Returns a JDK 17 home under prereqs\jdk, downloading + verifying once if it is not already there.
function Install-PrereqJdk {
    $root = Get-PrereqRoot
    $jdk = Join-Path $root 'jdk'
    if (Test-Path -LiteralPath (Join-Path $jdk 'bin\javac.exe')) { return $jdk }   # already fetched; reuse
    $m = $Rdx.Prereqs
    Say STEP ("Downloading JDK 17 (" + $m.JdkZip + ", ~" + $m.JdkMb + " MB)...")
    $zip = Join-Path $root 'download\jdk.zip'
    Get-RemoteFile $m.JdkUrl $zip $m.JdkSha256 'SHA256' | Out-Null
    Say OK 'JDK download verified (SHA-256).'
    $tmp = Join-Path $root 'jdktmp'
    Expand-ZipTo $zip $tmp
    $inner = @(Get-ChildItem -LiteralPath $tmp -Directory -ErrorAction SilentlyContinue | Where-Object { Test-Path -LiteralPath (Join-Path $_.FullName 'bin\javac.exe') })
    if (-not $inner.Count) { throw 'The JDK archive did not contain a JDK (no bin\javac.exe).' }
    if (Test-Path -LiteralPath $jdk) { Remove-Item -LiteralPath $jdk -Recurse -Force }
    [IO.Directory]::Move($inner[0].FullName, $jdk)   # same-volume rename: a single metadata op, unaffected by long inner paths
    Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue
    Remove-Item -LiteralPath $zip -Force -ErrorAction SilentlyContinue
    if (-not (Test-Path -LiteralPath (Join-Path $jdk 'bin\javac.exe'))) { throw 'JDK install failed (javac.exe missing after extract).' }
    Say OK ("JDK 17 ready: $jdk")
    return $jdk
}
# Runs the Android sdkmanager (needs a JDK), auto-accepting licenses, to install the given packages into $Sdk.
function Invoke-SdkManager([string]$SdkManagerBat, [string]$Sdk, [string]$JavaHome, [string[]]$Packages) {
    $psi = New-Object Diagnostics.ProcessStartInfo
    $psi.FileName = (Join-Path $env:SystemRoot 'System32\cmd.exe')   # .bat cannot be launched directly without a shell
    $inner = @((ConvertTo-WinArg $SdkManagerBat), (ConvertTo-WinArg "--sdk_root=$Sdk")) + @($Packages | ForEach-Object { ConvertTo-WinArg $_ })
    # /s /c "<whole line>": cmd strips exactly the outer quote pair, so the already-quoted .bat path + args survive intact.
    $psi.Arguments = '/s /c "' + ($inner -join ' ') + '"'
    $psi.UseShellExecute = $false; $psi.CreateNoWindow = $true
    $psi.RedirectStandardInput = $true; $psi.RedirectStandardOutput = $true; $psi.RedirectStandardError = $true
    if ($JavaHome) { $psi.EnvironmentVariables['JAVA_HOME'] = $JavaHome }
    $p = [Diagnostics.Process]::Start($psi)
    for ($i = 0; $i -lt 50; $i++) { try { $p.StandardInput.WriteLine('y') } catch { break } }   # accept each license
    try { $p.StandardInput.Close() } catch { }
    $out = $p.StandardOutput.ReadToEnd(); $err = $p.StandardError.ReadToEnd()
    $p.WaitForExit()
    if ($out) { Write-LogOnly ('  sdkmanager ' + $out) }
    if ($err) { Write-LogOnly ('  sdkmanager(err) ' + $err) }
    if ($p.ExitCode -ne 0) { throw ('sdkmanager failed (exit ' + $p.ExitCode + '). See the installer log.') }
}
# Returns an Android SDK root under prereqs\sdk with build-tools 32.0.0 + platform android-33, fetching once if needed.
function Install-PrereqSdk([string]$JavaHome) {
    $root = Get-PrereqRoot
    $sdk = Join-Path $root 'sdk'
    $m = $Rdx.Prereqs
    $smgr = Join-Path $sdk 'cmdline-tools\latest\bin\sdkmanager.bat'
    if (-not (Test-Path -LiteralPath $smgr)) {
        Say STEP ("Downloading Android command-line tools (" + $m.SdkZip + ", ~" + $m.SdkMb + " MB)...")
        $zip = Join-Path $root 'download\cmdline-tools.zip'
        Get-RemoteFile $m.SdkUrl $zip $m.SdkSha1 'SHA1' | Out-Null
        Say OK 'Command-line tools download verified (SHA-1, Google-published).'
        $tmp = Join-Path $root 'sdktmp'
        Expand-ZipTo $zip $tmp
        $pulled = Join-Path $tmp 'cmdline-tools'   # the zip holds a top-level cmdline-tools\ folder
        if (-not (Test-Path -LiteralPath $pulled)) { throw 'The command-line tools archive had an unexpected layout.' }
        $destLatest = Join-Path $sdk 'cmdline-tools\latest'   # sdkmanager requires it under cmdline-tools\latest\
        New-Item -ItemType Directory -Force -Path (Split-Path -Parent $destLatest) | Out-Null
        if (Test-Path -LiteralPath $destLatest) { Remove-Item -LiteralPath $destLatest -Recurse -Force }
        [IO.Directory]::Move($pulled, $destLatest)   # same-volume rename: a single metadata op, unaffected by long inner paths
        Remove-Item -LiteralPath $tmp -Recurse -Force -ErrorAction SilentlyContinue
        Remove-Item -LiteralPath $zip -Force -ErrorAction SilentlyContinue
    }
    if (-not (Test-Path -LiteralPath $smgr)) { throw 'sdkmanager not found after extracting the command-line tools.' }
    if (Test-SdkComplete $sdk) { return $sdk }   # packages already present
    Say STEP ("Installing " + $m.Platform + " and " + $m.BuildTools + " (sdkmanager verifies each package)...")
    Invoke-SdkManager $smgr $sdk $JavaHome @($m.Platform, $m.BuildTools)
    if (-not (Test-SdkComplete $sdk)) { throw 'The Android platform/build-tools did not install correctly (sdkmanager). See the installer log.' }
    Say OK ("Android SDK ready: $sdk")
    return $sdk
}

# ---------------------------------------------------------------- persistent owner signing key (survives release ZIP folders)
function Invoke-ToolCaptured([string]$FileName, [string[]]$ArgList, [int]$TimeoutSec = 30) {
    $psi = New-Object Diagnostics.ProcessStartInfo
    $psi.FileName = $FileName
    if ($isUnix) {
        foreach ($arg in $ArgList) { [void]$psi.ArgumentList.Add([string]$arg) }
    } else {
        $psi.Arguments = (($ArgList | ForEach-Object { ConvertTo-WinArg $_ }) -join ' ')
    }
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true
    $p = [Diagnostics.Process]::Start($psi)
    $o = $p.StandardOutput.ReadToEndAsync()
    $e = $p.StandardError.ReadToEndAsync()
    if (-not $p.WaitForExit($TimeoutSec * 1000)) { try { $p.Kill() } catch { }; return [pscustomobject]@{ Code = -1; Out = 'TIMEOUT' } }
    $p.WaitForExit()
    return [pscustomobject]@{ Code = $p.ExitCode; Out = ($o.Result + "`n" + $e.Result) }
}

function Get-PersistentOwnerKeyDir {
    if ($env:HACKURA_OWNER_KEY_DIR) { return [IO.Path]::GetFullPath($env:HACKURA_OWNER_KEY_DIR) }
    if ($isUnix) {
        $cfgBase = if ($env:XDG_CONFIG_HOME) { $env:XDG_CONFIG_HOME } else { Join-Path $HOME '.config' }
        return (Join-Path $cfgBase 'hackura/owner-key')
    }
    if ($env:LOCALAPPDATA) { return (Join-Path $env:LOCALAPPDATA 'Hackura\owner-key') }
    return (Join-Path $env:USERPROFILE '.hackura\owner-key')
}

function Test-OwnerKeyPair([string]$Dir) {
    if (-not $Dir) { return $false }
    return ((Test-Path -LiteralPath (Join-Path $Dir 'owner-signing.p12')) -and (Test-Path -LiteralPath (Join-Path $Dir 'owner-signing.pass')))
}

function Protect-OwnerKeyPermissions([string]$Dir) {
    if (-not $isUnix -or -not $Dir -or -not (Test-Path -LiteralPath $Dir)) { return }
    try {
        $null = Invoke-ToolCaptured 'chmod' @('700', $Dir) 10
        foreach ($fn in @('owner-signing.p12', 'owner-signing.pass')) {
            $fp = Join-Path $Dir $fn
            if (Test-Path -LiteralPath $fp) { $null = Invoke-ToolCaptured 'chmod' @('600', $fp) 10 }
        }
    } catch { }
}

function Find-ApkSignerJar([string]$Sdk) {
    if (-not $Sdk) { return $null }
    $bt = Join-Path $Sdk 'build-tools'
    if (-not (Test-Path -LiteralPath $bt)) { return $null }
    $pinned = Join-Path $bt '32.0.0/lib/apksigner.jar'
    if (Test-Path -LiteralPath $pinned) { return $pinned }
    $best = $null; $bestMajor = -1
    foreach ($d in (Get-ChildItem -LiteralPath $bt -Directory -ErrorAction SilentlyContinue)) {
        $cand = Join-Path $d.FullName 'lib/apksigner.jar'
        if (-not (Test-Path -LiteralPath $cand)) { continue }
        $m = [regex]::Match($d.Name, '(\d+)'); if (-not $m.Success) { continue }
        $maj = [int]$m.Groups[1].Value
        if ($maj -ge 32 -and $maj -gt $bestMajor) { $best = $cand; $bestMajor = $maj }
    }
    return $best
}

function Get-KeystoreCertSha256([string]$KeyDir, [string]$JavaHome) {
    if (-not (Test-OwnerKeyPair $KeyDir) -or -not $JavaHome) { return $null }
    $keytool = Join-Path $JavaHome "bin/keytool$exe"
    if (-not (Test-Path -LiteralPath $keytool)) { return $null }
    $ks = Join-Path $KeyDir 'owner-signing.p12'
    $pass = (Get-Content -LiteralPath (Join-Path $KeyDir 'owner-signing.pass') -Raw).Trim()
    $r = Invoke-ToolCaptured $keytool @('-J-Duser.language=en', '-J-Duser.country=US', '-list', '-v', '-keystore', $ks, '-storetype', 'PKCS12', '-storepass', $pass, '-alias', 'hackura-owner') 20
    if ($r.Code -ne 0) {
        # Fallback without alias in case an older keystore used a different alias
        $r = Invoke-ToolCaptured $keytool @('-J-Duser.language=en', '-J-Duser.country=US', '-list', '-v', '-keystore', $ks, '-storetype', 'PKCS12', '-storepass', $pass) 20
    }
    if ($r.Code -ne 0) { return $null }
    $m = [regex]::Match($r.Out, '(?i)SHA-?256:\s*([0-9A-Fa-f:]{64,95})')
    if (-not $m.Success) { return $null }
    return ($m.Groups[1].Value.Replace(':', '').ToLowerInvariant())
}

function Get-ApkCertSha256([string]$ApkPath, [string]$JavaHome, [string]$Sdk) {
    if (-not $ApkPath -or -not (Test-Path -LiteralPath $ApkPath)) { return $null }
    if ($JavaHome) {
        $java = Join-Path $JavaHome "bin/java$exe"
        $apksigner = Find-ApkSignerJar $Sdk
        if ($apksigner -and (Test-Path -LiteralPath $java)) {
            $r = Invoke-ToolCaptured $java @('-jar', $apksigner, 'verify', '--print-certs', $ApkPath) 25
            $m = [regex]::Match($r.Out, '(?i)certificate SHA-256 digest:\s*([0-9a-f]{64})')
            if ($m.Success) { return $m.Groups[1].Value.ToLowerInvariant() }
        }
        $keytool = Join-Path $JavaHome "bin/keytool$exe"
        if (Test-Path -LiteralPath $keytool) {
            $r = Invoke-ToolCaptured $keytool @('-J-Duser.language=en', '-J-Duser.country=US', '-printcert', '-jarfile', $ApkPath) 25
            $m = [regex]::Match($r.Out, '(?i)SHA-?256:\s*([0-9A-Fa-f:]{64,95})')
            if ($m.Success) { return ($m.Groups[1].Value.Replace(':', '').ToLowerInvariant()) }
        }
    }
    # Zero-JDK fallback: read v1 PKCS#7 cert directly from META-INF/*.RSA|EC|DSA via .NET.
    try {
        Add-Type -AssemblyName System.IO.Compression -ErrorAction SilentlyContinue
        Add-Type -AssemblyName System.IO.Compression.FileSystem -ErrorAction SilentlyContinue
        $z = [IO.Compression.ZipFile]::OpenRead($ApkPath)
        try {
            $e = $z.Entries | Where-Object { $_.FullName -match '^META-INF/[^/]+\.(RSA|EC|DSA)$' } | Select-Object -First 1
            if (-not $e) { return $null }
            $ms = New-Object IO.MemoryStream
            $s = $e.Open()
            try { $s.CopyTo($ms) } finally { $s.Dispose() }
            $col = New-Object Security.Cryptography.X509Certificates.X509Certificate2Collection
            $col.Import($ms.ToArray())
            if ($col.Count -lt 1) { return $null }
            $sha = [Security.Cryptography.SHA256]::Create()
            try { return ([BitConverter]::ToString($sha.ComputeHash($col[0].RawData))).Replace('-', '').ToLowerInvariant() }
            finally { $sha.Dispose() }
        } finally { $z.Dispose() }
    } catch { return $null }
}

function Get-InstalledApkCertSha256([string]$JavaHome, [string]$Sdk) {
    $p = Sh "pm path $($Rdx.Pkg)"
    if ($p.Out -notmatch '(?m)^package:(/data/app/[A-Za-z0-9_./-]+\.apk)\s*$') { return $null }
    $remote = $Matches[1]
    $tmp = Join-Path ([IO.Path]::GetTempPath()) ('hackura-cert-' + [guid]::NewGuid().ToString('N') + '.apk')
    try {
        $null = Invoke-Adb @('pull', $remote, $tmp) 180
        if (-not (Test-Path -LiteralPath $tmp)) { return $null }
        return (Get-ApkCertSha256 $tmp $JavaHome $Sdk)
    } finally { if (Test-Path -LiteralPath $tmp) { Remove-Item -LiteralPath $tmp -Force } }
}

# Resolves the single authoritative owner-key folder across persistent profile storage and legacy release-folder storage:
# - Never silently generates a new key when Hackura is already installed on the car.
# - Auto-migrates a legacy key ONLY when unambiguous (no conflict, and matches car cert if installed).
# - Detects and stops on multi-keystore conflicts or installed-APK certificate mismatches.
function Resolve-OwnerKeyForCar([string]$LegacyKeyDir, [string]$PersistentKeyDir, [string]$InstalledCertSha, [string]$JavaHome, [string]$Sdk, [bool]$CarHasInstalled = $false) {
    $pFull = [IO.Path]::GetFullPath($PersistentKeyDir)
    $lFull = if ($LegacyKeyDir) { [IO.Path]::GetFullPath($LegacyKeyDir) } else { '' }
    $sameDir = ($lFull -and ($pFull.TrimEnd('\','/') -eq $lFull.TrimEnd('\','/')))

    $hasP = Test-OwnerKeyPair $pFull
    $hasL = (-not $sameDir) -and (Test-OwnerKeyPair $lFull)

    $pSha = if ($hasP) { Get-KeystoreCertSha256 $pFull $JavaHome } else { $null }
    $lSha = if ($hasL) { Get-KeystoreCertSha256 $lFull $JavaHome } else { $null }
    if ($hasP -and -not $pSha) { throw "The persistent owner keystore at '$pFull' could not be read (corrupted keystore or password). Nothing was changed." }
    if ($hasL -and -not $lSha) { throw "The legacy owner keystore at '$lFull' could not be read (corrupted keystore or password). Nothing was changed." }

    # 1. Conflict detection: both persistent and legacy exist with DIFFERENT certificates.
    if ($hasP -and $hasL -and ($pSha -ne $lSha)) {
        $pTag = if ($InstalledCertSha) { if ($pSha -eq $InstalledCertSha) { ' [MATCHES INSTALLED CAR APK]' } else { ' [DOES NOT MATCH CAR]' } } else { '' }
        $lTag = if ($InstalledCertSha) { if ($lSha -eq $InstalledCertSha) { ' [MATCHES INSTALLED CAR APK]' } else { ' [DOES NOT MATCH CAR]' } } else { '' }
        throw ("Keystore conflict detected: two different owner signing keys exist.`n" +
            "  Persistent key: $pFull`n    SHA-256: $pSha$pTag`n" +
            "  Legacy key    : $lFull`n    SHA-256: $lSha$lTag`n" +
            "Refusing to guess or overwrite. Keep the matching key in '$pFull' and remove or move the conflicting legacy folder '$lFull', then re-run.")
    }

    # 2. Only legacy key exists: verify against car (if installed) before unambiguous auto-migration.
    if (-not $hasP -and $hasL) {
        if ($InstalledCertSha -and ($lSha -ne $InstalledCertSha)) {
            throw ("Signature mismatch: the legacy signing key at '$lFull' does not match Hackura installed on the car (nothing was migrated or uninstalled).`n" +
                "  Car installed SHA-256 : $InstalledCertSha`n" +
                "  Legacy key SHA-256    : $lSha`n" +
                "Copy the matching rdx-kit/owner-key from the folder originally used to install Hackura into '$pFull', or explicitly run Uninstall first if that key is permanently lost.")
        }
        New-Item -ItemType Directory -Force -Path $pFull | Out-Null
        Copy-Item -LiteralPath (Join-Path $lFull 'owner-signing.p12') -Destination (Join-Path $pFull 'owner-signing.p12') -Force
        Copy-Item -LiteralPath (Join-Path $lFull 'owner-signing.pass') -Destination (Join-Path $pFull 'owner-signing.pass') -Force
        Protect-OwnerKeyPermissions $pFull
        $migratedSha = Get-KeystoreCertSha256 $pFull $JavaHome
        if ($migratedSha -ne $lSha) { throw "Migrated keystore verification failed at '$pFull'. Original legacy key at '$lFull' was left intact." }
        Say OK "Migrated existing owner signing key to persistent location: $pFull (SHA-256: $($migratedSha.Substring(0, 12))...)"
        return [pscustomobject]@{ KeyDir = $pFull; CertSha256 = $migratedSha; Migrated = $true; IsNew = $false }
    }

    # 3. Persistent key exists (and either no legacy or identical cert).
    if ($hasP) {
        Protect-OwnerKeyPermissions $pFull
        if ($InstalledCertSha -and ($pSha -ne $InstalledCertSha)) {
            throw ("Signature mismatch: your persistent signing key does not match Hackura already installed on the car (nothing was modified or uninstalled).`n" +
                "  Car installed SHA-256  : $InstalledCertSha`n" +
                "  Persistent key SHA-256 : $pSha`n" +
                "  Persistent key path    : $pFull`n" +
                "To update WITHOUT losing settings or phone pairing: replace '$pFull' with the rdx-kit/owner-key from your older Hackura folder, then re-run.`n" +
                "Only if the older key is permanently lost: run Uninstall explicitly (requires confirmation; resets settings & phone pairing), then run vehicle/Install.")
        }
        Say OK "Using persistent owner signing key: $pFull (SHA-256: $($pSha.Substring(0, 12))...)"
        return [pscustomobject]@{ KeyDir = $pFull; CertSha256 = $pSha; Migrated = $false; IsNew = $false }
    }

    # 4. No local key exists, BUT Hackura IS ALREADY installed on the car -> NEVER silently generate a new key!
    if ($CarHasInstalled -or $InstalledCertSha) {
        $carShaText = if ($InstalledCertSha) { $InstalledCertSha } else { 'unknown (could not inspect installed APK)' }
        throw ("Hackura is already installed on your car, but no owner signing key was found on this computer (refusing to silently generate a new key or uninstall).`n" +
            "  Car installed SHA-256  : $carShaText`n" +
            "  Expected persistent dir: $pFull`n" +
            "Option A (Recommended - keeps ALL settings, profiles & phone pairing):`n" +
            "  Copy 'rdx-kit/owner-key' (owner-signing.p12 and owner-signing.pass) from your previous Hackura ZIP folder (e.g. mirror26) into '$pFull', then re-run.`n" +
            "Option B (Only if your old Hackura folder was deleted):`n" +
            "  Run Uninstall explicitly (asks confirmation, restores car Wi-Fi cleanly, resets pairing/settings), then run Install for a fresh persistent key.")
    }

    # 5. Fresh install (no Hackura on car, no local key yet): safe to create persistent key outside release folder.
    New-Item -ItemType Directory -Force -Path $pFull | Out-Null
    Protect-OwnerKeyPermissions $pFull
    Say INFO "Fresh install: creating persistent owner signing key in '$pFull' (survives future ZIP updates)."
    return [pscustomobject]@{ KeyDir = $pFull; CertSha256 = $null; Migrated = $false; IsNew = $true }
}

function Invoke-BuildFromCar {
    $cfg = $Rdx.BuildCfg
    if (-not $cfg) { throw 'This copy of the installer cannot build (it has no build-config.json). Use the Tester Kit.' }
    $builder = Resolve-KitPath $cfg.builder
    $buildScript = Resolve-KitPath $cfg.buildScript
    $appSource = Resolve-KitPath $cfg.appSource
    $work = Resolve-KitPath $(if ($cfg.work) { $cfg.work } else { '../work' })
    $javaHome = if ($cfg.javaHome) { Resolve-KitPath ([string]$cfg.javaHome) } else { '' }
    $sdk = if ($cfg.sdk) { Resolve-KitPath ([string]$cfg.sdk) } else { '' }
    foreach ($p in @(@('builder', $builder), @('build script', $buildScript), @('app source', $appSource))) {
        if (-not $p[1] -or -not (Test-Path -LiteralPath $p[1])) { throw "The kit $($p[0]) is missing ($($p[1])). Re-extract the Tester Kit." }
    }
    # Auto-detect the JDK 17 and Android SDK if build-config.json does not already point at valid ones, so a tester
    # does not have to edit paths by hand. Whatever is found is saved back to build-config.json for next time. If a
    # usable one is NOT found, offer to fetch a verified copy into prereqs\ (one-time) rather than sending the tester
    # off to install Android Studio by hand.
    $found = @{}
    if (-not $javaHome -or -not (Test-Path -LiteralPath (Join-Path $javaHome "bin/javac$exe"))) {
        $javaHome = ''
        $j = Find-Jdk17
        if ($j) { $javaHome = $j; $found.javaHome = $j; Say OK "Found JDK 17: $j" }
    }
    if (-not (Test-SdkComplete $sdk)) {
        $sdk = ''
        $a = Find-AndroidSdk
        if ($a -and $a.Ok) { $sdk = $a.Path; $found.sdk = $a.Path; Say OK "Found Android SDK: $($a.Path)" }
        elseif ($a) { Say INFO "An Android SDK at $($a.Path) is missing build-tools 32+/API 33+; will fetch a complete copy instead." }
    }
    # Fetch whatever is still missing (asks first; a bad checksum aborts the download).
    if (-not $javaHome -or -not (Test-SdkComplete $sdk)) {
        $need = @(); $mb = 0
        if (-not $javaHome) { $need += 'a JDK 17'; $mb += [int]$Rdx.Prereqs.JdkMb }
        if (-not (Test-SdkComplete $sdk)) { $need += 'the Android SDK (platform + build-tools)'; $mb += [int]$Rdx.Prereqs.SdkMb }
        if (-not (Ask ("Build from car needs " + ($need -join ' and ') + ". Download a verified copy now (about $mb MB to download, plus the Android packages sdkmanager fetches)? It goes into the installer's prereqs folder; nothing is installed system-wide."))) {
            throw 'Build cancelled: the build toolchain was not downloaded. (You can also install a JDK 17 and the Android SDK yourself and the installer will detect them.)'
        }
        if (-not $javaHome) { $javaHome = Install-PrereqJdk; $found.javaHome = $javaHome }
        if (-not (Test-SdkComplete $sdk)) { $sdk = Install-PrereqSdk $javaHome; $found.sdk = $sdk }
    }
    if ($found.Count) { Save-BuildCfg $found }
    if (-not $javaHome) { throw 'Could not obtain a JDK 17 (download declined or failed).' }
    if (-not $sdk) { throw 'Could not obtain the Android SDK (download declined or failed).' }
    if (-not (Test-Path -LiteralPath (Join-Path $javaHome "bin/javac$exe"))) { throw "javac not found under the JDK path ($javaHome)." }
    if (-not (Test-SdkComplete $sdk)) { throw "The Android SDK at $sdk is missing build-tools 32.0.0+ or an Android platform API 33+." }
    # The builder and the reference build run on Windows PowerShell 5.1 (built into Windows), so no PowerShell 7 is
    # needed. Prefer the built-in 5.1 host; fall back to whatever powershell/pwsh is on PATH.
    $psExe = $null
    if ($isUnix) {
        $psExe = (Get-Process -Id $PID).Path
    } elseif ($env:SystemRoot) {
        $cand = Join-Path $env:SystemRoot 'System32\WindowsPowerShell\v1.0\powershell.exe'
        if (Test-Path -LiteralPath $cand) { $psExe = $cand }
    }
    if (-not $psExe -or -not (Test-Path -LiteralPath $psExe)) {
        $alt = (Get-Command powershell.exe -ErrorAction SilentlyContinue)
        if (-not $alt) { $alt = (Get-Command pwsh -ErrorAction SilentlyContinue) }
        if (-not $alt) { throw 'No PowerShell host found to run the build.' }
        $psExe = $alt.Source
    }

    # The owner signing key must survive across release ZIP folders: store it in the user's persistent profile folder
    # (%LOCALAPPDATA%\Hackura\owner-key on Windows; ~/.config/hackura/owner-key on Linux/macOS), auto-migrating any
    # unambiguous legacy ../owner-key, detecting conflicts, and verifying against the installed car APK BEFORE building.
    $legacyKeyDir = Resolve-KitPath '../owner-key'
    $persistentKeyDir = if ($cfg.keyDir) { Resolve-KitPath ([string]$cfg.keyDir) } else { Get-PersistentOwnerKeyDir }

    Assert-Car   # pins the car; the build pulls from this one only
    $carHasInstalled = ((Sh "pm path $($Rdx.Pkg)").Out -match '(?m)^package:')
    $installedCertSha = if ($carHasInstalled) { Get-InstalledApkCertSha256 $javaHome $sdk } else { $null }
    $keyRes = Resolve-OwnerKeyForCar $legacyKeyDir $persistentKeyDir $installedCertSha $javaHome $sdk $carHasInstalled
    $keyDir = $keyRes.KeyDir

    Say STEP 'Building Hackura from your car (about a minute). This pulls your car''s material read-only and compiles locally.'
    if (Test-Path -LiteralPath $work) { Remove-Item -LiteralPath $work -Recurse -Force }
    New-Item -ItemType Directory -Force -Path $work | Out-Null
    New-Item -ItemType Directory -Force -Path $keyDir | Out-Null   # persistent; never wiped
    # The bundled adb must be first on PATH so the builder talks to the same car.
    $env:PATH = (Split-Path $Rdx.Adb) + [IO.Path]::PathSeparator + $env:PATH
    $buildArgs = @('-NoProfile', '-File', $builder, '-Action', 'All', '-Live', '-IAuthorizeLiveStep',
        '-Serial', $Rdx.Serial, '-OutDir', $work, '-KeyDir', $keyDir, '-ProjectRoot', $appSource,
        '-JavaHome', $javaHome, '-Sdk', $sdk, '-BuildScript', $buildScript)
    $psi = New-Object Diagnostics.ProcessStartInfo
    $psi.FileName = $psExe
    if ($isUnix) {
        foreach ($arg in $buildArgs) { [void]$psi.ArgumentList.Add([string]$arg) }
    } else {
        $psi.Arguments = (($buildArgs | ForEach-Object { ConvertTo-WinArg $_ }) -join ' ')
    }
    $psi.UseShellExecute = $false; $psi.CreateNoWindow = $true
    $psi.RedirectStandardOutput = $true; $psi.RedirectStandardError = $true
    $p = [Diagnostics.Process]::Start($psi)
    while (-not $p.StandardOutput.EndOfStream) { $line = $p.StandardOutput.ReadLine(); if ($line) { Write-LogOnly ('  build ' + $line); if ($line -match '^(STEP|PULL|BUILD|STAGE|DONE|ERROR|WARN)\b|complete|built|pulled') { Say INFO $line } } }
    $err = $p.StandardError.ReadToEnd()
    $p.WaitForExit()
    if ($p.ExitCode -ne 0) { Write-LogOnly $err; throw ('The build failed (exit ' + $p.ExitCode + '). ' + (($err -split "`r?`n" | Where-Object { $_ }) | Select-Object -Last 1)) }

    $apk = Join-Path $work 'hackura-owner.apk'
    if (-not (Test-Path -LiteralPath $apk)) { throw 'The build did not produce an app. See the installer log.' }
    Protect-OwnerKeyPermissions $keyDir
    $builtCertSha = Get-ApkCertSha256 $apk $javaHome $sdk
    if ($builtCertSha) {
        Say OK "Built APK signing cert SHA-256: $builtCertSha"
        if ($installedCertSha -and ($builtCertSha -ne $installedCertSha)) {
            throw "Built APK cert ($builtCertSha) does not match installed car APK cert ($installedCertSha). Stopping before staging."
        }
    }
    $appDir = Join-Path $Rdx.Here 'app'
    New-Item -ItemType Directory -Force -Path $appDir | Out-Null
    Copy-Item -LiteralPath $apk -Destination (Join-Path $appDir 'hackura.apk') -Force
    $bm = Join-Path $work 'button-map.json'
    if (Test-Path -LiteralPath $bm) { Copy-Item -LiteralPath $bm -Destination (Join-Path $appDir 'button-map.json') -Force }
    $sha = Get-Sha256 (Join-Path $appDir 'hackura.apk')
    [ordered]@{ label = [string]$cfg.label; sha256 = $sha; phoneOnCar = $true
        built = (Get-Date).ToUniversalTime().ToString('o'); packaged = (Get-Date).ToUniversalTime().ToString('o')
        hostTests = 'built from your car by the Hackura Tester Kit' } | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $appDir 'build.json') -Encoding UTF8
    # Register the owner build so the installer RECOGNISES it after install (D6): otherwise it's an "unknown build"
    # with RestoreWifi=false and uninstall uses the legacy restore path. T390+ supports the explicit RESTORE_WIFI.
    @([ordered]@{ label = [string]$cfg.label; sha256 = $sha; restoreWifi = $true }) | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $appDir 'known-builds.json') -Encoding UTF8
    Say DONE 'Built from your car and staged. Now click Install / Update.'
}

function Invoke-StageUniversal {
    $uDir = Resolve-KitPath '../universal'
    $uApk = Join-Path $uDir 'HackuraVehicle.apk'
    $uMetaPath = Join-Path $uDir 'build.json'
    if (-not (Test-Path -LiteralPath $uApk) -or -not (Test-Path -LiteralPath $uMetaPath)) {
        Say WARN 'UNIVERSAL_NOT_PRESENT: falling back to per-owner build.'
        return
    }
    $meta = Read-JsonFile $uMetaPath
    if (-not $meta -or -not $meta.sha256) { throw 'rdx-kit/universal/build.json is damaged.' }
    $actualSha = Get-Sha256 $uApk
    if ($actualSha -ne ([string]$meta.sha256).ToUpperInvariant()) {
        throw 'rdx-kit/universal/HackuraVehicle.apk SHA-256 mismatch; release folder may be damaged.'
    }
    $uCert = if ($meta.certSha256) { ([string]$meta.certSha256).ToLowerInvariant() } else { Get-ApkCertSha256 $uApk '' '' }

    Assert-Car
    $s = Get-CarState -Pinned
    if ($s.Installed) {
        $instCert = Get-InstalledApkCertSha256 '' ''
        if ($instCert -and $uCert -and ($instCert -ne $uCert)) {
            Say WARN 'UNIVERSAL_LEGACY_KEY_DETECTED: This car currently has a legacy per-owner signed Hackura.'
            $switchMsg = "Your car currently runs a legacy per-owner signed build (cert $($instCert.Substring(0,12))...).`n`n" +
                "Switch ONCE to the official Universal Zero-OEM build?`n" +
                "  Y (Recommended): Cleanly removes the legacy build and installs Universal so ALL future car updates happen 1-tap from your phone over Wi-Fi (no laptop ever again).`n" +
                "  N: Keep your legacy owner-key build in-place (preserves all settings; uses the classic Build step)."
            if (-not (Ask $switchMsg)) {
                Say INFO 'UNIVERSAL_FALLBACK_OWNER_BUILD: keeping legacy owner-key path.'
                return
            }
            Invoke-Uninstall $false $false
        }
    }

    $appDir = Join-Path $Rdx.Here 'app'
    New-Item -ItemType Directory -Force -Path $appDir | Out-Null
    Copy-Item -LiteralPath $uApk -Destination (Join-Path $appDir 'hackura.apk') -Force
    [ordered]@{
        label = [string]$meta.label
        sha256 = $actualSha
        certSha256 = $uCert
        phoneOnCar = $true
        universalZeroOem = $true
        built = [string]$meta.built
        packaged = [string]$meta.packaged
        hostTests = 'official universal zero-OEM build'
    } | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $appDir 'build.json') -Encoding UTF8
    @([ordered]@{ label = [string]$meta.label; sha256 = $actualSha; restoreWifi = $true }) | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $appDir 'known-builds.json') -Encoding UTF8
    Say OK "UNIVERSAL_STAGED_READY: Hackura $($meta.label) (Zero-OEM, no JDK/SDK needed)."
}

if ($EngineOnly) { return }

# ================================================================ console
if ($Action -ne 'Gui') {
    Start-Log
    try {
        switch ($Action) {
            'Check'          { Show-CarState (Get-CarState); Test-InstallerUpdate }
            'Build'          { Invoke-BuildFromCar }
            'StageUniversal' { Invoke-StageUniversal }
            'Install'        { Invoke-Install $(if ($PhoneSerial) { $PhoneSerial } else { [string](Get-Settings).phoneSerial }) }
            'Uninstall' { Invoke-Uninstall ([bool]$SaveLogs) ([bool]$ReturnToStock) }
            'SaveLogs'  { Assert-Car; $null = Save-CarLogs }
            'Compat'    { Show-CarCompat (Get-CarCompat) }
            'Devices'   { Show-CarDevices (Get-CarDevices) }
            'Rename'    { Set-CarDeviceName $DeviceSerial $DeviceName }
        }
    } catch {
        Say ERROR $_.Exception.Message
        Say INFO "Details: $($Rdx.LogFile)"
        exit 1
    }
    Say INFO "Details: $($Rdx.LogFile)"
    exit 0
}

# ================================================================ GUI
Add-Type -AssemblyName System.Windows.Forms, System.Drawing
[Windows.Forms.Application]::EnableVisualStyles()
$sync = [hashtable]::Synchronized(@{ Queue = New-Object 'System.Collections.Concurrent.ConcurrentQueue[object]'; Prompt = $null; Answer = $null; PromptId = 0; AnswerId = 0; Busy = $false; State = $null; Phone = $null })
$ui = @{ Ps = $null; Handle = $null; PromptOpen = $false }

$font = New-Object Drawing.Font('Segoe UI', 10)
$form = New-Object Windows.Forms.Form
$form.Text = 'Hackura Installer'
$form.Font = $font
$form.ClientSize = New-Object Drawing.Size(760, 640)
$form.MinimumSize = New-Object Drawing.Size(700, 560)
$form.StartPosition = 'CenterScreen'
$form.AutoScaleMode = 'Dpi'

$title = New-Object Windows.Forms.Label
$title.Text = 'Hackura'
$title.Font = New-Object Drawing.Font('Segoe UI', 18, [Drawing.FontStyle]::Bold)
$title.Location = New-Object Drawing.Point(16, 10); $title.AutoSize = $true
$sub = New-Object Windows.Forms.Label
$sub.Text = 'Install, update or remove Hackura on your Acura head unit.'
$sub.Location = New-Object Drawing.Point(18, 50); $sub.AutoSize = $true

$grp = New-Object Windows.Forms.GroupBox
$grp.Text = 'Car'; $grp.Location = New-Object Drawing.Point(16, 80); $grp.Size = New-Object Drawing.Size(728, 150); $grp.Anchor = 'Top,Left,Right'
$rows = @{}
$names = @(@('conn', 'Connection'), @('app', 'Hackura'), @('auto', 'Start without laptop'), @('wifi', 'Car Wi-Fi settings'), @('pkg', 'This installer has'))
$y = 24
foreach ($n in $names) {
    $k = New-Object Windows.Forms.Label; $k.Text = $n[1]; $k.Location = New-Object Drawing.Point(12, $y); $k.Size = New-Object Drawing.Size(170, 22)
    $v = New-Object Windows.Forms.Label; $v.Text = '-'; $v.Location = New-Object Drawing.Point(185, $y); $v.Size = New-Object Drawing.Size(530, 22); $v.Anchor = 'Top,Left,Right'
    $grp.Controls.Add($k); $grp.Controls.Add($v); $rows[$n[0]] = $v
    $y += 24
}

$lblPhone = New-Object Windows.Forms.Label
$lblPhone.Text = 'Main phone serial'; $lblPhone.Location = New-Object Drawing.Point(18, 244); $lblPhone.AutoSize = $true
$txtPhone = New-Object Windows.Forms.TextBox
$txtPhone.Location = New-Object Drawing.Point(150, 240); $txtPhone.Size = New-Object Drawing.Size(200, 26)
$txtPhone.Text = [string](Get-Settings).phoneSerial
$btnFind = New-Object Windows.Forms.Button
$btnFind.Text = 'Find phone'; $btnFind.Location = New-Object Drawing.Point(360, 238); $btnFind.Size = New-Object Drawing.Size(110, 30)
$hint = New-Object Windows.Forms.Label
$hint.Text = 'Optional from T340: leave empty and choose the phone on the car (Hackura Settings > Phone & devices). Find phone needs USB debugging.'
$hint.Location = New-Object Drawing.Point(18, 272); $hint.Size = New-Object Drawing.Size(728, 22); $hint.ForeColor = [Drawing.Color]::DimGray; $hint.Anchor = 'Top,Left,Right'

$btnCheck = New-Object Windows.Forms.Button;     $btnCheck.Text = 'Check car';        $btnCheck.Location = New-Object Drawing.Point(16, 302);  $btnCheck.Size = New-Object Drawing.Size(130, 36)
$btnInstall = New-Object Windows.Forms.Button;   $btnInstall.Text = 'Install / Update'; $btnInstall.Location = New-Object Drawing.Point(156, 302); $btnInstall.Size = New-Object Drawing.Size(150, 36)
$btnUninstall = New-Object Windows.Forms.Button; $btnUninstall.Text = 'Uninstall';     $btnUninstall.Location = New-Object Drawing.Point(316, 302); $btnUninstall.Size = New-Object Drawing.Size(130, 36)
$btnLogs = New-Object Windows.Forms.Button;      $btnLogs.Text = 'Copy car logs';    $btnLogs.Location = New-Object Drawing.Point(456, 302); $btnLogs.Size = New-Object Drawing.Size(140, 36)
$btnCompat = New-Object Windows.Forms.Button;    $btnCompat.Text = 'Compatibility';  $btnCompat.Location = New-Object Drawing.Point(606, 302); $btnCompat.Size = New-Object Drawing.Size(138, 36)
$btnDevices = New-Object Windows.Forms.Button;   $btnDevices.Text = 'Phone && devices'; $btnDevices.Location = New-Object Drawing.Point(480, 238); $btnDevices.Size = New-Object Drawing.Size(150, 30)
# Tester Kit only: builds Hackura from the tester's own car, then stages it so Install / Update can use it.
$btnBuild = New-Object Windows.Forms.Button;     $btnBuild.Text = 'Build from car'; $btnBuild.Location = New-Object Drawing.Point(632, 238); $btnBuild.Size = New-Object Drawing.Size(112, 30)
$btnBuild.Visible = [bool]$Rdx.BuildCfg
$btnInstall.Font = New-Object Drawing.Font('Segoe UI', 10, [Drawing.FontStyle]::Bold)
if ($Rdx.BuildCfg) { $btnBuild.Font = New-Object Drawing.Font('Segoe UI', 10, [Drawing.FontStyle]::Bold) }
$chkLogs = New-Object Windows.Forms.CheckBox
$chkLogs.Text = 'Copy Hackura''s car logs to this laptop before uninstalling'; $chkLogs.Checked = $true
$chkLogs.Location = New-Object Drawing.Point(18, 344); $chkLogs.AutoSize = $true
$chkStock = New-Object Windows.Forms.CheckBox
$chkStock.Text = 'Return to stock: also clear Honda''s "Non authorized" warning (only if you will not reinstall Hackura)'; $chkStock.Checked = $false
$chkStock.Location = New-Object Drawing.Point(18, 368); $chkStock.AutoSize = $true

$log = New-Object Windows.Forms.RichTextBox
$log.Location = New-Object Drawing.Point(16, 398); $log.Size = New-Object Drawing.Size(728, 206); $log.Anchor = 'Top,Bottom,Left,Right'
$log.ReadOnly = $true; $log.BackColor = [Drawing.Color]::White; $log.Font = New-Object Drawing.Font('Consolas', 9.5)
$bar = New-Object Windows.Forms.ProgressBar
$bar.Location = New-Object Drawing.Point(16, 612); $bar.Size = New-Object Drawing.Size(200, 16); $bar.Anchor = 'Bottom,Left'; $bar.Style = 'Marquee'; $bar.Visible = $false
$status = New-Object Windows.Forms.Label
$status.Location = New-Object Drawing.Point(226, 610); $status.Size = New-Object Drawing.Size(518, 22); $status.Anchor = 'Bottom,Left,Right'
$status.Text = 'Never tap "Remove all" on Honda''s warning. Emergency stop: Hackura Settings > Wireless Android Auto: off.'
$status.ForeColor = [Drawing.Color]::DimGray

$form.Controls.AddRange(@($title, $sub, $grp, $lblPhone, $txtPhone, $btnFind, $btnDevices, $btnBuild, $hint, $btnCheck, $btnInstall, $btnUninstall, $btnLogs, $btnCompat, $chkLogs, $chkStock, $log, $bar, $status))

# Hover help: one line per control explaining what it does (point at a button and wait a moment).
$tip = New-Object Windows.Forms.ToolTip
$tip.AutoPopDelay = 20000; $tip.InitialDelay = 400; $tip.ReshowDelay = 200; $tip.ShowAlways = $true
$tip.SetToolTip($btnCheck,     'Look at the car and report what it finds: connection, which Hackura build is installed, start-without-laptop, and Wi-Fi settings. Changes nothing.')
$tip.SetToolTip($btnInstall,   'Install Hackura, or update it in place keeping your settings. Needs the car in ADB mode with the phone unplugged.')
$tip.SetToolTip($btnUninstall, 'Remove Hackura and put back every car setting it changed. By default it copies the car logs here first.')
$tip.SetToolTip($btnLogs,      'Copy Hackura''s saved logs from the car to this laptop (into the car-logs folder). Changes nothing on the car.')
$tip.SetToolTip($btnCompat,    'Check whether this head unit matches a tested one and show a report you can send. Changes nothing.')
$tip.SetToolTip($btnFind,      'Read the serial from a phone plugged into THIS laptop (USB debugging on) and fill it in above.')
$tip.SetToolTip($btnDevices,   'See the phones and devices the car has seen, and give them friendly names. (Soon: choose the main phone here too.)')
$tip.SetToolTip($btnBuild,     'Build Hackura from this car''s own files (Tester Kit), then stage it so Install / Update can use it.')
$tip.SetToolTip($txtPhone,     'Your main phone''s USB serial. Hackura only takes over Android Auto for this phone. Leave empty to choose it on the car after installing.')
$tip.SetToolTip($chkLogs,      'Before uninstalling, copy Hackura''s car logs to this laptop so you keep them.')
$tip.SetToolTip($chkStock,     'Also clear Honda''s "Non authorized" warning history. Only tick this if you will NOT reinstall Hackura (e.g. before selling the car).')

function Add-LogLine([string]$Level, [string]$Text) {
    $c = @{ INFO = [Drawing.Color]::Black; STEP = [Drawing.Color]::SteelBlue; OK = [Drawing.Color]::ForestGreen; WARN = [Drawing.Color]::DarkOrange; ERROR = [Drawing.Color]::Firebrick; DONE = [Drawing.Color]::ForestGreen }[$Level]
    $prefix = @{ INFO = '   '; STEP = '>  '; OK = 'OK '; WARN = '!  '; ERROR = 'X  '; DONE = '** ' }[$Level]
    $log.SelectionStart = $log.TextLength; $log.SelectionLength = 0
    $log.SelectionColor = $c
    if ($Level -eq 'DONE' -or $Level -eq 'ERROR') { $log.SelectionFont = New-Object Drawing.Font('Consolas', 9.5, [Drawing.FontStyle]::Bold) } else { $log.SelectionFont = $log.Font }
    $log.AppendText($prefix + $Text + "`r`n")
    $log.ScrollToCaret()
}
function Set-Rows($s) {
    if (-not $s) { return }
    if (-not $s.Connected) {
        $rows.conn.Text = 'Not connected (Diagnostics USB menu > ADB mode, then the laptop cable)'; $rows.conn.ForeColor = [Drawing.Color]::DarkOrange
        foreach ($k in 'app', 'auto', 'wifi') { $rows[$k].Text = '-'; $rows[$k].ForeColor = [Drawing.Color]::Black }
        return
    }
    $rows.conn.Text = 'Connected: Honda head unit ' + $s.SerialShown; $rows.conn.ForeColor = [Drawing.Color]::ForestGreen
    $rows.app.Text = $(if ($s.Installed) { $s.Label + ' installed' + $(if ($s.WirelessRunning) { ', wireless AA running' } else { '' }) } else { 'Not installed' })
    $rows.app.ForeColor = [Drawing.Color]::Black
    $rows.auto.Text = $(if (-not $s.Installed) { '-' } elseif ($s.Granted -and $s.A11y) { 'On' } elseif ($s.Granted) { 'On after the next car start' } else { 'Off' })
    $rows.wifi.Text = $(if ($s.ScanChanged.Count) { "Scans slowed by Hackura ($($s.ScanChanged.Count) of 3), normal while wireless AA runs" } else { 'Normal' }) + $(if ($s.Leftovers.Count) { "; $($s.Leftovers.Count) old test folder(s)" } else { '' })
}
$rows.pkg.Text = $(if ($Rdx.Build) { "Hackura $($Rdx.Build.label) (" + $Rdx.Build.sha256.Substring(0, 8) + ')' } elseif ($Rdx.BuildCfg) { 'No Hackura built yet - click Build from car.' } else { 'No app staged.' })
if (-not $Rdx.Build) { $btnInstall.Enabled = $false }

function Set-Busy([bool]$b) {
    foreach ($c in @($btnCheck, $btnInstall, $btnUninstall, $btnLogs, $btnFind, $btnCompat, $btnDevices, $btnBuild, $txtPhone, $chkLogs, $chkStock)) { $c.Enabled = -not $b }
    if (-not $Rdx.Build) { $btnInstall.Enabled = $false } # check-only copy (no app folder)
    $bar.Visible = $b
}
function Start-Work([string]$Op) {
    if ($sync.Busy) { return }
    $sync.Busy = $true
    $sync.Phone = $txtPhone.Text
    $sync.CopyLogs = $chkLogs.Checked
    $sync.Stock = $chkStock.Checked
    Set-Busy $true
    $rs = [runspacefactory]::CreateRunspace()
    $rs.ApartmentState = 'STA'
    $rs.Open()
    $ps = [powershell]::Create()
    $ps.Runspace = $rs
    $null = $ps.AddScript({
        param($ScriptPath, $Op, $sync, $AdbPathArg, $AdbPrefixArg)
        try { # everything inside: the window must always become usable again (CODEX-INSTALLER F7)
        . $ScriptPath -EngineOnly -AdbPath $AdbPathArg -AdbPrefix $AdbPrefixArg
        $Rdx.Sync = $sync
        try { Start-Log } catch { }
        try {
            switch ($Op) {
                'Check'     { Show-CarState (Get-CarState); Test-InstallerUpdate }
                'Build'     { Invoke-BuildFromCar }
                'Install'   { Invoke-Install ([string]$sync.Phone) }
                'Uninstall' { Invoke-Uninstall ([bool]$sync.CopyLogs) ([bool]$sync.Stock) }
                'SaveLogs'  { Assert-Car; $null = Save-CarLogs }
                'Compat'    { Show-CarCompat (Get-CarCompat) }
                'Devices'   { $l = @(Get-CarDevices); Show-CarDevices $l; $sync.Devices = $l }
                'Rename'    { foreach ($x in @($sync.Renames)) { Set-CarDeviceName ([string]$x.Serial) ([string]$x.Name) }; $sync.Renames = $null }
                'SetMain'   { Set-CarMainPhone ([string]$sync.DeviceSerial); $sync.DeviceSerial = $null; $sync.Devices = @(Get-CarDevices) }
                'Forget'    { Remove-CarDevice ([string]$sync.DeviceSerial); $sync.DeviceSerial = $null; $sync.Devices = @(Get-CarDevices) }
                'FindPhone' {
                    $p = Find-Phone
                    if ($p) { $sync.Found = $p; Say OK ('Phone found (' + (Hide-Serial $p) + '). Its serial is filled in.') }
                    else { Say WARN 'No phone found. Plug it into the laptop, turn on USB debugging, and allow this computer on the phone.' }
                }
            }
        } catch { Say ERROR $_.Exception.Message }
        try { $st = Get-CarState; $st | Add-Member SerialShown (Hide-Serial $Rdx.Serial); $sync.State = $st } catch { }
        if ($Rdx.LogFile) { Say INFO ('Details saved in ' + $Rdx.LogFile) }
        } catch { $sync.Queue.Enqueue(@('ERROR', $_.Exception.Message)) }
        finally { $sync.Busy = $false }
    }).AddArgument($PSCommandPath).AddArgument($Op).AddArgument($sync).AddArgument($AdbPath).AddArgument($AdbPrefix)
    $ui.Ps = $ps
    $ui.Handle = $ps.BeginInvoke()
}

# Phone & devices window: names are edited here and saved on the car by the 'Rename' step.
function Show-DevicesWindow($list) {
    if (-not @($list).Count) { return }
    if ($env:HACKURA_GUI_SMOKE_OP) { Add-LogLine 'INFO' ('[test] devices window: ' + @($list).Count + ' device(s)'); return }
    $dlg = New-Object Windows.Forms.Form
    $dlg.Text = 'Phone & devices'; $dlg.Font = $font; $dlg.StartPosition = 'CenterParent'
    $dlg.ClientSize = New-Object Drawing.Size(880, 340); $dlg.MinimizeBox = $false; $dlg.MaximizeBox = $false
    $note = New-Object Windows.Forms.Label
    $note.Text = 'Name a device by typing in its row, then Save names (the car shows these names too). Use Make main phone to switch which phone Hackura takes over for, or Remove to forget a device. The main phone can''t be removed - make another phone the main phone first.'
    $note.Location = New-Object Drawing.Point(12, 8); $note.Size = New-Object Drawing.Size(856, 44)
    $grid = New-Object Windows.Forms.DataGridView
    $grid.Location = New-Object Drawing.Point(12, 56); $grid.Size = New-Object Drawing.Size(856, 218)
    $grid.AllowUserToAddRows = $false; $grid.AllowUserToDeleteRows = $false; $grid.RowHeadersVisible = $false; $grid.AutoSizeColumnsMode = 'Fill'
    foreach ($c in @(@('Name', 'Your name for it', $false), @('Model', 'Phone model', $true), @('Serial', 'Serial', $true), @('Role', 'Role', $true), @('Seen', 'Last plugged in', $true))) {
        $col = New-Object Windows.Forms.DataGridViewTextBoxColumn; $col.Name = $c[0]; $col.HeaderText = $c[1]; $col.ReadOnly = $c[2]; [void]$grid.Columns.Add($col)
    }
    $mainCol = New-Object Windows.Forms.DataGridViewButtonColumn; $mainCol.Name = 'MainBtn'; $mainCol.HeaderText = ''; $mainCol.Text = 'Make main phone'; $mainCol.UseColumnTextForButtonValue = $true; [void]$grid.Columns.Add($mainCol)
    $remCol = New-Object Windows.Forms.DataGridViewButtonColumn; $remCol.Name = 'RemoveBtn'; $remCol.HeaderText = ''; $remCol.Text = 'Remove'; $remCol.UseColumnTextForButtonValue = $true; [void]$grid.Columns.Add($remCol)
    $grid.Columns['Name'].MaxInputLength = 30
    $grid.Columns['MainBtn'].AutoSizeMode = 'None'; $grid.Columns['MainBtn'].Width = 140
    $grid.Columns['RemoveBtn'].AutoSizeMode = 'None'; $grid.Columns['RemoveBtn'].Width = 90
    foreach ($d in $list) {
        [void]$grid.Rows.Add([string]$d.Name, [string]$d.Product, (Hide-Serial $d.Serial), $(if ($d.Main) { 'Main phone' } else { '' }), $(if ($d.Newest) { 'Most recent' } else { '' }))
    }
    # Make main phone / Remove per row. Carries the chosen action on the dialog's Tag; the action runs after the window closes.
    $grid.Add_CellContentClick({ param($s, $e)
        if ($e.RowIndex -lt 0 -or $e.ColumnIndex -lt 0) { return }
        $cn = $grid.Columns[$e.ColumnIndex].Name
        if ($cn -ne 'MainBtn' -and $cn -ne 'RemoveBtn') { return }
        $dev = $list[$e.RowIndex]
        $shown = $(if ($dev.Name) { $dev.Name } elseif ($dev.Product) { $dev.Product } else { 'this device' })
        if ($cn -eq 'MainBtn') {
            if ($dev.Main) { [void][Windows.Forms.MessageBox]::Show($dlg, 'That is already the main phone.', 'Phone & devices'); return }
            if ([Windows.Forms.MessageBox]::Show($dlg, "Make `"$shown`" the main phone?`n`nHackura will restart to apply it.", 'Make main phone', 'OKCancel', 'Question') -ne [Windows.Forms.DialogResult]::OK) { return }
            $dlg.Tag = @{ Op = 'SetMain'; Serial = [string]$dev.Serial }; $dlg.Close()
        } else {
            if ($dev.Main) { [void][Windows.Forms.MessageBox]::Show($dlg, 'The main phone can''t be removed. Make another phone the main phone first.', 'Remove device'); return }
            if ([Windows.Forms.MessageBox]::Show($dlg, "Remove `"$shown`"?`n`nHackura will forget it - its name, its history and its allowed-phone entry. It comes back only if it's plugged into the car again.", 'Remove device', 'OKCancel', 'Warning') -ne [Windows.Forms.DialogResult]::OK) { return }
            $dlg.Tag = @{ Op = 'Forget'; Serial = [string]$dev.Serial }; $dlg.Close()
        }
    })
    $save = New-Object Windows.Forms.Button; $save.Text = 'Save names to the car'; $save.Location = New-Object Drawing.Point(576, 290); $save.Size = New-Object Drawing.Size(190, 34); $save.DialogResult = 'OK'
    $cancel = New-Object Windows.Forms.Button; $cancel.Text = 'Close'; $cancel.Location = New-Object Drawing.Point(776, 290); $cancel.Size = New-Object Drawing.Size(90, 34); $cancel.DialogResult = 'Cancel'
    $dlg.Controls.AddRange(@($note, $grid, $save, $cancel)); $dlg.AcceptButton = $save; $dlg.CancelButton = $cancel
    # Open with the first Name cell active and in edit mode, so the blinking caret shows you can type a name right there.
    $dlg.Add_Shown({ try { $grid.Focus(); $grid.CurrentCell = $grid.Rows[0].Cells['Name']; $grid.BeginEdit($true) } catch { } })
    $timer.Stop()
    try { $res = $dlg.ShowDialog($form) } finally { $timer.Start() }
    if ($dlg.Tag) { $op = $dlg.Tag; $sync.DeviceSerial = [string]$op.Serial; Start-Work $op.Op; return }
    if ($res -ne [Windows.Forms.DialogResult]::OK) { return }
    $changes = New-Object System.Collections.ArrayList
    for ($i = 0; $i -lt @($list).Count; $i++) {
        $new = ([string]$grid.Rows[$i].Cells['Name'].Value).Trim()
        if ($new -ne [string]$list[$i].Name) {
            if ($new.Length -gt 30 -or $new -notmatch '^[A-Za-z0-9 ._()-]*$') { Add-LogLine 'WARN' ("Name not saved (letters, digits, spaces and . _ - ( ) only): " + $new); continue }
            [void]$changes.Add([pscustomobject]@{ Serial = [string]$list[$i].Serial; Name = $new })
        }
    }
    if (-not $changes.Count) { Add-LogLine 'INFO' 'No names changed.'; return }
    $sync.Renames = @($changes)
    Start-Work 'Rename'
}

$timer = New-Object Windows.Forms.Timer
$timer.Interval = 150
$timer.Add_Tick({
    $item = $null
    while ($sync.Queue.TryDequeue([ref]$item)) { Add-LogLine $item[0] $item[1] }
    # Prompts are numbered: answer each number once, never wait on the worker (CODEX-INSTALLER F7).
    $pid_ = [int]$sync.PromptId
    if ($pid_ -gt [int]$sync.AnswerId -and -not $ui.PromptOpen -and $sync.Prompt) {
        $ui.PromptOpen = $true
        $timer.Stop()
        try {
            if ($env:HACKURA_GUI_SMOKE_OP) { $r = [Windows.Forms.DialogResult]::OK; Add-LogLine 'INFO' ('[test answered OK] ' + ([string]$sync.Prompt -split "`n")[0]) }
            else { $r = [Windows.Forms.MessageBox]::Show($form, [string]$sync.Prompt, 'Hackura Installer', 'OKCancel', 'Information') }
            $sync.Answer = ($r -eq [Windows.Forms.DialogResult]::OK)
            $sync.AnswerId = $pid_
        } finally { $ui.PromptOpen = $false; $timer.Start() }
    }
    if ($ui.Handle -and -not $sync.Busy -and $ui.Handle.IsCompleted) {
        try { $ui.Ps.EndInvoke($ui.Handle) } catch { Add-LogLine 'ERROR' $_.Exception.Message }
        $ui.Ps.Runspace.Dispose(); $ui.Ps.Dispose(); $ui.Ps = $null; $ui.Handle = $null
        while ($sync.Queue.TryDequeue([ref]$item)) { Add-LogLine $item[0] $item[1] }
        Set-Rows $sync.State
        if ($sync.Found) { $txtPhone.Text = $sync.Found; $sync.Found = $null }
        # A build may have just staged an app; pick it up so Install / Update becomes available.
        $b = Read-JsonFile (Join-Path $Rdx.Here 'app\build.json')
        if ($b) { $Rdx.Build = $b; $rows.pkg.Text = "Hackura $($b.label) (" + $b.sha256.Substring(0, 8) + ')' }
        Set-Busy $false
        # After the first check, put the blinking caret in the phone box so it's clear you can type there.
        if (-not $ui.DidFocus -and $txtPhone.Enabled) { $ui.DidFocus = $true; $txtPhone.Focus(); $txtPhone.Select($txtPhone.TextLength, 0) }
        if ($null -ne $sync.Devices) { $d = $sync.Devices; $sync.Devices = $null; Show-DevicesWindow $d }
    }
})
$btnCheck.Add_Click({ Start-Work 'Check' })
$btnBuild.Add_Click({ Start-Work 'Build' })
$btnInstall.Add_Click({ Start-Work 'Install' })
$btnUninstall.Add_Click({ Start-Work 'Uninstall' })
$btnLogs.Add_Click({ Start-Work 'SaveLogs' })
$btnFind.Add_Click({ Start-Work 'FindPhone' })
$btnCompat.Add_Click({ Start-Work 'Compat' })
$btnDevices.Add_Click({ Start-Work 'Devices' })
$form.Add_Shown({ $timer.Start(); Start-Work 'Check' })
$form.Add_FormClosing({ param($s, $e) if ($sync.Busy) { $e.Cancel = $true; [Windows.Forms.MessageBox]::Show($form, 'Please wait until the current step finishes.', 'Hackura Installer') | Out-Null } })
if ($env:HACKURA_GUI_SMOKE) {
    # Offline test hook (tests\Test-Installer.ps1): wait for the first Check, optionally run one more action
    # (HACKURA_GUI_SMOKE_OP, prompts answered OK), save what the window shows, close.
    $ui.SmokeStarted = $false
    $ui.SmokeOp = $env:HACKURA_GUI_SMOKE_OP
    $smoke = New-Object Windows.Forms.Timer
    $smoke.Interval = 300
    $smoke.Add_Tick({
        if ($ui.Handle) { $ui.SmokeStarted = $true; return }
        if ($ui.SmokeStarted -and -not $sync.Busy -and $ui.SmokeOp) { $op = $ui.SmokeOp; $ui.SmokeOp = $null; $ui.SmokeStarted = $false; Start-Work $op; return }
        if ($ui.SmokeStarted -and -not $sync.Busy) {
            Set-Content -LiteralPath $env:HACKURA_GUI_SMOKE -Value ($log.Text + "`nROWS app=" + $rows.app.Text + ' | conn=' + $rows.conn.Text + ' | wifi=' + $rows.wifi.Text)
            $smoke.Stop(); $form.Close()
        }
    })
    $form.Add_Shown({ $smoke.Start() })
}
$form.Add_FormClosed({ if (-not $AdbPath) { try { $null = & $Rdx.Adb kill-server 2>&1 } catch { } } }) # laptop only: frees the folder
try { [void]$form.ShowDialog() }
catch {
    [Windows.Forms.MessageBox]::Show("Hackura Installer stopped: $($_.Exception.Message)", 'Hackura Installer') | Out-Null
}
