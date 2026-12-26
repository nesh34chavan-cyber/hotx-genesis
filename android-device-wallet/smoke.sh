#!/usr/bin/env bash
# Isolated GitHub Actions emulator + fresh patched node. No user funds or data.
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
umask 077
APK=${1:?APK required}
TEST_APK=${2:?instrumentation APK required}
B="$RUNNER_TEMP/simd-connected-ci"
W=$(mktemp -d "$RUNNER_TEMP/connected-apk.XXXXXX")
H="$W/node"
RPC=tcp://127.0.0.1:26657
BASE=http://127.0.0.1:26657
CHAIN=hotx-dev-1
PKG=org.hotxgenesis.devicewallet
RUNNER="$PKG.test/$PKG.WalletLabInstrumentation"
pid=
cleanup(){
  adb reverse --remove tcp:26657 >/dev/null 2>&1 || true
  if [ -n "$pid" ];then kill "$pid" 2>/dev/null || true;wait "$pid" 2>/dev/null || true;fi
  rm -rf "$W"
}
trap cleanup EXIT
if curl -fsS --max-time 2 "$BASE/status" >/dev/null 2>&1;then
  echo "Refusing existing RPC";exit 1
fi
adb install --no-incremental "$APK"
adb install --no-incremental "$TEST_APK"
X=$(adb shell am instrument -w -r -e phase create "$RUNNER")
printf '%s\n' "$X"
grep -Fq 'INSTRUMENTATION_CODE: -1' <<<"$X"
grep -Fq 'device_gate=PASS actual create, unlock, backup, restore and proof buttons' <<<"$X"
A=$(printf '%s\n' "$X"|sed -n 's/.*public_address=\(cosmos1[a-z0-9]*\).*/\1/p'|head -1)
[[ "$A" =~ ^cosmos1[a-z0-9]{38}$ ]]
adb shell am force-stop "$PKG"
"$B" init connected-ci --chain-id "$CHAIN" --home "$H" >/dev/null 2>&1
G="$H/config/genesis.json"
jq '.app_state.staking.params.bond_denom="uhotx" |
    .app_state.mint.params.mint_denom="uhotx" |
    .app_state.mint.params.inflation_min="0.000000000000000000" |
    .app_state.mint.params.inflation_max="0.000000000000000000" |
    .app_state.mint.minter.inflation="0.000000000000000000" |
    .app_state.crisis.constant_fee.denom="uhotx"' "$G" > "$G.tmp"
mv "$G.tmp" "$G"
for key in validator recipient;do "$B" keys add "$key" --keyring-backend test --home "$H" >/dev/null 2>&1;done
V=$("$B" keys show validator -a --keyring-backend test --home "$H")
R=$("$B" keys show recipient -a --keyring-backend test --home "$H")
"$B" genesis add-genesis-account "$V" 2000000000uhotx --home "$H" >/dev/null
"$B" genesis add-genesis-account "$A" 10000uhotx --home "$H" >/dev/null
"$B" genesis add-genesis-account "$R" 100uhotx --home "$H" >/dev/null
"$B" genesis gentx validator 1000000000uhotx --chain-id "$CHAIN" --keyring-backend test --home "$H" >/dev/null 2>&1
"$B" genesis collect-gentxs --home "$H" >/dev/null 2>&1
"$B" genesis validate-genesis --home "$H" >/dev/null 2>&1
"$B" start --home "$H" --minimum-gas-prices 0uhotx --rpc.laddr "$RPC" --p2p.laddr tcp://127.0.0.1:26656 >"$W/node.log" 2>&1 &
pid=$!
ready=0
for i in $(seq 1 90);do
  if curl -fsS --max-time 2 "$BASE/status" 2>/dev/null|jq -e --arg chain "$CHAIN" '.result.node_info.network==$chain and .result.sync_info.catching_up==false and (.result.sync_info.latest_block_height|tonumber)>=2' >/dev/null;then ready=1;break;fi
  kill -0 "$pid" || break
  sleep 1
done
test "$ready" = 1
balance(){
  "$B" query bank balances "$1" --node "$RPC" --home "$H" -o json |
  jq -er '[.balances[]|select(.denom=="uhotx")|.amount|tonumber]|add // 0'
}
supply(){
  "$B" query bank total --node "$RPC" --home "$H" -o json |
  jq -er '[.supply[]|select(.denom=="uhotx")|.amount|tonumber]|add // 0'
}
test "$(balance "$A")" = 10000
test "$(balance "$R")" = 100
test "$(supply)" = 2000010100
adb reverse tcp:26657 tcp:26657 >/dev/null
X=$(adb shell am instrument -w -r -e phase send -e expected "$A" -e recipient "$R" "$RUNNER")
printf '%s\n' "$X"
grep -Fq 'INSTRUMENTATION_CODE: -1' <<<"$X"
grep -Fq 'restart_gate=PASS encrypted device credentials' <<<"$X"
TX=$(printf '%s\n' "$X"|sed -n 's/.*tx_hash=\([A-F0-9]*\).*/\1/p'|head -1)
[[ "$TX" =~ ^[A-F0-9]{64}$ ]]
echo "PASS app process sent to actual private node without signed-byte export"
committed=0
for i in $(seq 1 45);do
  if curl -fsS --max-time 5 "$BASE/tx?hash=0x$TX&prove=false" 2>/dev/null |
    jq -e --arg h "$TX" '.result.hash==$h and (.result.height|tonumber)>0 and (.result.tx_result.code|tonumber)==0' >/dev/null;then committed=1;break;fi
  sleep 1
done
test "$committed" = 1
test "$(balance "$A")" = 9000
test "$(balance "$R")" = 1100
test "$(supply)" = 2000010100
"$B" query auth account-info "$A" --node "$RPC" --home "$H" -o json |
jq -e '.info.sequence=="1"' >/dev/null
adb shell am force-stop "$PKG"
X=$(adb shell am instrument -w -r -e phase receipt -e hash "$TX" "$RUNNER")
printf '%s\n' "$X"
grep -Fq 'INSTRUMENTATION_CODE: -1' <<<"$X"
echo "PASS app receipt journal survived process restart and was acknowledged only after commitment"
adb shell am start -n "$PKG/.MainActivity"
sleep 2
adb shell uiautomator dump /sdcard/hotx-connected-ui.xml >/dev/null
UI=$(adb shell cat /sdcard/hotx-connected-ui.xml)
grep -Fq 'Device-managed testnet wallet' <<<"$UI"
test "$(balance "$A")" = 9000
test "$(balance "$R")" = 1100
test "$(supply)" = 2000010100
echo "PASS device-managed APK recovery, source settlement, sequence and supply reconciliation"
