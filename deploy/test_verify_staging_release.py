import hashlib
import json
import tempfile
import unittest
import zipfile
from pathlib import Path

import verify_staging_release as v


class VerifyTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.root = Path(self.temp.name)
        self.archive = self.root / "fixture.zip"
        header = bytearray(64)
        header[:6] = b"\x7fELF\x02\x01"
        header[18:20] = (62).to_bytes(2, "little")
        self.files = {"hotxd": bytes(header), "GO-BUILD-INFO.txt": b"mock",
                      "README.txt": b"mock"}
        self.manifest = {
            "schema": "hotx-patched-development-candidate-v1",
            "status": "test-only-not-mainnet", "repository": "nesh34chavan-cyber/hotx-genesis",
            "source_commit": v.SOURCE, "cosmos_sdk_tag": "v0.50.13", "cosmos_sdk_commit": v.SDK,
            "go_version": "go1.23.12", "target": "linux-amd64", "binary": "hotxd",
            "binary_sha256": hashlib.sha256(self.files["hotxd"]).hexdigest(), "ci_run_id": v.RUN,
            "runtime_validation": "isolated-four-validator-quorum-gate-passed",
            "cgo_enabled": False, "contains_genesis": False, "contains_validator_keys": False,
            "reserve_engine_patch_sha256": "a" * 64,
        }

    def tearDown(self):
        self.temp.cleanup()

    def build(self, extra=None, tamper=False):
        files = dict(self.files, **{"BUILD-MANIFEST.json": json.dumps(self.manifest).encode()})
        files["SHA256SUMS"] = "".join(
            f"{hashlib.sha256(value).hexdigest()}  {name}\n" for name, value in files.items()
        ).encode()
        if tamper:
            files["README.txt"] = b"changed"
        if extra:
            files.update(extra)
        with zipfile.ZipFile(self.archive, "w") as z:
            for name, data in files.items():
                z.writestr(name, data)
        return hashlib.sha256(self.archive.read_bytes()).hexdigest(), self.archive.stat().st_size

    def test_valid_fixture_and_extraction_no_overwrite(self):
        pin, size = self.build()
        target = self.root / "new"
        self.assertEqual(v.verify(self.archive, pin, size, target), self.manifest)
        self.assertEqual((target / "hotxd").read_bytes(), self.files["hotxd"])
        with self.assertRaises(FileExistsError):
            v.verify(self.archive, pin, size, target)

    def test_digest_rejected(self):
        _, size = self.build()
        with self.assertRaisesRegex(ValueError, "SHA256"):
            v.verify(self.archive, "0" * 64, size)

    def test_size_rejected(self):
        pin, size = self.build()
        with self.assertRaisesRegex(ValueError, "size"):
            v.verify(self.archive, pin, size + 1)

    def test_member_tamper(self):
        pin, size = self.build(tamper=True)
        with self.assertRaisesRegex(ValueError, "checksum mismatch"):
            v.verify(self.archive, pin, size)

    def test_unexpected_archive_path(self):
        pin, size = self.build(extra={"../unsafe": b"x"})
        with self.assertRaisesRegex(ValueError, "archive members"):
            v.verify(self.archive, pin, size)

    def test_manifest_mismatch(self):
        self.manifest["status"] = "mainnet"
        pin, size = self.build()
        with self.assertRaisesRegex(ValueError, "manifest"):
            v.verify(self.archive, pin, size)

    def test_wrong_architecture(self):
        self.files["hotxd"] = b"not an ELF"
        self.manifest["binary_sha256"] = hashlib.sha256(self.files["hotxd"]).hexdigest()
        pin, size = self.build()
        with self.assertRaisesRegex(ValueError, "x86-64 ELF"):
            v.verify(self.archive, pin, size)


if __name__ == "__main__":
    unittest.main()
