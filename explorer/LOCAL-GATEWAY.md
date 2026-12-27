# HOTX local browser gateway

The Android development node has no browser CORS header. This gateway serves the committed explorer HTML and forwards only read-only status, block and transaction lookups to the loopback RPC (port 26657). It does not change node configuration, sign or broadcast transactions, alter wallets, or serve the explorer backup files. It binds only to 127.0.0.1, rejects unexpected Host and cross-origin fetch metadata, refuses upstream redirects, and caps upstream responses at 8 MiB.

From the checked-out HOTX repository:

```sh
python -m unittest discover -s explorer -p 'test_local_gateway.py'
python explorer/local_gateway.py
```

Leave the terminal running and manually open http://127.0.0.1:8765/ on the same Android device. Enter http://127.0.0.1:8765 into the RPC URL field. If the selected port is already occupied, stop only the previous explorer gateway or use `python explorer/local_gateway.py --port 8766` and use that port in both URLs.

A locally verified transaction is reconciliation against the same development node, not an independently verified consensus proof. This gateway is not a public RPC proxy, production custody tool, or a mainnet deployment. The local browser prototype was manually exercised on the device; the packaged gateway has separate automated tests and should be rechecked on-device.

## Dashboard V2

The original explorer is still available at `/`; the separate dashboard is at
`http://127.0.0.1:8765/dashboard`. Both are served from the committed HTML, so
uncommitted explorer edits are not overwritten or served.

The dashboard automatically connects to the same local gateway. Search a public
Cosmos address to read the uhotx bank balance at a specific queried block height
and bounded direct bank transfer history. Balance and history have separate
snapshot heights; they are not an atomic combined snapshot. The history uses
the existing `wallet/hotx-history.sh` utility and requires the indexed local
RPC and Android binary at `~/hotx-native-v2/simd-android-arm64`. No keyring,
wallet password, signing or broadcasting is needed. An unavailable index,
incomplete pagination, invalid checksum, or failed read is reported as an error,
not an invented zero or empty history.

Run the Python tests with:

```sh
python -m unittest discover -s explorer -p 'test_*.py'
```

Optional desktop checks: `node explorer/dashboard-logic.test.cjs` (mock DOM),
and `python explorer/dashboard_smoke.py` (requires Playwright with Chromium).
Mock checks do not prove actual Android balance, history or browser acceptance.
Do not expose this server through a tunnel, reverse proxy or public network.
