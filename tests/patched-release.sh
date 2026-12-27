#!/usr/bin/env bash
# CI-only development release candidate. No keys, genesis, deployment or public issuance.
set -euo pipefail
umask 077
test "${GITHUB_ACTIONS:-}" = true
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SDK_PIN=7b9d2ff98d02bd5a7edd3b153dd577819cc1d777
GO_PIN=go1.23.12
SDK="$RUNNER_TEMP/hotx-release-sdk"
OUT="$RUNNER_TEMP/hotx-patched-release"
PATCH="$ROOT/patches/hotx-reserve-engine.patch"
test ! -e "$SDK"
test ! -e "$OUT"
test "$(git -C "$ROOT" rev-parse HEAD)" = "$GITHUB_SHA"
export GOTOOLCHAIN=local
test "$(go env GOVERSION)" = "$GO_PIN"
git clone --depth 1 --branch v0.50.13 https://github.com/cosmos/cosmos-sdk.git "$SDK"
test "$(git -C "$SDK" rev-parse HEAD)" = "$SDK_PIN"
PATCH_HASH=$(sha256sum "$PATCH" | cut -d ' ' -f1)
git -C "$SDK" apply --check "$PATCH"
git -C "$SDK" apply "$PATCH"
mkdir -p "$OUT/linux-amd64" "$OUT/linux-arm64"
cd "$SDK/simapp"
for arch in amd64 arm64; do
  dir="$OUT/linux-$arch"
  CGO_ENABLED=0 GOOS=linux GOARCH="$arch" go build -mod=readonly -trimpath \
    -buildvcs=false -ldflags '-buildid=' -o "$dir/hotxd" ./simd
  go version -m "$dir/hotxd" >"$dir/GO-BUILD-INFO.txt"
  case "$arch" in
    amd64) readelf -h "$dir/hotxd" | grep -F 'X86-64';;
    arm64) readelf -h "$dir/hotxd" | grep -F 'AArch64';;
  esac
  grep -F "GOOS=linux" "$dir/GO-BUILD-INFO.txt"
  grep -F "GOARCH=$arch" "$dir/GO-BUILD-INFO.txt"
done
AMD_HASH=$(sha256sum "$OUT/linux-amd64/hotxd" | cut -d ' ' -f1)
ARM_HASH=$(sha256sum "$OUT/linux-arm64/hotxd" | cut -d ' ' -f1)
echo "PASS pinned inputs and both Linux architecture builds"
# Execute the exact packaged AMD64 binary, not a separately compiled substitute.
bash "$ROOT/tests/patched-quorum.sh" "$OUT/linux-amd64/hotxd"
test "$(sha256sum "$OUT/linux-amd64/hotxd"|cut -d ' ' -f1)" = "$AMD_HASH"
test "$(sha256sum "$OUT/linux-arm64/hotxd"|cut -d ' ' -f1)" = "$ARM_HASH"
for arch in amd64 arm64; do
  dir="$OUT/linux-$arch"
  sha=$(sha256sum "$dir/hotxd"|cut -d ' ' -f1)
  if [[ "$arch" == amd64 ]]; then
    runtime=isolated-four-validator-quorum-gate-passed
  else
    runtime=cross-compiled-runtime-not-tested
  fi
  jq -n --arg source "$GITHUB_SHA" --arg sdk "$SDK_PIN" --arg patch "$PATCH_HASH" \
    --arg goversion "$GO_PIN" --arg target "linux-$arch" --arg hash "$sha" \
    --arg run "$GITHUB_RUN_ID" --arg attempt "$GITHUB_RUN_ATTEMPT" --arg runtime "$runtime" '
    {schema:"hotx-patched-development-candidate-v1",status:"test-only-not-mainnet",
     repository:"nesh34chavan-cyber/hotx-genesis",source_commit:$source,
     cosmos_sdk_tag:"v0.50.13",cosmos_sdk_commit:$sdk,reserve_engine_patch_sha256:$patch,
     go_version:$goversion,target:$target,cgo_enabled:false,
     build_flags:["-mod=readonly","-trimpath","-buildvcs=false","-ldflags=-buildid="],
     binary:"hotxd",binary_sha256:$hash,ci_run_id:$run,ci_run_attempt:$attempt,
     runtime_validation:$runtime,contains_genesis:false,contains_validator_keys:false,
     provenance_note:"CI-recorded build inputs and checksums; not independently signed attestation"}' >"$dir/BUILD-MANIFEST.json"
  cat >"$dir/README.txt" <<'README'
HOTX patched Linux development candidate — TEST ONLY.

No public network is authorized. This package contains no genesis, node keys,
wallet keys, validator keys, or host credentials. Do not use on the existing
Android Termux node; these are Linux host binaries, not Android binaries.

Verify SHA256SUMS against the trusted GitHub Actions run and inspect
BUILD-MANIFEST.json. The AMD64 binary was exercised in the four-validator
quorum recovery test. The ARM64 binary is cross-compiled, not runtime tested.
Checksums detect corruption relative to the reference; they are not signatures.
Production deployment requires independent review, authorized hosting,
independent operators, and a separately approved genesis and key ceremony.
README
  (cd "$dir" && sha256sum hotxd BUILD-MANIFEST.json GO-BUILD-INFO.txt README.txt >SHA256SUMS && sha256sum -c SHA256SUMS)
done
echo "PASS patched development candidate packaging and artifact integrity"
