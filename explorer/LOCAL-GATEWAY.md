# HOTX local browser gateway

The Android development node has no browser CORS header. This gateway serves the committed explorer HTML and forwards only read-only status, block and transaction lookups to the loopback RPC (port 26657). It does not change node configuration, sign or broadcast transactions, alter wallets, or serve the explorer backup files. It binds only to 127.0.0.1, rejects unexpected Host and cross-origin fetch metadata, refuses upstream redirects, and caps upstream responses at 8 MiB.

From the checked-out HOTX repository:

```sh
python -m unittest discover -s explorer -p 'test_local_gateway.py'
python explorer/local_gateway.py
```

Leave the terminal running and manually open http://127.0.0.1:8765/ on the same Android device. Enter http://127.0.0.1:8765 into the RPC URL field. If the selected port is already occupied, stop only the previous explorer gateway or use `python explorer/local_gateway.py --port 8766` and use that port in both URLs.

A locally verified transaction is reconciliation against the same development node, not an independently verified consensus proof. This gateway is not a public RPC proxy, production custody tool, or a mainnet deployment. The local browser prototype was manually exercised on the device; the packaged gateway has separate automated tests and should be rechecked on-device.
