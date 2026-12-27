#!/usr/bin/env python3
"""Cold data-only checkpoints of the disposable HOTX staging chain.

No validator private key, node key, keyring, signing state, or WAL is copied.
The inspection target is never a validator recovery or a startable sealed home.
"""
import argparse
import fcntl
import hashlib
import json
import os
from pathlib import Path, PurePosixPath
import re
import shutil
import stat
import sys

from staging_runtime import (BINARY_SHA, CHAIN, LOCK, MARKER, check_ports,
                             owned_file, private_dir, require, snapshot)

CONFIG = {"config/genesis.json", "config/config.toml", "config/app.toml"}
REQUIRED_DB = {"application.db", "blockstore.db", "state.db", "tx_index.db"}
OPTIONAL_DB = {"evidence.db"}
DB_FILE = re.compile(r"(?:CURRENT|LOCK|LOG(?:\.old)?|MANIFEST-[0-9]+|[0-9]+\.(?:log|ldb|sst|dbtmp))")
HEX = re.compile(r"[0-9a-f]{64}")
MANIFEST = "checkpoint.json"


def allowed(name):
    if name in CONFIG:
        return True
    parts = PurePosixPath(name).parts
    return (len(parts) == 3 and parts[0] == "data"
            and parts[1] in REQUIRED_DB | OPTIONAL_DB and DB_FILE.fullmatch(parts[2]) is not None
            and "/".join(parts) == name)


def digest(path):
    with owned_file(path).open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def inventory(home):
    result = set(CONFIG)
    for name in sorted(REQUIRED_DB | OPTIONAL_DB):
        directory = home / "data" / name
        if name in OPTIONAL_DB and not directory.exists() and not directory.is_symlink():
            continue
        require(directory.is_dir() and directory.resolve() == directory,
                "Missing or noncanonical database: " + name)
        for item in directory.iterdir():
            relative = item.relative_to(home).as_posix()
            require(allowed(relative), "Unexpected database member: " + relative)
            owned_file(item)
            result.add(relative)
    return sorted(result)


def fresh_target(target, prefix, forbidden):
    require(target.is_absolute() and target.name.startswith(prefix)
            and target.name != prefix, "Use an absolute target with prefix " + prefix)
    require(target.parent.resolve() == target.parent and target.parent.is_dir()
            and target.parent.stat().st_uid == os.geteuid(), "Expected canonical operator-owned parent")
    require(not target.exists() and not target.is_symlink(), "Refusing existing target")
    require(all(not target.is_relative_to(path) for path in forbidden),
            "Target may not be inside source or release")
    target.mkdir(mode=0o700)


def copy_file(source, target):
    target.parent.mkdir(mode=0o700, parents=True, exist_ok=True)
    owned_file(source)
    with source.open("rb") as src, target.open("xb") as dst:
        shutil.copyfileobj(src, dst, 1024 * 1024)
    target.chmod(0o600)
    return {"size": target.stat().st_size, "sha256": digest(target)}


def create(release, home, target):
    expected, height = snapshot(release, home)
    require(height > 0, "Checkpoint requires a previously started validator")
    require(json.loads(owned_file(home / MARKER).read_text()) == expected, "Staging seal mismatch")
    # A running guarded launcher retains this lock. Never create or mutate it
    # here: checkpoint is possible only after at least one qualified start.
    fd = os.open(home / LOCK, os.O_RDWR | os.O_NOFOLLOW)
    try:
        info = os.fstat(fd)
        require(stat.S_ISREG(info.st_mode) and info.st_uid == os.geteuid()
                and info.st_nlink == 1 and info.st_mode & 0o077 == 0, "Unsafe runtime lock")
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError as exc:
            raise ValueError("Stop the guarded validator before taking a cold checkpoint") from exc
        check_ports()
        current, height = snapshot(release, home)
        require(current == expected and height > 0, "Staging source changed")
        members = inventory(home)
        fresh_target(target, "hotx-checkpoint-", [home, release])
        records = {}
        for name in members:
            records[name] = copy_file(home / name, target / name)
        require(inventory(home) == members, "Source inventory changed during copy")
        for name, record in records.items():
            require(digest(home / name) == record["sha256"], "Source changed during copy: " + name)
        require(snapshot(release, home) == (current, height), "Validator state changed during copy")
        check_ports()
        # Written last. An interrupted copy is not a verified checkpoint.
        manifest = {"schema": 1, "chain": CHAIN, "kind": "cold-data-only",
                    "binary_sha256": BINARY_SHA, "files": records}
        with (target / MANIFEST).open("x") as stream:
            json.dump(manifest, stream, sort_keys=True)
            stream.write("\n")
        verify(target)
    finally:
        os.close(fd)


