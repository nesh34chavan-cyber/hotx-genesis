#!/usr/bin/env bash
# Read-only single-node private-testnet health gate. Never starts, stops, or modifies a node.
set -euo pipefail
B=${HOTX_BINARY:-simd}
RPC=http://127.0.0.1:26657
NODE=tcp://127.0.0.1:26657
CHAIN=hotx-dev-1
EXPECTED=${1:-}
MODE=${2:---once}
INTERVAL=${HOTX_HEALTH_INTERVAL:-12}
fail(){ printf 'FAIL %s\n' "$*" >&2; exit 1; }
[[ "$EXPECTED" =~ ^(0|[1-9][0-9]{0,99})$ ]] || fail "Usage: termux-health.sh EXPECTED_UHOTX [--once|--watch]"
[[ "$MODE" == --once || "$MODE" == --watch ]] || fail "Invalid health mode"
[[ "$INTERVAL" =~ ^[1-9][0-9]?$ ]] || fail "Interval must be 1–99 seconds"
command -v "$B" >/dev/null 2>&1 || fail "HOTX binary unavailable"
sample(){
  local response
  response=$(curl -fsS --max-time 5 "$RPC/status") || fail "Local RPC unavailable"
  jq -er --arg chain "$CHAIN" '
    select(.error == null and .result.node_info.network == $chain and .result.sync_info.catching_up == false)
    | .result.sync_info.latest_block_height | tostring | select(test("^[1-9][0-9]{0,17}$"))
  ' <<<"$response" || fail "Unexpected chain, sync state or height"
}
supply(){
  local response
  response=$("$B" query bank total --node "$NODE" -o json) || fail "Supply query unavailable"
  jq -e --arg expected "$EXPECTED" '
    [.supply[] | select(.denom == "uhotx")] as $s |
    ($s|length)==1 and $s[0].amount == $expected
  ' <<<"$response" >/dev/null || fail "Native token supply mismatch"
}
while :; do
  before=$(sample)
  supply
  sleep "$INTERVAL"
  after=$(sample)
  (( after > before )) || fail "Block production stalled ($before -> $after)"
  supply
  printf 'PASS %s chain=%s height=%s->%s supply=%s uhotx\n' "$(date -u +%FT%TZ)" "$CHAIN" "$before" "$after" "$EXPECTED"
  [[ "$MODE" == --watch ]] || break
done
