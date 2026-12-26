// Package recoverylab is an isolated disposable-wallet recovery experiment.
// It is not wired into the phone APK, and must never be used with real assets.
// The caller must serialize operations and use a fresh, private destination keyring.
package recoverylab

import (
	"bytes"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"

	"github.com/cosmos/cosmos-sdk/crypto"
	"github.com/cosmos/cosmos-sdk/crypto/keyring"
	sdk "github.com/cosmos/cosmos-sdk/types"
)

const (
	chainID = "hotx-dev-1"
	walletName = "hotx-app-test"
	format = "hotx-test-recovery-v1"
	maxBundle = 8192
)

type Bundle struct {
	Format string `json:"format"`
	Chain string `json:"chain"`
	Address string `json:"address"`
	Armor string `json:"encrypted_private_key"`
}

var errRejected = errors.New("test recovery rejected")

func validAddress(address string) bool {
	a, err := sdk.AccAddressFromBech32(address)
	return err == nil && len(a) == 20 && a.String() == address
}

// A length floor is not an entropy guarantee. A separate high-entropy backup
// password is mandatory at the eventual UI boundary.
func validPassword(password string) bool {
	return len(password) >= 16 && len(password) <= 128
}

// validateArmor accepts only the pinned SDK's current Argon2/AEAD format,
// not its legacy bcrypt armor, and limits all inputs before decryption.
func validateArmor(armor string) bool {
	if len(armor) == 0 || len(armor) > 4096 { return false }
	t, h, enc, err := crypto.DecodeArmor(armor)
	if err != nil || t != "TENDERMINT PRIVATE KEY" || h["kdf"] != "argon2" ||
		h["type"] != "secp256k1" || len(h) != 3 || len(enc) < 16 || len(enc) > 512 {
		return false
	}
	salt, err := hex.DecodeString(h["salt"])
	return err == nil && len(salt) == 16
}

// Create emits only SDK-encrypted armor with public identification metadata.
// It does not reveal a mnemonic or cleartext private key to the caller.
func Create(kr keyring.Keyring, expected, backupPassword string) (out []byte, err error) {
	defer func() { if recover() != nil { out = nil; err = errRejected } }()
	if !validAddress(expected) || !validPassword(backupPassword) { return nil, errRejected }
	k, e := kr.Key(walletName)
	if e != nil || k == nil { return nil, errRejected }
	addr, e := k.GetAddress()
	if e != nil || addr.String() != expected { return nil, errRejected }
	armor, e := kr.ExportPrivKeyArmor(walletName, backupPassword)
	if e != nil || !validateArmor(armor) { return nil, errRejected }
	out, e = json.Marshal(Bundle{Format:format, Chain:chainID, Address:expected, Armor:armor})
	if e != nil || len(out) > maxBundle { return nil, errRejected }
	return out, nil
}

func parse(blob []byte, expected string) (Bundle, error) {
	var b Bundle
	if len(blob)==0 || len(blob)>maxBundle || !validAddress(expected) { return b, errRejected }
	d:=json.NewDecoder(bytes.NewReader(blob))
	d.DisallowUnknownFields()
	if d.Decode(&b)!=nil || d.Decode(new(interface{}))!=io.EOF ||
		b.Format!=format || b.Chain!=chainID || b.Address!=expected || !validateArmor(b.Armor) {
		return Bundle{}, errRejected
	}
	return b,nil
}

// Restore refuses a populated destination, validates the independent expected
// public address from decrypted key material before importing, and checks the
// destination's recovered address afterward. No network access is involved.
// The chain field is a lab scope label, not a cryptographic chain binding.
func Restore(kr keyring.Keyring, blob []byte, expected, backupPassword string) (address string, err error) {
	defer func() { if recover() != nil { address = ""; err = errRejected } }()
	if !validPassword(backupPassword) { return "",errRejected }
	b,e:=parse(blob,expected)
	if e!=nil {return "",errRejected}
	keys,e:=kr.List()
	if e!=nil || len(keys)!=0 {return "",errRejected}
	priv,algo,e:=crypto.UnarmorDecryptPrivKey(b.Armor,backupPassword)
	if e!=nil || priv==nil || algo!="secp256k1" || priv.Type()!="secp256k1" ||
		sdk.AccAddress(priv.PubKey().Address()).String()!=expected {return "",errRejected}
	if kr.ImportPrivKey(walletName,b.Armor,backupPassword)!=nil {return "",errRejected}
	record,e:=kr.Key(walletName)
	if e!=nil || record==nil {return "",errRejected}
	a,e:=record.GetAddress()
	if e!=nil || a.String()!=expected {return "",errRejected}
	return expected,nil
}
