package connectedlab

import (
	"bytes"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"

	"github.com/cosmos/cosmos-sdk/codec"
	codectypes "github.com/cosmos/cosmos-sdk/codec/types"
	cryptocodec "github.com/cosmos/cosmos-sdk/crypto/codec"
	"github.com/cosmos/cosmos-sdk/crypto/hd"
	"github.com/cosmos/cosmos-sdk/crypto/keyring"
	sdk "github.com/cosmos/cosmos-sdk/types"
	"github.com/cosmos/cosmos-sdk/types/tx"
	authtypes "github.com/cosmos/cosmos-sdk/x/auth/types"
	banktypes "github.com/cosmos/cosmos-sdk/x/bank/types"
	"github.com/cosmos/gogoproto/proto"
)

type transportFunc func(*http.Request)(*http.Response,error)
func(f transportFunc)RoundTrip(q *http.Request)(*http.Response,error){return f(q)}
type fixtureNode struct {
	t *testing.T
	sender string
	recipient string
	height uint64
	seq uint64
	balance int64
	chain string
	submits int
	unknown bool
	committed bool
	raw []byte
	hash string
	home string
}
func packet(v interface{}) *http.Response {
	b,_:=json.Marshal(map[string]interface{}{"jsonrpc":"2.0","result":v})
	return &http.Response{StatusCode:200,Header:make(http.Header),Body:io.NopCloser(bytes.NewReader(b))}
}
func (n *fixtureNode) round(q *http.Request)(*http.Response,error){
	if q.URL.Host!=host||q.URL.Scheme!="http"{n.t.Fatal("external RPC attempted")}
	switch q.URL.Path{
	case "/status":
		return packet(map[string]interface{}{"node_info":map[string]string{"network":n.chain},"sync_info":map[string]interface{}{"latest_block_height":strconv.FormatUint(n.height,10),"catching_up":false}}),nil
	case "/abci_query":
		param:=q.URL.Query()
		raw,err:=hex.DecodeString(strings.TrimPrefix(param.Get("data"),"0x"))
		if err!=nil{n.t.Fatal("invalid query data")}
		var msg proto.Message
		switch param.Get("path"){
		case "\"/cosmos.auth.v1beta1.Query/AccountInfo\"":
			var req authtypes.QueryAccountInfoRequest
			if proto.Unmarshal(raw,&req)!=nil||req.Address!=n.sender{n.t.Fatal("wrong account query")}
			msg=&authtypes.QueryAccountInfoResponse{Info:&authtypes.BaseAccount{Address:n.sender,AccountNumber:9,Sequence:n.seq}}
		case "\"/cosmos.bank.v1beta1.Query/Balance\"":
			var req banktypes.QueryBalanceRequest
			if proto.Unmarshal(raw,&req)!=nil||req.Address!=n.sender||req.Denom!="uhotx"{n.t.Fatal("wrong balance query")}
			coin:=sdk.NewInt64Coin("uhotx",n.balance)
			msg=&banktypes.QueryBalanceResponse{Balance:&coin}
		default:n.t.Fatal("unexpected query")
		}
		b,e:=proto.Marshal(msg);if e!=nil{n.t.Fatal(e)}
		return packet(map[string]interface{}{"response":map[string]interface{}{"code":0,"value":base64.StdEncoding.EncodeToString(b)}}),nil
	case "/":
		if q.Method!=http.MethodPost{n.t.Fatal("broadcast must be POST")}
		n.submits++
		if _,err:=os.Stat(filepath.Join(n.home,"pending-transfer.json"));err!=nil{n.t.Fatal("submission before durable pending record")}
		var p struct{Method string `json:"method"`;Params struct{Tx string `json:"tx"`} `json:"params"`}
		if json.NewDecoder(q.Body).Decode(&p)!=nil||p.Method!="broadcast_tx_sync"{n.t.Fatal("wrong broadcast method")}
		var e error
		n.raw,e=base64.StdEncoding.DecodeString(p.Params.Tx);if e!=nil{n.t.Fatal(e)}
		n.hash=digest(n.raw)
		var x tx.TxRaw
		var b tx.TxBody
		var a tx.AuthInfo
		if proto.Unmarshal(n.raw,&x)!=nil||proto.Unmarshal(x.BodyBytes,&b)!=nil||proto.Unmarshal(x.AuthInfoBytes,&a)!=nil{n.t.Fatal("bad signed tx")}
		var m banktypes.MsgSend
		if len(b.Messages)!=1||proto.Unmarshal(b.Messages[0].Value,&m)!=nil||m.FromAddress!=n.sender||m.ToAddress!=n.recipient||m.Amount.String()!="1000uhotx"||b.TimeoutHeight!=n.height+expiryWindow||len(a.SignerInfos)!=1||a.SignerInfos[0].Sequence!=n.seq||len(x.Signatures)!=1{n.t.Fatal("reviewed intent mismatch")}
		if n.unknown{return nil,errors.New("fixture transport lost after submission")}
		return packet(map[string]interface{}{"code":0,"hash":n.hash}),nil
	case "/tx":
		if q.URL.Query().Get("hash")!="0x"+n.hash||!n.committed{return nil,errors.New("fixture not committed")}
		return packet(map[string]interface{}{"hash":n.hash,"height":"112","tx":base64.StdEncoding.EncodeToString(n.raw),"tx_result":map[string]int{"code":0}}),nil
	default:n.t.Fatal("unknown RPC path")
	}
	return nil,errors.New("unexpected fixture path")
}
func setup(t *testing.T)(*Relay,*fixtureNode,keyring.Keyring){
	t.Helper()
	reg:=codectypes.NewInterfaceRegistry();cryptocodec.RegisterInterfaces(reg)
	kr:=keyring.NewInMemory(codec.NewProtoCodec(reg))
	key,_,err:=kr.NewMnemonic("hotx-app-test",keyring.English,sdk.FullFundraiserPath,keyring.DefaultBIP39Passphrase,hd.Secp256k1)
	if err!=nil{t.Fatal("fixture key")}
	a,err:=key.GetAddress();if err!=nil{t.Fatal("fixture address")}
	to:=sdk.AccAddress([]byte{1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20}).String()
	home:=t.TempDir()
	n:=&fixtureNode{t:t,sender:a.String(),recipient:to,height:100,chain:chain,balance:10000,home:home}
	r:=&Relay{home:home,client:&http.Client{Transport:transportFunc(n.round)}}
	return r,n,kr
}
func TestConnectedSettlementGate(t *testing.T){
	r,n,kr:=setup(t)
	in,err:=r.Prepare(n.sender,n.recipient,1000)
	if err!=nil||in.AccountNumber!=9||in.Sequence!=0||in.Expiry!=220{t.Fatal("prepare failed",err)}
	s,err:=r.Submit(kr,in)
	if err!=nil||s.State!="accepted"||n.submits!=1||len(s.Hash)!=64{t.Fatal("submit failed",err)}
	if _,err=r.Submit(kr,in);err==nil||n.submits!=1{t.Fatal("second broadcast permitted")}
	if _,err=r.Acknowledge();err==nil{t.Fatal("uncommitted transaction acknowledged")}
	n.committed=true
	got,err:=r.Acknowledge()
	if err!=nil||got.Hash!=s.Hash||got.Height!=112||got.Code!=0{t.Fatal("verified receipt unavailable",err)}
	if _,err=os.Stat(r.path());!os.IsNotExist(err){t.Fatal("settled journal not removed")}
}
func TestConnectedUncertainNoRetry(t *testing.T){
	r,n,kr:=setup(t);in,err:=r.Prepare(n.sender,n.recipient,1000);if err!=nil{t.Fatal(err)}
	n.unknown=true
	s,err:=r.Submit(kr,in)
	if err==nil||s.State!="unknown"||n.submits!=1{t.Fatal("uncertain submission not fenced")}
	p,e:=r.Pending();if e!=nil||p.Hash!=s.Hash{t.Fatal("pending hash lost")}
	if _,e=r.Submit(kr,in);e==nil||n.submits!=1{t.Fatal("uncertain transaction resent")}
	if _,e=r.Acknowledge();e==nil{t.Fatal("unknown outcome cleared")}
}
func TestConnectedPreflightGuards(t *testing.T){
	for _,name:=range []string{"wrong chain","changed sequence","expired","insufficient balance","foreign intent","wrong sender","over limit","self transfer"}{
		t.Run(name,func(t *testing.T){
			r,n,kr:=setup(t);in,err:=r.Prepare(n.sender,n.recipient,1000);if err!=nil{t.Fatal(err)}
			switch name{
			case "wrong chain":n.chain="other-chain"
			case "changed sequence":n.seq=1
			case "expired":n.height=in.Expiry
			case "insufficient balance":n.balance=999
			case "foreign intent":in.Chain="hotx-mainnet-1"
			case "wrong sender":in.Sender,n.sender=in.Recipient,in.Recipient;in.Recipient=sdk.AccAddress(make([]byte,20)).String()
			case "over limit":in.Amount=10001
			case "self transfer":in.Recipient=in.Sender
			}
			if _,err=r.Submit(kr,in);err==nil||n.submits!=0{t.Fatal("preflight failure broadcast")}
		})
	}
}
