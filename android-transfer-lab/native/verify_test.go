package main

import (
	"encoding/hex"
	"os"
	"strings"
	"testing"

	codectypes "github.com/cosmos/cosmos-sdk/codec/types"
	cryptocodec "github.com/cosmos/cosmos-sdk/crypto/codec"
	cryptotypes "github.com/cosmos/cosmos-sdk/crypto/types"
	sdk "github.com/cosmos/cosmos-sdk/types"
	"github.com/cosmos/cosmos-sdk/types/tx"
	"github.com/cosmos/cosmos-sdk/types/tx/signing"
	banktypes "github.com/cosmos/cosmos-sdk/x/bank/types"
	"github.com/cosmos/gogoproto/proto"
)

// Reconstruct the canonical direct sign document from the actual public APK
// instrumentation result. No key data or password leaves the emulator.
func TestVerifyAndroidSignedFixture(t *testing.T) {
	read:=func(name string) string {
		p:=os.Getenv(name)
		if p=="" {t.Fatal("fixture file unspecified")}
		b,err:=os.ReadFile(p)
		if err!=nil {t.Fatal("fixture file unavailable")}
		return strings.TrimSpace(string(b))
	}
	raw,err:=hex.DecodeString(read("HOTX_VERIFY_SIGNED_HEX"))
	if err!=nil {t.Fatal("invalid fixture bytes")}
	sender:=read("HOTX_VERIFY_SENDER")
	var x tx.TxRaw
	var body tx.TxBody
	var auth tx.AuthInfo
	if proto.Unmarshal(raw,&x)!=nil || proto.Unmarshal(x.BodyBytes,&body)!=nil || proto.Unmarshal(x.AuthInfoBytes,&auth)!=nil {
		t.Fatal("cannot decode signed fixture")
	}
	if len(x.Signatures)!=1 || len(body.Messages)!=1 || body.Messages[0].TypeUrl!="/cosmos.bank.v1beta1.MsgSend" ||
		body.TimeoutHeight!=100 || body.Memo!="" || len(body.ExtensionOptions)!=0 || len(body.NonCriticalExtensionOptions)!=0 ||
		len(auth.SignerInfos)!=1 || auth.Fee==nil || auth.Fee.GasLimit!=200000 || !auth.Fee.Amount.IsZero() || auth.Fee.Payer!="" || auth.Fee.Granter!="" {
		t.Fatal("unexpected signing authorization")
	}
	var msg banktypes.MsgSend
	if proto.Unmarshal(body.Messages[0].Value,&msg)!=nil || msg.FromAddress!=sender ||
		msg.ToAddress!="cosmos1qypqxpq9qcrsszg2pvxq6rs0zqg3yyc5lzv7xu" || msg.Amount.String()!="1000uhotx" {t.Fatal("signed intent mismatch")}
	signer:=auth.SignerInfos[0]
	if signer.Sequence!=2 || signer.ModeInfo==nil || signer.ModeInfo.GetSingle()==nil ||
		signer.ModeInfo.GetSingle().Mode!=signing.SignMode_SIGN_MODE_DIRECT {t.Fatal("signer metadata mismatch")}
	reg:=codectypes.NewInterfaceRegistry()
	cryptocodec.RegisterInterfaces(reg)
	var pub cryptotypes.PubKey
	if reg.UnpackAny(signer.PublicKey,&pub)!=nil || pub==nil || sdk.AccAddress(pub.Address()).String()!=sender {t.Fatal("signer address mismatch")}
	doc,err:=proto.Marshal(&tx.SignDoc{BodyBytes:x.BodyBytes,AuthInfoBytes:x.AuthInfoBytes,ChainId:"hotx-dev-1",AccountNumber:7})
	if err!=nil || !pub.VerifySignature(doc,x.Signatures[0]) {t.Fatal("APK transaction signature invalid")}
	t.Log("PASS actual Android APK signature and exact signed intent independently verified")
}