def verify(target):
    private_dir(target)
    manifest = json.loads(owned_file(target / MANIFEST).read_text())
    require(isinstance(manifest, dict) and manifest.get("schema") == 1
            and manifest.get("chain") == CHAIN and manifest.get("kind") == "cold-data-only"
            and manifest.get("binary_sha256") == BINARY_SHA, "Unqualified checkpoint manifest")
    files = manifest.get("files")
    require(isinstance(files, dict) and CONFIG <= set(files)
            and all(allowed(name) for name in files)
            and all(any(name.startswith(f"data/{db}/") for name in files) for db in REQUIRED_DB),
            "Unexpected or incomplete checkpoint inventory")
    actual = set()
    expected_dirs = {"config", "data"} | {str(PurePosixPath(name).parent) for name in files}
    for entry in target.rglob("*"):
        name = entry.relative_to(target).as_posix()
        if entry.is_dir() and not entry.is_symlink():
            require(name in expected_dirs, "Unexpected directory: " + name)
            private_dir(entry)
        else:
            owned_file(entry)
            actual.add(name)
    require(actual == set(files) | {MANIFEST}, "Checkpoint inventory mismatch")
    for name, record in files.items():
        require(isinstance(record, dict) and set(record) == {"size", "sha256"}
                and type(record["size"]) is int and record["size"] >= 0
                and isinstance(record["sha256"], str) and HEX.fullmatch(record["sha256"]),
                "Malformed checkpoint record")
        path = target / name
        require(path.stat().st_size == record["size"] and digest(path) == record["sha256"],
                "Checkpoint checksum mismatch: " + name)
    require(json.loads((target / "config/genesis.json").read_text()).get("chain_id") == CHAIN,
            "Checkpoint genesis chain mismatch")
    return files


def inspect_copy(source, target):
    files = verify(source)
    fresh_target(target, "hotx-inspect-", [source])
    for name, expected in files.items():
        require(copy_file(source / name, target / name) == expected,
                "Checkpoint changed during inspection copy")
    require(verify(source) == files, "Checkpoint changed during inspection copy")
    # No runtime seal, node key, validator key, signing state, or keyring.
    with (target / "INSPECTION-ONLY.txt").open("x") as stream:
        stream.write("Non-signing staging data inspection only. Do not start a validator here.\n")


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    sub = parser.add_subparsers(dest="mode", required=True)
    make = sub.add_parser("create")
    make.add_argument("release", type=Path)
    make.add_argument("home", type=Path)
    make.add_argument("target", type=Path)
    check = sub.add_parser("verify")
    check.add_argument("target", type=Path)
    clone = sub.add_parser("inspect-copy")
    clone.add_argument("source", type=Path)
    clone.add_argument("target", type=Path)
    args = parser.parse_args()
    try:
        if args.mode == "create":
            create(args.release, args.home, args.target)
            print("PASS cold data-only checkpoint (no signing material)")
        elif args.mode == "verify":
            print("PASS checkpoint integrity:", len(verify(args.target)), "files")
        else:
            inspect_copy(args.source, args.target)
            print("PASS isolated non-signing inspection copy")
        return 0
    except (OSError, ValueError, KeyError, TypeError, AttributeError) as exc:
        print("FAIL STAGING CHECKPOINT:", exc, file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
