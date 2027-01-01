#!/usr/bin/env bash
# Hackura Precision Edition (0.9-T400-mirror62 + Hackura Launcher v5.6.37) - Linux & macOS Installer
# Supported vehicles: Acura RDX (2019-2021) & Acura TLX (2021-2023)
# Core Hackura by bustinjon: https://github.com/bustinjon/RDX-ReverseEngineering-public
# Precision Launcher, Hackura Launcher & CLI Installers by: Yeremi Rosa (@yeskoldj)
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
RDX_KIT="$ROOT_DIR/rdx-kit"
RDX_SCRIPT="$RDX_KIT/hackura.sh"
UNIVERSAL_APK="$RDX_KIT/universal/HackuraVehicle.apk"
PHONE_DIR="$ROOT_DIR/phone-app"
PHONE_APK="$PHONE_DIR/HackuraLauncher.apk"
PHONE_BUILD="$PHONE_DIR/build-phone-app.sh"
PHONE_PKG="com.ysk.hackuracast"
VEH_LABEL="0.9-T400-mirror62"
PHONE_LABEL="v5.6.37"
OS_NAME="$(uname -s 2>/dev/null || echo Linux)"
ADB_AUTH_TIMEOUT_SEC="${HACKURA_ADB_AUTH_TIMEOUT_SEC:-120}"
ADB_AUTH_POLL_SEC="${HACKURA_ADB_POLL_SEC:-1}"

# macOS ships GNU Bash 3.2, which does not support ${var,,} or ${var^^}. Use POSIX tr everywhere.
to_lower() { printf '%s' "$1" | tr '[:upper:]' '[:lower:]'; }
to_upper() { printf '%s' "$1" | tr '[:lower:]' '[:upper:]'; }

find_adb() {
  if [[ -x "$RDX_KIT/prereqs/android-sdk/platform-tools/adb" ]]; then
    echo "$RDX_KIT/prereqs/android-sdk/platform-tools/adb"
  elif [[ -x "$HOME/HackuraKit-T400/prereqs/android-sdk/platform-tools/adb" ]]; then
    echo "$HOME/HackuraKit-T400/prereqs/android-sdk/platform-tools/adb"
  elif [[ -x "$HOME/Library/Android/sdk/platform-tools/adb" ]]; then
    echo "$HOME/Library/Android/sdk/platform-tools/adb"
  elif [[ -x "/opt/homebrew/bin/adb" ]]; then
    echo "/opt/homebrew/bin/adb"
  elif [[ -x "/usr/local/bin/adb" ]]; then
    echo "/usr/local/bin/adb"
  elif command -v adb >/dev/null 2>&1; then
    command -v adb
  else
    echo ""
  fi
}

ensure_toolchain() {
  if [[ -f "$UNIVERSAL_APK" ]] && [[ -n "$(find_adb)" ]] && command -v pwsh >/dev/null 2>&1; then
    echo "[OK]   Universal Zero-OEM package detected + adb & pwsh ready (skipping JDK/SDK download)."
    return 0
  fi
  "$RDX_SCRIPT" setup
}

install_rdx() {
  if [[ -f "$UNIVERSAL_APK" ]]; then
    echo "=== [Acura RDX / TLX] Installing Hackura Precision Launcher $VEH_LABEL (Universal Zero-OEM fast path) ==="
  else
    echo "=== [Acura RDX / TLX] Installing Hackura Precision Launcher $VEH_LABEL (Check -> Compat -> Build -> Install) ==="
  fi
  "$RDX_SCRIPT" auto "$@"
}

build_phone_apk() {
  if [[ ! -x "$PHONE_BUILD" ]]; then
    echo "[ERROR] Phone build script not found: $PHONE_BUILD" >&2
    return 1
  fi
  echo "[STEP] Building HackuraLauncher.apk ($PHONE_LABEL)..."
  "$PHONE_BUILD"
}

