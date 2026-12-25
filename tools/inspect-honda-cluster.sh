#!/usr/bin/env bash
# Read-only ADB inspection of Honda/Acura navigation & cluster (MID/HUD) APIs on 2019-2021 RDX / 2021-2023 TLX.
# Makes ZERO writes or changes to the vehicle. Outputs a report in ./rdx-cluster-inspect/REPORT.txt.
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR="${1:-$ROOT_DIR/rdx-cluster-inspect}"
mkdir -p "$OUT_DIR/pulled"

find_adb() {
  if [[ -x "$ROOT_DIR/rdx-kit/prereqs/android-sdk/platform-tools/adb" ]]; then
    echo "$ROOT_DIR/rdx-kit/prereqs/android-sdk/platform-tools/adb"
  elif command -v adb >/dev/null 2>&1; then
    command -v adb
  else
    echo ""
  fi
}

ADB="$(find_adb)"
if [[ -z "$ADB" ]]; then
  echo "ERROR: adb not found. Run ./install-hackura-launcher.sh setup first." >&2
  exit 1
fi

DEXDUMP="$ROOT_DIR/rdx-kit/prereqs/android-sdk/build-tools/32.0.0/dexdump"
JAVAP="$ROOT_DIR/rdx-kit/prereqs/jdk17/bin/javap"
[[ -x "$DEXDUMP" ]] || DEXDUMP="$(command -v dexdump 2>/dev/null || true)"
[[ -x "$JAVAP" ]] || JAVAP="$(command -v javap 2>/dev/null || true)"

echo "=== Searching for Acura/Honda head unit over ADB (read-only) ==="
"$ADB" start-server >/dev/null 2>&1 || true
SERIAL=""
while IFS= read -r line; do
  [[ -z "$line" || "$line" == List* ]] && continue
  s="$(echo "$line" | awk '{print $1}')"
  st="$(echo "$line" | awk '{print $2}')"
  [[ "$st" != "device" ]] && continue
  if "$ADB" -s "$s" shell pm path com.honda.settings 2>/dev/null | grep -q "^package:"; then
    SERIAL="$s"
    break
  fi
done < <("$ADB" devices 2>/dev/null)

if [[ -z "$SERIAL" ]]; then
  echo "ERROR: Acura head unit not detected over ADB (phone devices are skipped)." >&2
  echo "Connect laptop to car USB port with car USB Mode = ADB, then re-run." >&2
  exit 1
fi

REPORT="$OUT_DIR/REPORT.txt"
{
  echo "=== RDX/TLX Read-Only Cluster & Navigation API Report ==="
  echo "Date: $(date -Iseconds)"
  echo "Build: $("$ADB" -s "$SERIAL" shell getprop ro.build.fingerprint | tr -d '\r')"
  echo "Android: $("$ADB" -s "$SERIAL" shell getprop ro.build.version.release | tr -d '\r') (API $("$ADB" -s "$SERIAL" shell getprop ro.build.version.sdk | tr -d '\r'))"
  echo

  echo "=== 1. /system/framework Honda/Acura JARs ==="
  "$ADB" -s "$SERIAL" shell 'ls -la /system/framework/*honda* /system/framework/*acura* /system/framework/*navi* /system/framework/*meter* /system/framework/*cluster* /system/framework/*most* 2>/dev/null || true' | tr -d '\r'
  echo

  echo "=== 2. Relevant Honda/Acura Packages (nav / media / meter / hud / cluster / most) ==="
  "$ADB" -s "$SERIAL" shell pm list packages 2>/dev/null | tr -d '\r' | grep -iE 'honda|acura|nav|meter|cluster|hud|most|media|msm' | sort
  echo

  echo "=== 3. Active System Services (nav / meter / hud / cluster / most / media) ==="
  "$ADB" -s "$SERIAL" shell service list 2>/dev/null | tr -d '\r' | grep -iE 'honda|acura|nav|meter|cluster|hud|most|media|msm|display' || true
  echo

  echo "=== 4. Shared Libraries (pm list libraries) ==="
  "$ADB" -s "$SERIAL" shell pm list libraries 2>/dev/null | tr -d '\r' | grep -iE 'honda|acura|nav|meter|cluster|hud|media' | sort || true
  echo

  echo "=== 5. Pulling navigation framework JAR/ODEX/APK for local inspection ==="
  for jar in $("$ADB" -s "$SERIAL" shell 'ls /system/framework/*honda*nav* /system/framework/*navigation* /system/framework/*honda*auto* /system/framework/arm/*honda*nav* /system/framework/arm/*honda*auto* 2>/dev/null || true' | tr -d '\r'); do
    [[ -z "$jar" ]] && continue
    base="$(basename "$jar")"
    echo "Pulling $jar -> $OUT_DIR/pulled/$base"
    "$ADB" -s "$SERIAL" pull "$jar" "$OUT_DIR/pulled/$base" >/dev/null 2>&1 || true
  done

  for pkg in com.honda.navigationframework com.honda.auto.navigation; do
    apk="$("$ADB" -s "$SERIAL" shell pm path "$pkg" 2>/dev/null | tr -d '\r' | sed 's/^package://' | head -n1)"
    if [[ -n "$apk" ]]; then
      echo "Pulling $pkg ($apk)"
      "$ADB" -s "$SERIAL" pull "$apk" "$OUT_DIR/pulled/${pkg}.apk" >/dev/null 2>&1 || true
      odex="${apk%/*}/arm/${apk##*/}"
      odex="${odex%.apk}.odex"
      "$ADB" -s "$SERIAL" pull "$odex" "$OUT_DIR/pulled/${pkg}.odex" >/dev/null 2>&1 || true
      echo "--- dumpsys package $pkg (services/permissions) ---"
      "$ADB" -s "$SERIAL" shell dumpsys package "$pkg" 2>/dev/null | tr -d '\r' | grep -iE 'Service|permission|exported|filter|Action|authority' | head -n 60 || true
    fi
  done
  echo

  echo "=== 6. Inspecting NaviAppAttribute / Maneuver / Image / Cluster symbols ==="
  for f in "$OUT_DIR"/pulled/*.jar "$OUT_DIR"/pulled/*.apk "$OUT_DIR"/pulled/*.odex; do
    [[ -f "$f" ]] || continue
    echo "--- $(basename "$f") ---"
    if [[ -n "$DEXDUMP" ]] && "$DEXDUMP" -f "$f" 2>/dev/null | grep -iE 'Class descriptor|NaviAppAttribute|Maneuver|RouteInfo|NavigationAppManager|Bitmap|Image|Cluster|Meter|Hud|Most|Icon' | head -n 250 | grep -q .; then
      "$DEXDUMP" -f "$f" 2>/dev/null | grep -iE 'Class descriptor|NaviAppAttribute|Maneuver|RouteInfo|NavigationAppManager|Bitmap|Image|Cluster|Meter|Hud|Most|Icon' | head -n 250 || true
    else
      strings "$f" 2>/dev/null | grep -iE 'NaviAppAttribute|Maneuver|RouteInfo|NavigationAppManager|ManeuverTypeImage|ManeuverMapImage|Cluster|Meter|Hud|Most' | sort -u | head -n 250 || true
    fi
  done
} | tee "$REPORT"

echo
echo "Done! Report saved to: $REPORT"
echo "Note: $OUT_DIR is local and never committed to git."
