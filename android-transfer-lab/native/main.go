// Disposable offline test key and restricted transfer helper.
package main

import (
	"bufio"
	"encoding/hex"
	"strconv"
	"github.com/cosmos/cosmos-sdk/hotx-signing-lab"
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
	if len(os.Args) < 3 || !((len(os.Args) == 3 && (os.Args[1] == "create" || os.Args[1] == "address")) || (len(os.Args) == 8 && os.Args[1] == "sign")) {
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
	if op != "create" && statErr != nil {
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
	if op == "sign" {
		stage = "sign-private-transfer"
		amount, e1 := strconv.ParseInt(os.Args[4], 10, 64)
		account, e2 := strconv.ParseUint(os.Args[5], 10, 64)
		sequence, e3 := strconv.ParseUint(os.Args[6], 10, 64)
		timeout, e4 := strconv.ParseUint(os.Args[7], 10, 64)
		if e1 != nil || e2 != nil || e3 != nil || e4 != nil { fail("invalid transfer metadata") }
		raw, err := signinglab.SignTransfer(kr, "hotx-dev-1", os.Args[3], amount, account, sequence, timeout)
		if err != nil { fail("test transfer signing rejected") }
		fmt.Println(hex.EncodeToString(raw))
		return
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
