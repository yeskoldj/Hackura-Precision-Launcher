# Hackura Precision Edition (0.9-T400-mirror64 + Hackura Launcher v5.6.39) - Windows PowerShell CLI Installer
# Supported vehicles: Acura RDX (2019-2021) & Acura TLX (2021-2023)
# Core Hackura by bustinjon: https://github.com/bustinjon/RDX-ReverseEngineering-public
# Precision Launcher, Hackura Launcher & Windows CLI by: Yeremi Rosa (@yeskoldj)
# Works on Windows PowerShell 5.1 (built into Windows) and PowerShell 7+. Pure CLI, no GUI.
# ASCII-only file so Windows PowerShell 5.1 parses cleanly without a BOM.
param(
    [Parameter(Position = 0)]
    [string]$Command = '',
    [switch]$AllowUntested,
    [string]$AdbPath = '',
    [int]$AuthTimeoutSec = 120,
    [switch]$EngineOnly
)

$ErrorActionPreference = 'Stop'

$RootDir = $PSScriptRoot
$RdxKit = Join-Path $RootDir 'rdx-kit'
$VehicleInstaller = Join-Path $RdxKit 'installer\Hackura-Installer.ps1'
$PhoneDir = Join-Path $RootDir 'phone-app'
$PhoneApk = Join-Path $PhoneDir 'HackuraLauncher.apk'
$PhonePkg = 'com.ysk.hackuracast'
$LogDir = Join-Path $RdxKit 'installer\logs'
$script:SessionLogFile = $null
$script:IsUnixHost = ($env:OS -ne 'Windows_NT') -and ($PSVersionTable.PSEdition -eq 'Core') -and ($IsLinux -or $IsMacOS)
$script:AuthTimeoutSec = $AuthTimeoutSec
$script:AuthPollMs = 1000
if ($env:HACKURA_ADB_AUTH_TIMEOUT_SEC -match '^\d+$') { $script:AuthTimeoutSec = [int]$env:HACKURA_ADB_AUTH_TIMEOUT_SEC }
if ($env:HACKURA_ADB_POLL_MS -match '^\d+$') { $script:AuthPollMs = [Math]::Max(10, [int]$env:HACKURA_ADB_POLL_MS) }

# ---------------------------------------------------------------- logging & clean UX helpers
function Get-InstallLogPath {
    if ($script:SessionLogFile) { return $script:SessionLogFile }
    try {
        if (-not (Test-Path -LiteralPath $LogDir)) {
            New-Item -ItemType Directory -Path $LogDir -Force | Out-Null
        }
        $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
        $script:SessionLogFile = Join-Path $LogDir ("install-$stamp.log")
    } catch {
        $script:SessionLogFile = ''
    }
    return $script:SessionLogFile
}

function Write-InstallLog {
    param([string]$Line)
    $path = Get-InstallLogPath
    if (-not $path) { return }
    try {
        $ts = Get-Date -Format 'yyyy-MM-dd HH:mm:ss'
        Add-Content -LiteralPath $path -Value ("[$ts] $Line") -Encoding UTF8 -ErrorAction SilentlyContinue
    } catch { }
}

function Write-Status {
    param(
        [Parameter(Mandatory = $true)]
        [ValidateSet('OK', 'STEP', 'WAITING', 'WARN', 'ERROR', 'INFO')]
        [string]$Tag,
        [Parameter(Mandatory = $true)]
        [string]$Message
    )
    $color = switch ($Tag) {
        'OK'      { 'Green' }
        'STEP'    { 'Cyan' }
        'WAITING' { 'Yellow' }
        'WARN'    { 'Yellow' }
        'ERROR'   { 'Red' }
        default   { 'Gray' }
    }
    $formatted = "[$Tag] $Message"
    Write-InstallLog $formatted
    Write-Host $formatted -ForegroundColor $color
}

function Format-MaskedSerial {
    param([string]$Serial)
    if (-not $Serial) { return 'unknown' }
    if ($Serial.Length -le 4) { return "...$Serial" }
    return '...' + $Serial.Substring($Serial.Length - 4)
}

