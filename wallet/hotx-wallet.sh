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
case "${1:-}" in
  create) [[ $# == 2 ]] || fail "create NAME"; key "$2"; localkey add "$2";;
  address) [[ $# == 2 ]] || fail "address NAME"; key "$2"; localkey show "$2" -a;;
  balance) [[ $# == 2 ]] || fail "balance NAME"; key "$2"; check_chain
    address=$(localkey show "$2" -a)
    "$B" query bank balances "$address" --node "$NODE" --home "$H" -o json;;
  send) [[ $# == 4 ]] || fail "send NAME RECIPIENT AMOUNT_UHOTX"; key "$2"
    [[ "$3" =~ ^cosmos1[a-z0-9]{38}$ ]] || fail "Invalid recipient format"
    [[ "$4" =~ ^[1-9][0-9]{0,14}$ ]] || fail "Invalid integer amount"
    check_chain
    # SDK validates address checksum and prompts for confirmation; no automatic approval.
    "$B" tx bank send "$2" "$3" "${4}uhotx" --chain-id "$CHAIN" --node "$NODE" --home "$H" --keyring-backend file --gas 200000 --fees 0uhotx -o json;;
  *) fail "Usage: hotx-wallet.sh create|address|balance|send ...";;
esac
