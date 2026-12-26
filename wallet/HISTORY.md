# HOTX local wallet history

Read-only private testnet utility. On a phone running the existing hotx-dev-1 node, use:

```sh
bash wallet/hotx-history.sh cosmos1YOUR_PUBLIC_ADDRESS
```

Uses the fixed loopback RPC, queries indexed transfer events in both directions at a fixed height, checks local transaction hashes, block inclusion and commit block-hash consistency, decodes direct successful bank MsgSend messages in uhotx, and returns bounded JSON history. Index availability is required. Up to 25 candidate transactions per direction; truncated is explicit and a zero-result report is not proof of no transactions. This is not full Cosmos message history, independent consensus proof, or a wallet recovery feature. No keys, password, signing, broadcast, or APK upgrade required. The existing connected wallet continues to fail closed if a pending receipt cannot be resolved.
