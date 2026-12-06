import json
import re
from pathlib import Path

EXPECTED = {
    "community_rewards": 30_000_000,
    "liquidity": 20_000_000,
    "treasury": 20_000_000,
    "founders": 15_000_000,
    "development": 10_000_000,
    "partnerships": 5_000_000,
}

def validate(p):
    def require(condition, message):
        if not condition:
            raise ValueError(message)
    require(p["denom"] == "uhotx" and p["decimals"] == 6, "denomination")
    require(p["minting"] is False, "mint policy")
    require(p["founder_vesting"] == {"months":48,"cliff_months":12}, "vesting")
    require(p["max_supply_base"] == "100000000000000", "cap")
    require(set(p["allocations"]) == set(EXPECTED), "allocation categories")
    for name, amount in p["allocations"].items():
        require(isinstance(amount,str) and re.fullmatch(r"[1-9][0-9]*",amount), "amount format")
        require(int(amount) == EXPECTED[name]*10**6, "allocation: "+name)
    require(sum(map(int,p["allocations"].values())) == int(p["max_supply_base"]), "total")

if __name__ == "__main__":
    validate(json.loads(Path(__file__).with_name("genesis-policy.json").read_text()))
    print("PASS strict allocation policy")
