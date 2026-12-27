#!/usr/bin/env python3
"""Read-only health gate for sealed, disposable HOTX private staging."""
import argparse
import http.client
import json
from pathlib import Path
import re
import subprocess
import sys
import time

from staging_runtime import CHAIN, ENV, MARKER, owned_file, require, snapshot

HOST = "127.0.0.1"
PORT = 27657
SUPPLY = "2000000000"
MAX_BODY = 2 * 1024 * 1024


def rpc(path):
    require(path in {"/status", "/net_info", "/validators"}, "Unapproved endpoint")
    connection = http.client.HTTPConnection(HOST, PORT, timeout=5)
    try:
        connection.request("GET", path, headers={"Accept": "application/json"})
        response = connection.getresponse()
        require(response.status == 200, f"RPC HTTP {response.status} from {path}")
        raw = response.read(MAX_BODY + 1)
        require(len(raw) <= MAX_BODY, "RPC response exceeds limit")
        message = json.loads(raw)
        require(isinstance(message, dict) and message.get("error") is None
                and isinstance(message.get("result"), dict), "Invalid RPC result")
        return message["result"]
    finally:
        connection.close()


def check_sample(status, network, validators, address):
    require(status["node_info"]["network"] == CHAIN, "Wrong chain")
    sync = status["sync_info"]
    require(sync["catching_up"] is False, "Node catching up or malformed sync state")
    height = sync["latest_block_height"]
    require(isinstance(height, str) and re.fullmatch(r"[1-9][0-9]{0,17}", height),
            "Invalid block height")
    info = status["validator_info"]
    require(info["address"] == address and int(info["voting_power"]) > 0,
            "Different or inactive local validator")
    require(network["listening"] is True and network["n_peers"] == "0",
            "Private topology differs from zero-peer staging")
    members = validators["validators"]
    require(validators["total"] == "1" and isinstance(members, list) and len(members) == 1
            and members[0]["address"] == address and int(members[0]["voting_power"]) > 0,
            "Unexpected validator set")
    return int(height)


def check_supply(response):
    require(isinstance(response, dict) and isinstance(response.get("supply"), list),
            "Invalid supply response")
    native = [item for item in response["supply"] if item.get("denom") == "uhotx"]
    require(native == [{"denom": "uhotx", "amount": SUPPLY}], "Native supply mismatch")


def supply(release, home):
    result = subprocess.run(
        [str(release / "hotxd"), "query", "bank", "total", "--home", str(home),
         "--node", f"tcp://{HOST}:{PORT}", "-o", "json"],
        env=ENV, capture_output=True, text=True, timeout=10, check=True)
    require(len(result.stdout) <= MAX_BODY, "Supply response exceeds limit")
    check_supply(json.loads(result.stdout))


def health(release, home, interval):
    manifest, _ = snapshot(release, home)
    require(json.loads(owned_file(home / MARKER).read_text()) == manifest, "Staging seal mismatch")
    # Read only the public validator address for reconciliation, never output the file.
    address = json.loads(owned_file(home / "config/priv_validator_key.json").read_text())["address"]
    require(isinstance(address, str) and re.fullmatch(r"[A-F0-9]{40}", address),
            "Invalid local validator address")
    def sample():
        return check_sample(rpc("/status"), rpc("/net_info"), rpc("/validators"), address)
    before = sample()
    supply(release, home)
    time.sleep(interval)
    after = sample()
    supply(release, home)
    require(after > before, f"Block production stalled ({before} -> {after})")
    return {"status": "PASS", "chain": CHAIN, "before": before, "after": after,
            "native_supply": SUPPLY, "denom": "uhotx", "validators": 1, "peers": 0,
            "scope": "local read-only verification; not independent consensus proof"}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("release", type=Path)
    parser.add_argument("home", type=Path)
    parser.add_argument("--interval", type=int, default=12)
    args = parser.parse_args()
    try:
        require(5 <= args.interval <= 30, "Interval must be 5–30 seconds")
        print(json.dumps(health(args.release, args.home, args.interval), sort_keys=True))
        return 0
    except (OSError, ValueError, KeyError, TypeError, AttributeError,
            http.client.HTTPException, subprocess.SubprocessError) as exc:
        print("FAIL PRIVATE STAGING HEALTH:", exc, file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
