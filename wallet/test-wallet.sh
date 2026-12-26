#!/usr/bin/env bash
# Isolated wrapper contract tests; no network or real keys.
set -euo pipefail
# Prevent inherited environment values from influencing isolated fixtures.
unset NETWORK MODE BROADCAST_CODE RECEIPT_CODE HEIGHT BROADCAST_FORMAT RECEIPT_FORMAT
W="$(cd "$(dirname "$0")" && pwd)/hotx-wallet.sh"
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
export HOTX_WALLET_HOME="$T/home" HOTX_BINARY="$T/simd" TRACE="$T/trace"
export PATH="$T:$PATH"
cat > "$T/curl" <<'EOF'
#!/bin/bash
printf '{"result":{"node_info":{"network":"%s"}}}\n' "${NETWORK:-hotx-dev-1}"
EOF
cat > "$T/sleep" <<'EOF'
#!/bin/bash
exit 0
EOF
cat > "$T/simd" <<'EOF'
#!/bin/bash
echo "$1 $2" >> "$TRACE"
hash=$(printf '%064d' 1)
case "$1 $2" in
 "tx bank")
  [[ ${MODE:-ok} != transport ]] || exit 1
  [[ ${BROADCAST_FORMAT:-flat} != nested ]] || { printf '{"tx_response":{"code":%s,"txhash":"%s"}}\n' "${BROADCAST_CODE:-0}" "$hash"; exit 0; }
  printf '{"code":%s,"txhash":"%s"}\n' "${BROADCAST_CODE:-0}" "$hash";;
 "query tx")
  [[ ${MODE:-ok} != timeout ]] || exit 1
  [[ ${MODE:-ok} != mismatch ]] || hash=$(printf '%064d' 2)
  [[ ${MODE:-ok} != malformed ]] || { printf '{}\n'; exit 0; }
  [[ ${RECEIPT_FORMAT:-flat} != nested ]] || { printf '{"tx_response":{"code":%s,"height":"%s","txhash":"%s"}}\n' "${RECEIPT_CODE:-0}" "${HEIGHT:-12}" "$hash"; exit 0; }
  printf '{"code":%s,"height":"%s","txhash":"%s"}\n' "${RECEIPT_CODE:-0}" "${HEIGHT:-12}" "$hash";;
 *) exit 99;;
esac
EOF
chmod +x "$T/curl" "$T/sleep" "$T/simd"
addr=cosmos1$(printf '%038d' 0)
run_case() {
 local name=$1 expected=$2 broadcasts=$3; shift 3
 : > "$TRACE"
 local rc=0
 env "$@" bash "$W" send alice "$addr" 1 > "$T/out" 2>&1 || rc=$?
 if [[ $expected == pass ]]; then test "$rc" = 0; else test "$rc" != 0; fi
 test "$(grep -c '^tx bank$' "$TRACE" || true)" = "$broadcasts"
 echo "PASS $name"
}
run_case settlement pass 1
run_case wrong-network fail 0 NETWORK=wrong
run_case broadcast-rejected fail 1 BROADCAST_CODE=7
run_case execution-rejected fail 1 RECEIPT_CODE=8
run_case hash-mismatch fail 1 MODE=mismatch
run_case uncommitted fail 1 HEIGHT=0
run_case timeout-no-resubmit fail 1 MODE=timeout
test "$(grep -c '^query tx$' "$TRACE")" = 30
: > "$TRACE"
if bash "$W" send alice "$addr" 0 > "$T/out" 2>&1; then exit 1; fi
test ! -s "$TRACE"
echo 'PASS invalid amount'

: > "$TRACE"
if bash "$W" recover alice </dev/null > "$T/out" 2>&1; then exit 1; fi
grep -q 'Recovery requires a private interactive terminal' "$T/out"
test ! -s "$TRACE"
echo 'PASS noninteractive recovery rejected'

run_case nested-settlement pass 1 BROADCAST_FORMAT=nested RECEIPT_FORMAT=nested
run_case malformed-receipt fail 1 MODE=malformed
run_case transport-unknown-no-resubmit fail 1 MODE=transport
test "$(grep -c '^query tx$' "$TRACE" || true)" = 0

receipt_hash=$(printf '%064d' 1)
receipt_case() {
  local name=$1 expected=$2 queries=$3; shift 3
  : > "$TRACE"
  local rc=0
  env "$@" bash "$W" receipt "$receipt_hash" > "$T/out" 2>&1 || rc=$?
  if [[ $expected == pass ]]; then test "$rc" = 0; else test "$rc" != 0; fi
  test "$(grep -c '^query tx$' "$TRACE" || true)" = "$queries"
  test "$(grep -c '^tx bank$' "$TRACE" || true)" = 0
  echo "PASS receipt $name"
}
receipt_case flat pass 1
receipt_case nested pass 1 RECEIPT_FORMAT=nested
receipt_case wrong-network fail 0 NETWORK=wrong
receipt_case unavailable fail 1 MODE=timeout
receipt_case mismatch fail 1 MODE=mismatch
receipt_case failed-execution fail 1 RECEIPT_CODE=9
receipt_case uncommitted fail 1 HEIGHT=0
receipt_case malformed fail 1 MODE=malformed
: > "$TRACE"
if bash "$W" receipt "invalid" > "$T/out" 2>&1; then exit 1; fi
test ! -s "$TRACE"
echo 'PASS receipt invalid hash'
