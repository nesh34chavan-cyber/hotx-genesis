#!/usr/bin/env bash
# Isolated CI test only. No production wallet, node, or credentials are used.
set -euo pipefail
umask 077
B="$RUNNER_TEMP/simd-linux"
test -x "$B"
test -s "$RUNNER_TEMP/simd-android-x86_64"
W=$(mktemp -d "$RUNNER_TEMP/android-wallet.XXXXXX")
H="$W/node"
CHAIN=hotx-android-ci-1
RPC=tcp://127.0.0.1:26657
D=/data/local/tmp/hotx-wallet-ci
node_pid=
android_dir_created=0
cleanup() {
  if [ -n "$node_pid" ]; then
    kill "$node_pid" 2>/dev/null || true
    wait "$node_pid" 2>/dev/null || true
  fi
  adb reverse --remove tcp:26657 >/dev/null 2>&1 || true
  if [ "$android_dir_created" -eq 1 ]; then adb shell "rm -rf '$D'" >/dev/null 2>&1 || true; fi
  rm -rf "$W"
}
trap cleanup EXIT
# Never reuse an existing Android wallet directory.
adb shell "test ! -e '$D' && mkdir -m 700 '$D'"
android_dir_created=1
adb push "$RUNNER_TEMP/simd-android-x86_64" "$D/simd" >/dev/null
adb shell 'sh -s' <<'ANDROID'
set -eu
umask 077
D=/data/local/tmp/hotx-wallet-ci
export HOME="$D"
B="$D/simd"
chmod 700 "$B"
"$B" --home "$D/client" version
"$B" --home "$D/client" keys --help >/dev/null
"$B" --home "$D/client" tx --help >/dev/null
# Generate credentials only on the emulator; never echo them to CI output.
pw=$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')
test "$(printf %s "$pw" | wc -c)" -eq 48
printf '%s\n' "$pw" > "$D/password"
passwords() {
  n=0
  while [ "$n" -lt 12 ]; do printf '%s\n' "$pw"; n=$((n+1)); done
}
seed=$("$B" keys mnemonic --home "$D/client" 2>"$D/mnemonic.err")
test -n "$seed"
for h in "$D/recovery-a" "$D/recovery-b"; do
  { printf '%s\n' "$seed"; passwords; } | "$B" keys add restored --recover --keyring-backend file --home "$h" >"$D/recover.out" 2>"$D/recover.err"
  test -d "$h/keyring-file"
done
unset seed
a=$(passwords | "$B" keys show restored -a --keyring-backend file --home "$D/recovery-a" 2>"$D/address.err")
b=$(passwords | "$B" keys show restored -a --keyring-backend file --home "$D/recovery-b" 2>"$D/address.err")
test "$a" = "$b"
test -n "$a"
printf '%s\n' "$a" > "$D/address"
echo "PASS Android encrypted recovery address equivalence"
ANDROID
adb pull "$D/address" "$W/address" >/dev/null
A=$(tr -d '\r\n' < "$W/address")
[[ "$A" =~ ^cosmos1[a-z0-9]{38}$ ]]
# Build a disposable, zero-fee single-validator chain using the patched Linux binary.
# A small fixture supply is intentionally used, not the project's mainnet allocations.
"$B" init android-ci --chain-id "$CHAIN" --home "$H" >/dev/null 2>&1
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
"$B" genesis add-genesis-account "$V" 2000000000uhotx --home "$H"
"$B" genesis add-genesis-account "$A" 1000000uhotx --home "$H"
"$B" genesis add-genesis-account "$R" 1000uhotx --home "$H"
"$B" genesis gentx validator 1000000000uhotx --chain-id "$CHAIN" --keyring-backend test --home "$H" >/dev/null 2>&1
"$B" genesis collect-gentxs --home "$H" >/dev/null
"$B" genesis validate-genesis --home "$H"
"$B" start --home "$H" --minimum-gas-prices 0uhotx --rpc.laddr tcp://127.0.0.1:26657 >"$W/node.log" 2>&1 &
node_pid=$!
ready=0
for i in $(seq 1 90); do
  if curl -fsS --max-time 2 http://127.0.0.1:26657/status 2>/dev/null | jq -e --arg chain "$CHAIN" '.result.node_info.network==$chain and (.result.sync_info.latest_block_height|tonumber)>=2' >/dev/null; then ready=1; break; fi
  kill -0 "$node_pid" || break
  sleep 1
