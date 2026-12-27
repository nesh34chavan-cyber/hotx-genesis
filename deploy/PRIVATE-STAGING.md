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
the same start command (not init). Session persistence and actual service supervision/firewall behavior on the
cloud host remain separate checks.
Test block progress, exact supply, local settlement, restarts, and state
preservation before any broader use. One staging validator is not a decentralized
network. Independent operators, common approved genesis, distinct fresh keys,
external security review and explicit public-testnet approval are separate
future requirements.

## 5. Optional user-service supervision (Linux host only)

Only after the foreground gate passes on the actual authorized host, stop the
foreground node gracefully before transferring ownership to systemd. The
provided unit runs the same guarded launcher as the non-root operator. It
limits failures to three starts in five minutes, does not restart an explicit
configuration refusal (exit 78), and does not force-kill a validator on stop
timeout. The timer runs a read-only audit; it does **not** restart the node,
open listeners, send funds, or change config. Foreground mode and systemd mode
must not be run simultaneously.

Install only into the operator's user service directory on the cloud host
after approval. Refuse overwriting existing units:

```sh
(
set -eu
cd ~/hotx-genesis
D="$HOME/.config/systemd/user"
mkdir -p "$D"
for unit in hotx-private-staging.service hotx-private-health.service hotx-private-health.timer; do
  test ! -e "$D/$unit" && test ! -L "$D/$unit" || exit 1
done
for unit in hotx-private-staging.service hotx-private-health.service hotx-private-health.timer; do
  install -m 600 "deploy/systemd/$unit" "$D/$unit"
done
systemctl --user daemon-reload
)
```

After explicit startup approval and confirming foreground runtime is stopped:

```sh
systemctl --user start hotx-private-staging.service
systemctl --user status hotx-private-staging.service --no-pager
# Wait for block progress, then test health.
python3 ~/hotx-genesis/deploy/staging_health.py \
  "$HOME/hotx-release-amd64" "$HOME/hotx-staging-01"
```

Only enable boot startup and periodic monitoring after actual host verification.

```sh
systemctl --user enable hotx-private-staging.service
systemctl --user enable --now hotx-private-health.timer
loginctl show-user "$USER" -p Linger
```

A user service does not guarantee execution after logout or reboot unless
the user manager and lingering are configured appropriately; enabling linger
is a separate host-administration decision. Check journal logs, timers,
actual listening sockets, firewall and the first reboot. Do not run these
systemd commands on Android. To stop monitoring and validator gracefully:

```sh
systemctl --user stop hotx-private-health.timer hotx-private-health.service
systemctl --user stop hotx-private-staging.service
```

The health audit checks sealed inputs, the exact chain and validator identity,
zero peers, one active validator, block advancement, and native supply. This
is local reconciliation, not independent consensus proof. A failed audit
requires operator diagnosis; do not reset state or keys. Unit syntax and the
same foreground launcher/health path are CI tested, not actual systemd
daemon start/stop, boot survival, or cloud firewall tests.

## 6. Cold data checkpoint and non-signing inspection

After the actual private staging gate passes, stop the health timer/service
and validator gracefully, confirm it exited (no remaining process and no
listeners on 27656/27657), and prevent other starts during maintenance.
Do not bypass the guarded launcher. Only then, with explicit approval, create
a new local private checkpoint directory:

```sh
cd ~/hotx-genesis
C="$HOME/hotx-checkpoint-$(date -u +%Y%m%dT%H%M%SZ)"
python3 deploy/staging_checkpoint.py create \
  "$HOME/hotx-release-amd64" "$HOME/hotx-staging-01" "$C"
python3 deploy/staging_checkpoint.py verify "$C"
```

The checkpoint copies the qualified staging genesis/configuration and selected
LevelDB data directories. It checks the existing runtime lock, ports, source
inventory, and file hashes; it does not stop/start the process itself.
The manifest is a local integrity record, not a signed attestation or proof
of independent consensus. An interrupted or incomplete checkpoint must
not be accepted. It contains no private validator/node keys, keyring, signing
state or consensus WAL. Keep it private; no automatic remote upload or paid
storage service is configured.

Create a separate non-signing inspection copy using an unused destination.
The pinned binary can export application state from this copy without starting
the node (test-only). Verify the original checkpoint again after inspection.

