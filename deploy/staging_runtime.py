#!/usr/bin/env python3
"""Seal and launch only the qualified, operator-owned disposable staging node."""
import argparse
import fcntl
import hashlib
import json
import os
from pathlib import Path
import platform
import stat
import subprocess
import sys
import tomllib

from staging_loopback import APP, COMET, OPTIONAL_APP, OPTIONAL_COMET

BINARY_SHA = "85cdb9873a27e5dedad3f2878ae091755b34733a5de8d2e2f979b24641073868"
CHAIN = "hotx-staging-01"
SEALED = ("config/genesis.json", "config/config.toml", "config/app.toml",
          "config/priv_validator_key.json", "config/node_key.json")
MARKER = ".hotx-private-staging-seal.json"
LOCK = ".hotx-runtime.lock"
ENV = {"PATH": "/usr/bin:/bin", "HOME": str(Path.home()), "LANG": "C.UTF-8"}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def private_dir(path):
    require(path.is_absolute() and path.resolve() == path and path.is_dir(),
            "Expected a canonical existing directory")
    info = path.stat()
    require(info.st_uid == os.geteuid() and info.st_mode & 0o077 == 0,
            "Expected an operator-owned private directory")


def owned_file(path):
    info = path.lstat()
    require(stat.S_ISREG(info.st_mode) and info.st_uid == os.geteuid()
            and info.st_nlink == 1, "Expected operator-owned regular file: " + path.name)
    require(not info.st_mode & 0o022, "Group/world-writable file refused: " + path.name)
    return path


def sha(path):
    with owned_file(path).open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def enforce_settings(path, mandatory, optional):
    actual = tomllib.loads(owned_file(path).read_text())
    for (section, name), expected in mandatory.items():
        value = (actual if not section else actual.get(section, {})).get(name)
        require(type(value) is type(expected) and value == expected,
                f"Unsafe or missing setting {section}.{name}")
    for (section, name), expected in optional.items():
        group = actual if not section else actual.get(section, {})
        if name in group:
            value = group[name]
            require(type(value) is type(expected) and value == expected,
                    f"Unsafe optional setting {section}.{name}")


def snapshot(release, home):
    require(platform.system() == "Linux" and platform.machine() == "x86_64"
            and not Path("/system/bin").exists() and os.geteuid() != 0,
            "Non-root Linux x86_64 host required; not Android")
    private_dir(release)
    private_dir(home)
    require(home.name == CHAIN, "Unexpected staging home name")
    for directory in ("config", "data"):
        private_dir(home / directory)
    require(sha(release / "hotxd") == BINARY_SHA and os.access(release / "hotxd", os.X_OK),
            "Unqualified executable")
    genesis = json.loads(owned_file(home / SEALED[0]).read_text())
    require(genesis.get("chain_id") == CHAIN, "Unexpected chain ID")
    enforce_settings(home / "config/config.toml", COMET, OPTIONAL_COMET)
    enforce_settings(home / "config/app.toml", APP, OPTIONAL_APP)
    state = json.loads(owned_file(home / "data/priv_validator_state.json").read_text())
    height = str(state.get("height", ""))
    require(height.isascii() and height.isdigit(), "Malformed validator height")
    return {"schema": 1, "chain": CHAIN, "binary_sha256": BINARY_SHA,
            "files": {name: sha(home / name) for name in SEALED}}, int(height)


def seal(release, home):
    manifest, height = snapshot(release, home)
    require(height == 0, "Only a never-started validator can be sealed")
    # Do not overwrite an existing seal or follow symlinks.
    with (home / MARKER).open("x") as stream:
        json.dump(manifest, stream, sort_keys=True)
        stream.write("\n")
    print("PASS fresh staging configuration and genesis sealed")


def check_ports():
    output = subprocess.check_output(["ss", "-H", "-ltn"], text=True, env=ENV)
    for line in output.splitlines():
        fields = line.split()
        if len(fields) >= 4:
            require(fields[3].rsplit(":", 1)[-1] not in {"27656", "27657"},
                    "Staging port already listening")


def run(release, home):
    # Directory and config verification before creating any lock.
    manifest, _ = snapshot(release, home)
    require(json.loads(owned_file(home / MARKER).read_text()) == manifest,
            "Staging seal mismatch; preserve home for diagnosis")
    fd = os.open(home / LOCK, os.O_CREAT | os.O_NOFOLLOW | os.O_RDWR, 0o600)
    try:
        info = os.fstat(fd)
        require(stat.S_ISREG(info.st_mode) and info.st_uid == os.geteuid()
                and info.st_nlink == 1 and info.st_mode & 0o077 == 0, "Unsafe lock file")
        try:
            fcntl.flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError as exc:
            raise ValueError("Staging runtime already holds the lock") from exc
        # Recheck after acquiring the lock. No writes to genesis, keys or state.
        current, _ = snapshot(release, home)
        require(current == manifest, "Staging files changed during preflight")
        check_ports()
        os.set_inheritable(fd, True)
        binary = str(release / "hotxd")
        print("PASS sealed private staging preflight; starting foreground runtime", flush=True)
        os.execve(binary, [binary, "start", "--home", str(home),
                           "--minimum-gas-prices", "0uhotx",
                           "--rpc.laddr", "tcp://127.0.0.1:27657",
                           "--p2p.laddr", "tcp://127.0.0.1:27656"], ENV)
    finally:
        os.close(fd)


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("operation", choices=("seal", "start"))
    parser.add_argument("release", type=Path)
    parser.add_argument("home", type=Path)
    args = parser.parse_args()
    try:
        (seal if args.operation == "seal" else run)(args.release, args.home)
    except (OSError, ValueError, subprocess.SubprocessError) as exc:
        print("FAIL PRIVATE STAGING RUNTIME:", exc, file=sys.stderr)
        return 78
    return 0


if __name__ == "__main__":
    sys.exit(main())
