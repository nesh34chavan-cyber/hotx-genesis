#!/usr/bin/env bash
# Only a fresh GitHub Actions runner; never a phone or existing node.
set -euo pipefail
test "${GITHUB_ACTIONS:-}" = true
umask 077
B="$RUNNER_TEMP/simd-signing-ci"
W=$(mktemp -d "$RUNNER_TEMP/signing-settlement.XXXXXX")
H="$W/node"
export HOTX_SIGN_CI_FIXTURE_DIR="$W/wallet"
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
CGO_ENABLED=0 go test -count=1 -v -run '^TestGenerateSettlementFixture$' ./hotx-signing-lab
A=$(cat "$HOTX_SIGN_CI_FIXTURE_DIR/address")
[[ "$A" =~ ^cosmos1[a-z0-9]{38}$ ]]
"$B" init signing-ci --chain-id "$CHAIN" --home "$H" >/dev/null 2>&1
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
# The Account endpoint returns an interface/Any. AccountInfo projects a concrete
# BaseAccount, so account_number and sequence are not hidden in an Any wrapper.
info=$("$B" query auth account-info "$A" --node "$RPC" --home "$H" -o json)
printf '%s\n' "$info" | jq .
account=$(jq -ce --arg address "$A" -f "$GITHUB_WORKSPACE/android-signing-lab/account-info.jq" <<<"$info")
HOTX_SIGN_CI_ACCOUNT=$(jq -er '.account_number|tostring|select(test("^[0-9]+$"))' <<<"$account")
HOTX_SIGN_CI_SEQUENCE=$(jq -er '.sequence|tostring|select(test("^[0-9]+$"))' <<<"$account")
HOTX_SIGN_CI_RECIPIENT="$R"
HOTX_SIGN_CI_TIMEOUT=$(( $(curl -fsS "$BASE/status" | jq -er '.result.sync_info.latest_block_height|tonumber') + 90 ))
export HOTX_SIGN_CI_ACCOUNT HOTX_SIGN_CI_SEQUENCE HOTX_SIGN_CI_RECIPIENT HOTX_SIGN_CI_TIMEOUT
echo "PASS concrete account metadata validated"
CGO_ENABLED=0 go test -count=1 -v -run '^TestSignSettlementFixture$' ./hotx-signing-lab
broadcast(){
  raw=$(od -An -v -tx1 "$1" | tr -d ' \n')
  curl -fsS --max-time 15 "$BASE/broadcast_tx_sync?tx=0x$raw"
}
signed="$HOTX_SIGN_CI_FIXTURE_DIR/signed.bin"
tampered="$HOTX_SIGN_CI_FIXTURE_DIR/tampered.bin"
broadcast "$tampered" | jq -e '.error==null and (.result.code|tonumber)>0' >/dev/null
test "$(balance "$A")" = 10000
test "$(balance "$R")" = 100
echo "PASS live node rejects altered signed amount before original broadcast"
TX=$(broadcast "$signed" | jq -er 'select(.error==null and (.result.code|tonumber)==0)|.result.hash|select(test("^[A-F0-9]{64}$"))')
test "$TX" = "$(sha256sum "$signed"|cut -d ' ' -f1|tr '[:lower:]' '[:upper:]')"
committed=0
for i in $(seq 1 45); do
  if curl -fsS --max-time 5 "$BASE/tx?hash=0x$TX&prove=false" |
    jq -e --arg h "$TX" '.error==null and .result.hash==$h and (.result.height|tonumber)>0 and (.result.tx_result.code|tonumber)==0' >/dev/null; then committed=1;break;fi
  sleep 1
done
test "$committed" = 1
test "$(balance "$A")" = 9000
test "$(balance "$R")" = 1100
test "$(supply)" = 2000010100
echo "PASS exact narrow signer transaction committed; both balances and supply reconciled"
# A duplicate can be a JSON-RPC error served with HTTP 500. Preserve its body
# and require an explicit duplicate/sequence rejection, not just failed HTTP.
raw=$(od -An -v -tx1 "$signed" | tr -d ' \n')
replay_status=$(curl -sS --max-time 15 -o "$W/replay.json" -w '%{http_code}' "$BASE/broadcast_tx_sync?tx=0x$raw")
case "$replay_status" in 200|400|500) ;; *) echo "Unexpected replay HTTP status: $replay_status";exit 1;; esac
jq -e 'if .error then (.error|tostring|test("already exists|cache|sequence";"i")) else (.result.code|tonumber)>0 end' "$W/replay.json" >/dev/null
sleep 7
test "$(balance "$A")" = 9000
test "$(balance "$R")" = 1100
test "$(supply)" = 2000010100
echo "PASS replay rejected; no duplicate balance change"

# Assert history on both sides of the actual live transaction; no replay or funding.
for side in sender recipient; do
  if [ "$side" = sender ]; then address="$A"; direction=sent; else address="$R"; direction=received; fi
  HOTX_BINARY="$B" bash "$GITHUB_WORKSPACE/wallet/hotx-history.sh" "$address" |
  jq -e --arg hash "$TX" --arg d "$direction" --arg s "$A" --arg r "$R" '
    .chain=="hotx-dev-1" and .truncated==false and
    ([.transfers[]|select(.hash==$hash and .direction==$d and .amount=="1000" and
      .sender==$s and .recipient==$r and .denom=="uhotx" and .code==0)]|length)==1' >/dev/null
done
test "$(balance "$A")" = 9000
test "$(balance "$R")" = 1100
test "$(supply)" = 2000010100
echo "PASS live local wallet history, both directions, exact amount and unchanged supply"
