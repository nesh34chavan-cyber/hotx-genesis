import json
import tempfile
import tomllib
import unittest
from pathlib import Path

from staging_loopback import APP, COMET, OPTIONAL_APP, OPTIONAL_COMET, configure, restrict

COMET_FIXTURE = '''
[rpc]
laddr = "tcp://0.0.0.0:26657"
unsafe = true
cors_allowed_origins = ["*"]
pprof_laddr = "0.0.0.0:6060"
[p2p]
laddr = "tcp://0.0.0.0:26656"
external_address = "other"
seeds = "seed"
persistent_peers = "peer"
pex = true
[instrumentation]
prometheus = true
[statesync]
enable = true
'''
APP_FIXTURE = '''
minimum-gas-prices = ""
[api]
enable = true
[grpc]
enable = true
[grpc-web]
enable = true
[telemetry]
enabled = true
'''


class StagingConfigTests(unittest.TestCase):
    def test_restrict(self):
        for raw, mandatory, optional in [(COMET_FIXTURE, COMET, OPTIONAL_COMET),
                                         (APP_FIXTURE, APP, OPTIONAL_APP)]:
            parsed = tomllib.loads(restrict(raw, mandatory, optional))
            for (section, key), value in (mandatory | optional).items():
                self.assertEqual((parsed if not section else parsed[section])[key], value)

    def test_missing_required(self):
        with self.assertRaises(ValueError):
            restrict(COMET_FIXTURE.replace("pex = true", ""), COMET, OPTIONAL_COMET)

    def test_preserve_non_staging_and_started_state(self):
        with tempfile.TemporaryDirectory() as tmp:
            home = Path(tmp)
            config = home / "config"
            config.mkdir()
            data = home / "data"
            data.mkdir()
            (config / "config.toml").write_text(COMET_FIXTURE)
            (config / "app.toml").write_text(APP_FIXTURE)
            for chain, height in [("hotx-dev-1", "0"), ("hotx-staging-01", "5")]:
                (config / "genesis.json").write_text(json.dumps({"chain_id": chain}))
                (data / "priv_validator_state.json").write_text(json.dumps({"height": height}))
                with self.assertRaises(ValueError):
                    configure(home)
                self.assertEqual((config / "config.toml").read_text(), COMET_FIXTURE)
                self.assertEqual((config / "app.toml").read_text(), APP_FIXTURE)


if __name__ == "__main__":
    unittest.main()
