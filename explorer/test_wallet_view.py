import http.client
import json
import threading
import unittest
from pathlib import Path
from unittest.mock import patch

from local_gateway import create_gateway
from wallet_view import (
    WalletError, WalletQueries, balance_response, history_response, valid_address,
)

A = "cosmos12hgn0my7qzz05r8yd4mqzy4vljkhycd4dw8s2t"
D = "cosmos1fd6tuw9pl3wtsscww0u3ekszc7vnca6c0k8gtv"


def history():
    return {"chain": "hotx-dev-1", "address": A, "snapshot_height": "10800",
            "truncated": False, "scope": "bounded direct bank transfer history",
            "verification": "local reconciliation", "transfers": [
                {"hash": "A" * 64, "height": "10788", "message_index": 0, "direction": "sent",
                 "sender": A, "recipient": D, "amount": "1000", "denom": "uhotx", "code": 0}
            ]}


class WalletTests(unittest.TestCase):
    def test_address_checksum(self):
        self.assertTrue(valid_address(A))
        self.assertTrue(valid_address(D))
        self.assertFalse(valid_address(A[:-1] + "q"))
        self.assertFalse(valid_address("cosmos1" + "z" * 38))
        self.assertFalse(valid_address(A + ";"))

    def test_balance_and_zero(self):
        b = {"balances": [{"denom": "uhotx", "amount": "9000"}], "pagination": {"next_key": None}}
        self.assertEqual(balance_response(b, A, "10800")["amount"], "9000")
        self.assertEqual(balance_response({"balances": []}, A, "10800")["amount"], "0")

    def test_balance_rejects_incomplete_or_bad_data(self):
        for data in [
            {"balances": [], "pagination": {"next_key": "more"}},
            {"balances": [{"denom": "uhotx", "amount": "-1"}]},
            {"balances": [{"denom": "uhotx", "amount": "1"}, {"denom": "uhotx", "amount": "2"}]},
            {"balances": None},
        ]:
            with self.assertRaises(WalletError):
                balance_response(data, A, "10800")

    def test_history_validation(self):
        h = history()
        self.assertEqual(history_response(h, A), h)
        for key, bad in [("direction", "received"), ("height", "11000"), ("code", 1),
                         ("recipient", "bad"), ("amount", "1.0"), ("hash", "bad")]:
            h = history()
            h["transfers"][0][key] = bad
            with self.assertRaises(WalletError):
                history_response(h, A)

    @patch("wallet_view.status_snapshot", return_value="10800")
    @patch("wallet_view.bounded_command")
    def test_query_uses_fixed_read_only_commands(self, run, status):
        q = WalletQueries(Path("/repo"), binary="/binary")
        run.return_value = {"balances": [{"denom": "uhotx", "amount": "9000"}]}
        self.assertEqual(q("balance", A)["amount"], "9000")
        self.assertEqual(run.call_args.args[0], ["/binary", "query", "bank", "balances", A,
            "--node", "tcp://127.0.0.1:26657", "--height", "10800", "-o", "json"])
        run.return_value = history()
        self.assertEqual(q("history", A)["transfers"][0]["amount"], "1000")
        self.assertEqual(run.call_args.args[0], ["bash", "/repo/wallet/hotx-history.sh", A])
        with self.assertRaises(WalletError):
            q("balance", "bad;command")
        self.assertEqual(run.call_count, 2)

    def test_busy_rejected(self):
        q = WalletQueries(Path("/repo"))
        with q.busy:
            with self.assertRaises(WalletError) as e:
                q("history", A)
            self.assertEqual(e.exception.status, 429)


class DashboardRouteTests(unittest.TestCase):
    def setUp(self):
        self.calls = []
        def api(kind, address):
            self.calls.append((kind, address))
            if not valid_address(address):
                raise WalletError(400, "Invalid address")
            return {"kind": kind, "address": address}
        self.server = create_gateway(b"original", port=0, dashboard=b"dashboard", wallet_api=api)
        threading.Thread(target=self.server.serve_forever, daemon=True).start()

    def tearDown(self):
        self.server.shutdown()
        self.server.server_close()

    def request(self, path, headers=None):
        conn = http.client.HTTPConnection("127.0.0.1", self.server.server_port)
        try:
            conn.request("GET", path, headers=headers or {})
            res = conn.getresponse()
            return res.status, res.read()
        finally:
            conn.close()

    def test_both_pages_and_api(self):
        self.assertEqual(self.request("/"), (200, b"original"))
        self.assertEqual(self.request("/dashboard"), (200, b"dashboard"))
        for kind in ("balance", "history"):
            status, raw = self.request(f"/api/{kind}?address={A}")
            self.assertEqual(status, 200)
            self.assertEqual(json.loads(raw), {"kind": kind, "address": A})
        self.assertEqual(self.calls, [("balance", A), ("history", A)])

    def test_api_invalid_or_cross_site(self):
        self.assertEqual(self.request("/api/balance?address=bad")[0], 400)
        self.assertEqual(self.request(f"/api/history?address={A}&other=1")[0], 404)
        self.assertEqual(self.request(f"/api/balance?address={A}", {"Sec-Fetch-Site":"cross-site"})[0], 403)
        self.assertEqual(self.calls, [("balance", "bad")])


if __name__ == "__main__":
    unittest.main()