# Echoes one of:
#   PHONE:<serial>
#   UNAUTH:<summary>
#   OFFLINE:<summary>
#   NO_PERMS:<summary>
#   DAEMON_ERR:<detail>
#   CAR_ONLY
#   NONE
#   MULTI:<serial1>|<serial2>...
inspect_phone_state() {
  local adb="$1"
  local raw rc=0
  raw="$("$adb" devices 2>&1)" || rc=$?
  # Note: a one-time "adb server version ... killing..." that succeeds with rc=0 and prints "List of devices attached" is NOT a daemon error.
  if (( rc != 0 )) || (echo "$raw" | grep -qiE 'cannot connect to daemon|failed to start daemon|protocol fault|could not read ok from ADB Server|daemon still not running' && ! echo "$raw" | grep -q 'List of devices attached'); then
    local detail
    detail="$(echo "$raw" | head -n 2 | tr '\n' ' ' | sed 's/  */ /g')"
    echo "DAEMON_ERR:${detail:-adb devices failed (rc=$rc)}"
    return 0
  fi

  local line serial state
  local phones=()
  local unauth=()
  local offline=()
  local noperms=()
  local car_seen=0

  while IFS= read -r line; do
    [[ -z "$line" || "$line" == List* || "$line" == \*daemon* || "$line" == adb\ server\ version* ]] && continue
    serial="$(echo "$line" | awk '{print $1}')"
    state="$(echo "$line" | awk '{print $2}')"
    [[ -z "$serial" || -z "$state" ]] && continue
    if echo "$line" | grep -qi 'no permissions'; then
      noperms+=("$serial")
      continue
    fi
    if [[ "$state" == "unauthorized" ]]; then
      unauth+=("$serial")
      continue
    fi
    if [[ "$state" == "offline" ]]; then
      offline+=("$serial")
      continue
    fi
    [[ "$state" != "device" ]] && continue
    # Skip the Honda/Acura head unit so we never install the phone app onto the car.
    if "$adb" -s "$serial" shell pm path com.honda.settings 2>/dev/null | grep -q "^package:"; then
      car_seen=1
      continue
    fi
    phones+=("$serial")
  done <<< "$raw"

  if (( ${#phones[@]} == 1 )); then
    echo "PHONE:${phones[0]}"
  elif (( ${#phones[@]} > 1 )); then
    local joined
    joined="$(IFS='|'; echo "${phones[*]}")"
    echo "MULTI:$joined"
  elif (( ${#unauth[@]} > 0 )); then
    echo "UNAUTH:${unauth[*]}"
  elif (( ${#offline[@]} > 0 )); then
    echo "OFFLINE:${offline[*]}"
  elif (( ${#noperms[@]} > 0 )); then
    echo "NO_PERMS:${noperms[*]}"
  elif (( car_seen == 1 )); then
    echo "CAR_ONLY"
  else
    echo "NONE"
  fi
}

# Polls for phone RSA authorization without EVER calling adb kill-server.
# Echoes final state string (PHONE:..., MULTI:..., OFFLINE:..., DAEMON_ERR:..., CANCELLED, TIMEOUT).
wait_for_phone_auth() {
  local adb="$1"
  local timeout="${ADB_AUTH_TIMEOUT_SEC:-120}"
  local poll="${ADB_AUTH_POLL_SEC:-1}"
  local sim_step="${HACKURA_ADB_SIM_STEP_SEC:-0}"
  local start_ts now_ts elapsed=0 rem
  start_ts="$(date +%s)"
  local announced=0 disconnected=0 last_rem=-1

  while true; do
    local state_str kind payload
    state_str="$(inspect_phone_state "$adb")"
    kind="${state_str%%:*}"
    payload="${state_str#*:}"

    case "$kind" in
      PHONE|MULTI|DAEMON_ERR|OFFLINE)
        if (( announced == 1 )); then
          echo >&2
          if [[ "$kind" == "PHONE" ]]; then
            echo "[OK]   Phone USB debugging authorization accepted. Resuming automatically..." >&2
          fi
        fi
        echo "$state_str"
        return 0
        ;;
    esac

    if (( announced == 0 )); then
      announced=1
      echo >&2
      echo "[WAITING] Phone connected (${payload:-USB device}) — waiting for USB debugging authorization (up to ${timeout}s)." >&2
      echo "          1. Unlock your phone screen." >&2
      echo "          2. Check 'Always allow from this computer' and tap 'Allow'." >&2
      echo "          3. Do NOT unplug the cable or restart ADB while the prompt is open." >&2
      echo "          Press [C] or Ctrl+C at any time to cancel." >&2
    fi

    if [[ "$kind" == "NONE" && "$disconnected" == "0" ]]; then
      disconnected=1
      echo "[WARN] USB device disconnected while waiting for authorization; watching for reconnection..." >&2
    elif [[ "$kind" == "UNAUTH" && "$disconnected" == "1" ]]; then
      disconnected=0
      echo "[INFO] USB device reconnected; still waiting for 'Allow' on your phone..." >&2
    fi

    if (( sim_step > 0 )); then
      rem=$(( timeout - elapsed ))
    else
      now_ts="$(date +%s)"
      elapsed=$(( now_ts - start_ts ))
      rem=$(( timeout - elapsed ))
    fi
    (( rem < 0 )) && rem=0

    if (( rem == 0 )); then
      echo >&2
      echo "[WARN] Timed out after ${timeout}s waiting for USB debugging authorization." >&2
      echo "TIMEOUT"
      return 0
    fi

    if (( rem != last_rem )); then
      last_rem="$rem"
      if [[ -t 2 ]]; then
        printf "\r  Waiting for USB debugging authorization... %3ds remaining (press C to cancel)   " "$rem" >&2
      elif (( rem == timeout || rem % 15 == 0 || rem <= 5 )); then
        echo "[INFO] Waiting for USB debugging authorization... ${rem}s remaining" >&2
      fi
    fi

    if [[ -t 0 ]]; then
      local key="" key_lc=""
      if IFS= read -r -s -t "$poll" -n 1 key 2>/dev/null; then
        key_lc="$(to_lower "$key")"
        if [[ "$key_lc" == "c" || "$key_lc" == "q" || "$key" == $'\e' ]]; then
          echo >&2
          echo "[INFO] Authorization wait cancelled by user." >&2
          echo "CANCELLED"
          return 0
        fi
      fi
    else
      sleep "$poll"
    fi

    if (( sim_step > 0 )); then
      elapsed=$(( elapsed + sim_step ))
    fi
  done
}

choose_multi_phone() {
  local adb="$1"
  local joined="$2"
  local IFS='|'
  local phones=()
  read -r -a phones <<< "$joined"
  echo "[WAITING] Multiple Android phones detected:" >&2
  local i model
  for i in "${!phones[@]}"; do
    model="$("$adb" -s "${phones[$i]}" shell getprop ro.product.model 2>/dev/null | tr -d '\r')"
    echo "  $((i + 1))) ${phones[$i]} (${model:-Android})" >&2
  done
  local pick
  read -rp "Choose phone [1-${#phones[@]}]: " pick
  if [[ "$pick" =~ ^[0-9]+$ ]] && (( pick >= 1 && pick <= ${#phones[@]} )); then
    echo "${phones[$((pick - 1))]}"
    return 0
  fi
  echo "[ERROR] Invalid selection." >&2
  return 1
}

install_phone() {
  local allow_skip="${1:-0}"
  local adb
  adb="$(find_adb)"
  if [[ -z "$adb" ]]; then
    echo "[STEP] adb not found yet; running toolchain setup..."
    ensure_toolchain
    adb="$(find_adb)"
  fi
  if [[ -z "$adb" ]]; then
    echo "[ERROR] adb is still unavailable." >&2
    if [[ "$OS_NAME" == "Darwin" ]]; then
      echo "        Install via Homebrew: brew install --cask android-platform-tools" >&2
    fi
    return 1
  fi

  if [[ ! -f "$PHONE_APK" ]]; then
    build_phone_apk
  fi
  if [[ ! -f "$PHONE_APK" ]]; then
    echo "[ERROR] HackuraLauncher.apk not found at $PHONE_APK" >&2
    return 1
  fi

  echo "=== [Phone] Installing Hackura Launcher $PHONE_LABEL onto your Android phone ==="
  "$adb" start-server >/dev/null 2>&1 || true

  local serial=""
  local offline_tried=0
  while true; do
    local state_str kind payload
    state_str="$(inspect_phone_state "$adb")"
    kind="${state_str%%:*}"
    payload="${state_str#*:}"

    if [[ "$kind" == "UNAUTH" && "${ADB_AUTH_TIMEOUT_SEC:-120}" -gt 0 ]]; then
      state_str="$(wait_for_phone_auth "$adb")"
      kind="${state_str%%:*}"
      payload="${state_str#*:}"
    fi

    if [[ "$kind" == "OFFLINE" && "$offline_tried" == "0" ]]; then
      offline_tried=1
      echo "[STEP] Detected an offline ADB device; attempting gentle ADB reconnect..."
      "$adb" reconnect offline >/dev/null 2>&1 || true
      sleep 1
      continue
    fi

    case "$kind" in
      PHONE)
        serial="$payload"
        break
        ;;
      MULTI)
        if serial="$(choose_multi_phone "$adb" "$payload")"; then
          break
        fi
        ;;
      CANCELLED)
        echo "[INFO] Phone installation cancelled."
        return 1
        ;;
      DAEMON_ERR)
        echo
        echo "[WARN] ADB daemon error: $payload"
        echo "[STEP] Attempting automatic ADB daemon restart (confirmed daemon failure)..."
        "$adb" kill-server >/dev/null 2>&1 || true
        sleep 1
        "$adb" start-server >/dev/null 2>&1 || true
        offline_tried=0
        continue
        ;;
      UNAUTH|TIMEOUT)
        echo
        echo "[WAITING] Phone USB debugging is still not authorized."
        echo "          1. Unlock your phone screen and tap 'Allow' (check 'Always allow from this computer')."
        echo "          2. Choose [R] Retry to keep waiting without resetting the prompt, or [K] Restart ADB if the prompt vanished."
        ;;
      OFFLINE)
        echo
        echo "[WAITING] Phone appears OFFLINE ($payload)."
        echo "          1. Unplug and replug the USB cable (avoid charge-only cables)."
        echo "          2. Toggle USB Debugging OFF/ON if needed."
        ;;
      NO_PERMS)
        echo
        echo "[WAITING] Linux USB permission error ('no permissions') for device ($payload)."
        echo "          Install android-udev rules (or run: sudo '$adb' kill-server && sudo '$adb' start-server), then choose [R] Retry."
        ;;
      CAR_ONLY)
        echo
        echo "[WAITING] Only the Acura head unit is connected; no Android phone detected yet."
        echo "          1. Unplug the laptop from the car (Stage 1 is already complete)."
        echo "          2. Plug your Android phone in with USB debugging enabled."
        ;;
      *)
        echo
        echo "[WAITING] Android phone not detected."
        echo "          Connect your phone with a data USB cable, enable USB debugging, unlock it, and tap Allow."
        if [[ "$OS_NAME" == "Linux" ]]; then
          echo "          (Linux tip: if 'adb devices' shows 'no permissions', install android-udev rules.)"
        fi
        ;;
    esac

    echo
    echo "  [R] Retry (without restarting ADB)"
    echo "  [K] Restart ADB server (manual troubleshooting only)"
    if [[ "$allow_skip" == "1" ]]; then
      echo "  [S] Skip phone installation (keep Vehicle install intact)"
    fi
    echo "  [C] Cancel"
    local action="" action_uc=""
    read -rp "Choose [R/K/S/C]: " action || return 1
    action_uc="$(to_upper "$action")"
    case "$action_uc" in
      ""|R)
        offline_tried=0
        ;;
      K)
        "$adb" kill-server >/dev/null 2>&1 || true
        sleep 1
        "$adb" start-server >/dev/null 2>&1 || true
        offline_tried=0
        ;;
      S)
        if [[ "$allow_skip" == "1" ]]; then
          echo "[OK]   Skipped phone installation. Vehicle installation remains intact."
          return 2
        fi
        ;;
      C)
        echo "[INFO] Phone installation cancelled."
        return 1
        ;;
    esac
  done

  local model android_ver
  model="$("$adb" -s "$serial" shell getprop ro.product.model 2>/dev/null | tr -d '\r')"
  android_ver="$("$adb" -s "$serial" shell getprop ro.build.version.release 2>/dev/null | tr -d '\r')"
  echo "[OK]   Phone detected: ${model:-Android} (Android ${android_ver:-?}, serial ...${serial: -4})"
  echo "[STEP] Installing Hackura Launcher $PHONE_LABEL..."
  local install_out
  if ! install_out="$("$adb" -s "$serial" install -r "$PHONE_APK" 2>&1)"; then
    echo "[ERROR] adb install failed:" >&2
    echo "$install_out" >&2
    if echo "$install_out" | grep -qi "INSTALL_FAILED_UPDATE_INCOMPATIBLE"; then
      echo "        Signing mismatch: uninstall any older test build of Hackura Launcher on your phone first." >&2
    fi
    return 1
  fi

  if "$adb" -s "$serial" shell pm path "$PHONE_PKG" 2>/dev/null | grep -q "^package:"; then
    echo "[OK]   Hackura Launcher $PHONE_LABEL ($PHONE_PKG) installed and verified on ${model:-your phone}."
  else
    echo "[ERROR] Install finished but $PHONE_PKG was not found on the phone." >&2
    return 1
  fi
}

run_full_auto() {
  echo "================================================================="
  echo " Hackura Precision Edition — Full Guided Install (RDX/TLX + Phone)"
  echo "================================================================="
  echo "Platform:  $OS_NAME"
  echo "Stage 1/3: Verify toolchain (pwsh + adb; JDK/SDK only if building from source)"
  echo "Stage 2/3: Install Hackura $VEH_LABEL on Acura RDX / TLX (ADB mode)"
  echo "Stage 3/3: Install Hackura Launcher $PHONE_LABEL on your Android phone"
  echo

  echo "[STEP] [Stage 1/3] Checking toolchain..."
  if ! ensure_toolchain; then
    echo "[ERROR] AUTO STOPPED at Stage 1/3 (Toolchain setup failed)." >&2
    exit 1
  fi

  echo
  echo "[STEP] [Stage 2/3] Acura RDX / TLX Head Unit ($VEH_LABEL)"
  echo "Make sure the car is parked, phone UNPLUGGED, USB Mode = ADB, and laptop connected to the car."
  read -rp "Press Enter when the laptop is connected to the vehicle..." _
  if ! install_rdx "$@"; then
    echo "[ERROR] AUTO STOPPED at Stage 2/3 (Vehicle install failed or Compat did not match)." >&2
    exit 1
  fi
  echo "[OK]   Vehicle installation completed ($VEH_LABEL)."

  echo
  echo "[STEP] [Stage 3/3] Android Phone (Hackura Launcher $PHONE_LABEL)"
  echo "1. Unplug the laptop from the car (Stage 2 will NOT be reinstalled if you retry)."
  echo "2. Plug your Android phone into this laptop with USB debugging enabled."
  read -rp "Press Enter when your Android phone is connected..." _
  local phone_rc=0
  install_phone 1 || phone_rc=$?
  if (( phone_rc == 1 )); then
    echo "[WARN] Phone installation was not completed. Your Acura vehicle installation is ALREADY complete." >&2
    echo "       Run './install-hackura-launcher.sh phone' anytime to finish only the phone step." >&2
    exit 1
  fi

  echo
  echo "================================================================="
  if (( phone_rc == 2 )); then
    echo " VEHICLE READY ($VEH_LABEL)! Install Phone ($PHONE_LABEL) later via './install-hackura-launcher.sh phone'."
  else
    echo " ALL DONE! Acura RDX/TLX ($VEH_LABEL) & Phone (Hackura Launcher $PHONE_LABEL) are ready."
  fi
  echo "================================================================="
  echo "Next steps in the car:"
  echo "  1. Unplug your laptop and power the car OFF and back ON (exits ADB and restores CarPlay/AA automatically)."
  echo "  2. Important: disable Acura Wi-Fi Auto Download (Home -> System Updates -> MENU -> Auto Download) and decline factory OTA install prompts while Hackura is installed."
  echo "  3. Open Hackura Launcher on your phone -> tap 'Connect Hands-Free Standby'."
  echo "  4. Use Precision Launcher on your RDX/TLX to switch between Android Auto, YouTube, Plex, Spotify & more."
  echo "  5. Side Panel toggles between Android Auto and Precision Launcher anytime."
}

usage() {
  cat <<EOF
Hackura Precision Edition ($VEH_LABEL + Hackura Launcher $PHONE_LABEL) - Linux & macOS Installer
Supported vehicles: Acura RDX (2019-2021) & Acura TLX (2021-2023)
Upstream: https://github.com/bustinjon/RDX-ReverseEngineering-public

Usage:
  ./install-hackura-launcher.sh auto           Full guided install: Toolchain -> RDX/TLX -> Phone
  ./install-hackura-launcher.sh vehicle        Guarded RDX/TLX install: Check -> Compat -> Stage/Build -> Install
                                               (aliases: car, rdx, tlx)
  ./install-hackura-launcher.sh phone          Install Hackura Launcher $PHONE_LABEL onto connected Android phone
  ./install-hackura-launcher.sh build-phone    Rebuild HackuraLauncher.apk from phone-app/ source
  ./install-hackura-launcher.sh setup          Download & verify prerequisites into rdx-kit/prereqs/
  ./install-hackura-launcher.sh vehicle-menu   Open RDX/TLX tools menu (Check/Compat/Uninstall/Logs/etc.)
                                               (alias: rdx-menu)
  ./install-hackura-launcher.sh                Open interactive menu
EOF
}

if [[ $# -eq 0 ]]; then
  while true; do
    echo
    echo "=== Hackura Precision Edition (Acura RDX / TLX + Phone) ==="
    echo "1) Full Auto Install       (Toolchain -> RDX/TLX $VEH_LABEL -> Phone $PHONE_LABEL)"
    echo "2) Install Vehicle Only    (Check -> Compat -> Stage/Build -> Install on Acura RDX / TLX)"
    echo "3) Install Phone Only      (Install Hackura Launcher $PHONE_LABEL on Android phone via ADB)"
    echo "4) Rebuild Phone APK       (Compile & sign HackuraLauncher.apk from source)"
    echo "5) Setup Toolchain         (Check/download pwsh, JDK 17, Android SDK)"
    echo "6) Vehicle Tools Menu      (Check, Compat, Uninstall, Car Logs, Devices)"
    echo "0) Exit"
    echo
    read -rp "Choose an option [0-6]: " choice || exit 0
    echo
    case "$choice" in
      1) run_full_auto ;;
      2) install_rdx || true ;;
      3) install_phone 0 || true ;;
      4) build_phone_apk || true ;;
      5) ensure_toolchain || true ;;
      6) "$RDX_SCRIPT" || true ;;
      0) exit 0 ;;
      "") continue ;;
      *) echo "Invalid option: $choice" >&2; continue ;;
    esac
    echo
    read -rp "Press Enter to return to the menu..." _ || exit 0
  done
fi

cmd="$(echo "$1" | tr '[:upper:]' '[:lower:]')"
shift || true
case "$cmd" in
  auto)                  run_full_auto "$@" ;;
  vehicle|car|rdx|tlx)   install_rdx "$@" ;;
  phone)                 install_phone 0 ;;
  build-phone)           build_phone_apk "$@" ;;
  setup)                 ensure_toolchain ;;
  vehicle-menu|rdx-menu) exec "$RDX_SCRIPT" "$@" ;;
  -h|--help|help)        usage ;;
  *)
    echo "Unknown command: $cmd" >&2
    usage
    exit 1
    ;;
esac
