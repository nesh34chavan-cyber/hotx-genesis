"""Optional desktop-only browser smoke test against mock local RPC and wallet data."""
import base64
import hashlib
import json
import os
import threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from playwright.sync_api import sync_playwright
from local_gateway import create_gateway

A = "cosmos12hgn0my7qzz05r8yd4mqzy4vljkhycd4dw8s2t"
D = "cosmos1fd6tuw9pl3wtsscww0u3ekszc7vnca6c0k8gtv"
TX = b"synthetic explorer fixture"
TX64 = base64.b64encode(TX).decode()
HASH = hashlib.sha256(TX).hexdigest().upper()


class RPC(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path == "/status":
            result = {"node_info": {"network": "hotx-dev-1"},
                      "sync_info": {"latest_block_height": "13073", "catching_up": False}}
        elif self.path in ("/block", "/block?height=10788"):
            result = {"block_id": {"hash": "F" * 64},
                      "block": {"header": {"chain_id": "hotx-dev-1", "height": "10788",
                                           "time": "2026-12-27T10:00:00Z", "app_hash": "E" * 64},
                                "data": {"txs": [TX64]}}}
        elif self.path == "/tx?hash=0x" + HASH:
            result = {"hash": HASH, "height": "10788", "index": 0, "tx": TX64,
                      "tx_result": {"code": 0}}
        else:
            self.send_error(404)
            return
        body = json.dumps({"result": result}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


def wallet(kind, address):
    assert address == A
    if kind == "balance":
        return {"chain": "hotx-dev-1", "address": address, "height": "13073",
                "amount": "9000", "denom": "uhotx"}
    return {"chain": "hotx-dev-1", "address": address, "snapshot_height": "13073",
            "truncated": False, "transfers": [
                {"direction": "sent", "amount": "1000", "denom": "uhotx",
                 "sender": A, "recipient": D, "hash": HASH, "height": "10788"}]}


def main():
    upstream = ThreadingHTTPServer(("127.0.0.1", 0), RPC)
    gateway = create_gateway(b"original", port=0, rpc_port=upstream.server_port,
        dashboard=Path(__file__).with_name("dashboard.html").read_bytes(), wallet_api=wallet)
    for host in (upstream, gateway):
        threading.Thread(target=host.serve_forever, daemon=True).start()
    try:
        with sync_playwright() as pw:
            opts = {"headless": True}
            if os.environ.get("HOTX_CHROMIUM"):
                opts["executable_path"] = os.environ["HOTX_CHROMIUM"]
            browser = pw.chromium.launch(**opts)
            page = browser.new_page(viewport={"width": 390, "height": 844}, is_mobile=True,
                                    has_touch=True, device_scale_factor=1)
            errors = []
            page.on("pageerror", lambda err: errors.append(str(err)))
            page.goto(f"http://127.0.0.1:{gateway.server_port}/dashboard")
            page.locator("#heightMetric").wait_for()
            page.wait_for_function("document.querySelector('#heightMetric').textContent === '13073'")
            page.locator("#address").fill(A)
            page.locator("#loadWallet").click()
            page.wait_for_function("document.querySelector('#balance').textContent === '9000 uHOTX'")
            page.locator("#history .hashbutton").click()
            page.wait_for_function("document.querySelector('#txResult').textContent.includes('success')")
            page.locator("#blockHeight").fill("10788")
            page.locator("#blockBtn").click()
            page.wait_for_function("document.querySelector('#blockResult').textContent.includes('10788')")
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
            assert not errors, errors
            if os.environ.get("HOTX_SMOKE_SCREENSHOT"):
                page.screenshot(path=os.environ["HOTX_SMOKE_SCREENSHOT"], full_page=True)
            browser.close()
        print("PASS MOBILE VIEWPORT MOCK BROWSER SMOKE")
    finally:
        for host in (gateway, upstream):
            host.shutdown()
            host.server_close()


if __name__ == "__main__":
    main()
