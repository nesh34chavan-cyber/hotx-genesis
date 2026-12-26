#!/usr/bin/env bash
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
APK=${1:?APK required}
TEST_APK=${2:?test APK required}
PKG=org.hotxgenesis.recoverydiag
RUNNER="$PKG.test/$PKG.WalletLabInstrumentation"
adb install --no-incremental "$APK"
adb install --no-incremental "$TEST_APK"
X=$(adb shell am instrument -w -r -e phase create "$RUNNER")
printf '%s\n' "$X"
grep -Fq 'INSTRUMENTATION_CODE: -1' <<<"$X"
A=$(sed -n 's/.*public_address=\(cosmos1[a-z0-9]*\).*/\1/p' <<<"$X"|head -1)
[[ "$A" =~ ^cosmos1[a-z0-9]{38}$ ]]
adb shell am force-stop "$PKG"
X=$(adb shell am instrument -w -r -e phase restore -e expected "$A" "$RUNNER")
printf '%s\n' "$X"
grep -Fq 'INSTRUMENTATION_CODE: -1' <<<"$X"
adb shell am force-stop "$PKG"
X=$(adb shell am instrument -w -r -e phase proof -e expected "$A" "$RUNNER")
printf '%s\n' "$X"
grep -Fq 'INSTRUMENTATION_CODE: -1' <<<"$X"
adb shell am start -n "$PKG/.MainActivity"
sleep 2
adb shell uiautomator dump /sdcard/hotx-recovery-ui.xml >/dev/null
UI=$(adb shell cat /sdcard/hotx-recovery-ui.xml)
grep -Fq 'Offline recovery diagnostics' <<<"$UI"
grep -Fq 'recovered keyring present' <<<"$UI"
echo "PASS offline Android encrypted backup, restart restoration, recovered signing proof and overwrite guards"
