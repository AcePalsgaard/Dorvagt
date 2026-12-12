#!/usr/bin/env bash
# Build the signed release APK on services and drop it on the NAS.
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME=$HOME/opt/jdk-21.0.13.1+2 ANDROID_HOME=$HOME/opt/android-sdk
./gradlew --no-daemon -q assembleRelease bundleRelease
v=$(grep -oP 'versionName = "\K[^"]+' app/build.gradle.kts)
cp app/build/outputs/apk/release/app-release.apk "/mnt/nas_shared/Documents/CallerID/Dormand-$v-release.apk"
# Play Console upload (internal testing track): the .aab, signed with the upload key.
cp app/build/outputs/bundle/release/app-release.aab "/mnt/nas_shared/Documents/CallerID/Dormand-$v-release.aab"
echo "OK: NAS Documents/CallerID/Dormand-$v-release.{apk,aab}"
