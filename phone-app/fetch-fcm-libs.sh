#!/usr/bin/env bash
# Downloads pinned official Google Maven / Maven Central libraries for Firebase Cloud Messaging
# (phone-app ONLY; never bundled into vehicle APK). Cached in phone-app/prereqs/fcm-libs/.
set -euo pipefail

APP_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
LIB_DIR="$APP_DIR/prereqs/fcm-libs"
STAMP="$LIB_DIR/.fcm-23.4.1-v1"

if [[ -f "$STAMP" ]]; then
  exit 0
fi

rm -rf "$LIB_DIR"
mkdir -p "$LIB_DIR"
TMP="$(mktemp -d)"
trap 'rm -rf "$TMP"' EXIT

fetch_artifact() {
  local repo="$1" group="$2" artifact="$3" ver="$4" ext="$5"
  local gpath="${group//.//}"
  local url="${repo}/${gpath}/${artifact}/${ver}/${artifact}-${ver}.${ext}"
  local dl="$TMP/${artifact}-${ver}.${ext}"
  local out="$LIB_DIR/${artifact}-${ver}.jar"
  echo "  fetching ${artifact}:${ver} (${ext})..."
  curl -fsSL "$url" -o "$dl"
  if [[ "$ext" == "aar" ]]; then
    unzip -p "$dl" classes.jar > "$out"
  else
    cp "$dl" "$out"
  fi
}

GM="https://dl.google.com/dl/android/maven2"
MC="https://repo1.maven.org/maven2"

echo "=== Fetching official Firebase Messaging 23.4.1 client libraries (phone-app only) ==="
# Firebase Messaging + core Firebase runtime
fetch_artifact "$GM" "com.google.firebase" "firebase-messaging" "23.4.1" "aar"
fetch_artifact "$GM" "com.google.firebase" "firebase-common" "20.4.2" "aar"
fetch_artifact "$GM" "com.google.firebase" "firebase-components" "17.1.5" "aar"
fetch_artifact "$GM" "com.google.firebase" "firebase-installations" "17.2.0" "aar"
fetch_artifact "$GM" "com.google.firebase" "firebase-installations-interop" "17.1.0" "aar"
fetch_artifact "$GM" "com.google.firebase" "firebase-iid-interop" "17.1.0" "aar"
fetch_artifact "$GM" "com.google.firebase" "firebase-datatransport" "18.1.7" "aar"
fetch_artifact "$GM" "com.google.firebase" "firebase-encoders" "17.0.0" "jar"
fetch_artifact "$GM" "com.google.firebase" "firebase-encoders-json" "18.0.0" "aar"
fetch_artifact "$GM" "com.google.firebase" "firebase-encoders-proto" "16.0.0" "jar"
fetch_artifact "$GM" "com.google.firebase" "firebase-annotations" "16.2.0" "jar"
fetch_artifact "$GM" "com.google.firebase" "firebase-measurement-connector" "19.0.0" "aar"

# Google Play Services minimal messaging/tasks/base/basement/stats
fetch_artifact "$GM" "com.google.android.gms" "play-services-cloud-messaging" "17.1.0" "aar"
fetch_artifact "$GM" "com.google.android.gms" "play-services-base" "18.0.1" "aar"
fetch_artifact "$GM" "com.google.android.gms" "play-services-basement" "18.1.0" "aar"
fetch_artifact "$GM" "com.google.android.gms" "play-services-tasks" "18.0.1" "aar"
fetch_artifact "$GM" "com.google.android.gms" "play-services-stats" "17.0.2" "aar"

# Google DataTransport (required by firebase-messaging 23.x)
fetch_artifact "$GM" "com.google.android.datatransport" "transport-api" "3.1.0" "aar"
fetch_artifact "$GM" "com.google.android.datatransport" "transport-backend-cct" "3.1.8" "aar"
fetch_artifact "$GM" "com.google.android.datatransport" "transport-runtime" "3.1.8" "aar"

# Minimal AndroidX + Kotlin + Inject deps required by Firebase/GMS classes
fetch_artifact "$GM" "androidx.annotation" "annotation" "1.5.0" "jar"
fetch_artifact "$GM" "androidx.collection" "collection" "1.1.0" "jar"
fetch_artifact "$GM" "androidx.core" "core" "1.8.0" "aar"
fetch_artifact "$GM" "androidx.legacy" "legacy-support-core-utils" "1.0.0" "aar"
fetch_artifact "$GM" "androidx.concurrent" "concurrent-futures" "1.1.0" "jar"
fetch_artifact "$MC" "org.jetbrains.kotlin" "kotlin-stdlib" "1.8.22" "jar"
fetch_artifact "$MC" "javax.inject" "javax.inject" "1" "jar"
fetch_artifact "$MC" "com.google.errorprone" "error_prone_annotations" "2.15.0" "jar"

touch "$STAMP"
ls -lh "$LIB_DIR" | tail -n 5
du -sh "$LIB_DIR"
echo "FCM_LIBS_READY"
