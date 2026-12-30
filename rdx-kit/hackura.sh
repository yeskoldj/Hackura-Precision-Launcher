#!/usr/bin/env bash
# Hackura Tester Kit (T400) - Linux CLI Launcher & Prerequisite Bootstrapper
# Upstream project: https://github.com/bustinjon/RDX-ReverseEngineering-public
# Linux port & CLI wrapper contributed by: Yeremi Rosa (@yeskoldj)
set -euo pipefail

KIT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PREREQS_DIR="$KIT_DIR/prereqs"
INSTALLER="$KIT_DIR/installer/Hackura-Installer.ps1"

# Pinned official Linux x86_64 prerequisites (downloaded on demand into ./prereqs/; nothing installed system-wide).
PWSH_URL="https://github.com/PowerShell/PowerShell/releases/download/v7.7.1/powershell-7.7.1-linux-x64.tar.gz"
PWSH_SHA256="a65a8c81e51dbc4d4f492c737b0a0c635444107748bfb470b04819932dde79eb"

JDK_URL="https://github.com/adoptium/temurin17-binaries/releases/download/jdk-17.0.21.1%2B2/OpenJDK17U-jdk_x64_linux_hotspot_17.0.21.1_2.tar.gz"
JDK_SHA256="0b0ac5eab6db6abaec68c9913bcddb31321e5da411c45073d520d9c125e6f7b4"

SDK_URL="https://dl.google.com/android/repository/commandlinetools-linux-17093898_latest.zip"
SDK_SHA1="004febf4fc1c08a429c3a8bb9811ce5b48c69652"

SDK_PLATFORM="platforms;android-33"
SDK_BUILD_TOOLS="build-tools;32.0.0"

PWSH_BIN=""
DETECTED_JAVA_HOME=""
DETECTED_ANDROID_HOME=""
DETECTED_ADB=""

is_jdk17() {
  local dir="$1"
  [[ -n "$dir" && -x "$dir/bin/javac" ]] || return 1
  local ver
  ver="$("$dir/bin/javac" -version 2>&1 || true)"
  [[ "$ver" =~ javac[[:space:]]+17(\.|[[:space:]]|$) ]]
}

