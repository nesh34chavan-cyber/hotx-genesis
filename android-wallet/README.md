# HOTX Android monitor (private testnet only)

First standalone native Android increment. It is **read-only**, not a signing wallet. It does not accept, import, store or export key material. The app queries the local Termux/testnet node at `127.0.0.1:26657` and rejects other chain IDs. It shows network status, a public address's native balance and reconciles a transaction against the RPC block and commit. That reconciliation is not an independently verified consensus proof.

CI builds a disposable signed test APK using Android SDK 35 build tools and runs UI smoke testing against a loopback RPC fixture. The signing key is generated per build and is not a release key; uninstalling a prior test APK may be required before installing a new one. Never use for production funds or public mainnet. Native noncustodial key integration and real-device APK validation are future gates.

`bash android-wallet/build.sh /tmp/hotx-apk` requires a JDK, Android SDK platform 35, build-tools 35.0.0, zip and sha256sum.
