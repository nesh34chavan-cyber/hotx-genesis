#!/usr/bin/env bash
# Isolated wrapper contract tests; no network or real keys.
set -euo pipefail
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
 "tx bank") printf '{"code":%s,"txhash":"%s"}\n' "${BROADCAST_CODE:-0}" "$hash";;
 "query tx")
  [[ ${MODE:-ok} != timeout ]] || exit 1
  [[ ${MODE:-ok} != mismatch ]] || hash=$(printf '%064d' 2)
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