sdk_has_build_tools() {
  local sdk="$1"
  [[ -d "$sdk/build-tools" ]] || return 1
  local d base major
  for d in "$sdk/build-tools"/*; do
    [[ -d "$d" && -x "$d/aapt" ]] || continue
    base="$(basename "$d")"
    if [[ "$base" =~ ^([0-9]+) ]]; then
      major="${BASH_REMATCH[1]}"
      (( major >= 32 )) && return 0
    fi
  done
  return 1
}

sdk_has_platform() {
  local sdk="$1"
  [[ -d "$sdk/platforms" ]] || return 1
  local d base api
  for d in "$sdk/platforms"/android-*; do
    [[ -d "$d" && -f "$d/android.jar" ]] || continue
    base="$(basename "$d")"
    if [[ "$base" =~ ^android-([0-9]+)$ ]]; then
      api="${BASH_REMATCH[1]}"
      (( api >= 33 )) && return 0
    fi
  done
  return 1
}

is_sdk_complete() {
  local sdk="$1"
  [[ -n "$sdk" ]] && sdk_has_build_tools "$sdk" && sdk_has_platform "$sdk"
}

detect_toolchain() {
  PWSH_BIN=""
  DETECTED_JAVA_HOME=""
  DETECTED_ANDROID_HOME=""
  DETECTED_ADB=""

  if [[ -x "$PREREQS_DIR/pwsh/pwsh" ]]; then
    PWSH_BIN="$PREREQS_DIR/pwsh/pwsh"
  elif command -v pwsh >/dev/null 2>&1; then
    PWSH_BIN="$(command -v pwsh)"
  fi

  local cand
  for cand in "$PREREQS_DIR/jdk17" "${JAVA_HOME:-}" /usr/lib/jvm/*17* /usr/lib/jvm/java-17*; do
    if is_jdk17 "$cand"; then
      DETECTED_JAVA_HOME="$cand"
      break
    fi
  done

  for cand in "$PREREQS_DIR/android-sdk" "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Android/Sdk" "/opt/android-sdk"; do
    if is_sdk_complete "$cand"; then
      DETECTED_ANDROID_HOME="$cand"
      break
    fi
  done

  if [[ -x "$PREREQS_DIR/android-sdk/platform-tools/adb" ]]; then
    DETECTED_ADB="$PREREQS_DIR/android-sdk/platform-tools/adb"
  elif [[ -n "$DETECTED_ANDROID_HOME" && -x "$DETECTED_ANDROID_HOME/platform-tools/adb" ]]; then
    DETECTED_ADB="$DETECTED_ANDROID_HOME/platform-tools/adb"
  elif command -v adb >/dev/null 2>&1; then
    DETECTED_ADB="$(command -v adb)"
  fi
}

export_toolchain_env() {
  if [[ -n "$DETECTED_JAVA_HOME" ]]; then
    export JAVA_HOME="$DETECTED_JAVA_HOME"
    export PATH="$JAVA_HOME/bin:$PATH"
  fi
  if [[ -n "$DETECTED_ANDROID_HOME" ]]; then
    export ANDROID_HOME="$DETECTED_ANDROID_HOME"
    export ANDROID_SDK_ROOT="$DETECTED_ANDROID_HOME"
    if [[ -d "$ANDROID_HOME/platform-tools" ]]; then
      export PATH="$ANDROID_HOME/platform-tools:$PATH"
    fi
  fi
  if [[ -n "$PWSH_BIN" ]]; then
    export PATH="$(dirname "$PWSH_BIN"):$PATH"
  fi
}

require_cmd() {
  if ! command -v "$1" >/dev/null 2>&1; then
    echo "ERROR: '$1' is required for setup. Install it with your package manager and retry." >&2
    return 1
  fi
}

to_lower() { printf '%s' "$1" | tr '[:upper:]' '[:lower:]'; }

compute_hash() {
  local algo="$1" file="$2"
  if [[ "$algo" == "sha256" ]]; then
    if command -v sha256sum >/dev/null 2>&1; then
      sha256sum "$file" | awk '{print $1}'
    elif command -v shasum >/dev/null 2>&1; then
      shasum -a 256 "$file" | awk '{print $1}'
    else
      echo "ERROR: Neither sha256sum nor shasum found." >&2
      return 1
    fi
  else
    if command -v sha1sum >/dev/null 2>&1; then
      sha1sum "$file" | awk '{print $1}'
    elif command -v shasum >/dev/null 2>&1; then
      shasum -a 1 "$file" | awk '{print $1}'
    else
      echo "ERROR: Neither sha1sum nor shasum found." >&2
      return 1
    fi
  fi
}

download_and_verify() {
  local url="$1" dest="$2" algo="$3" expected="$4"
  mkdir -p "$(dirname "$dest")"
  rm -f "$dest"
  curl -fL --retry 3 -o "$dest" "$url"
  local got
  got="$(compute_hash "$algo" "$dest")"
  if [[ "$(to_lower "$got")" != "$(to_lower "$expected")" ]]; then
    rm -f "$dest"
    echo "ERROR: Checksum mismatch for $(basename "$dest"). Expected $algo $expected, got $got. Download discarded." >&2
    return 1
  fi
}

install_prereqs() {
  local mode="${1:-all}"   # "all" or "prompt"
  detect_toolchain

  local need_pwsh=0 need_jdk=0 need_sdk=0
  [[ -z "$PWSH_BIN" ]] && need_pwsh=1
  [[ -z "$DETECTED_JAVA_HOME" ]] && need_jdk=1
  [[ -z "$DETECTED_ANDROID_HOME" || -z "$DETECTED_ADB" ]] && need_sdk=1

  if (( need_pwsh == 0 && need_jdk == 0 && need_sdk == 0 )); then
    echo "OK  All Linux prerequisites are ready:"
    echo "    pwsh:        $PWSH_BIN"
    echo "    JDK 17:      $DETECTED_JAVA_HOME"
    echo "    Android SDK: $DETECTED_ANDROID_HOME"
    echo "    adb:         $DETECTED_ADB"
    return 0
  fi

  local arch
  arch="$(uname -m)"
  if [[ "$arch" != "x86_64" ]]; then
    echo "ERROR: Automatic prerequisite download is configured for Linux x86_64 (detected: $arch)." >&2
    echo "Install pwsh, JDK 17, and Android SDK (platform-tools, build-tools;32.0.0, platforms;android-33) manually, then set JAVA_HOME and ANDROID_HOME." >&2
    return 1
  fi

  local missing=()
  (( need_pwsh )) && missing+=("PowerShell 7.7.1 (~73 MB)")
  (( need_jdk ))  && missing+=("Temurin JDK 17 (~185 MB)")
  (( need_sdk ))  && missing+=("Android SDK tools + platform-tools + API 33 + build-tools 32.0.0 (~310 MB)")

  echo "Missing Linux prerequisites:"
  local item
  for item in "${missing[@]}"; do
    echo "  - $item"
  done
  echo "They will be downloaded from official sources, checksum-verified, and unpacked locally into:"
  echo "  $PREREQS_DIR (nothing installed system-wide)."

  if [[ "$mode" == "prompt" ]]; then
    local reply reply_lc
    read -rp "Download and set up now? [Y/n]: " reply
    reply_lc="$(to_lower "$reply")"
    if [[ "$reply_lc" == "n" || "$reply_lc" == "no" ]]; then
      echo "Setup cancelled."
      return 1
    fi
  fi

  require_cmd curl
  require_cmd tar
  require_cmd unzip
  if ! command -v sha256sum >/dev/null 2>&1 && ! command -v shasum >/dev/null 2>&1; then
    echo "ERROR: 'sha256sum' or 'shasum' is required for setup." >&2
    return 1
  fi

  local dl="$PREREQS_DIR/.downloads"
  mkdir -p "$dl"

  if (( need_pwsh )); then
    echo ">  Downloading & verifying PowerShell 7.7.1..."
    download_and_verify "$PWSH_URL" "$dl/pwsh.tar.gz" sha256 "$PWSH_SHA256"
    rm -rf "$PREREQS_DIR/pwsh"
    mkdir -p "$PREREQS_DIR/pwsh"
    tar -xzf "$dl/pwsh.tar.gz" -C "$PREREQS_DIR/pwsh"
    chmod +x "$PREREQS_DIR/pwsh/pwsh"
    echo "OK PowerShell 7.7.1 ready."
  fi

  if (( need_jdk )); then
    echo ">  Downloading & verifying Temurin JDK 17.0.21.1+2..."
    download_and_verify "$JDK_URL" "$dl/jdk17.tar.gz" sha256 "$JDK_SHA256"
    rm -rf "$PREREQS_DIR/jdk17"
    mkdir -p "$PREREQS_DIR/jdk17"
    tar -xzf "$dl/jdk17.tar.gz" --strip-components=1 -C "$PREREQS_DIR/jdk17"
    echo "OK JDK 17 ready."
  fi

  detect_toolchain
  export_toolchain_env

  if (( need_sdk )); then
    local sdk_root="$PREREQS_DIR/android-sdk"
    if [[ ! -x "$sdk_root/cmdline-tools/latest/bin/sdkmanager" ]]; then
      echo ">  Downloading & verifying Android command-line tools..."
      download_and_verify "$SDK_URL" "$dl/cmdline-tools.zip" sha1 "$SDK_SHA1"
      rm -rf "$sdk_root/cmdline-tools"
      mkdir -p "$sdk_root/cmdline-tools"
      unzip -q "$dl/cmdline-tools.zip" -d "$sdk_root/cmdline-tools"
      mv "$sdk_root/cmdline-tools/cmdline-tools" "$sdk_root/cmdline-tools/latest"
    fi
    echo ">  Installing Android SDK packages (platform-tools, $SDK_PLATFORM, $SDK_BUILD_TOOLS)..."
    yes | "$sdk_root/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$sdk_root" --licenses >/dev/null 2>&1 || true
    "$sdk_root/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$sdk_root" "platform-tools" "$SDK_PLATFORM" "$SDK_BUILD_TOOLS"
    echo "OK Android SDK ready."
  fi

  rm -rf "$dl"
  detect_toolchain
  export_toolchain_env
  echo "** Linux prerequisites are ready."
}

ensure_ready_for_action() {
  local action="$1"
  detect_toolchain
  if [[ -z "$PWSH_BIN" || -z "$DETECTED_ADB" ]]; then
    install_prereqs prompt
  elif [[ "$action" == "Build" && ( -z "$DETECTED_JAVA_HOME" || -z "$DETECTED_ANDROID_HOME" ) ]]; then
    install_prereqs prompt
  fi
  detect_toolchain
  export_toolchain_env
  if [[ -z "$PWSH_BIN" ]]; then
    echo "ERROR: PowerShell 7 (pwsh) not found. Run './hackura.sh setup' first." >&2
    return 1
  fi
}

run_action() {
  local action="$1"
  shift || true
  ensure_ready_for_action "$action"
  "$PWSH_BIN" -NoLogo -NoProfile -File "$INSTALLER" -Action "$action" -AdbPath "$DETECTED_ADB" "$@"
}

# Automated guarded pipeline: Step 1 (Check) -> Step 2 (Compat MATCH) -> Step 3 (Build) -> Step 4 (Install).
# Exits immediately with non-zero status if ANY step fails or Compatibility does not match.
run_auto() {
  echo "=== Hackura Auto Flow (1.Check -> 2.Compat -> 3.Stage/Build -> 4.Install) ==="
  if [[ -f "$KIT_DIR/universal/HackuraVehicle.apk" && -f "$KIT_DIR/universal/build.json" ]]; then
    ensure_ready_for_action Check
  elif ! install_prereqs prompt; then
    echo "AUTO STOPPED: Prerequisites are not ready." >&2
    exit 1
  fi

  local log rc

  echo
  while true; do
    echo ">>> [Step 1/4] Checking car connection..."
    log="$(mktemp)"
    set +e
    run_action Check 2>&1 | tee "$log"
    rc=${PIPESTATUS[0]}
    set -e
    if (( rc == 0 )) && grep -q "Car connected:" "$log"; then
      rm -f "$log"
      break
    fi
    rm -f "$log"
    echo
    echo "[WAITING] Car not connected or not authorized over ADB yet." >&2
    echo "          Confirm USB Mode = ADB, tap 'Allow' on the Acura RSA prompt, and retry (without restarting ADB)." >&2
    if [[ ! -t 0 ]]; then
      echo "AUTO STOPPED at Step 1/4 (Check car): car not connected or not authorized over ADB." >&2
      exit 1
    fi
    local retry_ans retry_lc
    read -rp "Press [R] to Retry or [C] to Cancel [R/C]: " retry_ans || exit 1
    retry_lc="$(to_lower "$retry_ans")"
    if [[ "$retry_lc" == "c" || "$retry_lc" == "cancel" || "$retry_lc" == "q" ]]; then
      echo "AUTO STOPPED at Step 1/4 (cancelled by user)." >&2
      exit 1
    fi
  done

  echo
  echo ">>> [Step 2/4] Verifying head unit compatibility..."
  log="$(mktemp)"
  set +e
  run_action Compat 2>&1 | tee "$log"
  rc=${PIPESTATUS[0]}
  set -e
  if (( rc != 0 )) || ! grep -q "This head unit matches a tested head unit" "$log"; then
    rm -f "$log"
    echo "AUTO STOPPED at Step 2/4 (Compatibility): head unit did NOT match a tested profile. Send the report in installer/reports/ to the developer." >&2
    exit 1
  fi
  rm -f "$log"

  echo
  echo ">>> [Step 3/4] Preparing Universal Zero-OEM Hackura APK..."
  log="$(mktemp)"
  set +e
  run_action StageUniversal 2>&1 | tee "$log"
  rc=${PIPESTATUS[0]}
  set -e
  if (( rc != 0 )); then
    rm -f "$log"
    echo "AUTO STOPPED at Step 3/4 (Universal staging failed)." >&2
    exit 1
  fi
  if ! grep -q "UNIVERSAL_STAGED_READY" "$log"; then
    rm -f "$log"
    echo ">>> [Step 3/4] Building legacy per-owner Hackura from your car..."
    log="$(mktemp)"
    set +e
    run_action Build 2>&1 | tee "$log"
    rc=${PIPESTATUS[0]}
    set -e
    if (( rc != 0 )) || [[ ! -f "$KIT_DIR/installer/app/hackura.apk" || ! -f "$KIT_DIR/installer/app/build.json" ]] || ! grep -q "Built from your car and staged" "$log"; then
      rm -f "$log"
      echo "AUTO STOPPED at Step 3/4 (Build): APK build did not complete." >&2
      exit 1
    fi
  fi
  rm -f "$log"

  echo
  echo ">>> [Step 4/4] Installing Hackura on your car..."
  if ! run_action Install "$@"; then
    echo "AUTO STOPPED at Step 4/4 (Install): install failed or was cancelled." >&2
    exit 1
  fi

  echo
  echo "** AUTO COMPLETE: Steps 1-4 all succeeded."
}

usage() {
  cat <<'EOF'
Hackura Tester Kit (T400) - Linux CLI
Upstream: https://github.com/bustinjon/RDX-ReverseEngineering-public
Linux port contributed by: Yeremi Rosa (@yeskoldj)

Usage:
  ./hackura.sh auto [opts]           Run guarded full flow: 1.Check -> 2.Compat -> 3.Build -> 4.Install (exits on any failure)
  ./hackura.sh setup                 Download & verify Linux prerequisites into ./prereqs/ (run once on Wi-Fi)
  ./hackura.sh check                 Check connected car status over ADB
  ./hackura.sh compat                Check head unit compatibility (run first)
  ./hackura.sh build                 Pull car material and build your local APK
  ./hackura.sh install [opts]        Install or update the built APK on the car
  ./hackura.sh uninstall [opts]      Uninstall Hackura and restore car settings
  ./hackura.sh logs                  Copy Hackura car logs to installer/car-logs/
  ./hackura.sh devices               List phones seen by the car
  ./hackura.sh rename <ser> <name>   Rename a device on the car
  ./hackura.sh                       Open interactive menu
EOF
}

if [[ $# -eq 0 ]]; then
  while true; do
    echo
    echo "=== Hackura Tester Kit (T400) - Linux ==="
    echo "1) Check car          (connection status)"
    echo "2) Compatibility      (check head unit first)"
    echo "3) Build from car     (pull from car and build APK)"
    echo "4) Install / Update   (install APK and set permissions)"
    echo "5) Auto full flow     (1.Check -> 2.Compat -> 3.Build -> 4.Install; exits if any step fails)"
    echo "6) Setup toolchain    (download verified pwsh/JDK17/SDK on Wi-Fi)"
    echo "7) Uninstall          (remove app and restore settings)"
    echo "8) Copy car logs      (save logs from car)"
    echo "9) Phone & devices    (list phones)"
    echo "0) Exit"
    echo
    read -rp "Choose an option [0-9]: " choice || exit 0
    echo
    case "$choice" in
      1) run_action Check || true ;;
      2) run_action Compat || true ;;
      3) run_action Build || true ;;
      4) run_action Install || true ;;
      5) run_auto ;;
      6) install_prereqs all || true ;;
      7) run_action Uninstall || true ;;
      8) run_action SaveLogs || true ;;
      9) run_action Devices || true ;;
      0) exit 0 ;;
      "") continue ;;
      *) echo "Invalid option: $choice" >&2; continue ;;
    esac
    echo
    read -rp "Press Enter to return to the menu..." _ || exit 0
  done
fi

cmd="$(to_lower "$1")"
shift || true
case "$cmd" in
  auto)      run_auto "$@" ;;
  setup)     install_prereqs all ;;
  check)     run_action Check "$@" ;;
  compat)    run_action Compat "$@" ;;
  build)     run_action Build "$@" ;;
  install)   run_action Install "$@" ;;
  uninstall) run_action Uninstall "$@" ;;
  logs|savelogs) run_action SaveLogs "$@" ;;
  devices)   run_action Devices "$@" ;;
  rename)
    if [[ $# -lt 1 ]]; then
      echo "Usage: ./hackura.sh rename <DeviceSerial> [DeviceName]" >&2
      exit 1
    fi
    serial="$1"; shift
    name="${1:-}"
    run_action Rename -DeviceSerial "$serial" -DeviceName "$name"
    ;;
  -h|--help|help) usage ;;
  *)
    echo "Unknown command: $cmd" >&2
    usage
    exit 1
    ;;
esac
