#!/usr/bin/env bash
set -euo pipefail
ROOT=$(cd "$(dirname "$0")/.." && pwd)
T=$(mktemp -d)
trap 'rm -rf "$T"' EXIT
export PATH="$T:$PATH" HOTX_BINARY="$T/simd" COUNTER="$T/count" TRACE="$T/trace" HOTX_HEALTH_INTERVAL=1
unset HEALTH_FIXTURE
cat > "$T/curl" <<'FIXTURE'
#!/bin/bash
set -euo pipefail
[[ "${HEALTH_FIXTURE:-ok}" != unavailable ]] || exit 7
[[ "${HEALTH_FIXTURE:-ok}" != malformed ]] || { printf '{bad json\n'; exit 0; }
n=$(cat "$COUNTER"); n=$((n+1)); echo "$n" > "$COUNTER"
network=hotx-dev-1; catch=false
[[ "${HEALTH_FIXTURE:-ok}" != wrong_chain ]] || network=wrong-chain
[[ "${HEALTH_FIXTURE:-ok}" != syncing ]] || catch=true
if [[ "${HEALTH_FIXTURE:-ok}" == stalled ]]; then height=100; else height=$((100+n)); fi
printf '{"result":{"node_info":{"network":"%s"},"sync_info":{"latest_block_height":"%s","catching_up":%s}}}\n' "$network" "$height" "$catch"
FIXTURE
cat > "$T/simd" <<'FIXTURE'
#!/bin/bash
set -euo pipefail
echo "$*" >> "$TRACE"
[[ "$*" == "query bank total --node tcp://127.0.0.1:26657 -o json" ]]
[[ "${HEALTH_FIXTURE:-ok}" != supply_unavailable ]] || exit 1
amount=2000000000
[[ "${HEALTH_FIXTURE:-ok}" != wrong_supply ]] || amount=2000000001
printf '{"supply":[{"denom":"uhotx","amount":"%s"}]}\n' "$amount"
FIXTURE
cat > "$T/sleep" <<'FIXTURE'
#!/bin/bash
exit 0
FIXTURE
chmod +x "$T/curl" "$T/simd" "$T/sleep"
run(){
  local name=$1 expect=$2 rc=0
  echo 0 > "$COUNTER"; : > "$TRACE"
  HEALTH_FIXTURE="$name" bash "$ROOT/deploy/termux-health.sh" 2000000000 > "$T/result" 2>&1 || rc=$?
  if [[ "$expect" == pass ]]; then
    test "$rc" -eq 0; grep -q 'PASS .*height=101->102' "$T/result"
    test "$(wc -l < "$TRACE")" -eq 2
  else
    test "$rc" -ne 0; grep -q 'FAIL' "$T/result"
  fi
  echo "PASS fixture $name"
}
run ok pass
run wrong_chain fail
run syncing fail
run stalled fail
run wrong_supply fail
run unavailable fail
run malformed fail
run supply_unavailable fail
if bash "$ROOT/deploy/termux-health.sh" invalid > "$T/result" 2>&1; then exit 1; fi
grep -q 'FAIL Usage' "$T/result"
echo "PASS fixture invalid expected supply"
