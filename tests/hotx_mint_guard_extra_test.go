package keeper

import (
	"context"
	"strings"
	"testing"

	sdk "github.com/cosmos/cosmos-sdk/types"
)

// MintCoins must fail before accessing an SDK context, module account or store.
// The intentionally empty keeper detects accidental movement of the HOTX guard
// behind authorization/store access. These are negative-path unit tests,
// not a complete supply audit.
func TestHOTXMintGuardAdditionalInputs(t *testing.T) {
	k := BaseKeeper{}
	cases := []struct {
		name string
		module string
		coins sdk.Coins
	}{
		{"minimum_unit", "mint", sdk.NewCoins(sdk.NewInt64Coin("uhotx", 1))},
		{"full_policy_supply", "mint", sdk.NewCoins(sdk.NewInt64Coin("uhotx", 100_000_000_000_000))},
		{"maximum_int64", "mint", sdk.NewCoins(sdk.NewInt64Coin("uhotx", 9_223_372_036_854_775_807))},
		{"mixed_denominations", "mint", sdk.NewCoins(sdk.NewInt64Coin("stake", 1), sdk.NewInt64Coin("uhotx", 1))},
		{"distribution", "distribution", sdk.NewCoins(sdk.NewInt64Coin("uhotx", 1))},
		{"staking_bonded_pool", "bonded_tokens_pool", sdk.NewCoins(sdk.NewInt64Coin("uhotx", 1))},
		{"unknown_module", "hotx_unknown_fixture", sdk.NewCoins(sdk.NewInt64Coin("uhotx", 1))},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			err := k.MintCoins(context.Background(), tc.module, tc.coins)
			if err == nil || !strings.Contains(err.Error(), "HOTX: additional minting prohibited") {
				t.Fatalf("expected HOTX mint guard rejection, got %v", err)
			}
		})
	}
}
