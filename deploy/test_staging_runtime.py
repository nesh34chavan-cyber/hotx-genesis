import json
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

import staging_runtime as runtime


class RuntimeTests(unittest.TestCase):
    def test_listener_settings_require_exact_types_and_values(self):
        with tempfile.TemporaryDirectory() as directory:
            config = Path(directory) / "test.toml"
            required = {("rpc", "unsafe"): False}
            optional = {("rpc", "laddr"): "tcp://127.0.0.1:27657"}
            config.write_text('[rpc]\nunsafe = false\nladdr = "tcp://127.0.0.1:27657"\n')
            runtime.enforce_settings(config, required, optional)
            for text in ('[rpc]\nunsafe = 0\n', '[rpc]\nunsafe = true\n',
                         '[rpc]\nunsafe = false\nladdr = "tcp://0.0.0.0:27657"\n'):
                config.write_text(text)
                with self.assertRaises(ValueError):
                    runtime.enforce_settings(config, required, optional)

    def test_seal_never_overwrites(self):
        with tempfile.TemporaryDirectory() as directory:
            home = Path(directory)
            with patch.object(runtime, "snapshot", return_value=({"chain": "fixture"}, 0)):
                runtime.seal(home, home)
                original = (home / runtime.MARKER).read_bytes()
                with self.assertRaises(FileExistsError):
                    runtime.seal(home, home)
                self.assertEqual((home / runtime.MARKER).read_bytes(), original)

    def test_refuse_sealing_started_validator(self):
        with tempfile.TemporaryDirectory() as directory:
            home = Path(directory)
            with patch.object(runtime, "snapshot", return_value=({}, 5)):
                with self.assertRaises(ValueError):
                    runtime.seal(home, home)
                self.assertFalse((home / runtime.MARKER).exists())

    def test_modified_seal_refused_before_lock(self):
        with tempfile.TemporaryDirectory() as directory:
            home = Path(directory)
            (home / runtime.MARKER).write_text(json.dumps({"chain": "old"}))
            with patch.object(runtime, "snapshot", return_value=({"chain": "new"}, 0)):
                with self.assertRaisesRegex(ValueError, "seal mismatch"):
                    runtime.run(home, home)
                self.assertFalse((home / runtime.LOCK).exists())

    def test_port_check(self):
        with patch.object(runtime.subprocess, "check_output", return_value="LISTEN 0 128 0.0.0.0:27656 0.0.0.0:*\n"):
            with self.assertRaises(ValueError):
                runtime.check_ports()
        with patch.object(runtime.subprocess, "check_output", return_value="LISTEN 0 128 127.0.0.1:22 0.0.0.0:*\n"):
            runtime.check_ports()


if __name__ == "__main__":
    unittest.main()
