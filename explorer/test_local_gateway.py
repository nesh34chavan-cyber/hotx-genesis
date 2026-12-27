import http.client
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from unittest.mock import patch

import local_gateway as gateway


class Upstream(BaseHTTPRequestHandler):
    def do_GET(self):
        self.server.requests.append(self.path)
        if self.server.mode == "redirect":
            self.send_response(302)
            self.send_header("Location", "http://example.invalid/")
            self.end_headers()
            return
        data = b'{"result":{}}' if self.server.mode != "large" else b"x" * 32
        self.send_response(200)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)


class GatewayTests(unittest.TestCase):
    def setUp(self):
        self.upstream = ThreadingHTTPServer(("127.0.0.1", 0), Upstream)
        self.upstream.requests = []
        self.upstream.mode = "normal"
        self.server = gateway.create_gateway(
            b"<html>HOTX</html>", port=0, rpc_port=self.upstream.server_port
        )
        for server in (self.upstream, self.server):
            threading.Thread(target=server.serve_forever, daemon=True).start()

    def tearDown(self):
        for server in (self.server, self.upstream):
            server.shutdown()
            server.server_close()

    def request(self, path, method="GET", headers=None):
        conn = http.client.HTTPConnection("127.0.0.1", self.server.server_port, timeout=3)
        try:
            conn.request(method, path, headers=headers or {})
            res = conn.getresponse()
            return res.status, dict(res.getheaders()), res.read()
        finally:
            conn.close()

    def test_page_is_local_and_restricted(self):
        status, headers, body = self.request("/")
        self.assertEqual(status, 200)
        self.assertEqual(body, b"<html>HOTX</html>")
        self.assertIn("connect-src 'self'", headers["Content-Security-Policy"])
        self.assertNotIn("Access-Control-Allow-Origin", headers)
        self.assertEqual(self.upstream.requests, [])

    def test_only_expected_routes_forward(self):
        routes = ["/status", "/block", "/block?height=10788", "/tx?hash=0x" + "A" * 64]
        for path in routes:
            self.assertEqual(self.request(path)[0], 200)
        self.assertEqual(self.upstream.requests, routes)

    def test_unrecognized_routes_never_forward(self):
        for path in ("/broadcast_tx_sync?tx=abc", "/block?height=0", "/tx?hash=invalid",
                     "/status?foo=bar", "/block?height=1&height=2", "//example.invalid/status"):
            self.assertEqual(self.request(path)[0], 404)
        self.assertEqual(self.request("/status", method="POST")[0], 501)
        self.assertEqual(self.upstream.requests, [])

    def test_host_and_cross_origin_fetch_rejected(self):
        self.assertEqual(self.request("/status", headers={"Host": "example.invalid"})[0], 403)
        self.assertEqual(self.request("/status", headers={"Sec-Fetch-Site": "cross-site"})[0], 403)
        self.assertEqual(self.upstream.requests, [])

    def test_redirect_not_followed(self):
        self.upstream.mode = "redirect"
        self.assertEqual(self.request("/status")[0], 502)
        self.assertEqual(self.upstream.requests, ["/status"])

    def test_oversized_response_rejected(self):
        self.upstream.mode = "large"
        with patch.object(gateway, "MAX_RESPONSE", 16):
            self.assertEqual(self.request("/status")[0], 502)


if __name__ == "__main__":
    unittest.main()
