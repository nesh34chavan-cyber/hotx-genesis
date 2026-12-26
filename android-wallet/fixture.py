"""Local-only smoke fixture. Never accesses a real blockchain."""
import base64
import hashlib
import json
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import parse_qs, urlparse

raw = b"hotx-private-fixture"
txhash = hashlib.sha256(raw).hexdigest().upper()
blockhash = "A" * 64
tx = base64.b64encode(raw).decode()
header = {"chain_id": "hotx-dev-1", "height": "42"}
address = "cosmos1" + "q" * 38

def field(n, b):
    assert len(b) < 128
    return bytes([n * 8 + 2, len(b)]) + b

class Fixture(BaseHTTPRequestHandler):
    def do_GET(self):
        u = urlparse(self.path)
        q = parse_qs(u.query)
        if u.path == "/status":
            result = {"node_info":{"network":"hotx-dev-1"}, "sync_info":{"latest_block_height":"42","catching_up":False}}
        elif u.path == "/tx" and q.get("hash") == ["0x" + txhash]:
            result = {"hash":txhash,"height":"42","index":0,"tx":tx,"tx_result":{"code":0}}
        elif u.path == "/block" and q.get("height") == ["42"]:
            result = {"block_id":{"hash":blockhash},"block":{"header":header,"data":{"txs":[tx]}}}
        elif u.path == "/commit" and q.get("height") == ["42"]:
            result = {"signed_header":{"header":header,"commit":{"block_id":{"hash":blockhash}}}}
        elif u.path == "/abci_query" and q.get("path") == ['"/cosmos.bank.v1beta1.Query/Balance"'] and q.get("data") == ["0x"+(field(1,address.encode())+field(2,b"uhotx")).hex().upper()]:
            coin = field(1,b"uhotx") + field(2,b"986655")
            result = {"response":{"code":0,"value":base64.b64encode(field(1,coin)).decode()}}
        else:
            self.send_response(404); self.end_headers(); return
        data=json.dumps({"result":result}).encode()
        self.send_response(200); self.send_header("Content-Type","application/json")
        self.send_header("Content-Length", str(len(data))); self.end_headers(); self.wfile.write(data)

if __name__ == "__main__":
    HTTPServer(("127.0.0.1",26657),Fixture).serve_forever()
