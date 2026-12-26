// The only native operations exported by the offline lab are creating a
// disposable encrypted key and reading its public address. Network and signing
// operations are deliberately absent. Build against Cosmos SDK v0.50.13.
package main

import (
	"bufio"
	"fmt"
	"os"
	"path/filepath"
	"runtime"
	"strings"

	"github.com/cosmos/cosmos-sdk/codec"
	codectypes "github.com/cosmos/cosmos-sdk/codec/types"
	cryptocodec "github.com/cosmos/cosmos-sdk/crypto/codec"
	"github.com/cosmos/cosmos-sdk/crypto/hd"
	"github.com/cosmos/cosmos-sdk/crypto/keyring"
	sdk "github.com/cosmos/cosmos-sdk/types"
)

const walletName = "hotx-app-test"

func main() {
	stage := "validate"
	defer func() {
		if recover() != nil {
			// Never include panic values, secret-bearing arguments, stack contents or raw key data.
			fmt.Fprintln(os.Stderr, "panic in offline key engine at stage", stage)
			var pcs [32]uintptr
			n := runtime.Callers(2, pcs[:])
			frames := runtime.CallersFrames(pcs[:n])
			for {
				frame, more := frames.Next()
				if strings.HasPrefix(frame.Function, "github.com/cosmos/cosmos-sdk/") ||
					strings.HasPrefix(frame.Function, "github.com/99designs/keyring") {
					fmt.Fprintln(os.Stderr, "native frame:", frame.Function)
				}
				if !more { break }
			}
			os.Exit(2)
		}
	}()
	if len(os.Args) != 3 || (os.Args[1] != "create" && os.Args[1] != "address") {
		fail("invalid operation")
	}
	op, home := os.Args[1], os.Args[2]
	if !filepath.IsAbs(home) {
		fail("invalid wallet directory")
	}
	info, err := os.Stat(home)
	if err != nil || !info.IsDir() {
		fail("wallet directory unavailable")
	}
	keyringDir := filepath.Join(home, "keyring-file")
	_, statErr := os.Stat(keyringDir)
	if op == "create" && !os.IsNotExist(statErr) {
		fail("keyring already exists")
	}
	if op == "address" && statErr != nil {
		fail("keyring unavailable")
	}
	stage = "codec"
	registry := codectypes.NewInterfaceRegistry()
	cryptocodec.RegisterInterfaces(registry)
	cdc := codec.NewProtoCodec(registry)
	stage = "open-keyring"
	kr, err := keyring.New("hotx-wallet-lab", keyring.BackendFile, home, bufio.NewReader(os.Stdin), cdc)
	if err != nil {
		fail("keyring open rejected")
	}
	var record *keyring.Record
	if op == "create" {
		stage = "new-mnemonic"
		// The SDK generates entropy and stores the encrypted key. The recovery phrase is discarded.
		record, _, err = kr.NewMnemonic(walletName, keyring.English, sdk.FullFundraiserPath, keyring.DefaultBIP39Passphrase, hd.Secp256k1)
	} else {
		stage = "read-key"
		record, err = kr.Key(walletName)
	}
	if err != nil || record == nil {
		fail("keyring operation rejected")
	}
	stage = "public-address"
	address, err := record.GetAddress()
	if err != nil {
		fail("public address unavailable")
	}
	fmt.Println(address.String())
}

func fail(reason string) {
	// All reason strings are fixed, never raw error text.
	fmt.Fprintln(os.Stderr, reason)
	os.Exit(1)
}
