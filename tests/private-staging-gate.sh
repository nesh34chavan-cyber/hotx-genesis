#!/usr/bin/env bash
# Short-lived isolated staging smoke; GitHub Actions only, no external hosting.
set -euo pipefail
umask 077
test "${GITHUB_ACTIONS:-}" = true
ROOT=$(cd "$(dirname "$0")/.." && pwd)
ARCHIVE=${1:?verified CI artifact ZIP required}
W=$(mktemp -d "$RUNNER_TEMP/hotx-private-staging.XXXXXX")
H="$W/hotx-staging-01"
B="$W/release/hotxd"
CHAIN=hotx-staging-01
RPC=tcp://127.0.0.1:27657
BASE=http://127.0.0.1:27657
PID=
G_PID=
cleanup(){
  rc=$?
  set +e
  if [[ -n "$G_PID" ]]; then kill "$G_PID" 2>/dev/null; wait "$G_PID" 2>/dev/null; fi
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
  python3 "$ROOT/deploy/staging_runtime.py" start "$W/release" "$H" >>"$W/node.log" 2>&1 &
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
# Exercise the exact host bootstrap, including refusal paths.
mkdir "$W/unqualified"
printf 'not the qualified binary\n' >"$W/unqualified/hotxd"
chmod 700 "$W/unqualified/hotxd"
if bash deploy/init_private_staging.sh --prepare "$W/unqualified" "$H"; then
  echo "Unexpected acceptance of wrong binary"; exit 1
fi
test ! -e "$H"
bash deploy/init_private_staging.sh --prepare "$W/release" "$H"
G="$H/config/genesis.json"
A=$("$B" keys show staging-fixture -a --home "$H" --keyring-backend test)
R=$("$B" keys show recipient-fixture -a --home "$H" --keyring-backend test)
BEFORE_INIT=$(sha256sum "$G" "$H/config/priv_validator_key.json" "$H/data/priv_validator_state.json")
if bash deploy/init_private_staging.sh --prepare "$W/release" "$H"; then
  echo "Unexpected acceptance of existing home"; exit 1
fi
test "$(sha256sum "$G" "$H/config/priv_validator_key.json" "$H/data/priv_validator_state.json")" = "$BEFORE_INIT"
jq -e '(.height|tostring)=="0"' "$H/data/priv_validator_state.json" >/dev/null
assert_ports_free
echo "PASS host bootstrap refuses wrong binary and existing home without starting or altering validator"
GENESIS=$(sha256sum "$G" | cut -d ' ' -f1)
# A syntactically valid edit still invalidates the sealed configuration.
cp "$H/config/config.toml" "$W/original.toml"
printf '\n# altered after initialization\n' >>"$H/config/config.toml"
RC=0
timeout 15s python3 deploy/staging_runtime.py start "$W/release" "$H" >"$W/altered.log" 2>&1 || RC=$?
test "$RC" = 78
grep -F 'Staging seal mismatch' "$W/altered.log"
mv "$W/original.toml" "$H/config/config.toml"
assert_ports_free
echo "PASS altered sealed configuration rejected without starting node"
start
wait_height 4
assert_loopback
RC=0
timeout 15s python3 deploy/staging_runtime.py start "$W/release" "$H" >"$W/duplicate.log" 2>&1 || RC=$?
test "$RC" = 78
grep -F 'Staging runtime already holds the lock' "$W/duplicate.log"
echo "PASS duplicate staging runtime refused"
rpc net_info | jq -e '.result.n_peers=="0"' >/dev/null
rpc validators | jq -e '(.result.total|tonumber)==1 and (.result.validators|length)==1' >/dev/null
supply
test "$(balance "$A")" = 1000000000
test "$(balance "$R")" = 0
echo "PASS one isolated staging validator and exact test supply"
python3 deploy/staging_health.py "$W/release" "$H" --interval 6
echo "PASS guarded host health audit"

TX=$("$B" tx bank send staging-fixture "$R" 1000uhotx --home "$H" --node "$RPC" \
  --chain-id "$CHAIN" --keyring-backend test --gas 200000 --fees 0uhotx --broadcast-mode sync --yes -o json |
  jq -er 'select(.code==0)|.txhash|select(test("^[A-F0-9]{64}$"))')
TX_HEIGHT=$(receipt "$TX")
test "$(balance "$R")" = 1000
test "$(balance "$A")" = 999999000
supply
echo "PASS local settlement, receipt reconciliation and supply conservation"
python3 deploy/staging_rpc_gateway.py "$W/release" "$H" >"$W/gateway.log" 2>&1 &
G_PID=$!
for n in $(seq 1 20); do
  if curl --noproxy '*' -fsS --max-time 2 http://127.0.0.1:18765/status >"$W/gateway-status.json"; then break; fi
  kill -0 "$G_PID" || { cat "$W/gateway.log"; exit 1; }
  sleep 1
done
jq -e '.chain=="hotx-staging-01" and .catching_up==false' "$W/gateway-status.json" >/dev/null
curl --noproxy '*' -fsS --max-time 5 "http://127.0.0.1:18765/block?height=$TX_HEIGHT" |
  jq -e --arg h "$TX_HEIGHT" '.chain=="hotx-staging-01" and .height==$h and .transactions>=1' >/dev/null
curl --noproxy '*' -fsS --max-time 5 "http://127.0.0.1:18765/tx?hash=0x$TX" |
  jq -e --arg tx "$TX" --arg h "$TX_HEIGHT" '.hash==$tx and .height==$h and .code==0 and .execution=="success"' >/dev/null
test "$(curl --noproxy '*' -sS -o /dev/null -w '%{http_code}' 'http://127.0.0.1:18765/broadcast_tx_sync?tx=abc')" = 404
test "$(curl --noproxy '*' -sS -o /dev/null -w '%{http_code}' -X POST 'http://127.0.0.1:18765/status')" = 405
test "$(curl --noproxy '*' -sS -o /dev/null -w '%{http_code}' -H 'Host: other.invalid' 'http://127.0.0.1:18765/status')" = 403
test "$(ss -H -ltnp | awk -v pid="$G_PID" 'index($0,"pid="pid","){print $4}')" = '127.0.0.1:18765'
kill "$G_PID"
wait "$G_PID" || true
G_PID=
echo "PASS live loopback-only private RPC views and transaction reconciliation"

# Active validator backup must fail without creating a checkpoint.
C="$W/hotx-checkpoint-settlement"
I="$W/hotx-inspect-settlement"
RC=0
timeout 15s python3 deploy/staging_checkpoint.py create "$W/release" "$H" "$C" >"$W/live-checkpoint.log" 2>&1 || RC=$?
test "$RC" = 1
grep -F 'Stop the guarded validator' "$W/live-checkpoint.log"
test ! -e "$C"
echo "PASS active validator checkpoint refused"
BEFORE=$(height)
stop
RC=0
timeout 15s python3 deploy/staging_health.py "$W/release" "$H" --interval 6 >"$W/offline.log" 2>&1 || RC=$?
test "$RC" = 1
grep -F 'FAIL PRIVATE STAGING HEALTH:' "$W/offline.log"
echo "PASS health gate rejects unavailable node"
python3 deploy/staging_checkpoint.py create "$W/release" "$H" "$C"
python3 deploy/staging_checkpoint.py verify "$C"
python3 deploy/staging_checkpoint.py inspect-copy "$C" "$I"
test ! -e "$I/config/priv_validator_key.json"
test ! -e "$I/config/node_key.json"
test ! -e "$I/data/priv_validator_state.json"
test ! -e "$I/keyring-test"
test ! -e "$I/.hotx-private-staging-seal.json"
# Export application state on an inspection copy, never the original home.
"$B" export --home "$I" >"$W/inspection-export.json" 2>"$W/inspection-export.log" || { tail -n 20 "$W/inspection-export.log"; exit 1; }
jq -e --arg sender "$A" --arg recipient "$R" '
  .app_state.bank as $bank |
  any($bank.supply[]; .denom=="uhotx" and .amount=="2000000000") and
  any($bank.balances[]; .address==$sender and any(.coins[]; .denom=="uhotx" and .amount=="999999000")) and
  any($bank.balances[]; .address==$recipient and any(.coins[]; .denom=="uhotx" and .amount=="1000"))
' "$W/inspection-export.json" >/dev/null
test ! -e "$I/config/priv_validator_key.json"
test ! -e "$I/data/priv_validator_state.json"
python3 deploy/staging_checkpoint.py verify "$C"
echo "PASS cold checkpoint inspection exported exact settled balances and supply without signing material"
start
wait_height "$((BEFORE+3))"
assert_loopback
test "$(sha256sum "$G" | cut -d ' ' -f1)" = "$GENESIS"
test "$(receipt "$TX")" = "$TX_HEIGHT"
test "$(balance "$R")" = 1000
test "$(balance "$A")" = 999999000
supply
python3 deploy/staging_health.py "$W/release" "$H" --interval 6
echo "PASS private staging restart, block advancement and retained settlement"
echo "PASS PRIVATE STAGING CI GATE — NOT A CLOUD DEPLOYMENT OR PUBLIC NETWORK"