```sh
I="$HOME/hotx-inspect-$(date -u +%Y%m%dT%H%M%SZ)"
python3 deploy/staging_checkpoint.py inspect-copy "$C" "$I"
(umask 077; set -C; "$HOME/hotx-release-amd64/hotxd" export --home "$I" >"$I/application-export.json")
python3 deploy/staging_checkpoint.py verify "$C"
```

Do not start a validator in the inspection directory, copy a validator key
to it, replace the original node home, or reset signing state. The checkpoint
is an archival data/inspection mechanism, **not full validator disaster
recovery**. Safe recovery of signing identity and last-signed state, secure
off-host storage, restore authorization, and prevention of double signing
require a separate operator-controlled process. Resume the original intact
home only via its guarded runtime after inspection.

## 7. Private read-only RPC views via SSH (after host verification)

The staging gateway is distinct from the Android explorer. It binds only
127.0.0.1:18765, checks the sealed staging identity, and serves limited
JSON summaries for status, block and transaction lookup. Requests cannot
broadcast transactions or proxy arbitrary endpoints. Transaction lookup
reconciles the hash and inclusion against the local RPC; it does not prove
independent consensus. Do not open 18765 or raw blockchain ports in AWS.

After the authorized host is running and healthy, start the gateway on that
host (non-root, foreground):

```sh
cd ~/hotx-genesis
python3 deploy/staging_rpc_gateway.py "$HOME/hotx-release-amd64" "$HOME/hotx-staging-01"
```

Alternatively, after stopping the foreground gateway, install and start
the optional user service on the authorized Linux server. Do not overwrite
an existing unit, and do not enable boot startup until actual host validation:

```sh
(
set -eu
cd ~/hotx-genesis
D="$HOME/.config/systemd/user"
mkdir -p "$D"
test ! -e "$D/hotx-private-rpc.service" && test ! -L "$D/hotx-private-rpc.service"
install -m 600 deploy/systemd/hotx-private-rpc.service "$D/"
systemctl --user daemon-reload
systemctl --user start hotx-private-rpc.service
)
```

From Android Termux, after verifying the AWS host fingerprint via a trusted
console and saving that identity in known_hosts, substitute the actual
authorized server IP and OS user. Ubuntu example:

```sh
ssh -N -T -o ExitOnForwardFailure=yes -o StrictHostKeyChecking=yes \
  -i "$HOME/.ssh/hotx-aws-staging-01" \
  -L 127.0.0.1:18765:127.0.0.1:18765 ubuntu@SERVER_IP
```

Keep this SSH connection running. On the same Android device open
http://127.0.0.1:18765/status or http://127.0.0.1:18765/block in Chrome.
The transaction endpoint accepts /tx?hash=0x followed by the full 64-digit
hexadecimal hash. The SSH tunnel encrypts traffic to the remote host; the
gateway itself does not authenticate other local processes. Do not publish
the gateway or forward it to a public listener. Close the tunnel with Ctrl+C.
Actual cloud SSH availability, key authentication, firewall and Android
browser access remain unverified until the host is provisioned.

## 8. Independent validator deployment gate (design only)

Do not expand the single-validator staging chain by copying its private
keys, node home, genesis or signing state to other machines. Prepare a
separate fresh network with four independent operator-controlled hosts,
distinct consensus and P2P keys generated locally, equal initial voting
power, one reviewed common genesis with all four gentxs, and matching
qualified release checksums. Use explicitly authorized private peer routes,
restricted P2P firewall rules, and loopback RPC/API; maintain private access
and separate operator credentials. Before public testnet approval, confirm
full peer connectivity, matching block/app hashes, cross-node settlement,
one-node outage progress, two-node outage halt, and state-preserving recovery.
The existing patched four-validator CI quorum test was on one ephemeral
runner; independent operators, real network latency and partitions, host
security and operational availability still need real infrastructure.

## CI staging rehearsal

The `HOTX Private Staging Gate` workflow downloads the pinned original AMD64
artifact by ID, re-verifies the full archive and manifest, creates fresh test
keys in a temporary private home through the same bootstrap script, checks
wrong-binary and existing-home refusal, rejects altered sealed configuration
and duplicate startup, and runs settlement, restart, and read-only health audits
through the host launcher. The `deploy/staging_loopback.py` helper refuses an existing non-staging
chain or nonzero validator state and restricts all named listener settings
before startup. The runtime gate checks the node's actual TCP and UDP listeners
and single-validator/zero-peer topology. No cloud server, permanent hosting,
public testnet or production key material is created by this CI rehearsal.
