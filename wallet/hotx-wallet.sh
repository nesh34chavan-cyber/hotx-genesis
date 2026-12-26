#!/usr/bin/env bash
# Private testnet only. Never run with shell tracing or share mnemonic output.
set +x
set -euo pipefail
umask 077
B=${HOTX_BINARY:-simd}
H=${HOTX_WALLET_HOME:-"$HOME/.hotx-private-wallet"}
CHAIN=hotx-dev-1
NODE=tcp://127.0.0.1:26657
mkdir -p "$H"
chmod 700 "$H"
fail() { printf '%s\n' "$*" >&2; exit 2; }
key() { [[ "$1" =~ ^[a-zA-Z][a-zA-Z0-9_-]{0,63}$ ]] || fail "Invalid key name"; }
localkey() { "$B" keys "$@" --home "$H" --keyring-backend file; }
check_chain() {
  curl --fail --silent --show-error --max-time 5 http://127.0.0.1:26657/status |
    jq -e --arg chain "$CHAIN" '.result.node_info.network == $chain' >/dev/null ||
    fail "Expected local private testnet is unavailable"
}
# Normalize SDK versions returning either a flat result or a tx_response envelope.
validate_hash() { [[ "$1" =~ ^[A-Fa-f0-9]{64}$ ]] || fail "Invalid transaction hash"; }
verify_receipt() {
  local hash=$1 response=$2
  jq -e --arg hash "$hash" '
    (.tx_response // .) as $r |
    ($r.txhash | type) == "string" and
    ($r.txhash | ascii_upcase) == ($hash | ascii_upcase) and
    ($r.height | tostring | test("^[1-9][0-9]*$")) and
    ($r.code | tostring | test("^0$"))
  ' <<<"$response" >/dev/null
}
receipt_once() {
  local hash=$1 receipt
  check_chain
  receipt=$("$B" query tx "$hash" --node "$NODE" --home "$H" -o json 2>/dev/null) ||
    fail "Settlement unknown for $hash; query again before retrying"
  verify_receipt "$hash" "$receipt" || fail "Transaction execution failed or receipt invalid for $hash"
  printf '%s\n' "$receipt"
}
case "${1:-}" in
  create) [[ $# == 2 ]] || fail "create NAME"; key "$2"; localkey add "$2";;
  recover) [[ $# == 2 ]] || fail "recover NAME"; key "$2"; [[ -t 0 && -t 1 ]] || fail "Recovery requires a private interactive terminal"; localkey add "$2" --recover;;
  address) [[ $# == 2 ]] || fail "address NAME"; key "$2"; localkey show "$2" -a;;
  balance) [[ $# == 2 ]] || fail "balance NAME"; key "$2"; check_chain
    address=$(localkey show "$2" -a)
    "$B" query bank balances "$address" --node "$NODE" --home "$H" -o json;;
  receipt) [[ $# == 2 ]] || fail "receipt TXHASH"; validate_hash "$2"; receipt_once "${2^^}";;
  send) [[ $# == 4 ]] || fail "send NAME RECIPIENT AMOUNT_UHOTX"; key "$2"
    [[ "$3" =~ ^cosmos1[a-z0-9]{38}$ ]] || fail "Invalid recipient format"
    [[ "$4" =~ ^[1-9][0-9]{0,14}$ ]] || fail "Invalid integer amount"
    check_chain
    # SDK validates address checksum and prompts for confirmation; no automatic approval.
    if ! response=$("$B" tx bank send "$2" "$3" "$4"uhotx --chain-id "$CHAIN" --node "$NODE" --home "$H" --keyring-backend file --gas 200000 --fees 0uhotx --broadcast-mode sync -o json); then
      fail "Broadcast outcome unknown; inspect the wallet and chain before retrying"
    fi
    printf '%s\n' "$response"
    jq -e '(.tx_response // .).code | tostring | test("^0$")' <<<"$response" >/dev/null || fail "Transaction rejected or broadcast response invalid; inspect before retrying"
    hash=$(jq -er '(.tx_response // .).txhash | select(type == "string" and test("^[A-Fa-f0-9]{64}$"))' <<<"$response") || fail "Missing transaction hash; settlement unknown"
    for ((attempt=0; attempt<30; attempt++)); do
      check_chain
      if receipt=$("$B" query tx "$hash" --node "$NODE" --home "$H" -o json 2>/dev/null); then
        verify_receipt "$hash" "$receipt" || fail "Transaction execution failed or receipt invalid for $hash"
        printf '%s\n' "$receipt"
        exit 0
      fi
      sleep 2
    done
    fail "Settlement unknown for $hash; run receipt before retrying";;
  *) fail "Usage: hotx-wallet.sh create|recover|address|balance|send|receipt ...";;
esac
