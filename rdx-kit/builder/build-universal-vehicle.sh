#!/usr/bin/env bash
# Build the official Universal Zero-OEM Hackura Vehicle APK (Android 5.1 API 22).
# Contains ZERO proprietary Honda/Acura binaries or certificates: at runtime on the vehicle,
# OemAssetLoader loads libautoreceiver_jni.so and credentials directly from /system/app/AndroidAuto/.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
APP_SRC="$ROOT/rdx-kit/app-source"
OUT_DIR="$ROOT/rdx-kit/universal"
JDK="${JAVA_HOME:-$ROOT/rdx-kit/prereqs/jdk17}"
SDK="${ANDROID_HOME:-$ROOT/rdx-kit/prereqs/android-sdk}"
TOOLS="$SDK/build-tools/32.0.0"
ANDROID="$SDK/platforms/android-33/android.jar"

KS="${HACKURA_RELEASE_KS:-$ROOT/phone-app/hackuracast-signing.p12}"
PASS_FILE="${HACKURA_RELEASE_PASS_FILE:-$ROOT/phone-app/hackuracast-signing.pass}"
ALIAS="${HACKURA_RELEASE_ALIAS:-hackuracast}"

if [[ ! -f "$KS" || ! -f "$PASS_FILE" ]]; then
  echo "ERROR: Private release signing keystore not found ($KS). Never commit signing keys to Git." >&2
  exit 1
fi
PASS="$(tr -d '\r\n' < "$PASS_FILE")"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/classes" "$WORK/dex" "$OUT_DIR"

python3 - "$APP_SRC" "$WORK/sources.txt" <<'PY'
import pathlib, sys
root = pathlib.Path(sys.argv[1])
helper = sorted((root / "usb-helper/source").rglob("*.java"))
hnames = {p.name for p in helper}
shared = sorted(p for p in (root / "src").rglob("*.java") if p.name not in hnames)
all_src = helper + shared
pathlib.Path(sys.argv[2]).write_text("\n".join(str(p) for p in all_src), encoding="utf-8")
print(f"=== [1/5] Sources: {len(helper)} helper + {len(shared)} shared = {len(all_src)} Java files ===")
PY

echo "=== [2/5] Compiling Java 7 -> D8 (--min-api 21) ==="
"$JDK/bin/javac" -encoding UTF-8 -source 7 -target 7 -nowarn -Xlint:-options \
  -bootclasspath "$ANDROID" -d "$WORK/classes" @"$WORK/sources.txt"
"$JDK/bin/jar" cf "$WORK/classes.jar" -C "$WORK/classes" .
"$JDK/bin/java" -cp "$TOOLS/lib/d8.jar" com.android.tools.r8.D8 \
  --min-api 21 --lib "$ANDROID" --output "$WORK/dex" "$WORK/classes.jar"

echo "=== [3/5] Packaging Zero-OEM APK (no .so, no platform.creds) ==="
"$TOOLS/aapt" package -f \
  -M "$APP_SRC/usb-helper/AndroidManifest.xml" \
  -I "$ANDROID" \
  -S "$APP_SRC/usb-helper/res" \
  -F "$WORK/base.apk"
cp "$WORK/base.apk" "$WORK/unsigned.apk"
python3 - "$WORK" <<'PY'
import zipfile, pathlib, sys
w = pathlib.Path(sys.argv[1])
with zipfile.ZipFile(w / "unsigned.apk", "a", compression=zipfile.ZIP_DEFLATED) as zf:
    zf.write(w / "dex/classes.dex", "classes.dex")
PY

"$TOOLS/zipalign" -f 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"

echo "=== [4/5] Signing (v1+v2 for Android 5.1 API 22) ==="
OUT_APK="$OUT_DIR/HackuraVehicle.apk"
"$JDK/bin/java" -jar "$TOOLS/lib/apksigner.jar" sign \
  --ks "$KS" --ks-key-alias "$ALIAS" --ks-pass "pass:$PASS" \
  --min-sdk-version 21 --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled false \
  --out "$OUT_APK" "$WORK/aligned.apk"

echo "=== [5/5] Auditing Zero-OEM, API 22 signature & metadata ==="
if unzip -l "$OUT_APK" | grep -qiE "autoreceiver|platform\.creds|\.so$"; then
  echo "ERROR: Proprietary OEM file detected inside universal APK!" >&2
  rm -f "$OUT_APK"
  exit 1
fi
"$TOOLS/zipalign" -c 4 "$OUT_APK"
VERIFY_OUT="$("$JDK/bin/java" -jar "$TOOLS/lib/apksigner.jar" verify --min-sdk-version 22 --max-sdk-version 22 --verbose --print-certs "$OUT_APK")"
echo "$VERIFY_OUT" | grep -E "Verifies|v1 scheme|v2 scheme|Signer #1 certificate DN|Signer #1 certificate SHA-256"

CERT_SHA="$(echo "$VERIFY_OUT" | sed -n 's/^Signer #1 certificate SHA-256 digest: //p' | head -n 1 | tr '[:lower:]' '[:upper:]')"
APK_SHA="$(sha256sum "$OUT_APK" | awk '{print toupper($1)}')"
MANIFEST="$APP_SRC/usb-helper/AndroidManifest.xml"
VCODE="$(sed -n 's/.*android:versionCode="\([0-9]*\)".*/\1/p' "$MANIFEST" | head -n 1)"
VNAME="$(sed -n 's/.*android:versionName="\([^"]*\)".*/\1/p' "$MANIFEST" | head -n 1)"
LABEL="${VNAME#0.9-}"

python3 - "$OUT_DIR/build.json" "$LABEL" "$VCODE" "$VNAME" "$APK_SHA" "$CERT_SHA" <<'PY'
import json, pathlib, sys, datetime
now = datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
obj = {
    "label": sys.argv[2],
    "versionCode": int(sys.argv[3]),
    "versionName": sys.argv[4],
    "sha256": sys.argv[5],
    "certSha256": sys.argv[6],
    "phoneOnCar": True,
    "universalZeroOem": True,
    "restoreWifi": True,
    "built": now,
    "packaged": now,
    "hostTests": "official universal zero-OEM build"
}
pathlib.Path(sys.argv[1]).write_text(json.dumps(obj, indent=2) + "\n", encoding="utf-8")
print("Wrote", sys.argv[1])
PY

ls -lh "$OUT_APK" "$OUT_DIR/build.json"
