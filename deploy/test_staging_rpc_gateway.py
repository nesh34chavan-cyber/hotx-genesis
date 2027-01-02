import base64
import hashlib
import http.client
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import threading
import unittest

import staging_rpc_gateway as gateway

HASH = "A" * 64
TX = base64.b64encode(b"fixture transaction").decode()
TX_HASH = hashlib.sha256(b"fixture transaction").hexdigest().upper()


class FakeRPC(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        self.server.requests.append(self.path)
        if self.server.mode == "redirect":
            self.send_response(302)
            self.send_header("Location", "http://example.invalid/")
            self.end_headers()
            return
        if self.path == "/status":
            data = {"node_info": {"network": "wrong-chain" if self.server.mode == "wrong" else gateway.CHAIN},
                    "sync_info": {"latest_block_height": "7", "latest_block_hash": HASH, "catching_up": False}}
        elif self.path.startswith("/block"):
            data = {"block_id": {"hash": HASH},
                    "block": {"header": {"height": "7", "chain_id": gateway.CHAIN},
                              "data": {"txs": [TX if self.server.mode != "mismatch" else "invalid"]}}}
        else:
            data = {"hash": TX_HASH, "height": "7", "index": 0, "tx_result": {"code": 12 if self.server.mode == "failed" else 0}, "tx": TX}
        body = json.dumps({"result": data}).encode()
        self.send_response(200)
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


class GatewayTests(unittest.TestCase):
    def setUp(self):
        self.rpc = ThreadingHTTPServer(("127.0.0.1", 0), FakeRPC)
        self.rpc.mode = "normal"
        self.rpc.requests = []
        self.gateway = gateway.create_gateway(port=0, rpc_port=self.rpc.server_port)
        for server in (self.gateway, self.rpc):
            threading.Thread(target=server.serve_forever, daemon=True).start()

    def tearDown(self):
        for server in (self.gateway, self.rpc):
            server.shutdown()
            server.server_close()

    def request(self, path, method="GET", headers=None, body=None):
        conn = http.client.HTTPConnection("127.0.0.1", self.gateway.server_port, timeout=3)
        try:
            conn.request(method, path, body=body, headers=headers or {})
            res = conn.getresponse()
            return res.status, dict(res.getheaders()), json.loads(res.read())
        finally:
            conn.close()

    def test_read_views_and_digest(self):
        self.assertEqual(self.request("/status")[2]["chain"], gateway.CHAIN)
        self.assertEqual(self.request("/block?height=7")[2]["transactions"], 1)
        status, headers, result = self.request("/tx?hash=0x" + TX_HASH)
        self.assertEqual(status, 200)
        self.assertEqual(result["execution"], "success")
        self.assertNotIn("tx", result)
        self.assertNotIn("Access-Control-Allow-Origin", headers)
        self.assertEqual(self.gateway.server_address[0], "127.0.0.1")

    def test_route_and_method_rejection(self):
        for path in ("/broadcast_tx_sync?tx=abc", "/status?extra=1",
                     "/block?height=0", "/block?height=7&height=8", "/tx?hash=bad", "/%73tatus"):
            self.assertEqual(self.request(path)[0], 404)
        self.assertEqual(self.request("//status")[0], 400)
        self.assertEqual(self.request("/status", "POST", body="{}")[0], 405)
        self.assertEqual(self.request("/status", body="x")[0], 400)
        self.assertEqual(self.rpc.requests, [])

    def test_host_origin_and_cross_site_rejection(self):
        for headers in ({"Host": "example.invalid"}, {"Origin": "https://example.invalid"},
                        {"Sec-Fetch-Site": "cross-site"}):
            self.assertEqual(self.request("/status", headers=headers)[0], 403)
        self.assertEqual(self.rpc.requests, [])

    def test_wrong_chain_and_redirect_refused(self):
        for mode in ("wrong", "redirect"):
            self.rpc.mode = mode
            self.assertEqual(self.request("/status")[0], 502)
        self.assertEqual(self.rpc.requests, ["/status", "/status"])

    def test_tx_inclusion_and_requested_height_refused(self):
        self.rpc.mode = "mismatch"
        self.assertEqual(self.request("/tx?hash=0x" + TX_HASH)[0], 502)
        self.rpc.mode = "normal"
        self.assertEqual(self.request("/block?height=8")[0], 502)

    def test_malformed_empty_transaction_lists_refused(self):
        for value in (False, 0, "", {}):
            with self.subTest(value=value):
                block = {"block_id": {"hash": HASH},
                         "block": {"header": {"height": "7", "chain_id": gateway.CHAIN},
                                   "data": {"txs": value}}}
                with self.assertRaises(ValueError):
                    gateway.block_view(block, "7")
        for value in (None, []):
            block = {"block_id": {"hash": HASH},
                     "block": {"header": {"height": "7", "chain_id": gateway.CHAIN},
                               "data": {"txs": value}}}
            self.assertEqual(gateway.block_view(block, "7")["transactions"], 0)

    def test_null_block_transactions_reject_claimed_inclusion(self):
        def get(path):
            if path == "/status":
                return {"node_info": {"network": gateway.CHAIN},
                        "sync_info": {"latest_block_height": "7", "latest_block_hash": HASH, "catching_up": False}}
            if path.startswith("/tx"):
                return {"hash": TX_HASH, "height": "7", "index": 0,
                        "tx_result": {"code": 0}, "tx": TX}
            return {"block_id": {"hash": HASH},
                    "block": {"header": {"height": "7", "chain_id": gateway.CHAIN},
                              "data": {"txs": None}}}
        with self.assertRaisesRegex(ValueError, "not included"):
            gateway.lookup("/tx?hash=0x" + TX_HASH, get)

    def test_wrong_digest_refused(self):
        def get(path):
            if path == "/status":
                return {"node_info": {"network": gateway.CHAIN},
                        "sync_info": {"latest_block_height": "7", "latest_block_hash": HASH, "catching_up": False}}
            if path.startswith("/tx"):
                return {"hash": HASH, "height": "7", "index": 0, "tx_result": {"code": 0}, "tx": TX}
            return {"block_id": {"hash": HASH},
                    "block": {"header": {"height": "7", "chain_id": gateway.CHAIN}, "data": {"txs": [TX]}}}
        with self.assertRaisesRegex(ValueError, "digest mismatch"):
            gateway.lookup("/tx?hash=0x" + HASH, get)


    def test_failed_execution_is_not_success(self):
        def get(path):
            if path == "/status":
                return {"node_info": {"network": gateway.CHAIN},
                        "sync_info": {"latest_block_height": "7", "latest_block_hash": HASH, "catching_up": False}}
            if path.startswith("/tx"):
                return {"hash": TX_HASH, "height": "7", "index": 0, "tx_result": {"code": 12}, "tx": TX}
            return {"block_id": {"hash": HASH},
                    "block": {"header": {"height": "7", "chain_id": gateway.CHAIN}, "data": {"txs": [TX]}}}
        result = gateway.lookup("/tx?hash=0x" + TX_HASH, get)
        self.assertEqual(result["execution"], "failed")
        self.assertEqual(result["code"], 12)


    def test_http_failed_execution_and_lowercase_hash(self):
        self.rpc.mode = "failed"
        status, headers, result = self.request("/tx?hash=0x" + TX_HASH.lower())
        self.assertEqual(status, 200)
        self.assertEqual(result["hash"], TX_HASH)
        self.assertEqual(result["execution"], "failed")
        self.assertEqual(result["code"], 12)
        self.assertEqual(headers["Cache-Control"], "no-store")
        self.assertEqual(self.rpc.requests, ["/status", "/tx?hash=0x" + TX_HASH + "&prove=false", "/block?height=7"])


if __name__ == "__main__":
    unittest.main()
