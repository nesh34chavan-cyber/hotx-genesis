#!/usr/bin/env python3
"""Private read-only staging views; bind loopback, access remotely only by SSH."""
import argparse
import base64
import hashlib
import http.client
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import re
import threading

from staging_runtime import CHAIN, MARKER, owned_file, require, snapshot

BIND = "127.0.0.1"
PORT = 18765
RPC_PORT = 27657
MAX_BODY = 8 * 1024 * 1024
HEIGHT = re.compile(r"[1-9][0-9]{0,18}")
HASH = re.compile(r"[A-F0-9]{64}")
BLOCK_PATH = re.compile(r"/block(?:\?height=([1-9][0-9]{0,18}))?")
TX_PATH = re.compile(r"/tx\?hash=0x([A-Fa-f0-9]{64})")
SCOPE = "local RPC reconciliation; not independent consensus proof"


def rpc_result(path, port):
    connection = http.client.HTTPConnection(BIND, port, timeout=8)
    try:
        connection.request("GET", path, headers={"Accept": "application/json"})
        response = connection.getresponse()
        require(response.status == 200, "Local RPC request failed")
        raw = response.read(MAX_BODY + 1)
        require(len(raw) <= MAX_BODY, "Local RPC response too large")
        message = json.loads(raw)
        require(isinstance(message, dict) and message.get("error") is None
                and isinstance(message.get("result"), dict), "Local RPC error")
        return message["result"]
    finally:
        connection.close()


def status_view(result):
    require(result["node_info"]["network"] == CHAIN, "Unexpected chain")
    sync = result["sync_info"]
    height, block_hash = sync["latest_block_height"], sync["latest_block_hash"]
    require(isinstance(height, str) and HEIGHT.fullmatch(height)
            and isinstance(block_hash, str) and HASH.fullmatch(block_hash)
            and type(sync["catching_up"]) is bool, "Malformed chain status")
    return {"chain": CHAIN, "height": height, "hash": block_hash,
            "catching_up": sync["catching_up"], "verification": SCOPE}


def block_view(result, requested=None):
    header = result["block"]["header"]
    height = header["height"]
    block_hash = result["block_id"]["hash"]
    txs = result["block"]["data"]["txs"]
    if txs is None:
        txs = []
    require(header["chain_id"] == CHAIN and isinstance(height, str)
            and HEIGHT.fullmatch(height) and (requested is None or height == requested)
            and isinstance(block_hash, str) and HASH.fullmatch(block_hash)
            and isinstance(txs, list), "Unexpected block identity")
    return {"chain": CHAIN, "height": height, "hash": block_hash,
            "transactions": len(txs), "verification": SCOPE}


def lookup(path, get):
    # Always check staging identity first; never pass arbitrary URLs or params.
    status = status_view(get("/status"))
    if path == "/status":
        return status
    match = BLOCK_PATH.fullmatch(path)
    if match:
        height = match[1]
        block = block_view(get(path), height)
        if block["height"] == status["height"]:
            require(block["hash"] == status["hash"], "Status/block hash mismatch")
        return block
    match = TX_PATH.fullmatch(path)
    require(match is not None, "Unapproved endpoint")
    tx_hash = match[1].upper()
    tx = get(f"/tx?hash=0x{tx_hash}&prove=false")
    height, index, code = tx["height"], tx["index"], tx["tx_result"]["code"]
    require(tx["hash"] == tx_hash and isinstance(height, str) and HEIGHT.fullmatch(height)
            and type(index) is int and index >= 0 and type(code) is int and code >= 0,
            "Unexpected transaction identity")
    block = get(f"/block?height={height}")
    view = block_view(block, height)
    if height == status["height"]:
        require(view["hash"] == status["hash"], "Status/block hash mismatch")
    txs = block["block"]["data"]["txs"]
    require(isinstance(txs, list) and isinstance(tx["tx"], str)
            and index < len(txs) and txs[index] == tx["tx"],
            "Transaction not included at claimed index")
    require(hashlib.sha256(base64.b64decode(tx["tx"], validate=True)).hexdigest().upper() == tx_hash,
            "Transaction digest mismatch")
    return {"chain": CHAIN, "hash": tx_hash, "height": height, "index": index,
            "code": code, "execution": "success" if code == 0 else "failed", "verification": SCOPE}


class BoundedServer(ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 16

    def __init__(self, address, handler):
        self.slots = threading.BoundedSemaphore(8)
        super().__init__(address, handler)

    def process_request(self, request, client_address):
        if not self.slots.acquire(blocking=False):
            self.shutdown_request(request)
            return
        try:
            super().process_request(request, client_address)
        except BaseException:
            self.slots.release()
            raise

    def process_request_thread(self, request, client_address):
        try:
            super().process_request_thread(request, client_address)
        finally:
            self.slots.release()


def create_gateway(port=PORT, rpc_port=RPC_PORT):
    class Handler(BaseHTTPRequestHandler):
        def setup(self):
            self.request.settimeout(10)
            super().setup()

        def reply(self, status, result):
            body = json.dumps(result, sort_keys=True).encode("utf-8")
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'")
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(body)

        def do_GET(self):
            host = f"{BIND}:{self.server.server_port}"
            origins = self.headers.get_all("Origin", [])
            if (self.headers.get_all("Host") != [host]
                    or origins not in ([], [f"http://{host}"])
                    or self.headers.get("Sec-Fetch-Site") not in (None, "none", "same-origin")):
                self.reply(403, {"error": "Local same-origin access only"})
                return
            # Reject normalized double-slash/absolute-form targets and any body.
            if (self.requestline.split()[1] != self.path or self.headers.get("Transfer-Encoding")
                    or self.headers.get_all("Content-Length", []) not in ([], ["0"])):
                self.reply(400, {"error": "Invalid request target or body"})
                return
            if self.path == "/":
                self.reply(200, {"chain": CHAIN, "scope": "private read-only staging",
                                 "routes": ["/status", "/block", "/block?height=1",
                                            "/tx?hash=0x{64 hexadecimal characters}"]})
                return
            if self.path != "/status" and not BLOCK_PATH.fullmatch(self.path) and not TX_PATH.fullmatch(self.path):
                self.reply(404, {"error": "Endpoint not allowed"})
                return
            try:
                result = lookup(self.path, lambda path: rpc_result(path, rpc_port))
            except (OSError, ValueError, KeyError, IndexError, TypeError, AttributeError,
                    http.client.HTTPException):
                self.reply(502, {"error": "Local staging RPC unavailable or failed reconciliation"})
                return
            self.reply(200, result)

        def do_POST(self):
            self.reply(405, {"error": "Read only"})

        do_PUT = do_DELETE = do_PATCH = do_OPTIONS = do_HEAD = do_POST

        def log_message(self, *args):
            # No transaction lookups or client headers in service logs.
            pass

    return BoundedServer((BIND, port), Handler)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("release", type=Path)
    parser.add_argument("home", type=Path)
    args = parser.parse_args()
    manifest, _ = snapshot(args.release, args.home)
    require(json.loads(owned_file(args.home / MARKER).read_text()) == manifest, "Staging seal mismatch")
    with create_gateway() as server:
        print(f"HOTX PRIVATE RPC VIEWS ONLINE http://{BIND}:{PORT}", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == "__main__":
    main()
