"""Bounded, read-only wallet queries for the local HOTX development explorer."""
import http.client
import json
import os
import re
import signal
import subprocess
from pathlib import Path
from threading import BoundedSemaphore

CHAIN = "hotx-dev-1"
DENOM = "uhotx"
CHARSET = "qpzry9x8gf2tvdw0s3jn54khce6mua7l"
GEN = (0x3b6a57b2, 0x26508e6d, 0x1ea119fa, 0x3d4233dd, 0x2a1462b3)
HEIGHT = re.compile(r"[1-9][0-9]{0,14}")
AMOUNT = re.compile(r"(?:0|[1-9][0-9]{0,77})")
HASH = re.compile(r"[A-F0-9]{64}")
MAX_JSON = 4 * 1024 * 1024


class WalletError(Exception):
    def __init__(self, status, message):
        super().__init__(message)
        self.status = status


def valid_address(address):
    if not isinstance(address, str) or not re.fullmatch(r"cosmos1[a-z0-9]{38}", address):
        return False
    if any(c not in CHARSET for c in address[7:]):
        return False
    hrp = "cosmos"
    values = [ord(c) >> 5 for c in hrp] + [0] + [ord(c) & 31 for c in hrp]
    values += [CHARSET.index(c) for c in address[7:]]
    chk = 1
    for value in values:
        top = chk >> 25
        chk = ((chk & 0x1ffffff) << 5) ^ value
        for i, generator in enumerate(GEN):
            if (top >> i) & 1:
                chk ^= generator
    return chk == 1


def json_object(raw):
    if len(raw) > MAX_JSON:
        raise WalletError(502, "Wallet response too large")
    try:
        data = json.loads(raw)
    except (ValueError, UnicodeError):
        raise WalletError(502, "Invalid wallet response") from None
    if not isinstance(data, dict):
        raise WalletError(502, "Invalid wallet response")
    return data


def bounded_command(argv, timeout, env=None):
    # Fixed executable and separate arguments, never a shell command assembled from input.
    try:
        with subprocess.Popen(argv, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
                              env=env, start_new_session=True) as proc:
            try:
                out, _ = proc.communicate(timeout=timeout)
            except subprocess.TimeoutExpired:
                try:
                    os.killpg(proc.pid, signal.SIGKILL)
                except ProcessLookupError:
                    pass
                proc.communicate()
                raise WalletError(504, "Wallet query timed out") from None
            if proc.returncode != 0:
                raise WalletError(502, "Local wallet query failed")
    except OSError:
        raise WalletError(503, "Local wallet query tool unavailable") from None
    return json_object(out)


def status_snapshot(rpc_port):
    conn = http.client.HTTPConnection("127.0.0.1", rpc_port, timeout=10)
    try:
        conn.request("GET", "/status")
        res = conn.getresponse()
        if res.status != 200:
            raise WalletError(502, "Local RPC unavailable")
        data = json_object(res.read(MAX_JSON + 1))
        result = data["result"]
        height = result["sync_info"]["latest_block_height"]
        if (data.get("error") or result["node_info"]["network"] != CHAIN
                or result["sync_info"]["catching_up"] is not False
                or not isinstance(height, str) or not HEIGHT.fullmatch(height)):
            raise WalletError(503, "Expected synchronized local HOTX chain unavailable")
        return height
    except (OSError, http.client.HTTPException, KeyError, TypeError):
        raise WalletError(502, "Local RPC unavailable or malformed") from None
    finally:
        conn.close()


def balance_response(data, address, height):
    balances = data.get("balances")
    pagination = data.get("pagination")
    if not isinstance(balances, list) or (pagination is not None and
            (not isinstance(pagination, dict) or pagination.get("next_key") not in (None, ""))):
        raise WalletError(502, "Incomplete or invalid bank balance response")
    amount = "0"
    seen = set()
    for coin in balances:
        if (not isinstance(coin, dict) or not isinstance(coin.get("denom"), str)
                or not isinstance(coin.get("amount"), str)
                or not AMOUNT.fullmatch(coin["amount"]) or coin["denom"] in seen):
            raise WalletError(502, "Invalid bank balance entry")
        seen.add(coin["denom"])
        if coin["denom"] == DENOM:
            amount = coin["amount"]
    return {"chain": CHAIN, "address": address, "height": height, "denom": DENOM,
            "amount": amount, "verification": "local bank query at requested block height"}


def history_response(data, address):
    height = data.get("snapshot_height")
    rows = data.get("transfers")
    if (data.get("chain") != CHAIN or data.get("address") != address
            or not isinstance(height, str) or not HEIGHT.fullmatch(height)
            or type(data.get("truncated")) is not bool or not isinstance(rows, list)
            or not isinstance(data.get("scope"), str)
            or not isinstance(data.get("verification"), str)):
        raise WalletError(502, "Invalid history response")
    for row in rows:
        if not isinstance(row, dict):
            raise WalletError(502, "Invalid transfer record")
        sender, recipient = row.get("sender"), row.get("recipient")
        direction = ("self" if sender == recipient == address else "sent" if sender == address
                     else "received" if recipient == address else None)
        if (direction is None or row.get("direction") != direction
                or not valid_address(sender) or not valid_address(recipient)
                or row.get("denom") != DENOM or type(row.get("code")) is not int
                or row["code"] != 0 or not isinstance(row.get("amount"), str)
                or not AMOUNT.fullmatch(row["amount"])
                or not isinstance(row.get("hash"), str) or not HASH.fullmatch(row["hash"])
                or not isinstance(row.get("height"), str) or not HEIGHT.fullmatch(row["height"])
                or int(row["height"]) > int(height)
                or type(row.get("message_index")) is not int or row["message_index"] < 0):
            raise WalletError(502, "Invalid transfer record")
    return data


class WalletQueries:
    def __init__(self, repo, rpc_port=26657, binary=None):
        self.repo = Path(repo)
        self.rpc_port = rpc_port
        self.binary = Path(binary or Path.home() / "hotx-native-v2/simd-android-arm64")
        self.busy = BoundedSemaphore(1)

    def __call__(self, kind, address):
        if not valid_address(address):
            raise WalletError(400, "Invalid Cosmos address or checksum")
        if kind not in ("balance", "history"):
            raise WalletError(404, "Unsupported wallet query")
        if not self.busy.acquire(blocking=False):
            raise WalletError(429, "Another wallet query is running; retry shortly")
        try:
            # Test the chain before either operation. The history utility snapshots again.
            height = status_snapshot(self.rpc_port)
            if kind == "balance":
                data = bounded_command([
                    str(self.binary), "query", "bank", "balances", address,
                    "--node", f"tcp://127.0.0.1:{self.rpc_port}", "--height", height,
                    "-o", "json"
                ], timeout=20)
                return balance_response(data, address, height)
            if self.rpc_port != 26657:
                raise WalletError(503, "History utility requires the standard local RPC port")
            env = dict(os.environ, HOTX_BINARY=str(self.binary))
            data = bounded_command(["bash", str(self.repo / "wallet/hotx-history.sh"), address],
                                   timeout=150, env=env)
            return history_response(data, address)
        finally:
            self.busy.release()
