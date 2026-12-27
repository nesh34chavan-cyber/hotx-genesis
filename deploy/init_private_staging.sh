#!/usr/bin/env bash
# Initialize only a new disposable staging home. Never starts the node.
set -euo pipefail
umask 077
fail(){ printf 'FAIL STAGING INIT: %s\n' "$*" >&2; exit 1; }
[[ $# == 3 && "$1" == --prepare ]] || fail 'Usage: bash deploy/init_private_staging.sh --prepare /absolute/release /absolute/hotx-staging-01'
[[ "$(uname -s)" == Linux && "$(uname -m)" == x86_64 && ! -d /system/bin && "$(id -u)" != 0 ]] || fail 'Non-root Linux x86_64 host required; not Android'
ROOT=$(cd "$(dirname "$0")/.." && pwd -P)
RELEASE=$2
H=$3
[[ "$RELEASE" == /* && "$H" == /* && "${H##*/}" == hotx-staging-01 ]] || fail 'Use absolute paths and a new home named hotx-staging-01'
[[ -d "$RELEASE" && ! -L "$RELEASE" && -O "$RELEASE" ]] || fail 'Expected operator-owned extracted release directory'
[[ ! -e "$H" && ! -L "$H" ]] || fail 'Existing home refused; no changes made'
PARENT=$(dirname "$H")
[[ -d "$PARENT" && -O "$PARENT" && "$(cd "$PARENT" && pwd -P)" == "$PARENT" ]] || fail 'Use an existing operator-owned canonical parent path'
for tool in jq python3 sha256sum; do
  command -v "$tool" >/dev/null || fail "Missing tool: $tool"
done
B="$RELEASE/hotxd"
[[ -f "$B" && ! -L "$B" && -O "$B" && -x "$B" ]] || fail 'Expected qualified executable release binary'
# Independently pin the executable; a locally edited checksum file is not trust.
EXPECTED=85cdb9873a27e5dedad3f2878ae091755b34733a5de8d2e2f979b24641073868
ACTUAL=$(sha256sum "$B" | cut -d ' ' -f1)
[[ "$ACTUAL" == "$EXPECTED" ]] || fail 'Binary SHA256 differs from qualified AMD64 build'
python3 -c 'import tomllib' || fail 'Python 3.11+ required'
# Atomic mkdir rejects collisions. A failed initialization is retained for
# diagnosis; this script never removes or resets an existing home.
mkdir -m 700 -- "$H" || fail 'Could not reserve new staging home'
trap 'printf "Staging initialization interrupted or failed; inspect the new private home. Do not overwrite it.\n" >&2' ERR
"$B" init staging-01 --chain-id hotx-staging-01 --home "$H" >/dev/null 2>&1
# Test backend is intentionally plaintext, for disposable fixture keys only.
for name in staging-fixture recipient-fixture; do
  "$B" keys add "$name" --home "$H" --keyring-backend test >/dev/null 2>&1
done
A=$("$B" keys show staging-fixture -a --home "$H" --keyring-backend test)
G="$H/config/genesis.json"
jq '.app_state.staking.params.bond_denom="uhotx" |
    .app_state.mint.params.mint_denom="uhotx" |
    .app_state.mint.params.inflation_min="0.000000000000000000" |
    .app_state.mint.params.inflation_max="0.000000000000000000" |
    .app_state.mint.minter.inflation="0.000000000000000000" |
    .app_state.crisis.constant_fee.denom="uhotx"' "$G" >"$G.tmp"
mv "$G.tmp" "$G"
"$B" genesis add-genesis-account "$A" 2000000000uhotx --home "$H" >/dev/null
"$B" genesis gentx staging-fixture 1000000000uhotx --chain-id hotx-staging-01 \
  --keyring-backend test --home "$H" >/dev/null 2>&1
"$B" genesis collect-gentxs --home "$H" >/dev/null 2>&1
"$B" genesis validate-genesis --home "$H" >/dev/null 2>&1
python3 "$ROOT/deploy/staging_loopback.py" "$H"
jq -e '.chain_id=="hotx-staging-01"' "$G" >/dev/null
chmod 700 "$H/config" "$H/data"
python3 "$ROOT/deploy/staging_runtime.py" seal "$RELEASE" "$H"
sha256sum "$G"
printf 'PASS PRIVATE STAGING GENESIS PREPARATION — NODE NOT STARTED\n'
printf 'Disposable fixture-only home: %s\n' "$H"
