import copy
import unittest
from unittest.mock import patch
from pathlib import Path

import staging_health as health


class HealthTests(unittest.TestCase):
    def setUp(self):
        self.address = "A" * 40
        self.status = {"node_info": {"network": health.CHAIN},
                       "sync_info": {"catching_up": False, "latest_block_height": "10"},
                       "validator_info": {"address": self.address, "voting_power": "1000"}}
        self.network = {"listening": True, "n_peers": "0"}
        self.validators = {"total": "1", "validators": [{"address": self.address,
                                                         "voting_power": "1000"}]}

    def test_valid_sample(self):
        self.assertEqual(health.check_sample(self.status, self.network,
                                            self.validators, self.address), 10)

    def test_reject_wrong_chain_sync_and_zero_height(self):
        for field, name, value in (("node_info", "network", "hotx-dev-1"),
                                    ("sync_info", "catching_up", True),
                                    ("sync_info", "latest_block_height", "0")):
            status = copy.deepcopy(self.status)
            status[field][name] = value
            with self.assertRaises(ValueError):
                health.check_sample(status, self.network, self.validators, self.address)

    def test_reject_unexpected_peers_validators_and_address(self):
        for network, validators, address in (
            ({**self.network, "n_peers": "1"}, self.validators, self.address),
            (self.network, {**self.validators, "total": "2"}, self.address),
            (self.network, self.validators, "B" * 40),
        ):
            with self.assertRaises(ValueError):
                health.check_sample(self.status, network, validators, address)

    def test_supply(self):
        health.check_supply({"supply": [{"denom": "uhotx", "amount": health.SUPPLY}]})
        for entries in ([], [{"denom": "uhotx", "amount": "1999999999"}],
                        [{"denom": "uhotx", "amount": health.SUPPLY}] * 2):
            with self.assertRaises(ValueError):
                health.check_supply({"supply": entries})

    def test_reject_unapproved_rpc_endpoint(self):
        with patch.object(health.http.client, "HTTPConnection") as connection:
            with self.assertRaises(ValueError):
                health.rpc("/broadcast_tx_sync")
            connection.assert_not_called()

    def test_reject_stalled_height(self):
        import tempfile, json
        with tempfile.TemporaryDirectory() as directory:
            home = Path(directory)
            (home / health.MARKER).write_text(json.dumps({"seal": "fixture"}))
            (home / "config").mkdir()
            (home / "config/priv_validator_key.json").write_text(json.dumps({"address": self.address}))
            with patch.object(health, "snapshot", return_value=({"seal": "fixture"}, 10)), \
                 patch.object(health, "rpc", side_effect=[self.status, self.network, self.validators] * 2), \
                 patch.object(health, "supply"), patch.object(health.time, "sleep"):
                with self.assertRaisesRegex(ValueError, "Block production stalled"):
                    health.health(home, home, 5)


if __name__ == "__main__":
    unittest.main()
