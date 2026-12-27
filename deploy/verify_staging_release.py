#!/usr/bin/env python3
"""Verify the pinned, development-only HOTX AMD64 GitHub Actions artifact."""
import argparse
import hashlib
import json
import os
import platform
import re
import shutil
import stat
import sys
import zipfile
from pathlib import Path

ARCHIVE_SHA = "1ebe8ab59201e03218d754a911c1c78da2f9cc25805437616813cd1468e364ed"
ARCHIVE_SIZE = 52265521
SOURCE = "73919fd754fc80f4acdcb22272001e2b77256eb7"
SDK = "7b9d2ff98d02bd5a7edd3b153dd577819cc1d777"
RUN = "52099085584"
FILES = {"hotxd", "BUILD-MANIFEST.json", "GO-BUILD-INFO.txt", "README.txt", "SHA256SUMS"}
HEX = re.compile(r"[a-f0-9]{64}")
MAX_MEMBER = 256 * 1024 * 1024


def digest(stream):
    h = hashlib.sha256()
    while chunk := stream.read(1024 * 1024):
        h.update(chunk)
    return h.hexdigest()


def inspect(zip_file):
    members = zip_file.infolist()
    if len(members) != len(FILES) or {entry.filename for entry in members} != FILES:
        raise ValueError("Unexpected archive members")
    for member in members:
        mode = stat.S_IFMT(member.external_attr >> 16)
        if member.is_dir() or mode not in (0, stat.S_IFREG) or member.file_size > MAX_MEMBER:
            raise ValueError("Unsafe archive member")
        if member.filename != "hotxd" and member.file_size > 1024 * 1024:
            raise ValueError("Unexpected large metadata file")
    checksums = {}
    for line in zip_file.read("SHA256SUMS").decode("ascii").splitlines():
        match = re.fullmatch(r"([a-f0-9]{64}) [ *](hotxd|BUILD-MANIFEST\.json|GO-BUILD-INFO\.txt|README\.txt)", line)
        if not match or match[2] in checksums:
            raise ValueError("Malformed checksum list")
        checksums[match[2]] = match[1]
    if set(checksums) != FILES - {"SHA256SUMS"}:
        raise ValueError("Incomplete checksum list")
    for name, expected in checksums.items():
        with zip_file.open(name) as stream:
            if digest(stream) != expected:
                raise ValueError("Member checksum mismatch: " + name)
    manifest = json.loads(zip_file.read("BUILD-MANIFEST.json"))
    expected = {
        "schema": "hotx-patched-development-candidate-v1",
        "status": "test-only-not-mainnet",
        "repository": "nesh34chavan-cyber/hotx-genesis",
        "source_commit": SOURCE,
        "cosmos_sdk_tag": "v0.50.13",
        "cosmos_sdk_commit": SDK,
        "go_version": "go1.23.12",
        "target": "linux-amd64",
        "binary": "hotxd",
        "binary_sha256": checksums["hotxd"],
        "ci_run_id": RUN,
        "runtime_validation": "isolated-four-validator-quorum-gate-passed",
        "cgo_enabled": False,
        "contains_genesis": False,
        "contains_validator_keys": False,
    }
    if not isinstance(manifest, dict) or any(
        type(manifest.get(k)) is not type(v) or manifest.get(k) != v for k, v in expected.items()
    ):
        raise ValueError("Unexpected development build manifest")
    if not isinstance(manifest.get("reserve_engine_patch_sha256"), str) or not HEX.fullmatch(manifest["reserve_engine_patch_sha256"]):
        raise ValueError("Invalid patch hash")
    with zip_file.open("hotxd") as binary:
        header = binary.read(64)
    if (len(header) != 64 or header[:6] != b"\x7fELF\x02\x01"
            or int.from_bytes(header[18:20], "little") != 62):
        raise ValueError("Binary is not a little-endian x86-64 ELF")
    return manifest


def verify(path, archive_sha=ARCHIVE_SHA, archive_size=ARCHIVE_SIZE, extract=None):
    # The CLI never permits changing the trusted reference; alternate pins are only for tests.
    path = Path(path)
    if path.stat().st_size != archive_size:
        raise ValueError("Archive size does not match trusted CI artifact")
    with path.open("rb") as stream:
        if digest(stream) != archive_sha:
            raise ValueError("Archive SHA256 does not match trusted CI artifact")
        stream.seek(0)
        with zipfile.ZipFile(stream) as archive:
            manifest = inspect(archive)
            if extract is not None:
                target = Path(extract)
                target.mkdir(mode=0o700)  # deliberately fails if path exists
                for name in sorted(FILES):
                    with archive.open(name) as src, (target / name).open("xb") as dst:
                        shutil.copyfileobj(src, dst, 1024 * 1024)
                    (target / name).chmod(0o700 if name == "hotxd" else 0o600)
    return manifest


def check_linux_host(target):
    if platform.system() != "Linux" or platform.machine() not in ("x86_64", "amd64") or Path("/system/bin").exists():
        raise ValueError("Extraction requires a real Linux x86_64 staging host, not Android")
    if os.geteuid() == 0:
        raise ValueError("Use a non-root staging operator")
    target = Path(target)
    if target.exists() or target.is_symlink() or not target.parent.is_dir():
        raise ValueError("Choose a new directory under an existing parent")
    if shutil.disk_usage(target.parent).free < 20 * 1024**3:
        raise ValueError("At least 20 GiB free storage required for this staging profile")
    with open("/proc/meminfo") as meminfo:
        total = re.search(r"^MemTotal:\s+(\d+)\s+kB", meminfo.read(), re.M)
    if not total or int(total[1]) < 1536 * 1024:
        raise ValueError("At least 1.5 GiB available system RAM capacity required")
    for tool in ("bash", "jq", "curl", "ss", "sha256sum"):
        if shutil.which(tool) is None:
            raise ValueError("Missing staging tool: " + tool)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path)
    parser.add_argument("--prepare-host", type=Path, help="extract into a new verified Linux host directory")
    args = parser.parse_args()
    try:
        if args.prepare_host is not None:
            check_linux_host(args.prepare_host)
        manifest = verify(args.archive, extract=args.prepare_host)
    except (OSError, ValueError, RuntimeError, zipfile.BadZipFile) as exc:
        print(f"FAIL RELEASE PREFLIGHT: {exc}", file=sys.stderr)
        return 1
    print("PASS PINNED AMD64 DEVELOPMENT ARTIFACT")
    print("Archive SHA256:", ARCHIVE_SHA)
    print("Binary SHA256:", manifest["binary_sha256"])
    print("CI run:", RUN, "Source:", SOURCE)
    print("TEST ONLY — no genesis, validator keys, public launch or independently signed attestation")
    if args.prepare_host is not None:
        print("Extracted verified files into new directory:", args.prepare_host)
        print("Node not initialized or started.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
