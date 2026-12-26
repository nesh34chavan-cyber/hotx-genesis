#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
F=android-signing-lab/account-info.jq
A=fixture-address
check(){
  printf '%s\n' "$1" | jq -ce --arg address "$A" -f "$F" |
  jq -e --arg n "$2" --arg s "$3" '.account_number==$n and .sequence==$s' >/dev/null
}
reject(){
  if printf '%s\n' "$1" | jq -ce --arg address "$A" -f "$F" >/dev/null 2>&1; then
    echo "FAIL invalid metadata accepted";exit 1
  fi
}
check '{"info":{"address":"fixture-address","account_number":"8"}}' 8 0
check '{"info":{"address":"fixture-address"}}' 0 0
check '{"info":{"address":"fixture-address","account_number":"1","sequence":"3"}}' 1 3
check '{"info":{"address":"fixture-address","account_number":"18446744073709551615","sequence":"0"}}' 18446744073709551615 0
reject '{"info":{"address":"wrong-address","account_number":"8"}}'
reject '{"info":{"address":"fixture-address","sequence":null}}'
reject '{"info":{"address":"fixture-address","sequence":"-1"}}'
reject '{"info":{"address":"fixture-address","sequence":"01"}}'
reject '{"info":{"address":"fixture-address","sequence":"18446744073709551616"}}'
reject '{"info":{"address":"fixture-address","account_number":8}}'
reject '{"address":"fixture-address","sequence":"0"}'
reject '{"info":{"address":"fixture-address","accountNumber":"8"}}'
echo "PASS account metadata: protobuf zero defaults, exact address and uint64 validation"
