#!/usr/bin/env bash
# Hackura Precision Edition (0.9-T400-mirror38 + Hackura Launcher v5.6.11) - Linux CLI Installer
# Supported vehicles: Acura RDX (2019-2021) & Acura TLX (2021-2023)
# Core Hackura by bustinjon: https://github.com/bustinjon/RDX-ReverseEngineering-public
# Precision Launcher, Hackura Launcher & Linux/Windows CLI by: Yeremi Rosa (@yeskoldj)
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
RDX_KIT="$ROOT_DIR/rdx-kit"
RDX_SCRIPT="$RDX_KIT/hackura.sh"
PHONE_DIR="$ROOT_DIR/phone-app"
PHONE_APK="$PHONE_DIR/HackuraLauncher.apk"
PHONE_BUILD="$PHONE_DIR/build-phone-app.sh"
PHONE_PKG="com.ysk.hackuracast"

find_adb() {
  if [[ -x "$RDX_KIT/prereqs/android-sdk/platform-tools/adb" ]]; then
    echo "$RDX_KIT/prereqs/android-sdk/platform-tools/adb"
  elif [[ -x "$HOME/HackuraKit-T400/prereqs/android-sdk/platform-tools/adb" ]]; then
    echo "$HOME/HackuraKit-T400/prereqs/android-sdk/platform-tools/adb"
  elif command -v adb >/dev/null 2>&1; then
    command -v adb
  else
    echo ""
  fi
}

ensure_toolchain() {
  "$RDX_SCRIPT" setup
}

install_rdx() {
  echo "=== [Acura RDX / TLX] Installing Hackura Precision Launcher 0.9-T400-mirror38 (Check -> Compat -> Build -> Install) ==="
  "$RDX_SCRIPT" auto "$@"
}

build_phone_apk() {
  if [[ ! -x "$PHONE_BUILD" ]]; then
    echo "ERROR: Phone build script not found: $PHONE_BUILD" >&2
    return 1
  fi
  echo "=== [Phone] Building HackuraLauncher.apk ==="
  "$PHONE_BUILD"
}

