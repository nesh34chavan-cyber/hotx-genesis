#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
APK="${1:?APK path required}"
python3 fixture.py >"${RUNNER_TEMP:-/tmp}/hotx-apk-fixture.log" 2>&1 &
PID=$!
trap 'kill "$PID" 2>/dev/null || true; adb reverse --remove tcp:26657 >/dev/null 2>&1 || true' EXIT
adb reverse tcp:26657 tcp:26657
adb shell wm size 1080x1920
adb shell wm density 320
adb install "$APK"
adb shell am start -n org.hotxgenesis.testnet/.MainActivity
dump() {
  adb shell uiautomator dump /sdcard/hotx-ui.xml >/dev/null
  adb shell cat /sdcard/hotx-ui.xml
}
expect() {
  for i in $(seq 1 12); do
    if dump | grep -Fq "$1"; then echo "PASS $1"; return; fi
    sleep 1
  done
  dump; return 1
}
tap() {
  local p
  p=$(dump | python3 -c 'import sys,xml.etree.ElementTree as E,re
s=sys.argv[1]
for n in E.fromstring(sys.stdin.read()).iter("node"):
 if n.get("text")==s or n.get("content-desc")==s:
  x1,y1,x2,y2=map(int,re.findall(r"\d+", n.get("bounds")))
  if x2>x1 and y2>y1:
   print((x1+x2)//2,(y1+y2)//2);break
else: sys.exit(1)' "$1")
  adb shell input tap $p
}
expect "Connected to hotx-dev-1"
tap "cosmos1 address input"
adb shell input text "cosmos1$(printf 'q%.0s' {1..38})"
adb shell input keyevent 4
tap "Check balance"
expect "Balance: 986655 uhotx"
tap "Transaction hash input"
adb shell input text "$(printf 'hotx-private-fixture' | sha256sum | cut -d ' ' -f1)"
adb shell input keyevent 4
tap "Verify receipt"
expect "Execution: success"
echo "PASS APK local RPC smoke"
