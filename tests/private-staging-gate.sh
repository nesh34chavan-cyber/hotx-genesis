#!/usr/bin/env bash
# Short-lived isolated staging smoke; GitHub Actions only, no external hosting.
set -euo pipefail
umask 077
test "${GITHUB_ACTIONS:-}" = true
ROOT=$(cd "$(dirname "$0")/.." && pwd)
ARCHIVE=${1:?verified CI artifact ZIP required}
W=$(mktemp -d "$RUNNER_TEMP/hotx-private-staging.XXXXXX")
H="$W/node"
B="$W/release/hotxd"
CHAIN=hotx-staging-01
RPC=tcp://127.0.0.1:27657
BASE=http://127.0.0.1:27657
PID=
cleanup(){
  rc=$?
  set +e
  if [[ -n "$PID" ]]; then kill "$PID" 2>/dev/null; wait "$PID" 2>/dev/null; fi
  if (( rc != 0 )) && [[ -f "$W/node.log" ]]; then tail -n 25 "$W/node.log"; fi
  rm -rf "$W"
  exit "$rc"
}
trap cleanup EXIT
rpc(){ curl --noproxy '*' -fsS --max-time 5 "$BASE/$1"; }
height(){ rpc status | jq -er --arg chain "$CHAIN" '.result|select(.node_info.network==$chain and .sync_info.catching_up==false)|.sync_info.latest_block_height|tonumber'; }
wait_height(){
  local goal=$1 n h
  for n in $(seq 1 60); do
    h=$(height 2>/dev/null || true)
    if [[ "$h" =~ ^[0-9]+$ ]] && (( h>=goal )); then return; fi
    kill -0 "$PID" 2>/dev/null || { echo "Node stopped"; exit 1; }
    sleep 2
  done
  echo "Node did not reach expected height"; exit 1
}
assert_ports_free(){
  if ss -H -ltn | awk '$4 ~ /:(27656|27657)$/ {found=1} END {exit !found}'; then
    echo "Expected staging ports already in use"; exit 1
  fi
}
assert_loopback(){
  local listeners
  listeners=$(ss -H -ltnp | awk -v pid="$PID" 'index($0,"pid="pid","){print $4}')
  [[ -n "$listeners" ]]
  grep -Fx '127.0.0.1:27656' <<<"$listeners" >/dev/null
  grep -Fx '127.0.0.1:27657' <<<"$listeners" >/dev/null
  if grep -Ev '^(127\.[0-9]+\.[0-9]+\.[0-9]+|\[::1\]):[0-9]+$' <<<"$listeners"; then
    echo "Unexpected non-loopback TCP listener"; exit 1
  fi
  # Also exclude non-loopback UDP sockets owned by the node.
  listeners=$(ss -H -lunp | awk -v pid="$PID" 'index($0,"pid="pid","){print $4}')
  if [[ -n "$listeners" ]] && grep -Ev '^(127\.[0-9]+\.[0-9]+\.[0-9]+|\[::1\]):[0-9]+$' <<<"$listeners"; then
    echo "Unexpected non-loopback UDP listener"; exit 1
  fi
  echo "PASS node owns only loopback listeners"
}
start(){
  assert_ports_free
  "$B" start --home "$H" --minimum-gas-prices 0uhotx \
    --rpc.laddr "$RPC" --p2p.laddr tcp://127.0.0.1:27656 >>"$W/node.log" 2>&1 &
  PID=$!
}
stop(){ kill "$PID"; wait "$PID" || true; PID=; }
supply(){
  "$B" query bank total --home "$H" --node "$RPC" -o json |
  jq -e '[.supply[]|select(.denom=="uhotx")]==[{"denom":"uhotx","amount":"2000000000"}]' >/dev/null
}
balance(){
  "$B" query bank balances "$1" --home "$H" --node "$RPC" -o json |
  jq -er '([.balances[]?|select(.denom=="uhotx")|.amount][0]//"0")'
}
receipt(){
  local hash=$1 n response h bytes digest block
  for n in $(seq 1 60); do
    response=$(rpc "tx?hash=0x$hash&prove=false" 2>/dev/null || true)
    h=$(jq -er --arg tx "$hash" '.result|select(.hash==$tx and .tx_result.code==0)|.height|select(test("^[1-9][0-9]{0,14}$"))' <<<"$response" 2>/dev/null || true)
    if [[ -n "$h" ]]; then
      bytes=$(jq -er '.result.tx' <<<"$response")
      digest=$(printf '%s' "$bytes" | base64 -d | sha256sum | cut -d ' ' -f1 | tr '[:lower:]' '[:upper:]')
      test "$digest" = "$hash"
      block=$(rpc "block?height=$h")
      jq -e --arg chain "$CHAIN" --arg h "$h" --arg bytes "$bytes" '.result.block|.header.chain_id==$chain and .header.height==$h and (.data.txs|index($bytes)!=null)' <<<"$block" >/dev/null
      printf '%s\n' "$h"
      return
    fi
    sleep 2
  done
  return 1
}

