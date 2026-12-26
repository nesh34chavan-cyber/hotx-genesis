# Android local private-testnet health gate

Run on the authorized phone hosting the isolated `hotx-dev-1` fixture:

```bash
export HOTX_BINARY="$HOME/hotx-native-v2/simd-android-arm64"
bash deploy/termux-health.sh 2000000000 --once
```

The script samples the loopback chain identity, synchronization state, block height and exact native supply at the beginning and end of a 12-second window. `--watch` repeats until interrupted or any check fails. It never starts, restarts, stops, resets, signs or broadcasts. Use the correct fixture supply, not a production allocation.

This is a read-only operational health check, not persistent hosting. Android may suspend Termux when backgrounded; an authorized always-on infrastructure host and multi-validator monitoring remain separate gates. Do not expose RPC publicly.
