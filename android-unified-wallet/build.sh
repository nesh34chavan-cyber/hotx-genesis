#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
SDK=${ANDROID_HOME:-${ANDROID_SDK_ROOT:?Specify Android SDK location}}
TOOLS="$SDK/build-tools/35.0.0"
JAR="$SDK/platforms/android-35/android.jar"
NATIVE=${1:?Native CLI directory required}
OUT=${2:?Output directory required}
TEST_OUT=${3:?CI-only test APK path required}
mkdir -p "$OUT";OUT=$(cd "$OUT" && pwd)
W=$(mktemp -d);trap 'rm -rf "$W"' EXIT
mkdir -p "$W/classes" "$W/dex" "$W/lib/arm64-v8a" "$W/lib/x86_64"
for abi in arm64-v8a x86_64; do
  test -s "$NATIVE/$abi/libhotxkey.so"
  cp "$NATIVE/$abi/libhotxkey.so" "$W/lib/$abi/"
done
javac -encoding UTF-8 --release 8 -classpath "$JAR" -d "$W/classes" $(find src -name '*.java')
jar cf "$W/classes.jar" -C "$W/classes" .
"$TOOLS/d8" --lib "$JAR" --min-api 26 --output "$W/dex" "$W/classes.jar"
"$TOOLS/aapt" package -f -M AndroidManifest.xml -S res -I "$JAR" -F "$W/unsigned.apk"
zip -j "$W/unsigned.apk" "$W/dex/classes.dex" >/dev/null
(cd "$W" && zip -q -r unsigned.apk lib)
"$TOOLS/zipalign" -f 4 "$W/unsigned.apk" "$W/aligned.apk"
keytool -genkeypair -keystore "$W/debug.jks" -storepass android -keypass android \
  -alias hotx-lab -keyalg RSA -keysize 2048 -validity 365 \
  -dname "CN=HOTX disposable connected lab" >/dev/null 2>&1
"$TOOLS/apksigner" sign --ks "$W/debug.jks" --ks-key-alias hotx-lab --ks-pass pass:android \
  --key-pass pass:android --out "$OUT/hotx-unified-wallet.apk" "$W/aligned.apk"
"$TOOLS/apksigner" verify --verbose "$OUT/hotx-unified-wallet.apk"
"$TOOLS/aapt" dump badging "$OUT/hotx-unified-wallet.apk" | grep '^native-code:'
"$TOOLS/aapt" dump permissions "$OUT/hotx-unified-wallet.apk" | grep -F 'android.permission.INTERNET'
"$TOOLS/aapt" dump badging "$OUT/hotx-unified-wallet.apk" | grep -F "package: name='org.hotxgenesis.unifiedlab'"
(cd "$OUT" && sha256sum hotx-unified-wallet.apk > SHA256SUMS)

# Separate instrumentation APK signed with the same disposable certificate.
mkdir -p "$W/test-classes" "$W/test-dex" "$(dirname "$TEST_OUT")"
javac -encoding UTF-8 --release 8 -classpath "$JAR" -d "$W/test-classes" $(find test/src -name '*.java')
jar cf "$W/test-classes.jar" -C "$W/test-classes" .
"$TOOLS/d8" --lib "$JAR" --min-api 26 --output "$W/test-dex" "$W/test-classes.jar"
"$TOOLS/aapt" package -f -M test/AndroidManifest.xml -I "$JAR" -F "$W/test-unsigned.apk"
zip -j "$W/test-unsigned.apk" "$W/test-dex/classes.dex" >/dev/null
"$TOOLS/zipalign" -f 4 "$W/test-unsigned.apk" "$W/test-aligned.apk"
"$TOOLS/apksigner" sign --ks "$W/debug.jks" --ks-key-alias hotx-lab --ks-pass pass:android \
  --key-pass pass:android --out "$TEST_OUT" "$W/test-aligned.apk"
"$TOOLS/apksigner" verify "$TEST_OUT"
