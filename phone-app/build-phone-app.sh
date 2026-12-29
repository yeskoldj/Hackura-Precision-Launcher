#!/usr/bin/env bash
set -euo pipefail

APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
KIT_PREREQS="$APP_DIR/../rdx-kit/prereqs"
if [[ -d "$KIT_PREREQS/jdk17" ]]; then JDK="$KIT_PREREQS/jdk17"; else JDK="${JAVA_HOME:-$HOME/HackuraKit-T400/prereqs/jdk17}"; fi
if [[ -d "$KIT_PREREQS/android-sdk" ]]; then SDK="$KIT_PREREQS/android-sdk"; else SDK="${ANDROID_HOME:-$HOME/HackuraKit-T400/prereqs/android-sdk}"; fi
BT="$SDK/build-tools/32.0.0"
ANDROID_JAR="$SDK/platforms/android-33/android.jar"

BUILD="$APP_DIR/build"
rm -rf "$BUILD"
mkdir -p "$BUILD/classes" "$BUILD/dex"

echo "=== 1/5 Compiling Java sources (JDK 17 -> Android API 29-33) ==="
"$JDK/bin/javac" -encoding UTF-8 --release 8 -nowarn -Xlint:-options \
  -classpath "$ANDROID_JAR" \
  -d "$BUILD/classes" \
  "$APP_DIR/src/com/ysk/hackuracast/MainActivity.java" \
  "$APP_DIR/src/com/ysk/hackuracast/PhoneLoginActivity.java" \
  "$APP_DIR/src/com/ysk/hackuracast/SessionAuth.java" \
  "$APP_DIR/src/com/ysk/hackuracast/WallpaperPicker.java" \
  "$APP_DIR/src/com/ysk/hackuracast/CastService.java" \
  "$APP_DIR/src/com/ysk/hackuracast/FrameDelay.java" \
  "$APP_DIR/src/com/ysk/hackuracast/CarBrowserPresentation.java" \
  "$APP_DIR/src/com/ysk/hackuracast/HackuraTouchService.java" \
  "$APP_DIR/src/com/ysk/hackuracast/AppCatalog.java" \
  "$APP_DIR/src/com/ysk/hackuracast/AppUpdater.java" \
  "$APP_DIR/src/com/ysk/hackuracast/WhatsNew.java" \
  "$APP_DIR/src/com/ysk/hackuracast/WelcomeCars.java" \
  "$APP_DIR/src/com/ysk/hackuracast/AppIconView.java" \
  "$APP_DIR/src/com/ysk/hackuracast/CarCompanionService.java" \
  "$APP_DIR/src/com/ysk/hackuracast/CarAutoConnectReceiver.java" \
  "$APP_DIR/src/com/ysk/hackuracast/VehicleOtaSender.java" \
  "$APP_DIR/src/com/ysk/hackuracast/UpdateCheckJobService.java" \
  "$APP_DIR/src/com/ysk/hackuracast/PhoneCoachLogic.java" \
  "$APP_DIR/src/com/ysk/hackuracast/PhoneCoachOverlay.java" \
  "$APP_DIR/src/com/ysk/hackuracast/PrecisionUi.java"

echo "=== 2/5 DEXing with D8 ==="
"$JDK/bin/jar" cf "$BUILD/classes.jar" -C "$BUILD/classes" .
"$JDK/bin/java" -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 \
  --min-api 29 --lib "$ANDROID_JAR" --output "$BUILD/dex" "$BUILD/classes.jar"

echo "=== 3/5 Packaging APK with aapt ==="
"$BT/aapt" package -f \
  -M "$APP_DIR/AndroidManifest.xml" \
  -S "$APP_DIR/res" \
  -A "$APP_DIR/assets" \
  -I "$ANDROID_JAR" \
  -F "$BUILD/base.apk"

cp "$BUILD/base.apk" "$BUILD/unsigned.apk"
(cd "$BUILD/dex" && zip -q "$BUILD/unsigned.apk" classes.dex)

echo "=== 4/5 Aligning & signing HackuraLauncher.apk ==="
"$BT/zipalign" -f 4 "$BUILD/unsigned.apk" "$BUILD/aligned.apk"

KS="$APP_DIR/hackuracast-signing.p12"
PASS_FILE="$APP_DIR/hackuracast-signing.pass"
if [[ ! -f "$KS" ]]; then
  if [[ ! -f "$PASS_FILE" ]]; then
    openssl rand -base64 24 | tr -d '\n' > "$PASS_FILE"
    chmod 600 "$PASS_FILE"
  fi
  "$JDK/bin/keytool" -genkeypair -alias hackuracast \
    -keyalg RSA -keysize 2048 -validity 3650 -storetype PKCS12 \
    -keystore "$KS" -storepass "$(cat "$PASS_FILE")" -keypass "$(cat "$PASS_FILE")" \
    -dname "CN=Hackura Cast, OU=Local, O=YSK"
fi

OUT_APK="$APP_DIR/HackuraLauncher.apk"
"$JDK/bin/java" -jar "$BT/lib/apksigner.jar" sign \
  --ks "$KS" --ks-key-alias hackuracast \
  --ks-pass "pass:$(cat "$PASS_FILE")" \
  --min-sdk-version 29 \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT_APK" "$BUILD/aligned.apk"

echo "=== 5/5 Verifying APK signature & alignment ==="
"$JDK/bin/java" -jar "$BT/lib/apksigner.jar" verify --verbose --print-certs "$OUT_APK" | head -8
"$BT/zipalign" -c 4 "$OUT_APK"
"$BT/aapt" dump badging "$OUT_APK" | grep -E "^(package:|sdkVersion:|targetSdkVersion:|application-label|launchable-activity:|uses-permission:)"
ls -lh "$OUT_APK"
