package recoverylab

import (
	"bytes"
	"encoding/json"
	"strings"
	"testing"

	"github.com/cosmos/cosmos-sdk/codec"
	codectypes "github.com/cosmos/cosmos-sdk/codec/types"
	"github.com/cosmos/cosmos-sdk/crypto"
	cryptocodec "github.com/cosmos/cosmos-sdk/crypto/codec"
	"github.com/cosmos/cosmos-sdk/crypto/hd"
	"github.com/cosmos/cosmos-sdk/crypto/keyring"
	sdk "github.com/cosmos/cosmos-sdk/types"
	txsigning "github.com/cosmos/cosmos-sdk/types/tx/signing"
)

const backupPassword = "CI-only-backup-phrase-2026-not-real"
const localPassword = "CI-only-destination-password-2026"

func cdc() codec.Codec {
	r:=codectypes.NewInterfaceRegistry()
	cryptocodec.RegisterInterfaces(r)
	return codec.NewProtoCodec(r)
}
func inMemory() keyring.Keyring { return keyring.NewInMemory(cdc()) }
func fileRing(t *testing.T, home string) keyring.Keyring {
	t.Helper()
	kr,e:=keyring.New("hotx-test-recovery",keyring.BackendFile,home,strings.NewReader(strings.Repeat(localPassword+"\n",16)),cdc())
	if e!=nil {t.Fatal("fixture keyring unavailable")}
	return kr
}
func fresh(t *testing.T, kr keyring.Keyring)(string,string) {
	t.Helper()
	k,m,e:=kr.NewMnemonic(walletName,keyring.English,sdk.FullFundraiserPath,keyring.DefaultBIP39Passphrase,hd.Secp256k1)
	if e!=nil {t.Fatal("fixture generation failed")}
	a,e:=k.GetAddress()
	if e!=nil {t.Fatal("fixture address unavailable")}
	return a.String(),m
}
func empty(t *testing.T,kr keyring.Keyring) {
	t.Helper()
	keys,e:=kr.List()
	if e!=nil||len(keys)!=0 {t.Fatal("rejected restore mutated destination")}
}
func TestEncryptedRecoveryAndReopen(t *testing.T) {
	src:=inMemory()
	a,m:=fresh(t,src)
	blob,e:=Create(src,a,backupPassword)
	if e!=nil {t.Fatal("fixture export rejected")}
	other,e:=Create(src,a,backupPassword)
	if e!=nil||bytes.Equal(blob,other) {t.Fatal("fresh encrypted export required")}
	if bytes.Contains(blob,[]byte(m))||bytes.Contains(blob,[]byte(backupPassword)) {t.Fatal("plaintext secret exposed")}
	home:=t.TempDir()
	dst:=fileRing(t,home)
	got,e:=Restore(dst,blob,a,backupPassword)
	if e!=nil||got!=a {t.Fatal("recovery failed")}
	// Reopen the encrypted file keyring independently and prove actual signing.
	opened:=fileRing(t,home)
	rec,e:=opened.Key(walletName)
	if e!=nil {t.Fatal("restored file key unavailable")}
	addr,e:=rec.GetAddress()
	if e!=nil||addr.String()!=a {t.Fatal("restored address mismatch")}
	msg:=[]byte("HOTX disposable recovery proof")
	sig,pub,e:=opened.Sign(walletName,msg,txsigning.SignMode_SIGN_MODE_DIRECT)
	if e!=nil||pub==nil||!pub.VerifySignature(msg,sig)||sdk.AccAddress(pub.Address()).String()!=a {t.Fatal("recovered key cannot sign")}
	source,e:=src.Key(walletName)
	if e!=nil {t.Fatal("source unavailable")}
	sourcePub,e:=source.GetPubKey()
	if e!=nil||!sourcePub.VerifySignature(msg,sig) {t.Fatal("source and recovered key differ")}
	if _,e=Restore(opened,blob,a,backupPassword);e==nil {t.Fatal("overwrite permitted")}
	t.Log("PASS encrypted recovery, reopened file keyring, identity and signing, no overwrite")
}

func TestRecoveryRejectsInvalidInputs(t *testing.T) {
	src:=inMemory()
	a,_:=fresh(t,src)
	b,e:=Create(src,a,backupPassword)
	if e!=nil {t.Fatal("fixture export rejected")}
	other:=sdk.AccAddress(make([]byte,20)).String()
	if _,e=Create(src,other,backupPassword);e==nil {t.Fatal("wrong export identity accepted")}
	if _,e=Create(src,a,"short");e==nil {t.Fatal("short backup password accepted")}
	var bundle Bundle
	if json.Unmarshal(b,&bundle)!=nil {t.Fatal("invalid fixture")}
	tp,headers,enc,e:=crypto.DecodeArmor(bundle.Armor)
	if e!=nil||len(enc)==0 {t.Fatal("invalid fixture armor")}
	enc[0]^=1
	tampered:=bundle
	tampered.Armor=crypto.EncodeArmor(tp,headers,enc)
	tamperedJSON,_:=json.Marshal(tampered)
	changed:=bundle
	changed.Address=other
	changedJSON,_:=json.Marshal(changed)
	wrongChain:=bundle
	wrongChain.Chain="hotx-mainnet-1"
	wrongChainJSON,_:=json.Marshal(wrongChain)
	badKDF:=bundle
	headers["kdf"]="bcrypt"
	badKDF.Armor=crypto.EncodeArmor(tp,headers,enc)
	badKDFJSON,_:=json.Marshal(badKDF)
	for _,tc:=range []struct{name string; data []byte; address,password string}{
		{"wrong password",b,a,"CI-only-invalid-backup-password"},
		{"wrong expected address",b,other,backupPassword},
		{"tampered ciphertext",tamperedJSON,a,backupPassword},
		{"changed public address",changedJSON,other,backupPassword},
		{"wrong chain label",wrongChainJSON,a,backupPassword},
		{"legacy KDF blocked",badKDFJSON,a,backupPassword},
		{"trailing JSON",append(append([]byte{},b...),[]byte("{}")...),a,backupPassword},
		{"oversize",make([]byte,maxBundle+1),a,backupPassword},
	}{
		t.Run(tc.name,func(t *testing.T){
			dst:=inMemory()
			if _,e:=Restore(dst,tc.data,tc.address,tc.password);e==nil {t.Fatal("invalid recovery accepted")}
			empty(t,dst)
		})
	}
	dst:=inMemory()
	existing,_:=fresh(t,dst)
	if _,e=Restore(dst,b,a,backupPassword);e==nil {t.Fatal("populated destination accepted")}
	k,e:=dst.Key(walletName);if e!=nil{t.Fatal("existing key lost")}
	x,e:=k.GetAddress();if e!=nil||x.String()!=existing{t.Fatal("existing key changed")}
	t.Log("PASS wrong password, tamper, identity, scope, format and populated-destination guards")
}
