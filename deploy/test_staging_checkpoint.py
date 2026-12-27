import json
import os
from pathlib import Path
import tempfile
import unittest

import staging_checkpoint as checkpoint


class CheckpointTests(unittest.TestCase):
    def setUp(self):
        old = os.umask(0o077)
        self.addCleanup(os.umask, old)

    def fixture(self, parent):
        target = parent / "hotx-checkpoint-fixture"
        target.mkdir(mode=0o700)
        members = {name: b"config" for name in checkpoint.CONFIG}
        members["config/genesis.json"] = json.dumps({"chain_id": checkpoint.CHAIN}).encode()
        for db in checkpoint.REQUIRED_DB:
            members[f"data/{db}/CURRENT"] = b"MANIFEST-000001"
        records = {}
        for name, data in members.items():
            path = target / name
            path.parent.mkdir(parents=True, mode=0o700, exist_ok=True)
            path.write_bytes(data)
            path.chmod(0o600)
            records[name] = {"size": len(data), "sha256": checkpoint.digest(path)}
        (target / checkpoint.MANIFEST).write_text(json.dumps({
            "schema": 1, "chain": checkpoint.CHAIN, "kind": "cold-data-only",
            "binary_sha256": checkpoint.BINARY_SHA, "files": records}))
        return target

    def test_allowlist_excludes_keys_wal_and_traversal(self):
        for name in ("config/priv_validator_key.json", "config/node_key.json",
                     "data/priv_validator_state.json", "data/cs.wal/wal",
                     "keyring-test/wallet.info", "data/application.db/../node_key.json",
                     "data/application.db/private.key"):
            self.assertFalse(checkpoint.allowed(name))
        self.assertTrue(checkpoint.allowed("data/application.db/000012.ldb"))

    def test_verified_copy_refuses_existing_target(self):
        with tempfile.TemporaryDirectory() as root:
            parent = Path(root)
            source = self.fixture(parent)
            target = parent / "hotx-inspect-fixture"
            files = checkpoint.verify(source)
            checkpoint.inspect_copy(source, target)
            self.assertEqual(checkpoint.digest(target / "config/genesis.json"),
                             files["config/genesis.json"]["sha256"])
            self.assertFalse((target / "config/priv_validator_key.json").exists())
            self.assertFalse((target / checkpoint.MARKER).exists())
            with self.assertRaises(ValueError):
                checkpoint.inspect_copy(source, target)

    def test_corrupt_checkpoint_refused(self):
        with tempfile.TemporaryDirectory() as root:
            source = self.fixture(Path(root))
            file = source / "data/application.db/CURRENT"
            file.write_bytes(b"changed")
            with self.assertRaisesRegex(ValueError, "checksum mismatch"):
                checkpoint.verify(source)

    def test_unlisted_key_refused(self):
        with tempfile.TemporaryDirectory() as root:
            source = self.fixture(Path(root))
            (source / "config/priv_validator_key.json").write_text("fixture")
            with self.assertRaisesRegex(ValueError, "inventory mismatch"):
                checkpoint.verify(source)

    def test_symlink_refused(self):
        with tempfile.TemporaryDirectory() as root:
            source = self.fixture(Path(root))
            path = source / "data/application.db/CURRENT"
            path.unlink()
            path.symlink_to(source / "config/genesis.json")
            with self.assertRaises(ValueError):
                checkpoint.verify(source)


if __name__ == "__main__":
    unittest.main()
