"""Restrict a fresh disposable staging node's generated TOML listeners."""
import argparse
import json
import re
import tomllib
from pathlib import Path

RPC_PORT = 27657
P2P_PORT = 27656

COMET = {
    ("rpc", "laddr"): f"tcp://127.0.0.1:{RPC_PORT}",
    ("rpc", "unsafe"): False,
    ("rpc", "cors_allowed_origins"): [],
    ("p2p", "laddr"): f"tcp://127.0.0.1:{P2P_PORT}",
    ("p2p", "external_address"): "",
    ("p2p", "seeds"): "",
    ("p2p", "persistent_peers"): "",
    ("p2p", "pex"): False,
    ("instrumentation", "prometheus"): False,
}
OPTIONAL_COMET = {("rpc", "pprof_laddr"): "", ("statesync", "enable"): False}
APP = {("", "minimum-gas-prices"): "0uhotx", ("api", "enable"): False, ("grpc", "enable"): False}
OPTIONAL_APP = {("grpc-web", "enable"): False, ("telemetry", "enabled"): False}


def restrict(raw, required, optional):
    original = tomllib.loads(raw)
    edits = dict(required)
    for (section, key), value in optional.items():
        group = original if not section else original.get(section)
        if isinstance(group, dict) and key in group:
            edits[(section, key)] = value
    found = set()
    current = ""
    result = []
    for line in raw.splitlines():
        section = re.fullmatch(r"\s*\[([^\[\]]+)\]\s*(?:#.*)?", line)
        if section:
            current = section[1]
        key = re.match(r"\s*([A-Za-z0-9_-]+)\s*=", line)
        if key and (current, key[1]) in edits:
            item = (current, key[1])
            if item in found:
                raise ValueError(f"Duplicate staging setting: {item}")
            found.add(item)
            line = f"{key[1]} = {json.dumps(edits[item])}"
        result.append(line)
    if found != set(edits):
        raise ValueError(f"Unexpected config template; missing {set(edits)-found}")
    output = "\n".join(result) + "\n"
    validated = tomllib.loads(output)
    for (section, key), expected in edits.items():
        actual = (validated if not section else validated[section])[key]
        if type(actual) is not type(expected) or actual != expected:
            raise ValueError(f"Staging config validation failed: {section}.{key}")
    return output


def configure(home):
    config = Path(home) / "config"
    genesis = json.loads((config / "genesis.json").read_text())
    if genesis.get("chain_id") != "hotx-staging-01":
        raise ValueError("Refusing to change any non-staging node")
    data = Path(home) / "data"
    state = json.loads((data / "priv_validator_state.json").read_text())
    if str(state.get("height")) != "0":
        raise ValueError("Refusing to alter a previously started validator")
    files = [(config / "config.toml", COMET, OPTIONAL_COMET),
             (config / "app.toml", APP, OPTIONAL_APP)]
    updated = [(path, restrict(path.read_text(), required, optional))
               for path, required, optional in files]
    for path, content in updated:
        path.write_text(content)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("home", type=Path)
    args = parser.parse_args()
    configure(args.home)
    print("PASS fresh private staging listener configuration")
