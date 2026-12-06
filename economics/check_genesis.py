import json
import sys
from pathlib import Path
from validate_policy import validate

def check(genesis, addresses, policy):
    validate(policy)
    def require(ok, msg):
        if not ok:
            raise ValueError(msg)
    require(set(addresses)==set(policy["allocations"]), "allocation address categories")
    require(len(set(addresses.values()))==len(addresses), "duplicate allocation addresses")
    bank=genesis["app_state"]["bank"]
    expected={addresses[k]:int(v) for k,v in policy["allocations"].items()}
    actual={}
    for entry in bank["balances"]:
        addr=entry["address"]
        require(addr not in actual, "duplicate balance address")
        coins=entry["coins"]
        require(len(coins)==1 and coins[0]["denom"]=="uhotx", "unexpected denomination")
        actual[addr]=int(coins[0]["amount"])
    require(actual==expected, "genesis balances differ from allocation policy")
    require(bank["supply"]==[{"denom":"uhotx","amount":policy["max_supply_base"]}], "bank supply mismatch")
    require(genesis["chain_id"]==policy["chain_id"], "chain id mismatch")
    require(genesis["app_state"]["staking"]["params"]["bond_denom"]=="uhotx", "staking denomination")
    print("PASS genesis allocation and bank supply")

if __name__=="__main__":
    genesis, addresses = [json.loads(Path(p).read_text()) for p in sys.argv[1:]]
    policy=json.loads(Path(__file__).with_name("genesis-policy.json").read_text())
    check(genesis,addresses,policy)