# ---------------------------------------------------------------- robust native process runner (PS 5.1 + PS 7+)
function ConvertTo-WinArg {
    param([AllowEmptyString()][string]$Value)
    if ($null -eq $Value -or $Value -eq '') { return '""' }
    if ($Value -notmatch '[\s"&|<>()^;,=]') { return $Value }
    $sb = New-Object System.Text.StringBuilder
    [void]$sb.Append('"')
    $bs = 0
    foreach ($ch in $Value.ToCharArray()) {
        if ($ch -eq [char]'\') { $bs++; continue }
        if ($ch -eq [char]'"') {
            [void]$sb.Append(('\' * ($bs * 2 + 1)) + '"')
            $bs = 0
            continue
        }
        if ($bs -gt 0) {
            [void]$sb.Append('\' * $bs)
            $bs = 0
        }
        [void]$sb.Append($ch)
    }
    if ($bs -gt 0) { [void]$sb.Append('\' * ($bs * 2)) }
    [void]$sb.Append('"')
    return $sb.ToString()
}

function Invoke-NativeCommand {
    param(
        [Parameter(Mandatory = $true)][string]$FilePath,
        [string[]]$Arguments = @(),
        [int]$TimeoutSec = 120,
        [string]$WorkingDirectory = ''
    )
    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $FilePath
    if ($WorkingDirectory) { $psi.WorkingDirectory = $WorkingDirectory }
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $true
    $psi.RedirectStandardOutput = $true
    $psi.RedirectStandardError = $true

    if ($script:IsUnixHost) {
        foreach ($a in @($Arguments)) { [void]$psi.ArgumentList.Add([string]$a) }
    } else {
        $escaped = @()
        foreach ($a in @($Arguments)) { $escaped += (ConvertTo-WinArg ([string]$a)) }
        $psi.Arguments = ($escaped -join ' ')
    }

    $argSummary = (@($Arguments) | ForEach-Object { [string]$_ }) -join ' '
    Write-InstallLog ("EXEC: $FilePath $argSummary")

    $proc = $null
    try {
        $proc = [System.Diagnostics.Process]::Start($psi)
    } catch {
        $errMsg = $_.Exception.Message
        Write-InstallLog ("EXEC_START_ERROR: $errMsg")
        return [pscustomobject]@{
            ExitCode   = -1
            StdOut     = ''
            StdErr     = $errMsg
            Combined   = $errMsg
            TimedOut   = $false
            StartError = $errMsg
        }
    }

    try {
        $outTask = $proc.StandardOutput.ReadToEndAsync()
        $errTask = $proc.StandardError.ReadToEndAsync()
        $finished = $proc.WaitForExit($TimeoutSec * 1000)
        if (-not $finished) {
            try { $proc.Kill() } catch { }
            Write-InstallLog ("EXEC_TIMEOUT after ${TimeoutSec}s: $FilePath")
            return [pscustomobject]@{
                ExitCode   = -2
                StdOut     = ''
                StdErr     = "Command timed out after $TimeoutSec seconds."
                Combined   = "Command timed out after $TimeoutSec seconds."
                TimedOut   = $true
                StartError = ''
            }
        }
        $proc.WaitForExit()
        $stdout = if ($outTask.Result) { $outTask.Result } else { '' }
        $stderr = if ($errTask.Result) { $errTask.Result } else { '' }
        $combined = (($stdout.TrimEnd(), $stderr.TrimEnd()) | Where-Object { $_ -ne '' }) -join "`n"
        Write-InstallLog ("EXEC_RC=$($proc.ExitCode) stdout_len=$($stdout.Length) stderr_len=$($stderr.Length)")
        if ($stderr.Trim()) {
            Write-InstallLog ("  STDERR: " + (($stderr.Trim() -split "`r?`n") -join ' | '))
        }
        if ($proc.ExitCode -ne 0 -and $stdout.Trim()) {
            Write-InstallLog ("  STDOUT: " + (($stdout.Trim() -split "`r?`n") -join ' | '))
        }
        return [pscustomobject]@{
            ExitCode   = $proc.ExitCode
            StdOut     = $stdout
            StdErr     = $stderr
            Combined   = $combined
            TimedOut   = $false
            StartError = ''
        }
    } finally {
        if ($proc) { try { $proc.Dispose() } catch { } }
    }
}

function Invoke-AdbTool {
    param(
        [Parameter(Mandatory = $true)][string]$Adb,
        [Parameter(Mandatory = $true)][string[]]$Arguments,
        [int]$TimeoutSec = 30
    )
    return Invoke-NativeCommand -FilePath $Adb -Arguments $Arguments -TimeoutSec $TimeoutSec
}

function Test-AdbDaemonIssue {
    param($Result)
    if ($null -eq $Result) { return $true }
    if ($Result.TimedOut -or $Result.StartError) { return $true }
    # A one-time "adb server version (X) doesn't match this client (Y); killing..." that self-healed with
    # exit code 0 and succeeded ("daemon started successfully" or "List of devices attached") is NOT a failure.
    if ($Result.ExitCode -eq 0 -and ($Result.Combined -match '(?i)daemon started successfully|List of devices attached')) {
        return $false
    }
    if ($Result.Combined -match '(?i)cannot connect to daemon|failed to start daemon|protocol fault|adb server version|could not read ok from ADB Server|daemon still not running') {
        return $true
    }
    return $false
}

function Ensure-AdbServer {
    param(
        [Parameter(Mandatory = $true)][string]$Adb,
        [switch]$ForceRestart
    )
    if ($ForceRestart) {
        Write-InstallLog 'ADB force-restart requested (kill-server -> start-server).'
        $null = Invoke-AdbTool -Adb $Adb -Arguments @('kill-server') -TimeoutSec 15
        Start-Sleep -Milliseconds 600
    }

    $r = Invoke-AdbTool -Adb $Adb -Arguments @('start-server') -TimeoutSec 25
    if ($r.ExitCode -eq 0 -and -not (Test-AdbDaemonIssue $r)) {
        return [pscustomobject]@{ Ok = $true; Detail = '' }
    }

    # Recover automatically once via kill-server -> start-server.
    Write-InstallLog ("ADB start-server failed or reported daemon issue (rc=$($r.ExitCode)); attempting automatic restart.")
    $null = Invoke-AdbTool -Adb $Adb -Arguments @('kill-server') -TimeoutSec 15
    Start-Sleep -Milliseconds 800
    $r2 = Invoke-AdbTool -Adb $Adb -Arguments @('start-server') -TimeoutSec 25
    if ($r2.ExitCode -eq 0 -and -not (Test-AdbDaemonIssue $r2)) {
        return [pscustomobject]@{ Ok = $true; Detail = 'recovered' }
    }
    $detail = if ($r2.Combined) { $r2.Combined.Trim() } else { "exit code $($r2.ExitCode)" }
    return [pscustomobject]@{ Ok = $false; Detail = $detail }
}

# ---------------------------------------------------------------- tool discovery
function Find-Adb {
    if ($AdbPath) {
        if (Test-Path -LiteralPath $AdbPath) { return $AdbPath }
        return $AdbPath
    }
    $exeName = if ($script:IsUnixHost) { 'adb' } else { 'adb.exe' }
    $homeDir = if ($env:USERPROFILE) { $env:USERPROFILE } elseif ($env:HOME) { $env:HOME } else { '' }
    $candidates = @(
        (Join-Path $RdxKit "installer\adb\$exeName"),
        (Join-Path $RdxKit "prereqs\android-sdk\platform-tools\$exeName")
    )
    if ($homeDir) {
        $candidates += (Join-Path $homeDir "HackuraKit-T400\prereqs\android-sdk\platform-tools\$exeName")
    }
    foreach ($c in $candidates) {
        if ($c -and (Test-Path -LiteralPath $c)) { return $c }
    }
    $cmd = Get-Command adb -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    return ''
}

function Find-Jdk17 {
    $javacName = if ($script:IsUnixHost) { 'javac' } else { 'javac.exe' }
    $homeDir = if ($env:USERPROFILE) { $env:USERPROFILE } elseif ($env:HOME) { $env:HOME } else { '' }
    $candidates = @(
        (Join-Path $RdxKit 'prereqs\jdk17'),
        $env:JAVA_HOME
    )
    if ($homeDir) {
        $candidates += (Join-Path $homeDir 'HackuraKit-T400\prereqs\jdk17')
    }
    foreach ($c in $candidates) {
        if (-not $c) { continue }
        $javac = Join-Path $c "bin\$javacName"
        if (Test-Path -LiteralPath $javac) {
            $r = Invoke-NativeCommand -FilePath $javac -Arguments @('-version') -TimeoutSec 15
            if ($r.Combined -match 'javac\s+17(\.|\s|$)') { return $c }
        }
    }
    return ''
}

function Find-AndroidSdk {
    $aaptName = if ($script:IsUnixHost) { 'aapt' } else { 'aapt.exe' }
    $homeDir = if ($env:USERPROFILE) { $env:USERPROFILE } elseif ($env:HOME) { $env:HOME } else { '' }
    $candidates = @(
        (Join-Path $RdxKit 'prereqs\android-sdk'),
        $env:ANDROID_HOME,
        $env:ANDROID_SDK_ROOT
    )
    if ($env:LOCALAPPDATA) {
        $candidates += (Join-Path $env:LOCALAPPDATA 'Android\Sdk')
    }
    if ($homeDir) {
        $candidates += (Join-Path $homeDir 'HackuraKit-T400\prereqs\android-sdk')
    }
    foreach ($c in $candidates) {
        if (-not $c) { continue }
        $aapt = Join-Path $c "build-tools\32.0.0\$aaptName"
        $jar = Join-Path $c 'platforms\android-33\android.jar'
        if ((Test-Path -LiteralPath $aapt) -and (Test-Path -LiteralPath $jar)) { return $c }
    }
    return ''
}

# ---------------------------------------------------------------- vehicle stage helpers
function Invoke-VehicleAction {
    param(
        [Parameter(Mandatory = $true)][string]$Action,
        [switch]$PassAllowUntested
    )
    if (-not (Test-Path -LiteralPath $VehicleInstaller)) {
        Write-Status -Tag 'ERROR' -Message "Vehicle installer script not found: $VehicleInstaller"
        return 1
    }
    $adb = Find-Adb
    $invokeArgs = @{ Action = $Action; AuthTimeoutSec = $script:AuthTimeoutSec }
    if ($adb) { $invokeArgs['AdbPath'] = $adb }
    if ($PassAllowUntested -and $AllowUntested) { $invokeArgs['AllowUntested'] = $true }
    try {
        & $VehicleInstaller @invokeArgs
        return $(if ($null -eq $LASTEXITCODE) { 0 } else { [int]$LASTEXITCODE })
    } catch {
        Write-Status -Tag 'ERROR' -Message ("Vehicle action '$Action' failed: " + $_.Exception.Message)
        return 1
    }
}

function Invoke-VehicleStepCaptured {
    param(
        [Parameter(Mandatory = $true)][string]$Action,
        [switch]$PassAllowUntested
    )
    $adb = Find-Adb
    $psExe = (Get-Process -Id $PID).Path
    $argList = @('-NoLogo', '-NoProfile')
    if (-not $script:IsUnixHost) {
        $argList += @('-ExecutionPolicy', 'Bypass')
    }
    $argList += @('-File', $VehicleInstaller, '-Action', $Action, '-AuthTimeoutSec', [string]$script:AuthTimeoutSec)
    if ($adb) { $argList += @('-AdbPath', $adb) }
    if ($PassAllowUntested -and $AllowUntested) { $argList += '-AllowUntested' }

    $r = Invoke-NativeCommand -FilePath $psExe -Arguments $argList -TimeoutSec 600
    if ($r.StdOut) {
        foreach ($line in ($r.StdOut -split "`r?`n")) {
            if ($line -ne '') { Write-Host $line }
        }
    }
    if ($r.ExitCode -ne 0 -and $r.StdErr.Trim()) {
        $cleanErr = ($r.StdErr.Trim() -split "`r?`n" | Select-Object -First 3) -join ' '
        Write-InstallLog ("Vehicle step '$Action' stderr: " + $r.StdErr.Trim())
        if ($r.StdOut -notmatch [regex]::Escape($cleanErr.Substring(0, [Math]::Min(24, $cleanErr.Length)))) {
            Write-Status -Tag 'WARN' -Message $cleanErr
        }
    }
    return [pscustomobject]@{
        ExitCode = $r.ExitCode
        Output   = $r.Combined
        StdOut   = $r.StdOut
        StdErr   = $r.StdErr
    }
}

function Invoke-VehicleStepInteractive {
    param(
        [Parameter(Mandatory = $true)][string]$Action,
        [switch]$PassAllowUntested
    )
    $adb = Find-Adb
    $psExe = (Get-Process -Id $PID).Path
    $argList = @('-NoLogo', '-NoProfile')
    if (-not $script:IsUnixHost) {
        $argList += @('-ExecutionPolicy', 'Bypass')
    }
    $argList += @('-File', $VehicleInstaller, '-Action', $Action, '-AuthTimeoutSec', [string]$script:AuthTimeoutSec)
    if ($adb) { $argList += @('-AdbPath', $adb) }
    if ($PassAllowUntested -and $AllowUntested) { $argList += '-AllowUntested' }

    $beforeSet = @{}
    if (Test-Path -LiteralPath $LogDir) {
        foreach ($f in @(Get-ChildItem -LiteralPath $LogDir -Filter 'installer-*.txt' -ErrorAction SilentlyContinue)) {
            $beforeSet[$f.FullName] = "$($f.LastWriteTimeUtc.Ticks):$($f.Length)"
        }
    }

    $psi = New-Object System.Diagnostics.ProcessStartInfo
    $psi.FileName = $psExe
    $psi.UseShellExecute = $false
    $psi.CreateNoWindow = $false
    $psi.RedirectStandardOutput = $false
    $psi.RedirectStandardError = $false
    $psi.RedirectStandardInput = $false

    if ($script:IsUnixHost) {
        foreach ($a in $argList) { [void]$psi.ArgumentList.Add([string]$a) }
    } else {
        $escaped = @()
        foreach ($a in $argList) { $escaped += (ConvertTo-WinArg ([string]$a)) }
        $psi.Arguments = ($escaped -join ' ')
    }

    Write-InstallLog ("EXEC_INTERACTIVE: $psExe -Action $Action")
    $proc = $null
    try {
        $proc = [System.Diagnostics.Process]::Start($psi)
        $proc.WaitForExit()
        $rc = $proc.ExitCode
    } catch {
        Write-InstallLog ("EXEC_INTERACTIVE_ERROR: " + $_.Exception.Message)
        return [pscustomobject]@{ ExitCode = -1; LogText = '' }
    } finally {
        if ($proc) { try { $proc.Dispose() } catch { } }
    }

    $logText = ''
    if (Test-Path -LiteralPath $LogDir) {
        $newLogs = @(Get-ChildItem -LiteralPath $LogDir -Filter 'installer-*.txt' -ErrorAction SilentlyContinue |
            Where-Object {
                $sig = "$($_.LastWriteTimeUtc.Ticks):$($_.Length)"
                (-not $beforeSet.ContainsKey($_.FullName)) -or ($beforeSet[$_.FullName] -ne $sig)
            } |
            Sort-Object LastWriteTimeUtc -Descending)
        if ($newLogs.Count -gt 0) {
            try { $logText = Get-Content -LiteralPath $newLogs[0].FullName -Raw -ErrorAction SilentlyContinue } catch { $logText = '' }
        }
    }
    Write-InstallLog ("EXEC_INTERACTIVE_RC=$rc action=$Action")
    return [pscustomobject]@{ ExitCode = $rc; LogText = $logText }
}

function Prompt-RecoveryChoice {
    param(
        [switch]$AllowSkip,
        [switch]$AllowRestartAdb,
        [string]$SkipLabel = 'Skip phone installation'
    )
    while ($true) {
        Write-Host ''
        Write-Host '  [R] Retry (without restarting ADB)'
        if ($AllowRestartAdb) { Write-Host '  [K] Restart ADB server (manual troubleshooting only)' }
        if ($AllowSkip) { Write-Host "  [S] $SkipLabel" }
        Write-Host '  [C] Cancel'
        Write-Host ''
        $opts = 'R'
        if ($AllowRestartAdb) { $opts += '/K' }
        if ($AllowSkip) { $opts += '/S' }
        $opts += '/C'
        $raw = Read-Host "Choose an option [$opts]"
        if ($null -eq $raw) { return 'cancel' }
        $ans = $raw.Trim().ToUpperInvariant()
        if ($ans -eq '' -or $ans -eq 'R' -or $ans -eq 'RETRY') { return 'retry' }
        if ($AllowRestartAdb -and ($ans -eq 'K' -or $ans -eq 'RESTART')) { return 'restart_adb' }
        if ($AllowSkip -and ($ans -eq 'S' -or $ans -eq 'SKIP')) { return 'skip' }
        if ($ans -eq 'C' -or $ans -eq 'CANCEL' -or $ans -eq 'Q' -or $ans -eq 'QUIT') { return 'cancel' }
        Write-Status -Tag 'WARN' -Message "Unrecognized option '$raw'. Please enter one of [$opts]."
    }
}

function Test-ConsoleCancelKey {
    try {
        if (-not [Console]::IsInputRedirected -and [Console]::KeyAvailable) {
            $k = [Console]::ReadKey($true)
            if ($k.Key -eq [ConsoleKey]::Escape -or $k.Key -eq [ConsoleKey]::C -or $k.Key -eq [ConsoleKey]::Q) { return $true }
        }
    } catch { }
    return $false
}

function Wait-AdbAuthorization {
    param(
        [Parameter(Mandatory = $true)][string]$Adb,
        [Parameter(Mandatory = $true)][ValidateSet('Vehicle', 'Phone')][string]$Target,
        [int]$TimeoutSec = -1,
        [int]$PollMs = -1,
        $InitialSnapshot = $null
    )
    if ($TimeoutSec -lt 0) { $TimeoutSec = $script:AuthTimeoutSec }
    if ($PollMs -lt 0) { $PollMs = $script:AuthPollMs }
    $simStep = 0
    if ($env:HACKURA_ADB_SIM_STEP_SEC -match '^\d+$') { $simStep = [int]$env:HACKURA_ADB_SIM_STEP_SEC }
    $simElapsed = 0
    $sw = [Diagnostics.Stopwatch]::StartNew()
    $announced = $false
    $disconnected = $false
    $lastShownRem = -1
    $pendingSnap = $InitialSnapshot

    while ($true) {
        # Poll strictly WITHOUT restarting ADB so the pending RSA prompt is never aborted.
        if ($null -ne $pendingSnap) {
            $snap = $pendingSnap
            $pendingSnap = $null
        } else {
            $snap = Get-AdbDeviceSnapshot -Adb $Adb -NoAutoRestart
        }
        $elapsed = if ($simStep -gt 0) { $simElapsed } else { [int][Math]::Floor($sw.Elapsed.TotalSeconds) }

        if ($snap.DaemonError) {
            return [pscustomobject]@{ Status = 'DaemonError'; Snapshot = $snap; ElapsedSec = $elapsed }
        }
        if ($Target -eq 'Vehicle') {
            if ($snap.Cars.Count -gt 1) {
                return [pscustomobject]@{ Status = 'MultiCar'; Snapshot = $snap; ElapsedSec = $elapsed }
            }
            if ($snap.Cars.Count -eq 1) {
                if ($announced) {
                    Write-Host ''
                    Write-Status -Tag 'OK' -Message ('Acura RSA authorization accepted (' + (Format-MaskedSerial $snap.Cars[0]) + '). Resuming automatically...')
                }
                return [pscustomobject]@{ Status = 'Authorized'; Snapshot = $snap; ElapsedSec = $elapsed }
            }
        } else {
            if ($snap.Phones.Count -eq 1) {
                if ($announced) {
                    Write-Host ''
                    Write-Status -Tag 'OK' -Message ('Phone USB debugging authorization accepted (' + $snap.Phones[0].MaskedSerial + '). Resuming automatically...')
                }
                return [pscustomobject]@{ Status = 'Authorized'; Snapshot = $snap; ElapsedSec = $elapsed }
            }
            if ($snap.Phones.Count -gt 1) {
                if ($announced) { Write-Host '' }
                return [pscustomobject]@{ Status = 'MultiPhone'; Snapshot = $snap; ElapsedSec = $elapsed }
            }
        }

        if (-not $announced) {
            $announced = $true
            $masked = if ($snap.Unauthorized.Count -gt 0) { ($snap.Unauthorized | ForEach-Object { Format-MaskedSerial $_ }) -join ', ' } else { 'USB device' }
            Write-Host ''
            if ($Target -eq 'Vehicle') {
                Write-Status -Tag 'WAITING' -Message "Acura head unit detected ($masked) - waiting for RSA authorization (up to ${TimeoutSec}s)."
                Write-Host '  1. Look at the Acura screen for the "Allow USB debugging?" RSA prompt.'
                Write-Host '  2. Check "Always allow from this computer" and tap "Allow".'
                Write-Host '  3. Do NOT unplug the cable or restart ADB while the prompt is open.'
                Write-Host '  Press [C] or Ctrl+C at any time to cancel.'
            } else {
                Write-Status -Tag 'WAITING' -Message "Android phone detected ($masked) - USB debugging is not authorized yet (waiting up to ${TimeoutSec}s)."
                Write-Host '  1. Unlock your phone screen.'
                Write-Host '  2. Check "Always allow from this computer" and tap "Allow".'
                Write-Host '  3. Do NOT unplug the cable while the prompt is open.'
                Write-Host '  Press [C] or Ctrl+C at any time to cancel.'
            }
        }

        $hasPending = ($snap.Unauthorized.Count -gt 0)
        if (-not $hasPending -and $snap.Offline.Count -gt 0) {
            if ($announced) { Write-Host '' }
            return [pscustomobject]@{ Status = 'Offline'; Snapshot = $snap; ElapsedSec = $elapsed }
        }
        if (-not $hasPending -and $snap.Offline.Count -eq 0 -and -not $disconnected) {
            $disconnected = $true
            Write-Status -Tag 'WARN' -Message 'USB device disconnected while waiting for authorization; watching for reconnection...'
        } elseif ($hasPending -and $disconnected) {
            $disconnected = $false
            Write-Status -Tag 'INFO' -Message 'USB device reconnected; waiting for RSA "Allow" confirmation...'
        }

        $rem = [Math]::Max(0, $TimeoutSec - $elapsed)
        if ($rem -le 0) {
            Write-Status -Tag 'WARN' -Message "Authorization wait timed out after ${TimeoutSec}s."
            return [pscustomobject]@{ Status = 'Timeout'; Snapshot = $snap; ElapsedSec = $elapsed }
        }
        if (Test-ConsoleCancelKey) {
            Write-Status -Tag 'INFO' -Message 'Authorization wait cancelled by user.'
            return [pscustomobject]@{ Status = 'Cancelled'; Snapshot = $snap; ElapsedSec = $elapsed }
        }

        if ($rem -ne $lastShownRem) {
            $lastShownRem = $rem
            $isTty = $false
            try { $isTty = -not [Console]::IsOutputRedirected } catch { }
            if ($isTty) {
                Write-Host ("`r  Waiting for RSA authorization... {0,3}s remaining (press C to cancel)   " -f $rem) -NoNewline -ForegroundColor Yellow
            } elseif ($rem -eq $TimeoutSec -or ($rem % 15 -eq 0) -or $rem -le 5) {
                Write-Status -Tag 'INFO' -Message "Waiting for RSA authorization... ${rem}s remaining (press C to cancel)"
            }
        }

        Start-Sleep -Milliseconds $PollMs
        if ($simStep -gt 0) { $simElapsed += $simStep }
    }
}

function Resolve-VehicleConnection {
    param([Parameter(Mandatory = $true)][string]$Adb)

    $offlineTried = $false
    while ($true) {
        $snap = Get-AdbDeviceSnapshot -Adb $Adb -NoAutoRestart

        if ($snap.DaemonError) {
            Write-Status -Tag 'WARN' -Message ("ADB daemon failure detected: " + $snap.DaemonError)
            Write-Status -Tag 'STEP' -Message 'Attempting automatic ADB daemon recovery (confirmed daemon failure)...'
            $srv = Ensure-AdbServer -Adb $Adb -ForceRestart
            if ($srv.Ok) {
                $snap = Get-AdbDeviceSnapshot -Adb $Adb -NoAutoRestart
            }
        }

        if ($snap.DaemonError) {
            Write-Status -Tag 'ERROR' -Message ("ADB daemon could not recover: " + $snap.DaemonError)
            Write-Host '  Close any other Android tools (Android Studio, scrcpy, Vysor) and retry.'
            $pick = Prompt-RecoveryChoice -AllowRestartAdb
            if ($pick -eq 'cancel') { return [pscustomobject]@{ Action = 'cancel'; Serial = '' } }
            if ($pick -eq 'restart_adb') { $null = Ensure-AdbServer -Adb $Adb -ForceRestart }
            else { $null = Ensure-AdbServer -Adb $Adb }
            $offlineTried = $false
            continue
        }

        if ($snap.Cars.Count -gt 1) {
            Write-Status -Tag 'ERROR' -Message 'More than one Honda/Acura head unit is connected. Connect only one vehicle and retry.'
            $pick = Prompt-RecoveryChoice -AllowRestartAdb
            if ($pick -eq 'cancel') { return [pscustomobject]@{ Action = 'cancel'; Serial = '' } }
            if ($pick -eq 'restart_adb') { $null = Ensure-AdbServer -Adb $Adb -ForceRestart }
            continue
        }

        if ($snap.Cars.Count -eq 1) {
            return [pscustomobject]@{ Action = 'connected'; Serial = $snap.Cars[0] }
        }

        if ($snap.Unauthorized.Count -gt 0) {
            $waitRes = Wait-AdbAuthorization -Adb $Adb -Target 'Vehicle' -InitialSnapshot $snap
            if ($waitRes.Status -eq 'Authorized') {
                return [pscustomobject]@{ Action = 'connected'; Serial = $waitRes.Snapshot.Cars[0] }
            }
            if ($waitRes.Status -eq 'MultiCar') {
                Write-Status -Tag 'ERROR' -Message 'More than one Honda/Acura head unit is connected. Connect only one vehicle.'
            } elseif ($waitRes.Status -eq 'Offline') {
                Write-Status -Tag 'STEP' -Message 'Device transitioned to offline; attempting gentle ADB reconnect...'
                $null = Invoke-AdbTool -Adb $Adb -Arguments @('reconnect', 'offline') -TimeoutSec 15
                Start-Sleep -Milliseconds 800
                continue
            } elseif ($waitRes.Status -eq 'DaemonError') {
                Write-Status -Tag 'WARN' -Message ('ADB daemon failed during authorization wait: ' + $waitRes.Snapshot.DaemonError)
                $null = Ensure-AdbServer -Adb $Adb -ForceRestart
                continue
            } elseif ($waitRes.Status -eq 'Cancelled') {
                return [pscustomobject]@{ Action = 'cancel'; Serial = '' }
            } else {
                Write-Status -Tag 'WAITING' -Message 'Acura head unit was not authorized within the wait window.'
                Write-Host '  Tap "Allow" on the Acura RSA prompt, then choose [R] Retry to keep waiting without resetting the prompt.'
                Write-Host '  Only choose [K] Restart ADB if the prompt disappeared and will not reappear.'
            }
            $pick = Prompt-RecoveryChoice -AllowRestartAdb
            if ($pick -eq 'cancel') { return [pscustomobject]@{ Action = 'cancel'; Serial = '' } }
            if ($pick -eq 'restart_adb') { $null = Ensure-AdbServer -Adb $Adb -ForceRestart }
            continue
        }

        if ($snap.Offline.Count -gt 0 -and -not $offlineTried) {
            $offlineTried = $true
            Write-Status -Tag 'STEP' -Message 'Detected an offline ADB device; attempting gentle ADB reconnect...'
            $null = Invoke-AdbTool -Adb $Adb -Arguments @('reconnect', 'offline') -TimeoutSec 15
            Start-Sleep -Milliseconds 800
            continue
        }

        Write-Host ''
        if ($snap.Offline.Count -gt 0) {
            $masked = ($snap.Offline | ForEach-Object { Format-MaskedSerial $_ }) -join ', '
            Write-Status -Tag 'WAITING' -Message "Vehicle ADB device ($masked) is reporting as offline."
            Write-Host '  1. Unplug and replug the USB data cable in the center-console Android Auto/CarPlay port.'
            Write-Host '  2. Confirm car USB Mode is set to ADB.'
        } elseif ($snap.Phones.Count -gt 0) {
            Write-Status -Tag 'WAITING' -Message 'An Android phone is connected, but no Acura head unit is detected yet.'
            Write-Host '  1. Unplug your phone and connect this PC to the Acura center-console USB port.'
            Write-Host '  2. Confirm the Acura is parked with ignition ON and USB Mode is set to ADB.'
        } else {
            Write-Status -Tag 'WAITING' -Message 'No USB ADB device detected (Acura head unit not found).'
            Write-Host '  1. Make sure the car is parked with ignition ON and your phone is unplugged.'
            Write-Host '  2. Use a USB data cable (not charge-only) in the center-console Android Auto/CarPlay port.'
            Write-Host '  3. Confirm car USB Mode is set to ADB.'
        }

        $pick = Prompt-RecoveryChoice -AllowRestartAdb
        if ($pick -eq 'cancel') { return [pscustomobject]@{ Action = 'cancel'; Serial = '' } }
        $offlineTried = $false
        if ($pick -eq 'restart_adb') {
            $null = Ensure-AdbServer -Adb $Adb -ForceRestart
        }
    }
}

function Install-Vehicle {
    Write-Host ''
    Write-Host '=== [Acura RDX / TLX] Installing Hackura Precision Launcher 0.9-T400-mirror64 ==='
    Write-Host 'Guarded flow: 1. Check -> 2. Compat -> 3. Stage/Build -> 4. Install'
    Write-Host ''

    $adb = Find-Adb
    if (-not $adb) {
        Write-Status -Tag 'ERROR' -Message 'adb was not found in rdx-kit\installer\adb\ or PATH.'
        Write-Status -Tag 'INFO' -Message 'Make sure you extracted the full ZIP (not running from inside a .zip preview) and check Windows Defender quarantine if adb.exe is missing.'
        return $false
    }
    $srv = Ensure-AdbServer -Adb $adb
    if (-not $srv.Ok) {
        Write-Status -Tag 'ERROR' -Message ("Could not start ADB daemon: " + $srv.Detail)
        Write-Status -Tag 'INFO' -Message 'Close any other Android tools (Android Studio, scrcpy) and retry.'
        return $false
    }

    while ($true) {
        Write-Status -Tag 'STEP' -Message '[Step 1/4] Checking vehicle connection (RDX / TLX)...'
        $conn = Resolve-VehicleConnection -Adb $adb
        if ($conn.Action -ne 'connected') {
            Write-Status -Tag 'INFO' -Message 'Vehicle installation cancelled by user.'
            return $false
        }
        $r1 = Invoke-VehicleStepCaptured -Action 'Check'
        if ($r1.ExitCode -eq 0 -and ($r1.Output -match 'Car connected:')) {
            break
        }
        Write-Status -Tag 'WAITING' -Message 'Vehicle check did not confirm an authorized Honda/Acura head unit.'
        $pick = Prompt-RecoveryChoice -AllowRestartAdb
        if ($pick -eq 'cancel') {
            Write-Status -Tag 'INFO' -Message 'Vehicle installation cancelled by user.'
            return $false
        }
        if ($pick -eq 'restart_adb') {
            $null = Ensure-AdbServer -Adb $adb -ForceRestart
        }
    }

    Write-Host ''
    Write-Status -Tag 'STEP' -Message '[Step 2/4] Verifying head unit compatibility (RDX / TLX)...'
    $r2 = Invoke-VehicleStepCaptured -Action 'Compat'
    if (-not $AllowUntested) {
        if ($r2.ExitCode -ne 0 -or ($r2.Output -notmatch 'This head unit matches a tested head unit')) {
            Write-Status -Tag 'ERROR' -Message 'Head unit did NOT match a tested RDX/TLX profile. Installation blocked for safety.'
            Write-Status -Tag 'INFO' -Message 'Check the saved report inside rdx-kit\installer\reports\ before proceeding.'
            return $false
        }
    }

    Write-Host ''
    Write-Status -Tag 'STEP' -Message '[Step 3/4] Preparing Hackura 0.9-T400-mirror64 (Universal Zero-OEM fast path)...'
    $r3u = Invoke-VehicleStepInteractive -Action 'StageUniversal'
    if ($r3u.ExitCode -ne 0) {
        Write-Status -Tag 'ERROR' -Message 'Universal Zero-OEM staging failed. See the installer log for details.'
        return $false
    }
    $stagedMeta = Join-Path $RdxKit 'installer\app\build.json'
    $stagedReady = ($r3u.LogText -match 'UNIVERSAL_STAGED_READY')
    if (-not $stagedReady -and (Test-Path -LiteralPath $stagedMeta)) {
        try {
            $mj = Get-Content -LiteralPath $stagedMeta -Raw | ConvertFrom-Json
            if ($mj -and $mj.universalZeroOem -eq $true -and ($r3u.LogText -notmatch 'UNIVERSAL_FALLBACK_OWNER_BUILD')) {
                $stagedReady = $true
            }
        } catch { }
    }
    if (-not $stagedReady) {
        Write-Status -Tag 'STEP' -Message '[Step 3/4] Building legacy per-owner Hackura 0.9-T400-mirror64 from your vehicle...'
        $r3 = Invoke-VehicleStepInteractive -Action 'Build'
        if ($r3.ExitCode -ne 0) {
            Write-Status -Tag 'ERROR' -Message 'Vehicle APK build failed. See the installer log for details.'
            return $false
        }
    }

    Write-Host ''
    Write-Status -Tag 'STEP' -Message '[Step 4/4] Installing Hackura 0.9-T400-mirror64 onto Acura head unit...'
    $r4 = Invoke-VehicleStepInteractive -Action 'Install' -PassAllowUntested
    if ($r4.ExitCode -ne 0) {
        Write-Status -Tag 'ERROR' -Message 'Vehicle installation did not complete. Nothing on your phone was touched.'
        $lp = Get-InstallLogPath
        if ($lp) { Write-Status -Tag 'INFO' -Message "Diagnostic log: $lp" }
        return $false
    }
    if ($r4.LogText -match 'Stopped; nothing was changed\.') {
        Write-Status -Tag 'INFO' -Message 'Vehicle installation cancelled by user.'
        return $false
    }

    Write-Host ''
    Write-Status -Tag 'OK' -Message 'Vehicle installation completed (Hackura 0.9-T400-mirror64).'
    return $true
}

# ---------------------------------------------------------------- phone build (source -> APK)
function Build-PhoneApk {
    $jdk = Find-Jdk17
    $sdk = Find-AndroidSdk
    if (-not $jdk -or -not $sdk) {
        Write-Status -Tag 'ERROR' -Message 'JDK 17 and Android SDK (android-33 + build-tools 32.0.0) are required to rebuild phone-app.'
        Write-Status -Tag 'INFO' -Message 'Tip: use the prebuilt signed phone-app\HackuraLauncher.apk directly via "install-hackura-launcher.cmd phone".'
        return $false
    }

    $exe = if ($script:IsUnixHost) { '' } else { '.exe' }
    $javac = Join-Path $jdk "bin\javac$exe"
    $jar = Join-Path $jdk "bin\jar$exe"
    $java = Join-Path $jdk "bin\java$exe"
    $keytool = Join-Path $jdk "bin\keytool$exe"
    $bt = Join-Path $sdk 'build-tools\32.0.0'
    $aapt = Join-Path $bt "aapt$exe"
    $zipalign = Join-Path $bt "zipalign$exe"
    $d8Jar = Join-Path $bt 'lib\d8.jar'
    $apksignerJar = Join-Path $bt 'lib\apksigner.jar'
    $androidJar = Join-Path $sdk 'platforms\android-33\android.jar'

    $buildDir = Join-Path $PhoneDir 'build'
    if (Test-Path -LiteralPath $buildDir) { Remove-Item -LiteralPath $buildDir -Recurse -Force }
    $classesDir = Join-Path $buildDir 'classes'
    $dexDir = Join-Path $buildDir 'dex'
    New-Item -ItemType Directory -Path $classesDir -Force | Out-Null
    New-Item -ItemType Directory -Path $dexDir -Force | Out-Null

    $javaFiles = @(Get-ChildItem -LiteralPath (Join-Path $PhoneDir 'src\com\ysk\hackuracast') -Filter '*.java' | ForEach-Object { $_.FullName })

    Write-Status -Tag 'STEP' -Message '1/5 Compiling Hackura Launcher Java sources (JDK 17 -> Android API 29-33)...'
    $r = Invoke-NativeCommand -FilePath $javac -Arguments (@('-encoding', 'UTF-8', '--release', '8', '-nowarn', '-Xlint:-options', '-classpath', $androidJar, '-d', $classesDir) + $javaFiles)
    if ($r.ExitCode -ne 0) { Write-Status -Tag 'ERROR' -Message ("javac failed: " + $r.Combined); return $false }

    Write-Status -Tag 'STEP' -Message '2/5 DEXing with D8...'
    $classesJar = Join-Path $buildDir 'classes.jar'
    $r = Invoke-NativeCommand -FilePath $jar -Arguments @('cf', $classesJar, '-C', $classesDir, '.')
    if ($r.ExitCode -ne 0) { Write-Status -Tag 'ERROR' -Message ("jar failed: " + $r.Combined); return $false }
    $r = Invoke-NativeCommand -FilePath $java -Arguments @('-cp', $d8Jar, 'com.android.tools.r8.D8', '--min-api', '29', '--lib', $androidJar, '--output', $dexDir, $classesJar)
    if ($r.ExitCode -ne 0) { Write-Status -Tag 'ERROR' -Message ("D8 failed: " + $r.Combined); return $false }

    Write-Status -Tag 'STEP' -Message '3/5 Packaging APK with aapt...'
    $baseApk = Join-Path $buildDir 'base.apk'
    $unsignedApk = Join-Path $buildDir 'unsigned.apk'
    $r = Invoke-NativeCommand -FilePath $aapt -Arguments @('package', '-f', '-M', (Join-Path $PhoneDir 'AndroidManifest.xml'), '-S', (Join-Path $PhoneDir 'res'), '-A', (Join-Path $PhoneDir 'assets'), '-I', $androidJar, '-F', $baseApk)
    if ($r.ExitCode -ne 0) { Write-Status -Tag 'ERROR' -Message ("aapt failed: " + $r.Combined); return $false }
    Copy-Item -LiteralPath $baseApk -Destination $unsignedApk -Force

    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip = [System.IO.Compression.ZipFile]::Open($unsignedApk, [System.IO.Compression.ZipArchiveMode]::Update)
    try {
        [System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip, (Join-Path $dexDir 'classes.dex'), 'classes.dex', [System.IO.Compression.CompressionLevel]::Optimal) | Out-Null
    } finally {
        $zip.Dispose()
    }

    Write-Status -Tag 'STEP' -Message '4/5 Aligning & signing HackuraLauncher.apk...'
    $alignedApk = Join-Path $buildDir 'aligned.apk'
    $r = Invoke-NativeCommand -FilePath $zipalign -Arguments @('-f', '4', $unsignedApk, $alignedApk)
    if ($r.ExitCode -ne 0) { Write-Status -Tag 'ERROR' -Message ("zipalign failed: " + $r.Combined); return $false }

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
        $r = Invoke-NativeCommand -FilePath $keytool -Arguments @(
            '-genkeypair', '-alias', 'hackuracast', '-keyalg', 'RSA', '-keysize', '2048',
            '-validity', '3650', '-storetype', 'PKCS12', '-keystore', $ks,
            '-storepass', $ksPass, '-keypass', $ksPass, '-dname', 'CN=Hackura Cast, OU=Local, O=YSK'
        )
        if ($r.ExitCode -ne 0) { Write-Status -Tag 'ERROR' -Message ("keytool failed: " + $r.Combined); return $false }
    }
    $ksPass = (Get-Content -LiteralPath $passFile -Raw).Trim()
    $r = Invoke-NativeCommand -FilePath $java -Arguments @(
        '-jar', $apksignerJar, 'sign', '--ks', $ks, '--ks-key-alias', 'hackuracast',
        '--ks-pass', ("pass:" + $ksPass), '--min-sdk-version', '29',
        '--v1-signing-enabled', 'true', '--v2-signing-enabled', 'true', '--v3-signing-enabled', 'true',
        '--out', $PhoneApk, $alignedApk
    )
    if ($r.ExitCode -ne 0) { Write-Status -Tag 'ERROR' -Message ("apksigner sign failed: " + $r.Combined); return $false }

    Write-Status -Tag 'STEP' -Message '5/5 Verifying APK signature & alignment...'
    $rv = Invoke-NativeCommand -FilePath $java -Arguments @('-jar', $apksignerJar, 'verify', '--verbose', '--print-certs', $PhoneApk)
    if ($rv.ExitCode -ne 0) { Write-Status -Tag 'ERROR' -Message ("apksigner verify failed: " + $rv.Combined); return $false }
    $rz = Invoke-NativeCommand -FilePath $zipalign -Arguments @('-c', '4', $PhoneApk)
    if ($rz.ExitCode -ne 0) { Write-Status -Tag 'ERROR' -Message ("zipalign check failed: " + $rz.Combined); return $false }
    Write-Status -Tag 'OK' -Message "Built and verified $PhoneApk"
    return $true
}

# ---------------------------------------------------------------- phone discovery & automatic recovery
function Get-AdbDeviceSnapshot {
    param(
        [Parameter(Mandatory = $true)][string]$Adb,
        [switch]$NoAutoRestart
    )

    $r = Invoke-AdbTool -Adb $Adb -Arguments @('devices') -TimeoutSec 20
    if ($r.ExitCode -ne 0 -or (Test-AdbDaemonIssue $r)) {
        if ($NoAutoRestart) {
            $detail = if ($r.Combined) { $r.Combined.Trim() } else { "adb devices exited with code $($r.ExitCode)" }
            return [pscustomobject]@{
                Phones       = @()
                Cars         = @()
                Unauthorized = @()
                Offline      = @()
                Other        = @()
                DaemonError  = $detail
            }
        }
        Write-InstallLog 'ADB devices encountered a daemon error; attempting automatic daemon restart.'
        $srv = Ensure-AdbServer -Adb $Adb -ForceRestart
        if (-not $srv.Ok) {
            return [pscustomobject]@{
                Phones       = @()
                Cars         = @()
                Unauthorized = @()
                Offline      = @()
                Other        = @()
                DaemonError  = $srv.Detail
            }
        }
        $r = Invoke-AdbTool -Adb $Adb -Arguments @('devices') -TimeoutSec 20
        if ($r.ExitCode -ne 0 -or (Test-AdbDaemonIssue $r)) {
            $detail = if ($r.Combined) { $r.Combined.Trim() } else { "adb devices exited with code $($r.ExitCode)" }
            return [pscustomobject]@{
                Phones       = @()
                Cars         = @()
                Unauthorized = @()
                Offline      = @()
                Other        = @()
                DaemonError  = $detail
            }
        }
    }

    $phones = New-Object System.Collections.ArrayList
    $cars = New-Object System.Collections.ArrayList
    $unauth = New-Object System.Collections.ArrayList
    $offline = New-Object System.Collections.ArrayList
    $other = New-Object System.Collections.ArrayList

    foreach ($line in ($r.StdOut -split "`r?`n")) {
        $trimmed = $line.Trim()
        if (-not $trimmed -or $trimmed.StartsWith('List of devices') -or $trimmed.StartsWith('*') -or $trimmed.StartsWith('adb server version')) { continue }
        $parts = $trimmed -split '\s+'
        if ($parts.Length -lt 2) { continue }
        $serial = $parts[0]
        $state = $parts[1]

        if ($trimmed -match '(?i)no permissions') { [void]$other.Add("$serial (no permissions - check Linux udev rules)"); continue }
        if ($state -eq 'unauthorized') { [void]$unauth.Add($serial); continue }
        if ($state -eq 'offline') { [void]$offline.Add($serial); continue }
        if ($state -ne 'device') { [void]$other.Add("$serial ($state)"); continue }

        # Skip the Honda/Acura head unit so we never install the phone app onto the car.
        # Use an 8s bounded probe with 1 retry so a slow post-RSA Android 5.1.1 adbd handshake never hangs 60s
        # or misclassifies a timed-out Acura head unit as an Android phone.
        $hondaRes = Invoke-AdbTool -Adb $Adb -Arguments @('-s', $serial, 'shell', 'pm', 'path', 'com.honda.settings') -TimeoutSec 8
        if ($hondaRes.TimedOut) {
            Write-InstallLog ("Honda probe timed out for " + (Format-MaskedSerial $serial) + "; retrying once after short settle...")
            Start-Sleep -Milliseconds 500
            $hondaRes = Invoke-AdbTool -Adb $Adb -Arguments @('-s', $serial, 'shell', 'pm', 'path', 'com.honda.settings') -TimeoutSec 8
        }
        if ($hondaRes.ExitCode -eq 0 -and ($hondaRes.StdOut -match '(?m)^package:')) {
            [void]$cars.Add($serial)
            continue
        }
        if ($hondaRes.TimedOut -or ($hondaRes.ExitCode -ne 0 -and ($hondaRes.Combined -match '(?i)offline|not found|closed|timeout|broken pipe'))) {
            [void]$offline.Add($serial)
            continue
        }
        if ($hondaRes.ExitCode -ne 0 -and ($hondaRes.Combined -match '(?i)unauthorized')) {
            [void]$unauth.Add($serial)
            continue
        }
        if ($hondaRes.ExitCode -ne 0) {
            [void]$offline.Add($serial)
            continue
        }

        $modelRes = Invoke-AdbTool -Adb $Adb -Arguments @('-s', $serial, 'shell', 'getprop', 'ro.product.model') -TimeoutSec 10
        $verRes = Invoke-AdbTool -Adb $Adb -Arguments @('-s', $serial, 'shell', 'getprop', 'ro.build.version.release') -TimeoutSec 10
        $model = if ($modelRes.ExitCode -eq 0 -and $modelRes.StdOut.Trim()) { $modelRes.StdOut.Trim() } else { 'Android' }
        $ver = if ($verRes.ExitCode -eq 0 -and $verRes.StdOut.Trim()) { $verRes.StdOut.Trim() } else { '?' }

        [void]$phones.Add([pscustomobject]@{
            Serial         = $serial
            MaskedSerial   = Format-MaskedSerial $serial
            Model          = $model
            AndroidVersion = $ver
        })
    }

    return [pscustomobject]@{
        Phones       = @($phones)
        Cars         = @($cars)
        Unauthorized = @($unauth)
        Offline      = @($offline)
        Other        = @($other)
        DaemonError  = ''
    }
}

function Recover-OfflineAdbDevices {
    param([Parameter(Mandatory = $true)][string]$Adb)
    Write-Status -Tag 'STEP' -Message 'Detected an offline ADB device; attempting automatic ADB reconnect...'
    $null = Invoke-AdbTool -Adb $Adb -Arguments @('reconnect', 'offline') -TimeoutSec 15
    Start-Sleep -Milliseconds 800
    $snap = Get-AdbDeviceSnapshot -Adb $Adb -NoAutoRestart
    if ($snap.Phones.Count -gt 0 -or $snap.Offline.Count -eq 0 -or $snap.Unauthorized.Count -gt 0) { return $snap }
    return $snap
}

function Resolve-PhoneWithRecovery {
    param(
        [Parameter(Mandatory = $true)][string]$Adb,
        [switch]$AllowSkip
    )

    $offlineRecoveryTried = $false

    while ($true) {
        $snap = Get-AdbDeviceSnapshot -Adb $Adb

        # Auto-recover offline devices once before prompting the user (never kills pending RSA auth).
        if ($snap.Phones.Count -eq 0 -and $snap.Offline.Count -gt 0 -and -not $offlineRecoveryTried) {
            $offlineRecoveryTried = $true
            $snap = Recover-OfflineAdbDevices -Adb $Adb
        }

        if ($snap.DaemonError) {
            Write-Status -Tag 'WARN' -Message 'ADB background service was interrupted and could not reconnect automatically.'
            Write-Host '  Close any other Android tools (Android Studio, scrcpy, Vysor), replug your USB cable, and retry.'
            $pick = Prompt-RecoveryChoice -AllowSkip:$AllowSkip -AllowRestartAdb
            if ($pick -eq 'retry' -or $pick -eq 'restart_adb') {
                $null = Ensure-AdbServer -Adb $Adb -ForceRestart
                $offlineRecoveryTried = $false
                continue
            }
            return [pscustomobject]@{ Action = $pick; Phone = $null }
        }

        if ($snap.Phones.Count -eq 1) {
            return [pscustomobject]@{ Action = 'selected'; Phone = $snap.Phones[0] }
        }

        if ($snap.Phones.Count -gt 1) {
            Write-Host ''
            Write-Status -Tag 'WAITING' -Message 'Multiple Android phones detected. Choose which phone to install Hackura Launcher on:'
            for ($i = 0; $i -lt $snap.Phones.Count; $i++) {
                $p = $snap.Phones[$i]
                Write-Host ("  [{0}] {1} (Android {2}, serial {3})" -f ($i + 1), $p.Model, $p.AndroidVersion, $p.MaskedSerial)
            }
            Write-Host '  [R] Refresh device list'
            if ($AllowSkip) { Write-Host '  [S] Skip phone installation' }
            Write-Host '  [C] Cancel'
            Write-Host ''
            $raw = Read-Host ("Select a phone [1-{0}, R$(if ($AllowSkip) { ', S' } else { '' }), C]" -f $snap.Phones.Count)
            if ($null -eq $raw) { return [pscustomobject]@{ Action = 'cancel'; Phone = $null } }
            $ans = $raw.Trim().ToUpperInvariant()
            $num = 0
            if ([int]::TryParse($ans, [ref]$num) -and $num -ge 1 -and $num -le $snap.Phones.Count) {
                return [pscustomobject]@{ Action = 'selected'; Phone = $snap.Phones[$num - 1] }
            }
            if ($ans -eq 'R' -or $ans -eq '') { $offlineRecoveryTried = $false; continue }
            if ($AllowSkip -and $ans -eq 'S') { return [pscustomobject]@{ Action = 'skip'; Phone = $null } }
            if ($ans -eq 'C') { return [pscustomobject]@{ Action = 'cancel'; Phone = $null } }
            Write-Status -Tag 'WARN' -Message "Invalid selection '$raw'. Please try again."
            continue
        }

        # Dedicated authorization waiting state for unauthorized phones (no kill-server!)
        if ($snap.Unauthorized.Count -gt 0 -and $script:AuthTimeoutSec -gt 0) {
            $waitRes = Wait-AdbAuthorization -Adb $Adb -Target 'Phone' -InitialSnapshot $snap
            if ($waitRes.Status -eq 'Authorized') {
                return [pscustomobject]@{ Action = 'selected'; Phone = $waitRes.Snapshot.Phones[0] }
            }
            if ($waitRes.Status -eq 'MultiPhone') {
                continue
            }
            if ($waitRes.Status -eq 'Offline') {
                $offlineRecoveryTried = $true
                $snap = Recover-OfflineAdbDevices -Adb $Adb
                if ($snap.Phones.Count -eq 1) {
                    return [pscustomobject]@{ Action = 'selected'; Phone = $snap.Phones[0] }
                }
                if ($snap.Phones.Count -gt 1) { continue }
            } elseif ($waitRes.Status -eq 'DaemonError') {
                $null = Ensure-AdbServer -Adb $Adb -ForceRestart
                continue
            } elseif ($waitRes.Status -eq 'Cancelled') {
                return [pscustomobject]@{ Action = 'cancel'; Phone = $null }
            } else {
                $snap = $waitRes.Snapshot
            }
        }

        # Zero ready phones found: give a specific, actionable recovery message for the exact state detected.
        Write-Host ''
        if ($snap.Unauthorized.Count -gt 0) {
            $masked = ($snap.Unauthorized | ForEach-Object { Format-MaskedSerial $_ }) -join ', '
            Write-Status -Tag 'WAITING' -Message "Android phone detected ($masked) but USB debugging is not authorized yet."
            Write-Host '  Unlock your phone screen and tap "Allow" (check "Always allow from this computer").'
            Write-Host '  Choose [R] Retry to keep waiting without resetting the prompt, or [K] Restart ADB if the prompt vanished.'
        } elseif ($snap.Offline.Count -gt 0) {
            $masked = ($snap.Offline | ForEach-Object { Format-MaskedSerial $_ }) -join ', '
            Write-Status -Tag 'WAITING' -Message "Android phone ($masked) is reporting as offline over ADB."
            Write-Host '  Unplug and replug your USB data cable, unlock the phone, and accept any USB debugging prompt.'
        } elseif ($snap.Cars.Count -gt 0) {
            Write-Status -Tag 'WAITING' -Message 'Acura head unit is still connected, and no Android phone is detected yet.'
            Write-Host '  1. Unplug the USB cable from your Acura head unit.'
            Write-Host '  2. Plug your Android phone into this PC using a USB data cable (not charge-only).'
            Write-Host '  3. Enable USB debugging on the phone, unlock it, and tap "Allow" on the authorization prompt.'
        } elseif ($snap.Other.Count -gt 0) {
            Write-Status -Tag 'WAITING' -Message ("Connected device is not ready for installation: " + ($snap.Other -join ', '))
            Write-Host '  Boot your Android phone normally, unlock it, enable USB debugging, and connect via a USB data cable.'
        } else {
            Write-Status -Tag 'WAITING' -Message 'Android phone not detected.'
            Write-Host '  Connect your phone with a USB data cable (not charge-only), enable USB debugging,'
            Write-Host '  unlock it, and accept the authorization prompt.'
        }

        $pick = Prompt-RecoveryChoice -AllowSkip:$AllowSkip -AllowRestartAdb
        if ($pick -eq 'retry') {
            $offlineRecoveryTried = $false
            continue
        }
        if ($pick -eq 'restart_adb') {
            $offlineRecoveryTried = $false
            $null = Ensure-AdbServer -Adb $Adb -ForceRestart
            continue
        }
        return [pscustomobject]@{ Action = $pick; Phone = $null }
    }
}

function Install-Phone {
    param([switch]$AllowSkip)

    $adb = Find-Adb
    if (-not $adb) {
        Write-Status -Tag 'ERROR' -Message 'adb was not found in rdx-kit\installer\adb\ or PATH.'
        return 'failed'
    }
    if (-not (Test-Path -LiteralPath $PhoneApk)) {
        if (-not (Build-PhoneApk)) { return 'failed' }
    }
    if (-not (Test-Path -LiteralPath $PhoneApk)) {
        Write-Status -Tag 'ERROR' -Message "HackuraLauncher.apk not found at $PhoneApk"
        return 'failed'
    }

    Write-Host ''
    Write-Host '=== [Phone] Installing Hackura Launcher v5.6.39 onto your Android phone ==='
    $srv = Ensure-AdbServer -Adb $adb
    if (-not $srv.Ok) {
        Write-Status -Tag 'WARN' -Message ("ADB daemon did not start cleanly: " + $srv.Detail)
    }

    while ($true) {
        $resolved = Resolve-PhoneWithRecovery -Adb $adb -AllowSkip:$AllowSkip
        if ($resolved.Action -eq 'skip') {
            Write-Status -Tag 'INFO' -Message 'Phone installation skipped. You can install it anytime later with "install-hackura-launcher.cmd phone".'
            return 'skipped'
        }
        if ($resolved.Action -eq 'cancel') {
            Write-Status -Tag 'INFO' -Message 'Phone installation cancelled.'
            return 'cancelled'
        }

        $phone = $resolved.Phone
        Write-Status -Tag 'OK' -Message ("Phone detected: {0} (Android {1}, serial {2})" -f $phone.Model, $phone.AndroidVersion, $phone.MaskedSerial)
        Write-Status -Tag 'STEP' -Message 'Installing Hackura Launcher v5.6.39...'

        $inst = Invoke-AdbTool -Adb $adb -Arguments @('-s', $phone.Serial, 'install', '-r', $PhoneApk) -TimeoutSec 120
        $instOk = ($inst.ExitCode -eq 0) -and ($inst.Combined -notmatch '(?m)^Failure\s*\[')

        if ($instOk) {
            $pkgRes = Invoke-AdbTool -Adb $adb -Arguments @('-s', $phone.Serial, 'shell', 'pm', 'path', $PhonePkg) -TimeoutSec 15
            if ($pkgRes.ExitCode -eq 0 -and ($pkgRes.StdOut -match '(?m)^package:')) {
                Write-Status -Tag 'OK' -Message ("Hackura Launcher v5.6.39 ({0}) installed and verified on {1}." -f $PhonePkg, $phone.Model)
                return 'installed'
            }
            Write-Status -Tag 'WARN' -Message "Install command completed, but $PhonePkg could not be verified on the phone."
        } else {
            Write-Status -Tag 'ERROR' -Message 'Phone app installation did not complete.'
            if ($inst.Combined -match 'INSTALL_FAILED_USER_RESTRICTED') {
                Write-Host '  Your phone blocked USB installation. Enable "Install via USB" in Developer Options (Xiaomi/MIUI/Samsung) and retry.'
            } elseif ($inst.Combined -match 'INSTALL_FAILED_UPDATE_INCOMPATIBLE') {
                Write-Host '  An older Hackura Launcher signed with a different key is installed. Uninstall it from the phone first, then retry.'
            } elseif ($inst.Combined -match 'INSTALL_FAILED_OLDER_SDK') {
                Write-Host '  Hackura Launcher requires Android 10 (API 29) or newer.'
            } elseif ($inst.Combined -match '(?i)offline|not found|closed|unauthorized') {
                Write-Host '  The USB connection to your phone was interrupted. Replug the USB data cable, unlock the phone, and retry.'
            } elseif ($inst.Combined.Trim()) {
                $firstLine = ($inst.Combined.Trim() -split "`r?`n" | Select-Object -First 2) -join ' '
                Write-Host ("  Detail: $firstLine")
            }
            $lp = Get-InstallLogPath
            if ($lp) { Write-Status -Tag 'INFO' -Message "Diagnostic log: $lp" }
        }

        $pick = Prompt-RecoveryChoice -AllowSkip:$AllowSkip
        if ($pick -eq 'retry') {
            $null = Ensure-AdbServer -Adb $adb
            continue
        }
        if ($pick -eq 'skip') {
            Write-Status -Tag 'INFO' -Message 'Phone installation skipped.'
            return 'skipped'
        }
        Write-Status -Tag 'INFO' -Message 'Phone installation cancelled.'
        return 'cancelled'
    }
}

# ---------------------------------------------------------------- full guided flow (Stage 1 never re-runs once done)
function Invoke-FullAuto {
    Write-Host '================================================================='
    Write-Host ' Hackura Precision Edition - Full Guided Install (RDX/TLX + Phone)'
    Write-Host '================================================================='
    Write-Host 'Stage 1/2: Install Hackura 0.9-T400-mirror64 on Acura RDX / TLX (ADB mode)'
    Write-Host 'Stage 2/2: Install Hackura Launcher v5.6.39 on your Android phone'
    Write-Host ''

    Write-Status -Tag 'STEP' -Message '[Stage 1/2] Acura RDX / TLX Head Unit (0.9-T400-mirror64)'
    Write-Host 'Make sure the car is parked, phone UNPLUGGED, USB Mode = ADB, and laptop connected to the car.'
    Read-Host 'Press Enter when your PC is connected to the vehicle' | Out-Null

    $vehicleDone = Install-Vehicle
    if (-not $vehicleDone) {
        Write-Status -Tag 'ERROR' -Message 'Installation stopped at Stage 1/2 (Vehicle). Your phone was not modified.'
        return 1
    }

    # Stage 1 is now complete and will NEVER be reinstalled during Stage 2 retries/recovery.
    Write-Host ''
    Write-Status -Tag 'STEP' -Message '[Stage 2/2] Android Phone (Hackura Launcher v5.6.39)'
    Write-Host '1. Unplug your PC from the car.'
    Write-Host '2. Plug your Android phone into this PC with a USB data cable (USB debugging enabled).'
    Read-Host 'Press Enter when your Android phone is connected (or press Enter to see Retry/Skip options)' | Out-Null

    $phoneResult = Install-Phone -AllowSkip

    Write-Host ''
    if ($phoneResult -eq 'installed') {
        Write-Host '================================================================='
        Write-Status -Tag 'OK' -Message 'ALL DONE! Acura RDX/TLX (0.9-T400-mirror64) & Phone (v5.6.39) are ready.'
        Write-Host '================================================================='
    } elseif ($phoneResult -eq 'skipped') {
        Write-Host '================================================================='
        Write-Status -Tag 'OK' -Message 'Vehicle installation completed. Phone installation was skipped.'
        Write-Host '================================================================='
        Write-Status -Tag 'INFO' -Message 'Run "install-hackura-launcher.cmd phone" anytime later to install the phone app.'
    } elseif ($phoneResult -eq 'cancelled') {
        Write-Status -Tag 'OK' -Message 'Vehicle installation remains completed and intact.'
        Write-Status -Tag 'INFO' -Message 'Phone installation was cancelled. Run "install-hackura-launcher.cmd phone" anytime later.'
        return 0
    } else {
        Write-Status -Tag 'OK' -Message 'Vehicle installation remains completed and intact (Stage 1 does not need to be repeated).'
        Write-Status -Tag 'ERROR' -Message 'Stage 2/2 (Phone) did not finish. Run "install-hackura-launcher.cmd phone" to retry phone install only.'
        return 1
    }

    Write-Host ''
    Write-Host 'Next steps in the car:'
    Write-Host '  1. Unplug your laptop and power the car OFF and back ON.'
    Write-Host '     (Power-cycling automatically exits ADB and restores CarPlay / Android Auto USB mode.)'
    Write-Host '  2. On the car, disable Acura stock Android Auto for your phone:'
    Write-Host '     Settings -> Connections -> Android Auto -> [Your Phone] -> Disable.'
    Write-Host '  3. Important - prevent factory Acura OTA updates from breaking Hackura:'
    Write-Host '     Home -> System Updates -> MENU -> Auto Download -> turn OFF/Disallow for saved Wi-Fi networks,'
    Write-Host '     and postpone/decline any factory System Update install prompts while Hackura is installed.'
    Write-Host "  4. Open Hackura Launcher on your phone -> tap 'Connect Hands-Free Standby'."
    return 0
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
            '4' {
                $appApk = Join-Path $RdxKit 'installer\app\hackura.apk'
                $univApk = Join-Path $RdxKit 'universal\HackuraVehicle.apk'
                if ((-not (Test-Path -LiteralPath $appApk)) -and (Test-Path -LiteralPath $univApk)) {
                    Invoke-VehicleAction -Action 'StageUniversal' | Out-Null
                }
                Invoke-VehicleAction -Action 'Install' -PassAllowUntested | Out-Null
            }
            '5' { Invoke-VehicleAction -Action 'SaveLogs' | Out-Null }
            '6' { Invoke-VehicleAction -Action 'Devices' | Out-Null }
            '7' { Invoke-VehicleAction -Action 'Uninstall' | Out-Null }
            '0' { return }
            ''  { continue }
            default { Write-Status -Tag 'WARN' -Message "Invalid option: $pick" }
        }
        Write-Host ''
        Read-Host 'Press Enter to continue' | Out-Null
    }
}

function Show-Usage {
    Write-Host @'
Hackura Precision Edition (0.9-T400-mirror64 + Hackura Launcher v5.6.39) - Windows Installer
Supported vehicles: Acura RDX (2019-2021) & Acura TLX (2021-2023)
Upstream: https://github.com/bustinjon/RDX-ReverseEngineering-public

Recommended (Windows - no ExecutionPolicy setup needed):
  Double-click install-hackura-launcher.cmd
  install-hackura-launcher.cmd auto           Full guided install: Acura RDX/TLX -> Android Phone
  install-hackura-launcher.cmd vehicle        Guarded RDX/TLX install: Check -> Compat -> Stage/Build -> Install
  install-hackura-launcher.cmd phone          Install Hackura Launcher v5.6.39 onto connected Android phone
  install-hackura-launcher.cmd vehicle-menu   Open RDX/TLX console tools menu (Check/Compat/Uninstall/Logs)

Direct PowerShell usage:
  powershell -NoProfile -ExecutionPolicy Bypass -File .\install-hackura-launcher.ps1 auto
'@
}

if ($EngineOnly) { return }

try {
    if (-not $Command) {
        while ($true) {
            Write-Host ''
            Write-Host '=== Hackura Precision Edition (Acura RDX / TLX + Phone) - Windows CLI ==='
            Write-Host '1) Full Auto Install       (Acura RDX/TLX 0.9-T400-mirror64 -> Phone v5.6.39)'
            Write-Host '2) Install Vehicle Only    (Check -> Compat -> Stage/Build -> Install on Acura RDX / TLX)'
            Write-Host '3) Install Phone Only      (Install Hackura Launcher v5.6.39 on Android phone via ADB)'
            Write-Host '4) Rebuild Phone APK       (Compile & sign HackuraLauncher.apk from source)'
            Write-Host '5) Vehicle Tools Menu      (Check, Compat, Uninstall, Car Logs, Devices)'
            Write-Host '0) Exit'
            Write-Host ''
            $choice = Read-Host 'Choose an option [0-5]'
            Write-Host ''
            switch ($choice) {
                '1' { $null = Invoke-FullAuto }
                '2' { $null = Install-Vehicle }
                '3' { $null = Install-Phone -AllowSkip }
                '4' { $null = Build-PhoneApk }
                '5' { Show-VehicleToolsMenu }
                '0' { exit 0 }
                ''  { continue }
                default { Write-Status -Tag 'WARN' -Message "Invalid option: $choice" }
            }
            Write-Host ''
            Read-Host 'Press Enter to return to the menu' | Out-Null
        }
    }

    switch ($Command.ToLowerInvariant()) {
        'auto'         { exit (Invoke-FullAuto) }
        'vehicle'      { if (-not (Install-Vehicle)) { exit 1 } else { exit 0 } }
        'car'          { if (-not (Install-Vehicle)) { exit 1 } else { exit 0 } }
        'rdx'          { if (-not (Install-Vehicle)) { exit 1 } else { exit 0 } }
        'tlx'          { if (-not (Install-Vehicle)) { exit 1 } else { exit 0 } }
        'phone'        {
            $pr = Install-Phone -AllowSkip
            if ($pr -eq 'installed' -or $pr -eq 'skipped') { exit 0 } else { exit 1 }
        }
        'build-phone'  { if (-not (Build-PhoneApk)) { exit 1 } else { exit 0 } }
        'vehicle-menu' { Show-VehicleToolsMenu; exit 0 }
        'rdx-menu'     { Show-VehicleToolsMenu; exit 0 }
        '-h'           { Show-Usage; exit 0 }
        '--help'       { Show-Usage; exit 0 }
        'help'         { Show-Usage; exit 0 }
        default {
            Write-Status -Tag 'ERROR' -Message "Unknown command: $Command"
            Show-Usage
            exit 1
        }
    }
} catch {
    Write-InstallLog ("UNHANDLED_ERROR: " + $_.Exception.ToString())
    Write-Status -Tag 'ERROR' -Message ("Unexpected installer error: " + $_.Exception.Message)
    $lp = Get-InstallLogPath
    if ($lp) { Write-Status -Tag 'INFO' -Message "Full diagnostic details saved to: $lp" }
    exit 1
}