# Verify the exact downloaded CI artifact before extraction. Temporary CI host,
# not the persistent-host capacity gate (which is intentionally independent).
cd "$ROOT"
python3 - "$ARCHIVE" "$W/release" <<'PY'
import sys
from deploy.verify_staging_release import verify
manifest = verify(sys.argv[1], extract=sys.argv[2])
print("PASS exact qualified AMD64 binary", manifest["binary_sha256"])
PY
"$B" version
"$B" init staging-01 --chain-id "$CHAIN" --home "$H" >/dev/null 2>&1
"$B" keys add staging-fixture --home "$H" --keyring-backend test >/dev/null 2>&1
"$B" keys add recipient-fixture --home "$H" --keyring-backend test >/dev/null 2>&1
A=$("$B" keys show staging-fixture -a --home "$H" --keyring-backend test)
R=$("$B" keys show recipient-fixture -a --home "$H" --keyring-backend test)
G="$H/config/genesis.json"
jq '.app_state.staking.params.bond_denom="uhotx" |
    .app_state.mint.params.mint_denom="uhotx" |
    .app_state.mint.params.inflation_min="0.000000000000000000" |
    .app_state.mint.params.inflation_max="0.000000000000000000" |
    .app_state.mint.minter.inflation="0.000000000000000000" |
    .app_state.crisis.constant_fee.denom="uhotx"' "$G" >"$G.tmp"
mv "$G.tmp" "$G"
"$B" genesis add-genesis-account "$A" 2000000000uhotx --home "$H" >/dev/null
"$B" genesis gentx staging-fixture 1000000000uhotx --chain-id "$CHAIN" \
  --keyring-backend test --home "$H" >/dev/null 2>&1
"$B" genesis collect-gentxs --home "$H" >/dev/null 2>&1
"$B" genesis validate-genesis --home "$H" >/dev/null 2>&1
python3 deploy/staging_loopback.py "$H"
GENESIS=$(sha256sum "$G" | cut -d ' ' -f1)
start
wait_height 4
assert_loopback
rpc net_info | jq -e '.result.n_peers=="0"' >/dev/null
rpc validators | jq -e '(.result.total|tonumber)==1 and (.result.validators|length)==1' >/dev/null
supply
test "$(balance "$A")" = 1000000000
test "$(balance "$R")" = 0
echo "PASS one isolated staging validator and exact test supply"

TX=$("$B" tx bank send staging-fixture "$R" 1000uhotx --home "$H" --node "$RPC" \
  --chain-id "$CHAIN" --keyring-backend test --gas 200000 --fees 0uhotx --broadcast-mode sync --yes -o json |
  jq -er 'select(.code==0)|.txhash|select(test("^[A-F0-9]{64}$"))')
TX_HEIGHT=$(receipt "$TX")
test "$(balance "$R")" = 1000
test "$(balance "$A")" = 999999000
supply
echo "PASS local settlement, receipt reconciliation and supply conservation"

BEFORE=$(height)
stop
start
wait_height "$((BEFORE+3))"
assert_loopback
test "$(sha256sum "$G" | cut -d ' ' -f1)" = "$GENESIS"
test "$(receipt "$TX")" = "$TX_HEIGHT"
test "$(balance "$R")" = 1000
test "$(balance "$A")" = 999999000
supply
echo "PASS private staging restart, block advancement and retained settlement"
echo "PASS PRIVATE STAGING CI GATE — NOT A CLOUD DEPLOYMENT OR PUBLIC NETWORK"
