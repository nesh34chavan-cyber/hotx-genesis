#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Specify Android SDK location}}
TOOLS="$SDK/build-tools/35.0.0"
JAR="$SDK/platforms/android-35/android.jar"
OUT="${1:-$PWD/build}"
mkdir -p "$OUT"
OUT=$(cd "$OUT" && pwd)
W=$(mktemp -d)
trap 'rm -rf "$W"' EXIT
mkdir -p "$W/classes" "$W/dex"
javac -encoding UTF-8 -source 8 -target 8 -bootclasspath "$JAR" -d "$W/classes" $(find src -name '*.java')
jar cf "$W/classes.jar" -C "$W/classes" .
"$TOOLS/d8" --lib "$JAR" --min-api 26 --output "$W/dex" "$W/classes.jar"
"$TOOLS/aapt" package -f -M AndroidManifest.xml -S res -I "$JAR" -F "$W/unsigned.apk"
zip -j "$W/unsigned.apk" "$W/dex/classes.dex" >/dev/null
"$TOOLS/zipalign" -f 4 "$W/unsigned.apk" "$W/aligned.apk"
# Disposable signing key for internal CI/test installation, not a release key.
keytool -genkeypair -keystore "$W/debug.jks" -storepass android -keypass android \
  -alias hotx-debug -keyalg RSA -keysize 2048 -validity 365 \
  -dname "CN=HOTX disposable test build" >/dev/null 2>&1
"$TOOLS/apksigner" sign --ks "$W/debug.jks" --ks-key-alias hotx-debug --ks-pass pass:android \
  --key-pass pass:android --out "$OUT/hotx-testnet-monitor.apk" "$W/aligned.apk"
"$TOOLS/apksigner" verify --verbose "$OUT/hotx-testnet-monitor.apk"
(cd "$OUT" && sha256sum hotx-testnet-monitor.apk > SHA256SUMS)