detect_phone_serial() {
  local adb="$1"
  local line serial state
  local phones=()
  local unauth=()

  while IFS= read -r line; do
    [[ -z "$line" || "$line" == List* ]] && continue
    serial="$(echo "$line" | awk '{print $1}')"
    state="$(echo "$line" | awk '{print $2}')"
    [[ -z "$serial" || -z "$state" ]] && continue
    if [[ "$state" == "unauthorized" || "$state" == "offline" ]]; then
      unauth+=("$serial ($state)")
      continue
    fi
    [[ "$state" != "device" ]] && continue
    # Skip the Honda/Acura head unit so we never install the phone app onto the car.
    if "$adb" -s "$serial" shell pm path com.honda.settings 2>/dev/null | grep -q "^package:"; then
      continue
    fi
    phones+=("$serial")
  done < <("$adb" devices 2>/dev/null)

  if (( ${#phones[@]} == 0 )); then
    if (( ${#unauth[@]} > 0 )); then
      echo "WARN: Device detected but not authorized: ${unauth[*]}" >&2
      echo "      Unlock your phone and tap 'Allow USB debugging' (Always allow)." >&2
    fi
    return 1
  fi

  if (( ${#phones[@]} == 1 )); then
    echo "${phones[0]}"
    return 0
  fi

  echo "Multiple Android phones detected:" >&2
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
  echo "ERROR: Invalid selection." >&2
  return 1
}

install_phone() {
  local adb
  adb="$(find_adb)"
  if [[ -z "$adb" ]]; then
    echo ">  adb not found yet; running toolchain setup..."
    ensure_toolchain
    adb="$(find_adb)"
  fi
  if [[ -z "$adb" ]]; then
    echo "ERROR: adb is still unavailable." >&2
    return 1
  fi

  if [[ ! -f "$PHONE_APK" ]]; then
    build_phone_apk
  fi
  if [[ ! -f "$PHONE_APK" ]]; then
    echo "ERROR: HackuraLauncher.apk not found at $PHONE_APK" >&2
    return 1
  fi

  echo "=== [Phone] Installing Hackura Launcher v5.6.11 onto your Android phone ==="
  "$adb" start-server >/dev/null 2>&1 || true

  local serial=""
  if ! serial="$(detect_phone_serial "$adb")"; then
    echo "No Android phone detected yet (Honda head unit is ignored automatically)."
    echo "1. Plug your Android phone into this laptop via USB (USB debugging enabled)."
    echo "2. Unlock the phone and tap 'Allow' on the USB debugging prompt."
    read -rp "Press Enter once your phone is connected (or Ctrl+C to cancel)..." _
    "$adb" kill-server >/dev/null 2>&1 || true
    "$adb" start-server >/dev/null 2>&1 || true
    sleep 1
    if ! serial="$(detect_phone_serial "$adb")"; then
      echo "ERROR: Phone still not found or unauthorized over ADB." >&2
      echo "       If 'adb devices' shows 'no permissions', install android-udev rules and reload udev." >&2
      return 1
    fi
  fi

  local model android_ver
  model="$("$adb" -s "$serial" shell getprop ro.product.model 2>/dev/null | tr -d '\r')"
  android_ver="$("$adb" -s "$serial" shell getprop ro.build.version.release 2>/dev/null | tr -d '\r')"
  echo "[OK]   Phone detected: ${model:-Android} (Android ${android_ver:-?}, serial ...${serial: -4})"
  echo "[STEP] Installing Hackura Launcher v5.6.11..."
  local install_out
  if ! install_out="$("$adb" -s "$serial" install -r "$PHONE_APK" 2>&1)"; then
    echo "[ERROR] adb install failed:" >&2
    echo "$install_out" >&2
    return 1
  fi

  if "$adb" -s "$serial" shell pm path "$PHONE_PKG" 2>/dev/null | grep -q "^package:"; then
    echo "[OK]   Hackura Launcher v5.6.11 ($PHONE_PKG) installed and verified on ${model:-your phone}."
  else
    echo "[ERROR] Install finished but $PHONE_PKG was not found on the phone." >&2
    return 1
  fi
}

run_full_auto() {
  echo "================================================================="
  echo " Hackura Precision Edition — Full Guided Install (RDX/TLX + Phone)"
  echo "================================================================="
  echo "Stage 1/3: Verify Linux toolchain (pwsh, JDK 17, Android SDK)"
  echo "Stage 2/3: Install Hackura 0.9-T400-mirror38 on Acura RDX / TLX (ADB mode)"
  echo "Stage 3/3: Install Hackura Launcher v5.6.11 on your Android phone"
  echo

  echo ">>> [Stage 1/3] Checking toolchain..."
  if ! ensure_toolchain; then
    echo "AUTO STOPPED at Stage 1/3 (Toolchain setup failed)." >&2
    exit 1
  fi

  echo
  echo ">>> [Stage 2/3] Acura RDX / TLX Head Unit (0.9-T400-mirror38)"
  echo "Make sure the car is parked, phone UNPLUGGED, USB Mode = ADB, and laptop connected to the car."
  read -rp "Press Enter when the laptop is connected to the vehicle..." _
  if ! install_rdx "$@"; then
    echo "AUTO STOPPED at Stage 2/3 (Vehicle install failed or Compat did not match)." >&2
    exit 1
  fi

  echo
  echo ">>> [Stage 3/3] Android Phone (Hackura Launcher v5.6.11)"
  echo "1. Unplug the laptop from the car."
  echo "2. Plug your Android phone into this laptop with USB debugging enabled."
  read -rp "Press Enter when your Android phone is connected..." _
  if ! install_phone; then
    echo "AUTO STOPPED at Stage 3/3 (Phone APK install failed)." >&2
    exit 1
  fi

  echo
  echo "================================================================="
  echo " ALL DONE! Acura RDX/TLX (0.9-T400-mirror38) & Phone (Hackura Launcher v5.6.11) are ready."
  echo "================================================================="
  echo "Next steps in the car:"
  echo "  1. Unplug your laptop and power the car OFF and back ON (power-cycling exits ADB and restores CarPlay/AA automatically)."
  echo "  2. Important: disable Acura Wi-Fi Auto Download (Home -> System Updates -> MENU -> Auto Download) and decline factory OTA install prompts while Hackura is installed."
  echo "  3. Open Hackura Launcher on your phone -> tap 'Connect Hands-Free Standby'."
  echo "  4. Use Precision Launcher on your RDX/TLX to switch between Android Auto, YouTube, Plex, Spotify & more."
  echo "  5. Side Panel toggles between Android Auto and Precision Launcher anytime."
}

usage() {
  cat <<'EOF'
Hackura Precision Edition (0.9-T400-mirror38 + Hackura Launcher v5.6.11) - Linux Installer
Supported vehicles: Acura RDX (2019-2021) & Acura TLX (2021-2023)
Upstream: https://github.com/bustinjon/RDX-ReverseEngineering-public

Usage:
  ./install-hackura-launcher.sh auto           Full guided install: Toolchain -> RDX/TLX -> Phone
  ./install-hackura-launcher.sh vehicle        Guarded RDX/TLX install: Check -> Compat -> Build -> Install
                                               (aliases: car, rdx, tlx)
  ./install-hackura-launcher.sh phone          Install Hackura Launcher v5.6.11 onto connected Android phone
  ./install-hackura-launcher.sh build-phone    Rebuild HackuraLauncher.apk from phone-app/ source
  ./install-hackura-launcher.sh setup          Download & verify Linux prerequisites into rdx-kit/prereqs/
  ./install-hackura-launcher.sh vehicle-menu   Open RDX/TLX tools menu (Check/Compat/Uninstall/Logs/etc.)
                                               (alias: rdx-menu)
  ./install-hackura-launcher.sh                Open interactive menu
EOF
}

if [[ $# -eq 0 ]]; then
  while true; do
    echo
    echo "=== Hackura Precision Edition (Acura RDX / TLX + Phone) ==="
    echo "1) Full Auto Install       (Toolchain -> RDX/TLX 0.9-T400-mirror38 -> Phone v5.6.11)"
    echo "2) Install Vehicle Only    (Check -> Compat -> Build -> Install on Acura RDX / TLX)"
    echo "3) Install Phone Only      (Install Hackura Launcher v5.6.11 on Android phone via ADB)"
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
      3) install_phone || true ;;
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

cmd="${1,,}"
shift || true
case "$cmd" in
  auto)                  run_full_auto "$@" ;;
  vehicle|car|rdx|tlx)   install_rdx "$@" ;;
  phone)                 install_phone "$@" ;;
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
