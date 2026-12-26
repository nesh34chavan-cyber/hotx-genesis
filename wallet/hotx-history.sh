#!/usr/bin/env bash
# Read-only local private-testnet MsgSend history; no keys or broadcasts.
set -euo pipefail
umask 077
A=${1:?usage: bash wallet/hotx-history.sh cosmos1...}
B=${HOTX_BINARY:-"$HOME/hotx-native-v2/simd-android-arm64"}
BASE=http://127.0.0.1:26657
[[ "$A" =~ ^cosmos1[a-z0-9]{38}$ ]] || { echo "Invalid Cosmos address format" >&2; exit 1; }
test -x "$B"
W=$(mktemp -d)
trap 'rm -rf "$W"' EXIT
rpc(){ curl --noproxy "*" -fsS --max-time 15 "$@"; }
HEIGHT=$(rpc "$BASE/status" | jq -er '
  .result | select(.node_info.network=="hotx-dev-1" and .sync_info.catching_up==false) |
  .sync_info.latest_block_height | select(type=="string" and test("^[1-9][0-9]{0,14}$"))')
# Query both directions, with a fixed upper height for a consistent bounded snapshot.
# An unavailable index or invalid response fails explicitly, never reports empty history.
for field in sender recipient; do
  rpc -G "$BASE/tx_search" \
    --data-urlencode "query=\"transfer.$field='$A' AND tx.height <= $HEIGHT\"" \
    --data-urlencode "prove=false" --data-urlencode "page=1" \
    --data-urlencode "per_page=25" --data-urlencode 'order_by="desc"' |
  jq -ce '
    select(.error==null) | .result |
    select((.total_count|type)=="string" and (.total_count|test("^[0-9]{1,15}$"))) |
    select(((.txs // [])|type)=="array") |
    select(((.txs // [])|length)==([(.total_count|tonumber),25]|min)) |
    {total:(.total_count|tonumber),txs:(.txs // [])}' >"$W/$field.json"
done
jq -cs '
  [.[].txs[]] | group_by(.hash) |
  map(if (unique|length)==1 then .[0] else error("conflicting index entries") end)' \
  "$W/sender.json" "$W/recipient.json" >"$W/txs.json"
jq -e --arg height "$HEIGHT" '
  all(.[]; (.hash|type)=="string" and (.hash|test("^[A-F0-9]{64}$")) and
  (.height|type)=="string" and (.height|test("^[1-9][0-9]{0,14}$")) and
  (.height|tonumber)<=($height|tonumber) and
  (.tx|type)=="string" and (.tx_result.code|type)=="number")
' "$W/txs.json" >/dev/null
: >"$W/rows.jsonl"
jq -c '.[]' "$W/txs.json" >"$W/entries.jsonl"
while IFS= read -r entry; do
  hash=$(jq -er '.hash' <<<"$entry")
  height=$(jq -er '.height' <<<"$entry")
  # Only committed successful bank MsgSend transfers are presented as history.
  code=$(jq -er '.tx_result.code' <<<"$entry")
  if [ "$code" != 0 ]; then continue; fi
  bytes=$(jq -er '.tx' <<<"$entry")
  printf '%s' "$bytes" | base64 -d >"$W/tx.bin"
  test "$hash" = "$(sha256sum "$W/tx.bin" | cut -d ' ' -f1 | tr '[:lower:]' '[:upper:]')"
  rpc "$BASE/block?height=$height" >"$W/block.json"
  blockhash=$(jq -er --arg height "$height" --arg bytes "$bytes" '
    .result | select(.block.header.chain_id=="hotx-dev-1" and .block.header.height==$height) |
    select(.block.data.txs|index($bytes)!=null) |
    .block_id.hash | select(test("^[A-F0-9]{64}$"))' "$W/block.json")
  rpc "$BASE/commit?height=$height" |
  jq -e --arg hash "$blockhash" --arg height "$height" '
    .result.signed_header |
    .header.chain_id=="hotx-dev-1" and .header.height==$height and
    .commit.height==$height and .commit.block_id.hash==$hash' >/dev/null
  raw=$(od -An -v -tx1 "$W/tx.bin" | tr -d ' \n')
  "$B" tx decode "$raw" --hex |
  jq -c --arg a "$A" --arg hash "$hash" --arg height "$height" '
    .body.messages | to_entries[] |
    select(.value."@type"=="/cosmos.bank.v1beta1.MsgSend") |
    select(.value.from_address==$a or .value.to_address==$a) |
    . as $m | .value.amount[] |
    select(.denom=="uhotx") |
    {hash:$hash,height:$height,message_index:$m.key,
    direction:(if $m.value.from_address==$a and $m.value.to_address==$a then "self"
      elif $m.value.from_address==$a then "sent" else "received" end),
    sender:$m.value.from_address,recipient:$m.value.to_address,
    amount:.amount,denom:.denom,code:0}' >>"$W/rows.jsonl"
done <"$W/entries.jsonl"
jq -n --arg address "$A" --arg height "$HEIGHT" \
  --slurpfile sender "$W/sender.json" --slurpfile recipient "$W/recipient.json" \
  --slurpfile rows "$W/rows.jsonl" '
  {chain:"hotx-dev-1",address:$address,snapshot_height:$height,
   scope:"successful indexed direct bank MsgSend; up to 25 candidate transactions per direction",
   truncated:($sender[0].total>25 or $recipient[0].total>25),
   indexed_candidates:{sender:$sender[0].total,recipient:$recipient[0].total},
   verification:"local transaction hash, block inclusion and commit consistency; not independent consensus proof",
   transfers:($rows|sort_by([(.height|tonumber),.hash,.message_index])|reverse)}'
