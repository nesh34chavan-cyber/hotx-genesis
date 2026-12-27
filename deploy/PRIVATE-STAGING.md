# HOTX first cloud-host staging gate

This is a private, disposable development environment, not a public network.
The Android chain, wallets, and validator keys must not be migrated or reset.
No cloud resources have been provisioned. No real assets or external traffic
are authorized.

## 1. Preserve and verify the qualified artifact

Use the AMD64 artifact from
https://github.com/nesh34chavan-cyber/hotx-genesis/actions/runs/52099085584/artifacts/17971129598
before its January 10, 2027 expiry. The GitHub artifact metadata pins ZIP SHA256
`1ebe8ab59201e03218d754a911c1c78da2f9cc25805437616813cd1468e364ed`
and 52,265,521 bytes to source commit
`73919fd754fc80f4acdcb22272001e2b77256eb7`.
These are CI-origin integrity checks, not independently signed attestations.

On the phone, verify without extracting or executing the Linux binary:

```sh
cd ~/hotx-genesis
python -m unittest discover -s deploy -p 'test_verify_staging_release.py'
python deploy/verify_staging_release.py "$HOME/storage/downloads/hotx-patched-linux-amd64-tested.zip"
```

The tests use synthetic ZIP fixtures and do not prove the actual download.
The real artifact must pass verification separately. If the filename differs,
use the actual filename. Do not substitute an ARM64 or Android binary.

## 2. Wait for authorized host access

Confirm AWS Free Plan, available credit, the actual EC2 eligibility and
estimated usage. Use a Linux x86_64 host with at least 2 GB nominal RAM and
30 GB nominal storage; the preflight requires at least 1.5 GiB detected RAM and
20 GiB free disk. Configure inbound SSH from the operator's IP only; do not
open P2P, blockchain RPC, API, gRPC or metrics to the internet. Do not upgrade
billing or start a paid trial.

Generate credentials on the trusted device and import only the already-created
SSH public key. Verify the host's SSH fingerprint through a trusted console
channel before connecting. Transfer only the ZIP and checked-out repository
source, not wallet seeds, private keys, node homes, or the Android genesis.

On the authorized Linux staging instance (non-root operator):

```sh
cd ~/hotx-genesis
python3 deploy/verify_staging_release.py "$HOME/hotx-patched-linux-amd64-tested.zip" \
  --prepare-host "$HOME/hotx-release-amd64"
```

The verifier refuses a preexisting target, wrong OS/architecture or inadequate
capacity. Extraction alone does not execute the binary or start a node.

## 3. Planned fresh isolated genesis (after host acceptance)

The intended private staging chain ID is `hotx-staging-01`; it is distinct
from the existing Android chain and future independently coordinated public
testnet. Use a brand-new operator-controlled home and fresh consensus keys.

The host bootstrap now uses a single non-root Linux x86_64 script, also used
by the CI staging gate. Run only after host and artifact verification and
explicit staging go-ahead. Python 3.11+ is required. The script pins the exact
qualified binary SHA256, refuses any existing home, creates new disposable
fixture keys and genesis, validates genesis, and restricts the generated
listeners. It seals the genesis, configuration, and fresh key file identities.
It does **not** start the node.

```sh
cd ~/hotx-genesis
bash deploy/init_private_staging.sh --prepare \
  "$HOME/hotx-release-amd64" "$HOME/hotx-staging-01"
```

Do not run this on Termux or with production keys or real assets. If it fails
after creating the new home, preserve the directory for diagnosis rather than
rerunning or deleting it. Plaintext test-backend fixture credentials are only
for this private disposable chain. Keep the staging directory private.

## 4. Private foreground runtime (after explicit host go-ahead)

On the authorized host, confirm that inbound blockchain ports remain closed.
The launcher rechecks the executable, chain, sealed genesis/config/key files,
operator ownership, and loopback settings. It refuses a changed seal, a
duplicate launcher, and already occupied staging ports. It does not modify
genesis or reset validator state. Do not edit or reseal an existing home.

```sh
cd ~/hotx-genesis
python3 deploy/staging_runtime.py start \
  "$HOME/hotx-release-amd64" "$HOME/hotx-staging-01"
```

This runs in the foreground; use Ctrl+C for a graceful stop. To resume, execute
the same start command (not init). Session persistence, service supervision,
and actual firewall/runtime health on the cloud host remain separate checks.
Test block progress, exact supply, local settlement, restarts, and state
preservation before any broader use. One staging validator is not a decentralized
network. Independent operators, common approved genesis, distinct fresh keys,
external security review and explicit public-testnet approval are separate
future requirements.

## CI staging rehearsal

The `HOTX Private Staging Gate` workflow downloads the pinned original AMD64
artifact by ID, re-verifies the full archive and manifest, creates fresh test
keys in a temporary private home through the same bootstrap script, checks
wrong-binary and existing-home refusal, rejects altered sealed configuration
and duplicate startup, and runs settlement and restart through the host launcher. The `deploy/staging_loopback.py` helper refuses an existing non-staging
chain or nonzero validator state and restricts all named listener settings
before startup. The runtime gate checks the node's actual TCP and UDP listeners
and single-validator/zero-peer topology. No cloud server, permanent hosting,
public testnet or production key material is created by this CI rehearsal.