done
if [ "$ready" -ne 1 ]; then tail -n 35 "$W/node.log"; exit 1; fi
balance() {
  "$B" query bank balances "$1" --node "$RPC" --home "$H" -o json |
    jq -er '[.balances[] | select(.denom=="uhotx") | .amount | tonumber] | add // 0'
}
supply() {
  "$B" query bank total --node "$RPC" --home "$H" -o json |
    jq -er '[.supply[] | select(.denom=="uhotx") | .amount | tonumber] | add // 0'
}
test "$(balance "$A")" = 1000000
test "$(balance "$R")" = 1000
before_supply=$(supply)
test "$before_supply" = 2001001000
adb reverse tcp:26657 tcp:26657 >/dev/null
"$B" tx bank send "$A" "$R" 12345uhotx --generate-only --chain-id "$CHAIN" --home "$H" --keyring-backend test --gas 200000 --fees 0uhotx > "$W/unsigned.json"
adb push "$W/unsigned.json" "$D/unsigned.json" >/dev/null
adb shell 'sh -s' <<'ANDROID'
set -eu
umask 077
D=/data/local/tmp/hotx-wallet-ci
export HOME="$D"
B="$D/simd"
pw=$(cat "$D/password")
passwords() {
  n=0
  while [ "$n" -lt 12 ]; do printf '%s\n' "$pw"; n=$((n+1)); done
}
# Signing key never leaves Android; only the signed transaction is retrieved.
passwords | "$B" tx sign "$D/unsigned.json" --from restored --chain-id hotx-android-ci-1 --node tcp://127.0.0.1:26657 --home "$D/recovery-b" --keyring-backend file --output-document "$D/signed.json" 2>"$D/sign.err"
"$B" tx broadcast "$D/signed.json" --node tcp://127.0.0.1:26657 --home "$D/client" -o json > "$D/broadcast.json"
ANDROID
adb pull "$D/signed.json" "$W/signed.json" >/dev/null
adb pull "$D/broadcast.json" "$W/broadcast.json" >/dev/null
jq -e 'any(.signatures[]; type=="string" and length>0)' "$W/signed.json" >/dev/null
hash=$(jq -er 'select((.code|tonumber)==0) | .txhash | select(test("^[A-Fa-f0-9]{64}$"))' "$W/broadcast.json")
committed=0
for i in $(seq 1 45); do
  if "$B" query tx "$hash" --node "$RPC" --home "$H" -o json >"$W/receipt.json" 2>/dev/null; then committed=1; break; fi
  sleep 1
done
test "$committed" -eq 1
jq -e --arg hash "$hash" '(.tx_response // .) | (.code|tonumber)==0 and (.height|tonumber)>0 and .txhash==$hash' "$W/receipt.json"
test "$(balance "$A")" = 987655
test "$(balance "$R")" = 13345
test "$(supply)" = "$before_supply"
echo "PASS Android recovered wallet signed transfer and balance reconciliation"
# Replay the exact Android-signed transaction and require an explicit rejection.
"$B" tx broadcast "$W/signed.json" --node "$RPC" --home "$H" -o json >"$W/replay.json"
jq -e '(.code|tonumber)!=0' "$W/replay.json" >/dev/null
sleep 6
test "$(balance "$A")" = 987655
test "$(balance "$R")" = 13345
test "$(supply)" = "$before_supply"
echo "PASS Android signed replay rejected without duplicate credit; supply unchanged"

