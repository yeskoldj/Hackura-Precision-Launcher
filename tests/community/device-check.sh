#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
jdk=$PWD/rdx-kit/prereqs/jdk17/bin
sdk=$PWD/rdx-kit/prereqs/android-sdk
bt=$sdk/build-tools/32.0.0
lib=$sdk/platforms/android-33/android.jar
tmp=$(mktemp -d)
app=com.ysk.hackura.communityprobe
installed=0
cleanup_probe() {
    if [[ "$installed" == 1 ]]; then adb uninstall "$app"; fi
    rm -rf "$tmp"
}
trap cleanup_probe EXIT
if adb shell pm path --user 0 "$app" | grep -q package; then echo "Existing probe, abort"; exit 1; fi
mkdir "$tmp/out" "$tmp/dex"
"$jdk/javac" -source 8 -target 8 -cp "$lib" -d "$tmp/out" tests/community/*.java \
    phone-app/src/com/ysk/hackuracast/CommunityWire.java \
    rdx-kit/app-source/usb-helper/source/com/rdx/fullscreen/usbhelper/{CommunityStats,CommunityVehicle,CommunityWire,TelemetrySample,TelemetryBus,TelemetryProvider,PerformanceTelemetryLogic,CockpitLogic,SportCockpitTheme,SportCockpitMidRenderer,NightModeWatcher}.java
"$jdk/jar" cf "$tmp/in.jar" -C "$tmp/out" .
"$jdk/java" -cp "$bt/lib/d8.jar" com.android.tools.r8.D8 --min-api 29 --lib "$lib" --output "$tmp/dex" "$tmp/in.jar"
cd "$tmp"
cat >AndroidManifest.xml <<XML
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$app">
<uses-sdk android:minSdkVersion="29" android:targetSdkVersion="33"/>
<application android:allowBackup="false" android:testOnly="true" />
<instrumentation android:name=".Probe" android:targetPackage="$app"/>
</manifest>
XML
"$bt/aapt" package -f -M AndroidManifest.xml -I "$lib" -F qa.apk
(cd dex && "$bt/aapt" add ../qa.apk classes.dex)
"$jdk/keytool" -genkeypair -alias probe -keyalg RSA -keystore tmp.p12 -storepass ephemeral -validity 1 -dname CN=LocalQA
"$jdk/java" -jar "$bt/lib/apksigner.jar" sign --ks tmp.p12 --ks-pass pass:ephemeral qa.apk
adb install --user 0 -t qa.apk
installed=1
adb shell am instrument --user 0 -w "$app/.Probe" | tee check
grep -q COMMUNITY_AND_MID_PASS check
