#!/usr/bin/env python3
"""Loopback-only gateway for the committed HOTX explorer and local dev RPC."""
import argparse
import http.client
import json
import re
import subprocess
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from wallet_view import WalletQueries, WalletError

BIND = "127.0.0.1"
MAX_RESPONSE = 8 * 1024 * 1024
READ_ONLY = re.compile(
    r"/status|/block(?:\?height=[1-9][0-9]{0,18})?|/tx\?hash=0x[A-Fa-f0-9]{64}"
)


def committed_page(path):
    repo = Path(__file__).resolve().parent.parent
    return subprocess.check_output(
        ["git", "-C", str(repo), "show", f"HEAD:{path}"]
    )


def committed_explorer():
    return committed_page("explorer/index.html")


def create_gateway(page, port=8765, rpc_port=26657, dashboard=None, wallet_api=None):
    class Handler(BaseHTTPRequestHandler):
        def reply(self, code, mime, body):
            self.send_response(code)
            self.send_header("Content-Type", mime)
            self.send_header("Content-Length", str(len(body)))
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("X-Frame-Options", "DENY")
            self.send_header(
                "Content-Security-Policy",
                "default-src 'none'; script-src 'unsafe-inline'; "
                "style-src 'unsafe-inline'; connect-src 'self'; "
                "frame-ancestors 'none'; base-uri 'none'; form-action 'none'",
            )
            self.end_headers()
            self.wfile.write(body)

        def do_GET(self):
            if self.headers.get_all("Host") != [f"{BIND}:{self.server.server_port}"]:
                self.send_error(403)
                return
            # Only direct navigation and same-origin fetches are expected.
            if self.headers.get("Sec-Fetch-Site") not in (None, "none", "same-origin"):
                self.send_error(403)
                return
            if self.path in ("/", "/index.html"):
                self.reply(200, "text/html; charset=utf-8", page)
                return
            if self.path == "/dashboard" and dashboard is not None:
                self.reply(200, "text/html; charset=utf-8", dashboard)
                return
            wallet_request = re.fullmatch(
                r"/api/(balance|history)\?address=([a-z0-9]{1,90})", self.path
            )
            if wallet_request and wallet_api is not None:
                try:
                    result = wallet_api(*wallet_request.groups())
                    code = 200
                except WalletError as exc:
                    result, code = {"error": str(exc)}, exc.status
                self.reply(code, "application/json", json.dumps(result).encode("utf-8"))
                return
            if not READ_ONLY.fullmatch(self.path):
                self.send_error(404)
                return
            conn = http.client.HTTPConnection(BIND, rpc_port, timeout=10)
            try:
                conn.request("GET", self.path)
                response = conn.getresponse()
                if response.status != 200:
                    self.send_error(502, "Local RPC request failed")
                    return
                data = response.read(MAX_RESPONSE + 1)
                if len(data) > MAX_RESPONSE:
                    self.send_error(502, "Local RPC response too large")
                    return
            except (OSError, http.client.HTTPException):
                self.send_error(502, "Local RPC unavailable")
                return
            finally:
                conn.close()
            self.reply(200, "application/json", data)

    return ThreadingHTTPServer((BIND, port), Handler)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--port", type=int, default=8765)
    args = parser.parse_args()
    if not 1024 <= args.port <= 65535:
        parser.error("port must be between 1024 and 65535")
    repo = Path(__file__).resolve().parent.parent
    with create_gateway(
        committed_explorer(), port=args.port,
        dashboard=committed_page("explorer/dashboard.html"),
        wallet_api=WalletQueries(repo)
    ) as server:
        print("HOTX LOCAL EXPLORER ONLINE", flush=True)
        print(f"http://{BIND}:{server.server_port}", flush=True)
        print(f"Dashboard V2: http://{BIND}:{server.server_port}/dashboard", flush=True)
        print("Local read-only prototype; not public RPC or consensus proof.", flush=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass


if __name__ == "__main__":
    main()