# Explorer data-plane regression: independently reconcile indexed transaction,
# containing block, and commit against the CLI receipt. No public RPC is used.
height=$(jq -er '(.tx_response // .).height | tostring | select(test("^[1-9][0-9]*$"))' "$W/receipt.json")
base=http://127.0.0.1:26657
curl -fsS --max-time 10 "$base/tx?hash=0x$hash&prove=false" > "$W/explorer-tx.json"
jq -e --arg hash "$hash" --arg height "$height" '
  (.error == null) and (.result.hash == $hash) and
  (.result.height == $height) and ((.result.tx_result.code // 0)|tonumber)==0
' "$W/explorer-tx.json" >/dev/null
curl -fsS --max-time 10 "$base/block?height=$height" > "$W/explorer-block.json"
jq -e --arg chain "$CHAIN" --arg height "$height" '
  (.error == null) and (.result.block.header.chain_id == $chain) and
  (.result.block.header.height == $height)
' "$W/explorer-block.json" >/dev/null
tx_bytes=$(jq -er '.result.tx | select(type=="string" and length>0)' "$W/explorer-tx.json")
jq -e --arg tx "$tx_bytes" '.result.block.data.txs | index($tx) != null' "$W/explorer-block.json" >/dev/null
actual_hash=$(printf '%s' "$tx_bytes" | base64 -d | sha256sum | cut -d ' ' -f1 | tr '[:lower:]' '[:upper:]')
test "$actual_hash" = "$hash"
block_hash=$(jq -er '.result.block_id.hash | select(test("^[A-Fa-f0-9]{64}$"))' "$W/explorer-block.json")
curl -fsS --max-time 10 "$base/commit?height=$height" > "$W/explorer-commit.json"
jq -e --arg hash "$block_hash" --arg height "$height" '
  (.error == null) and (.result.signed_header.commit.block_id.hash == $hash) and
  (.result.signed_header.header.height == $height)
' "$W/explorer-commit.json" >/dev/null
echo "PASS explorer indexed transaction, block inclusion and commit consistency"
missing_hash=$(printf '%064d' 0)
missing_status=$(curl -sS --max-time 10 -o "$W/explorer-missing.json" -w "%{http_code}" "$base/tx?hash=0x$missing_hash&prove=false")
case "$missing_status" in 200|400|404|500) ;; *) echo "Unexpected missing transaction HTTP status: $missing_status"; exit 1 ;; esac
jq -e '(.error != null) and (.result == null) and ((.error.data // .error.message // "") | tostring | test("not found"; "i"))' "$W/explorer-missing.json" >/dev/null
echo "PASS explorer RPC transaction, block inclusion, commit and unknown transaction rejection"


