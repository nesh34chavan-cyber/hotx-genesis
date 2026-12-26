#!/usr/bin/env bash
set -euo pipefail
APK=${1:?APK path required}
TEST_APK=${2:?CI instrumentation APK required}
pkg=org.hotxgenesis.transferlab
# Disposable CI password, not user data. Generated test keys never leave the emulator.
pw=HotxFixturePassword2026
adb shell wm size 1080x1920
adb shell wm density 320
adb install --no-incremental "$APK"
adb install --no-incremental "$TEST_APK"
RUNNER="$pkg.test/org.hotxgenesis.transferlab.WalletLabInstrumentation"
R=$(adb shell am instrument -w -r -e phase create "$RUNNER")
printf '%s\n' "$R"
grep -Fq 'INSTRUMENTATION_CODE: -1' <<<"$R"
A=$(printf '%s\n' "$R" | sed -n 's/.*public_address=\(cosmos1[a-z0-9]*\).*/\1/p' | head -1)
[[ "$A" =~ ^cosmos1[a-z0-9]{38}$ ]]
adb shell am force-stop "$pkg"
R=$(adb shell am instrument -w -r -e phase reopen -e expected "$A" "$RUNNER")
printf '%s\n' "$R"
grep -Fq 'INSTRUMENTATION_CODE: -1' <<<"$R"
HEX=$(printf '%s\n' "$R" | sed -n 's/.*signed_hex=\([0-9a-f]*\).*/\1/p' | head -1)
[[ "$HEX" =~ ^[0-9a-f]{100,4096}$ ]]
printf '%s' "$HEX" > "$RUNNER_TEMP/transfer-signed.hex"
printf '%s' "$A" > "$RUNNER_TEMP/transfer-sender.txt"
echo "PASS native transfer signed inside APK sandbox; wrong password rejected"
# Clear only the emulator's disposable fixture before exercising real UI creation.
adb shell pm clear "$pkg" | grep -Fq Success
adb shell am start -n "$pkg/.MainActivity"
dump(){ adb shell uiautomator dump /sdcard/hotx-lab-ui.xml >/dev/null; adb shell cat /sdcard/hotx-lab-ui.xml; }
expect(){
  for i in $(seq 1 25);do
    if dump | grep -Fq "$1";then echo "PASS $1";return;fi
    sleep 1
  done
  echo "Expected UI state unavailable: $1";return 1
}
tap(){
  local p
  p=$(dump | python3 -c 'import sys,xml.etree.ElementTree as E,re
s=sys.argv[1]
for n in E.fromstring(sys.stdin.read()).iter("node"):
 if (n.get("text") or "").lower()==s.lower() or (n.get("content-desc") or "").lower()==s.lower():
  x1,y1,x2,y2=map(int,re.findall(r"\d+",n.get("bounds")))
  if x2>x1 and y2>y1:
   print((x1+x2)//2,(y1+y2)//2);break
else:sys.exit(1)' "$1")
  adb shell input tap $p
}
type(){
  tap "$1"
  adb shell input text "$2"
}
public_address(){ dump | grep -oE 'cosmos1[a-z0-9]{38}' | head -1; }
expect "No local wallet"
tap "Create test wallet"
expect "Create disposable wallet"
type "Test password" "$pw"
type "Confirm test password" "$pw"
adb shell input keyevent 4
expect "Create disposable wallet"
tap "Create"
expect "Wallet address: cosmos1"
A=$(public_address);test -n "$A"
adb shell am force-stop "$pkg"
adb shell am start -n "$pkg/.MainActivity"
expect "Local keyring present"
tap "Read wallet address"
expect "Unlock test wallet"
type "Test password" WrongFixturePassword
adb shell input keyevent 4
expect "Unlock test wallet"
tap "Unlock"
expect "Wallet operation unavailable"
tap "Read wallet address"
expect "Unlock test wallet"
type "Test password" "$pw"
adb shell input keyevent 4
expect "Unlock test wallet"
tap "Unlock"
expect "Wallet address: cosmos1"
test "$A" = "$(public_address)"
echo "PASS encrypted test key survives process restart and rejects wrong password"
expect "Sign offline transfer"
tap "Sign offline transfer"
expect "Private testnet transfer"
adb shell input keyevent 4
