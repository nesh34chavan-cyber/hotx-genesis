package signinglab

import (
	"bytes"
	"bufio"
	"strings"
	"testing"

	"github.com/cosmos/cosmos-sdk/codec"
	codectypes "github.com/cosmos/cosmos-sdk/codec/types"
	cryptocodec "github.com/cosmos/cosmos-sdk/crypto/codec"
	"github.com/cosmos/cosmos-sdk/crypto/hd"
	"github.com/cosmos/cosmos-sdk/crypto/keyring"
	sdk "github.com/cosmos/cosmos-sdk/types"
	"github.com/cosmos/cosmos-sdk/types/tx"
	"github.com/cosmos/cosmos-sdk/types/tx/signing"
	banktypes "github.com/cosmos/cosmos-sdk/x/bank/types"
	"github.com/cosmos/gogoproto/proto"
)

func fixture(t *testing.T, kr keyring.Keyring, name string) *keyring.Record {
	t.Helper()
	r, _, err := kr.NewMnemonic(name, keyring.English, sdk.FullFundraiserPath, keyring.DefaultBIP39Passphrase, hd.Secp256k1)
	if err != nil { t.Fatal("fixture key creation failed") }
	return r
}
func codecFixture() *codec.ProtoCodec {
	reg := codectypes.NewInterfaceRegistry()
	cryptocodec.RegisterInterfaces(reg)
	return codec.NewProtoCodec(reg)
}
func addr(t *testing.T, r *keyring.Record) string {
	t.Helper()
	a, err := r.GetAddress()
	if err != nil { t.Fatal("fixture address unavailable") }
	return a.String()
}
func marshal(t *testing.T, v proto.Message) []byte {
	t.Helper()
	b, err := proto.Marshal(v)
	if err != nil { t.Fatal("fixture serialization failed") }
	return b
}
func unmarshal(t *testing.T, b []byte, v proto.Message) {
	t.Helper()
	if err := proto.Unmarshal(b,v); err != nil { t.Fatal("fixture decoding failed") }
}
func TestDirectSignAndTamper(t *testing.T) {
	kr := keyring.NewInMemory(codecFixture())
	sender := fixture(t, kr, walletName)
	recipient := addr(t, fixture(t, kr, "fixture-recipient"))
	raw, err := SignTransfer(kr, chainID, recipient, 1000, 7, 2, 100)
	if err != nil { t.Fatal(err) }
	var x tx.TxRaw
	unmarshal(t, raw, &x)
	var b tx.TxBody
	var a tx.AuthInfo
	unmarshal(t,x.BodyBytes,&b)
	unmarshal(t,x.AuthInfoBytes,&a)
	if len(b.Messages)!=1 || b.Messages[0].TypeUrl!="/cosmos.bank.v1beta1.MsgSend" ||
		b.TimeoutHeight!=100 || b.Memo!="" || len(b.ExtensionOptions)!=0 || len(b.NonCriticalExtensionOptions)!=0 {
		t.Fatal("unexpected body")
	}
	var msg banktypes.MsgSend
	unmarshal(t,b.Messages[0].Value,&msg)
	if msg.FromAddress!=addr(t,sender) || msg.ToAddress!=recipient || msg.Amount.String()!="1000uhotx" { t.Fatal("unexpected transfer") }
	if len(a.SignerInfos)!=1 || a.SignerInfos[0].Sequence!=2 ||
		a.SignerInfos[0].ModeInfo.GetSingle().Mode!=signing.SignMode_SIGN_MODE_DIRECT ||
		a.Fee.GasLimit!=200000 || !a.Fee.Amount.IsZero() || a.Fee.Payer!="" || a.Fee.Granter!="" || len(x.Signatures)!=1 {
		t.Fatal("unexpected signer authorization")
	}
	pub, err := sender.GetPubKey()
	if err != nil { t.Fatal("fixture public key unavailable") }
	packed, err := codectypes.NewAnyWithValue(pub)
	actualKey := a.SignerInfos[0].PublicKey
	// Compare serialized fields, not Any's in-memory cached unpacked interface.
	if err != nil || actualKey == nil || packed.TypeUrl != actualKey.TypeUrl || !bytes.Equal(packed.Value, actualKey.Value) {
		t.Fatal("unexpected signer public key wire encoding")
	}
	doc := tx.SignDoc{BodyBytes:x.BodyBytes,AuthInfoBytes:x.AuthInfoBytes,ChainId:chainID,AccountNumber:7}
	if !pub.VerifySignature(marshal(t,&doc),x.Signatures[0]) { t.Fatal("signature invalid") }
	t.Run("amount tampering",func(t *testing.T){
		m := msg; m.Amount=sdk.NewCoins(sdk.NewInt64Coin(denom,1001))
		edited := b; any,err := codectypes.NewAnyWithValue(&m)
		if err!=nil {t.Fatal("message encoding failed")}
		edited.Messages=[]*codectypes.Any{any}
		d := doc; d.BodyBytes=marshal(t,&edited)
		if pub.VerifySignature(marshal(t,&d),x.Signatures[0]) { t.Fatal("modified quantity accepted") }
	})
	t.Run("chain tampering",func(t *testing.T){
		d:=doc;d.ChainId="other-chain"
		if pub.VerifySignature(marshal(t,&d),x.Signatures[0]) { t.Fatal("modified chain accepted") }
	})
	t.Run("account tampering",func(t *testing.T){
		d:=doc;d.AccountNumber++
		if pub.VerifySignature(marshal(t,&d),x.Signatures[0]) {t.Fatal("modified account accepted")}
	})
	t.Run("sequence tampering",func(t *testing.T){
		edited:=a; signer:=*a.SignerInfos[0];signer.Sequence++
		edited.SignerInfos=[]*tx.SignerInfo{&signer}
		d:=doc;d.AuthInfoBytes=marshal(t,&edited)
		if pub.VerifySignature(marshal(t,&d),x.Signatures[0]) {t.Fatal("modified sequence accepted")}
	})
}
func TestRestrictedInput(t *testing.T) {
	kr:=keyring.NewInMemory(codecFixture())
	from:=addr(t,fixture(t,kr,walletName))
	to:=addr(t,fixture(t,kr,"fixture-recipient"))
	for _,c:=range []struct{name,chain,to string;amount int64;timeout uint64}{
		{"foreign chain","hotx-mainnet-1",to,1,100},
		{"zero amount",chainID,to,0,100},
		{"negative amount",chainID,to,-1,100},
		{"amount limit",chainID,to,10001,100},
		{"self transfer",chainID,from,1,100},
		{"bad address",chainID,"cosmos1invalid",1,100},
		{"no expiry",chainID,to,1,0},
	}{
		t.Run(c.name,func(t *testing.T){
			if raw,err:=SignTransfer(kr,c.chain,c.to,c.amount,0,0,c.timeout);err==nil||len(raw)!=0{t.Fatal("invalid transfer signed")}
		})
	}
}
func TestEncryptedFileKey(t *testing.T) {
	cdc:=codecFixture()
	home:=t.TempDir()
	open:=func(pw string) keyring.Keyring{
		kr,err:=keyring.New("hotx-wallet-lab",keyring.BackendFile,home,bufio.NewReader(strings.NewReader(strings.Repeat(pw+"\n",12))),cdc)
		if err!=nil {t.Fatal("fixture keyring open failed")}
		return kr
	}
	p:="HotxDisposableFixture2026"
	sender:=fixture(t,open(p),walletName)
	to:=addr(t,fixture(t,keyring.NewInMemory(cdc),"fixture-recipient"))
	if raw,err:=SignTransfer(open("WrongFixturePassword"),chainID,to,1,0,0,100);err==nil||len(raw)!=0 {t.Fatal("incorrect password signed a transfer")}
	raw,err:=SignTransfer(open(p),chainID,to,1,0,0,100)
	if err!=nil {t.Fatal(err)}
	var x tx.TxRaw;unmarshal(t,raw,&x)
	pub,err:=sender.GetPubKey()
	if err!=nil || len(x.Signatures)!=1 || !pub.VerifySignature(marshal(t,&tx.SignDoc{BodyBytes:x.BodyBytes,AuthInfoBytes:x.AuthInfoBytes,ChainId:chainID}),x.Signatures[0]) {t.Fatal("reopened key signature invalid")}
}