# Cross-check the indexed transaction payload against the signed transfer intent.
jq -e --arg sender "$A" --arg recipient "$R" '
  (.tx_response // .) as $receipt |
  ($receipt.tx.body.messages // []) as $messages |
  ($messages | length) == 1 and
  $messages[0]["@type"] == "/cosmos.bank.v1beta1.MsgSend" and
  $messages[0].from_address == $sender and
  $messages[0].to_address == $recipient and
  $messages[0].amount == [{"denom":"uhotx","amount":"12345"}]
' "$W/receipt.json" >/dev/null
echo "PASS indexed transfer intent matches Android signer, recipient and amount"

# Verify the encrypted wallet cannot sign with an incorrect password.
adb shell 'sh -s' <<'ANDROID'
set -eu
D=/data/local/tmp/hotx-wallet-ci
export HOME="$D"
wrong=$(od -An -N24 -tx1 /dev/urandom | tr -d ' \n')
test "$wrong" != "$(cat "$D/password")"
if { n=0; while [ "$n" -lt 12 ]; do printf '%s\n' "$wrong"; n=$((n+1)); done; } |
  "$D/simd" tx sign "$D/unsigned.json" --from restored --chain-id hotx-android-ci-1 --node tcp://127.0.0.1:26657 --home "$D/recovery-b" --keyring-backend file --output-document "$D/wrong-password.json" >"$D/wrong.out" 2>"$D/wrong.err"; then
  echo "FAIL incorrect password accepted"; exit 1
fi
test ! -s "$D/wrong-password.json"
ANDROID
test "$(balance "$A")" = 987655
test "$(balance "$R")" = 13345
test "$(supply)" = "$before_supply"
echo "PASS incorrect wallet password cannot sign; balances and supply unchanged"

# Mutating the signed amount must not authorize a different transfer.
jq '.body.messages[0].amount[0].amount = "12346"' "$W/signed.json" > "$W/tampered.json"
jq -e '.body.messages[0].amount[0].amount == "12346"' "$W/tampered.json" >/dev/null
"$B" tx broadcast "$W/tampered.json" --node "$RPC" --home "$H" -o json > "$W/tampered-result.json"
jq -e '(.code|tonumber)!=0' "$W/tampered-result.json" >/dev/null
sleep 6
test "$(balance "$A")" = 987655
test "$(balance "$R")" = 13345
test "$(supply)" = "$before_supply"
echo "PASS modified Android signed transfer rejected; balances and supply unchanged"

# Sign a new transaction at the current sequence, without broadcasting it.
"$B" tx bank send "$A" "$R" 100uhotx --generate-only --chain-id "$CHAIN" --home "$H" --keyring-backend test --gas 200000 --fees 0uhotx > "$W/fresh-unsigned.json"
adb push "$W/fresh-unsigned.json" "$D/fresh-unsigned.json" >/dev/null
adb shell 'sh -s' <<'ANDROID'
set -eu
D=/data/local/tmp/hotx-wallet-ci
export HOME="$D"
pw=$(cat "$D/password")
{ n=0; while [ "$n" -lt 12 ]; do printf '%s\n' "$pw"; n=$((n+1)); done; } |
  "$D/simd" tx sign "$D/fresh-unsigned.json" --from restored --chain-id hotx-android-ci-1 --node tcp://127.0.0.1:26657 --home "$D/recovery-b" --keyring-backend file --output-document "$D/fresh-signed.json" 2>"$D/fresh-sign.err"
ANDROID
adb pull "$D/fresh-signed.json" "$W/fresh-signed.json" >/dev/null
jq '.body.messages[0].amount[0].amount = "101"' "$W/fresh-signed.json" > "$W/fresh-tampered.json"
"$B" tx broadcast "$W/fresh-tampered.json" --node "$RPC" --home "$H" -o json > "$W/fresh-rejected.json"
jq -e '(.code|tonumber)!=0' "$W/fresh-rejected.json" >/dev/null
test "$(balance "$A")" = 987655
test "$(balance "$R")" = 13345
test "$(supply)" = "$before_supply"
# Positive control: the unmodified transaction at the same sequence must settle.
"$B" tx broadcast "$W/fresh-signed.json" --node "$RPC" --home "$H" -o json > "$W/fresh-broadcast.json"
fresh_hash=$(jq -er 'select((.code|tonumber)==0) | .txhash | select(test("^[A-Fa-f0-9]{64}$"))' "$W/fresh-broadcast.json")
fresh_committed=0
for i in $(seq 1 45); do
  if "$B" query tx "$fresh_hash" --node "$RPC" --home "$H" -o json > "$W/fresh-receipt.json" 2>/dev/null; then fresh_committed=1; break; fi
  sleep 1
done
test "$fresh_committed" -eq 1
jq -e '(.tx_response // .) | (.code|tonumber)==0 and (.height|tonumber)>0' "$W/fresh-receipt.json" >/dev/null
test "$(balance "$A")" = 987555
test "$(balance "$R")" = 13445
test "$(supply)" = "$before_supply"
echo "PASS fresh-sequence tampering rejected and original signature settled"

# Reconcile the second settled transfer independently through the explorer RPC.
fresh_height=$(jq -er '(.tx_response // .).height | tostring | select(test("^[1-9][0-9]*$"))' "$W/fresh-receipt.json")
curl -fsS --max-time 10 "$base/tx?hash=0x$fresh_hash&prove=false" > "$W/fresh-indexed.json"
jq -e --arg hash "$fresh_hash" --arg height "$fresh_height" '(.error == null) and (.result.hash == $hash) and (.result.height == $height) and ((.result.tx_result.code // 0)|tonumber)==0' "$W/fresh-indexed.json" >/dev/null
fresh_bytes=$(jq -er '.result.tx | select(type=="string" and length>0)' "$W/fresh-indexed.json")
test "$(printf '%s' "$fresh_bytes" | base64 -d | sha256sum | cut -d ' ' -f1 | tr '[:lower:]' '[:upper:]')" = "$fresh_hash"
curl -fsS --max-time 10 "$base/block?height=$fresh_height" > "$W/fresh-block.json"
jq -e --arg tx "$fresh_bytes" --arg chain "$CHAIN" --arg height "$fresh_height" '(.error == null) and (.result.block.header.chain_id == $chain) and (.result.block.header.height == $height) and (.result.block.data.txs | index($tx) != null)' "$W/fresh-block.json" >/dev/null
echo "PASS explorer independently reconciles second Android transfer"

# Verify the second transfer's commit and decoded intent, not only inclusion.
fresh_block_hash=$(jq -er '.result.block_id.hash | select(test("^[A-Fa-f0-9]{64}$"))' "$W/fresh-block.json")
curl -fsS --max-time 10 "$base/commit?height=$fresh_height" > "$W/fresh-commit.json"
jq -e --arg hash "$fresh_block_hash" --arg height "$fresh_height" '(.error == null) and (.result.signed_header.commit.block_id.hash == $hash) and (.result.signed_header.header.height == $height)' "$W/fresh-commit.json" >/dev/null
jq -e --arg sender "$A" --arg recipient "$R" '
  (.tx_response // .).tx.body.messages as $m |
  ($m | length) == 1 and $m[0]["@type"] == "/cosmos.bank.v1beta1.MsgSend" and
  $m[0].from_address == $sender and $m[0].to_address == $recipient and
  $m[0].amount == [{"denom":"uhotx","amount":"100"}]
' "$W/fresh-receipt.json" >/dev/null
echo "PASS second Android transfer commit and decoded intent"

# A future block must not be presented as an existing committed block.
future_height=$(( $(curl -fsS --max-time 10 "$base/status" | jq -er '.result.sync_info.latest_block_height | tonumber') + 10000 ))
for endpoint in block commit; do
  status=$(curl -sS --max-time 10 -o "$W/future-$endpoint.json" -w "%{http_code}" "$base/$endpoint?height=$future_height")
  case "$status" in 200|400|404|500) ;; *) echo "Unexpected future height HTTP status: $status"; exit 1 ;; esac
  jq -e '(.error != null) and (.result == null)' "$W/future-$endpoint.json" >/dev/null
done
test "$(balance "$A")" = 987555
test "$(balance "$R")" = 13445
test "$(supply)" = "$before_supply"
echo "PASS explorer rejects future block and commit heights; balances and supply unchanged"

# Re-query the first historical transfer after the second has settled.
curl -fsS --max-time 10 "$base/tx?hash=0x$hash&prove=false" > "$W/historical-tx.json"
jq -e --slurpfile original "$W/explorer-tx.json" '(.error == null) and (.result.hash == $original[0].result.hash) and (.result.height == $original[0].result.height) and (.result.tx == $original[0].result.tx) and (.result.tx_result == $original[0].result.tx_result)' "$W/historical-tx.json" >/dev/null
curl -fsS --max-time 10 "$base/block?height=$height" > "$W/historical-block.json"
jq -e --arg hash "$block_hash" --arg tx "$tx_bytes" '(.error == null) and (.result.block_id.hash == $hash) and (.result.block.data.txs | index($tx) != null)' "$W/historical-block.json" >/dev/null
echo "PASS historical explorer transaction and block remain stable after subsequent settlement"
