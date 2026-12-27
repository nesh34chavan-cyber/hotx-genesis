#!/usr/bin/env bash
# CI-only, fresh isolated consensus lab. Never uses a user node, wallet or genesis.
set -euo pipefail
umask 077
test "${GITHUB_ACTIONS:-}" = true
B=${1:?patched simd binary required}
test -x "$B"
W=$(mktemp -d "$RUNNER_TEMP/hotx-patched-quorum.XXXXXX")
CHAIN=hotx-quorum-lab-1
SUPPLY=8000010000
declare -a P IDS ADDR
fail(){ echo "FAIL $*" >&2; exit 1; }
cleanup(){
  rc=$?
  set +e
  for i in 0 1 2 3; do
    if [[ -n "${P[$i]:-}" ]]; then kill "${P[$i]}" 2>/dev/null; wait "${P[$i]}" 2>/dev/null; fi
  done
  if ((rc!=0)); then for i in 0 1 2 3; do if [[ -f "$W/node$i.log" ]]; then echo "=== node$i tail ==="; tail -n 25 "$W/node$i.log"; fi; done; fi
  rm -rf "$W"
  exit "$rc"
}
trap cleanup EXIT
rpc(){
  local i=$1 endpoint=$2
  curl --noproxy '*' -fsS --max-time 8 "http://127.0.0.1:$((27657+i*10))/$endpoint"
}
node(){ printf 'tcp://127.0.0.1:%s' "$((27657+$1*10))"; }
height(){
  rpc "$1" status | jq -er --arg chain "$CHAIN" '
    .result|select(.node_info.network==$chain and .sync_info.catching_up==false)|
    .sync_info.latest_block_height|select(test("^[1-9][0-9]{0,14}$"))|tonumber'
}
wait_height(){
  local i=$1 target=$2 h
  for n in $(seq 1 100); do
    h=$(height "$i" 2>/dev/null || true)
    if [[ "$h" =~ ^[0-9]+$ ]] && (( h>=target )); then return 0; fi
    kill -0 "${P[$i]}" 2>/dev/null || fail "node$i exited"
    sleep 2
  done
  fail "node$i did not reach $target"
}
wait_peers(){
  local i=$1 expected=$2 n
  for attempt in $(seq 1 60); do
    n=$(rpc "$i" net_info 2>/dev/null | jq -er '.result.n_peers|tonumber' 2>/dev/null || true)
    if [[ "$n" =~ ^[0-9]+$ ]] && ((n>=expected)); then return 0; fi
    sleep 2
  done
  fail "node$i peer count below $expected"
}
start(){
  local i=$1 peers="" j
  [[ -z "${P[$i]:-}" ]] || fail "node$i already running"
  for j in 0 1 2 3; do
    if ((j!=i)); then peers+=",${IDS[$j]}@127.0.0.1:$((27656+j*10))"; fi
  done
  "$B" start --home "$W/node$i" --minimum-gas-prices 0uhotx \
    --rpc.laddr "tcp://127.0.0.1:$((27657+i*10))" \
    --p2p.laddr "tcp://127.0.0.1:$((27656+i*10))" \
    --p2p.persistent_peers "${peers#,}" >>"$W/node$i.log" 2>&1 &
  P[$i]=$!
}
stop(){
  local i=$1
  kill "${P[$i]}"
  wait "${P[$i]}" || true
  unset 'P[i]'
}
balance(){
  "$B" query bank balances "$2" --home "$W/node0" --node "$(node "$1")" -o json |
  jq -er '[.balances[]?|select(.denom=="uhotx")|.amount][0]//"0"'
}
supply(){
  "$B" query bank total --home "$W/node0" --node "$(node "$1")" -o json |
  jq -e --arg total "$SUPPLY" '[.supply[]|select(.denom=="uhotx")]==[{"denom":"uhotx","amount":$total}]' >/dev/null
}
assert_state(){
  local i=$1 expected=$2
  test "$(balance "$i" "$R")" = "$expected" || fail "node$i recipient balance mismatch"
  supply "$i" || fail "node$i supply mismatch"
}
send(){
  local sender=$1 rpcnode=$2 amount=$3
  "$B" tx bank send "validator$sender" "$R" "${amount}uhotx" \
    --home "$W/node$sender" --node "$(node "$rpcnode")" --chain-id "$CHAIN" \
    --keyring-backend test --gas 200000 --fees 0uhotx --broadcast-mode sync --yes -o json |
    jq -er 'select(.code==0)|.txhash|select(test("^[A-F0-9]{64}$"))'
}
receipt(){
  local i=$1 tx=$2 h bytes hash block response
  for n in $(seq 1 60); do
    response=$(rpc "$i" "tx?hash=0x$tx&prove=false" 2>/dev/null || true)
    h=$(jq -er --arg tx "$tx" '
      .result | select(.hash==$tx and .tx_result.code==0) |
      .height | select(test("^[1-9][0-9]{0,14}$"))' <<<"$response" 2>/dev/null || true)
    if [[ -n "$h" ]]; then
      bytes=$(jq -er '.result.tx' <<<"$response")
      hash=$(printf '%s' "$bytes" | base64 -d | sha256sum | cut -d ' ' -f1 | tr '[:lower:]' '[:upper:]')
      test "$hash" = "$tx" || fail "node$i receipt hash mismatch"
      block=$(rpc "$i" "block?height=$h")
      jq -e --arg chain "$CHAIN" --arg h "$h" --arg bytes "$bytes" '
        .result.block|.header.chain_id==$chain and .header.height==$h and
        (.data.txs|index($bytes)!=null)' <<<"$block" >/dev/null || fail "node$i receipt inclusion mismatch"
      printf '%s\n' "$h"
      return 0
    fi
    sleep 2
  done
  fail "node$i receipt $tx not committed"
}
common(){
  local h=$1; shift
  local i b bh app marker="" value
  for i in "$@"; do
    b=$(rpc "$i" "block?height=$h")
    bh=$(jq -er --arg chain "$CHAIN" --arg h "$h" '
      .result|select(.block.header.chain_id==$chain and .block.header.height==$h)|
      .block_id.hash|select(test("^[A-F0-9]{64}$"))' <<<"$b")
    app=$(jq -er '.result.block.header.app_hash|select(test("^[A-F0-9]{64}$"))' <<<"$b")
    rpc "$i" "commit?height=$h" | jq -e --arg chain "$CHAIN" --arg h "$h" --arg hash "$bh" '
      .result.signed_header|.header.chain_id==$chain and .header.height==$h and
      .commit.height==$h and .commit.block_id.hash==$hash' >/dev/null
    value="$bh:$app"
    if [[ -z "$marker" ]]; then marker=$value; else test "$marker" = "$value" || fail "block/app hash divergence at $h"; fi
  done
  printf 'PASS same committed block and app hash at height %s across nodes %s: %s\n' "$h" "$*" "$marker"
}
validator_set(){
  rpc "$1" "validators?height=$2&per_page=100" |
  jq -e --arg h "$2" '
    .result | .block_height==$h and (.total|tonumber)==4 and (.validators|length)==4 and
    ([.validators[].address]|unique|length)==4 and
    all(.validators[];(.voting_power|tonumber)==1000)' >/dev/null
}
# Refuse pre-existing listeners; never attach to another process.
for i in 0 1 2 3; do
  if rpc "$i" status >/dev/null 2>&1; then fail "existing RPC at node$i port"; fi
  "$B" init "node$i" --chain-id "$CHAIN" --home "$W/node$i" >/dev/null 2>&1
  "$B" keys add "validator$i" --keyring-backend test --home "$W/node$i" >/dev/null 2>&1
  ADDR[$i]=$("$B" keys show "validator$i" -a --keyring-backend test --home "$W/node$i")
  IDS[$i]=$("$B" tendermint show-node-id --home "$W/node$i")
done
test "$(printf '%s\n' "${IDS[@]}"|sort -u|wc -l)" = 4
test "$(for i in 0 1 2 3; do jq -er .address "$W/node$i/config/priv_validator_key.json"; done|sort -u|wc -l)" = 4
H="$W/node0"; G="$H/config/genesis.json"
jq '.app_state.staking.params.bond_denom="uhotx" |
    .app_state.mint.params.mint_denom="uhotx" |
    .app_state.mint.params.inflation_min="0.000000000000000000" |
    .app_state.mint.params.inflation_max="0.000000000000000000" |
    .app_state.mint.minter.inflation="0.000000000000000000" |
    .app_state.crisis.constant_fee.denom="uhotx"' "$G" >"$G.tmp"
mv "$G.tmp" "$G"
"$B" keys add recipient --keyring-backend test --home "$H" >/dev/null 2>&1
R=$("$B" keys show recipient -a --keyring-backend test --home "$H")
for i in 0 1 2 3; do "$B" genesis add-genesis-account "${ADDR[$i]}" 2000000000uhotx --home "$H" >/dev/null; done
"$B" genesis add-genesis-account "$R" 10000uhotx --home "$H" >/dev/null
for i in 0 1 2 3; do
  if ((i!=0)); then cp "$G" "$W/node$i/config/genesis.json"; fi
  "$B" genesis gentx "validator$i" 1000000000uhotx --chain-id "$CHAIN" --keyring-backend test --home "$W/node$i" >/dev/null 2>&1
  if ((i!=0)); then cp "$W/node$i/config/gentx/"*.json "$H/config/gentx/"; fi
done
"$B" genesis collect-gentxs --home "$H" >/dev/null 2>&1
"$B" genesis validate-genesis --home "$H" >/dev/null 2>&1
GENESIS=$(sha256sum "$G"|cut -d ' ' -f1)
for i in 0 1 2 3; do
  if ((i!=0)); then cp "$G" "$W/node$i/config/genesis.json"; fi
  test "$(sha256sum "$W/node$i/config/genesis.json"|cut -d ' ' -f1)" = "$GENESIS"
  sed -i "s/26656/$((27656+i*10))/g; s/26657/$((27657+i*10))/g; s/26658/$((27658+i*10))/g; s/6060/$((7060+i*10))/g; s/26660/$((27660+i*10))/g;
    s/^allow_duplicate_ip = false/allow_duplicate_ip = true/; s/^addr_book_strict = true/addr_book_strict = false/" "$W/node$i/config/config.toml"
  sed -i "s/:9090/:$((10090+i*10))/g; s/:9091/:$((10091+i*10))/g; s/:1317/:$((2317+i*10))/g" "$W/node$i/config/app.toml"
done
echo "PASS four unique consensus keys and matching isolated genesis SHA256=$GENESIS"
for i in 0 1 2 3; do start "$i"; done
for i in 0 1 2 3; do wait_height "$i" 4; wait_peers "$i" 3; validator_set "$i" 3; assert_state "$i" 10000; done
common 3 0 1 2 3
echo "PASS four-validator equal-power network and full peer connectivity"
TX1=$(send 0 0 1000)
H1=$(receipt 0 "$TX1")
for i in 0 1 2 3; do test "$(receipt "$i" "$TX1")" = "$H1"; assert_state "$i" 11000; done
common "$H1" 0 1 2 3
echo "PASS first cross-node transfer committed and supply reconciled"
stop 0
HBEFORE=$(height 1)
wait_height 1 "$((HBEFORE+3))"
TX2=$(send 1 2 2000)
H2=$(receipt 2 "$TX2")
for i in 1 2 3; do test "$(receipt "$i" "$TX2")" = "$H2"; assert_state "$i" 13000; done
common "$H2" 1 2 3
echo "PASS one-validator outage: three-node quorum continued transfers"
stop 1
sleep 15
HALT2=$(height 2); HALT3=$(height 3)
sleep 20
test "$(height 2)" = "$HALT2" || fail "node2 advanced without quorum"
test "$(height 3)" = "$HALT3" || fail "node3 advanced without quorum"
test "$HALT2" = "$HALT3" || fail "halted nodes not at same height"
echo "PASS two-validator outage: consensus safely halted at height $HALT2"
start 0
TARGET=$((HALT2+3))
wait_height 2 "$TARGET"
wait_height 0 "$TARGET"
start 1
for i in 0 1 2 3; do
  wait_height "$i" "$TARGET"
  wait_peers "$i" 3
  test "$(receipt "$i" "$TX1")" = "$H1"
  test "$(receipt "$i" "$TX2")" = "$H2"
  validator_set "$i" "$TARGET"
  assert_state "$i" 13000
  test "$(balance "$i" "${ADDR[0]}")" = 999999000
  test "$(balance "$i" "${ADDR[1]}")" = 999998000
done
common "$TARGET" 0 1 2 3
echo "PASS quorum restored, restarted validators caught up and historical receipts persisted"
# Replay the first committed zero-fee transfer on a restarted node: require explicit cache/sequence rejection.
RAW=$(rpc 0 "tx?hash=0x$TX1&prove=false"|jq -er .result.tx|base64 -d|od -An -v -tx1|tr -d ' \n')
rpc 0 "broadcast_tx_sync?tx=0x$RAW" |
jq -e 'if .error then (.error|tostring|test("already exists in cache";"i"))
       else ((.result.code|tonumber)>0 and (.result.log|test("sequence";"i"))) end' >/dev/null
for i in 0 1 2 3; do assert_state "$i" 13000; done
echo "PASS committed transaction replay rejected; supply and recipient balance unchanged"
echo "PASS PATCHED HOTX FOUR-VALIDATOR QUORUM AND RECOVERY GATE"
