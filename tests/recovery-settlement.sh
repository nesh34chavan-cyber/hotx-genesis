#!/usr/bin/env bash
# Only a fresh GitHub Actions runner; never a phone or existing node.
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
umask 077
B="$RUNNER_TEMP/simd-recovery-ci"
W=$(mktemp -d "$RUNNER_TEMP/recovery-settlement.XXXXXX")
H="$W/node"
export HOTX_RECOVERY_CI_DIR="$W/wallet"
RPC=tcp://127.0.0.1:26657
BASE=http://127.0.0.1:26657
CHAIN=hotx-dev-1
pid=
cleanup(){
  if [ -n "$pid" ]; then kill "$pid" 2>/dev/null || true; wait "$pid" 2>/dev/null || true; fi
  rm -rf "$W"
}
trap cleanup EXIT
if curl -fsS --max-time 2 "$BASE/status" >/dev/null 2>&1; then
  echo "Refusing to use an existing RPC"; exit 1
fi
cd "$RUNNER_TEMP/sdk"
CGO_ENABLED=0 go test -count=1 -v -run '^TestGenerateRecoverySettlementFixture$' ./hotx-recovery-settlement
A=$(cat "$HOTX_RECOVERY_CI_DIR/address")
[[ "$A" =~ ^cosmos1[a-z0-9]{38}$ ]]
"$B" init recovery-ci --chain-id "$CHAIN" --home "$H" >/dev/null 2>&1
G="$H/config/genesis.json"
jq '.app_state.staking.params.bond_denom="uhotx" |
    .app_state.mint.params.mint_denom="uhotx" |
    .app_state.mint.params.inflation_min="0.000000000000000000" |
    .app_state.mint.params.inflation_max="0.000000000000000000" |
    .app_state.mint.minter.inflation="0.000000000000000000" |
    .app_state.crisis.constant_fee.denom="uhotx"' "$G" > "$G.tmp"
mv "$G.tmp" "$G"
for key in validator recipient; do
  "$B" keys add "$key" --keyring-backend test --home "$H" >/dev/null 2>&1
done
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
for i in $(seq 1 90); do
  if curl -fsS --max-time 2 "$BASE/status" 2>/dev/null | jq -e --arg chain "$CHAIN" '.result.node_info.network==$chain and .result.sync_info.catching_up==false and (.result.sync_info.latest_block_height|tonumber)>=2' >/dev/null; then ready=1;break;fi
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
echo "PASS isolated node funded; supply and sender/recipient balances verified"
export HOTX_RECOVERY_CI_RECIPIENT="$R"
CGO_ENABLED=0 go test -count=1 -v -run '^TestRecoveredConnectedSettlement$' ./hotx-recovery-settlement
TX=$(cat "$HOTX_RECOVERY_CI_DIR/txhash")
[[ "$TX" =~ ^[A-F0-9]{64}$ ]]
curl -fsS "$BASE/tx?hash=0x$TX&prove=false" |
  jq -e --arg h "$TX" '.error==null and .result.hash==$h and (.result.height|tonumber)>0 and .result.tx_result.code==0' >/dev/null
test "$(balance "$A")" = 9000
test "$(balance "$R")" = 1100
test "$(supply)" = 2000010100
"$B" query auth account-info "$A" --node "$RPC" -o json |
  jq -e --arg address "$A" -f "$GITHUB_WORKSPACE/android-signing-lab/account-info.jq" |
  jq -e '.sequence=="1"' >/dev/null
HOTX_BINARY="$B" bash "$GITHUB_WORKSPACE/wallet/hotx-history.sh" "$A" |
  jq -e --arg h "$TX" --arg a "$A" --arg r "$R" '
  .chain=="hotx-dev-1" and .truncated==false and
  ([.transfers[]|select(.hash==$h and .direction=="sent" and .sender==$a and
      .recipient==$r and .amount=="1000" and .denom=="uhotx" and .code==0)]|length)==1' >/dev/null
echo "PASS recovered private-testnet key settled exact transfer; sequence, recipient, supply and audited history reconciled"
