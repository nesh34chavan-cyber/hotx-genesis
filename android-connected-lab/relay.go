// Package connectedlab implements a one-shot local private-testnet relay.
// It deliberately has no public RPC setting, retry loop, key export or mainnet mode.
package connectedlab

import (
	"bytes"
	"context"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/url"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"

	"github.com/cosmos/cosmos-sdk/crypto/keyring"
	signinglab "github.com/cosmos/cosmos-sdk/hotx-signing-lab"
	sdk "github.com/cosmos/cosmos-sdk/types"
	authtypes "github.com/cosmos/cosmos-sdk/x/auth/types"
	banktypes "github.com/cosmos/cosmos-sdk/x/bank/types"
	"github.com/cosmos/gogoproto/proto"
)

const chain = "hotx-dev-1"
const host = "127.0.0.1:26657"
const expiryWindow = uint64(120)
const maxReply = 1 << 20

type Intent struct {
	Chain string `json:"chain"`
	Sender string `json:"sender"`
	Recipient string `json:"recipient"`
	Amount int64 `json:"amount"`
	AccountNumber uint64 `json:"account_number,string"`
	Sequence uint64 `json:"sequence,string"`
	Expiry uint64 `json:"expiry,string"`
}
type Pending struct {
	Hash string `json:"hash"`
	Intent Intent `json:"intent"`
}
type Submission struct {
	Hash string `json:"hash"`
	State string `json:"state"` // accepted, rejected, unknown
	Code uint32 `json:"code"`
}
type Receipt struct {
	Hash string `json:"hash"`
	Height uint64 `json:"height,string"`
	Code uint32 `json:"code"`
}
type Relay struct { home string; client *http.Client }

func NewRelay(home string) (*Relay,error) {
	if !filepath.IsAbs(home) {return nil,errors.New("invalid private directory")}
	st,err:=os.Stat(home)
	if err!=nil || !st.IsDir() {return nil,errors.New("private directory unavailable")}
	d:=&net.Dialer{Timeout:5*time.Second}
	t:=&http.Transport{
		Proxy:nil, DisableKeepAlives:true,
		DialContext:func(ctx context.Context,network,address string)(net.Conn,error){
			if address!=host {return nil,errors.New("nonlocal RPC blocked")}
			return d.DialContext(ctx,network,address)
		},
	}
	return &Relay{home:home,client:&http.Client{Transport:t,Timeout:10*time.Second,
		CheckRedirect:func(*http.Request,[]*http.Request)error{return http.ErrUseLastResponse}}},nil
}
type envelope struct {
	Result json.RawMessage `json:"result"`
	Error json.RawMessage `json:"error"`
}
func (r *Relay) request(method,path string, params url.Values, body []byte) (json.RawMessage,error) {
	u:=url.URL{Scheme:"http",Host:host,Path:path,RawQuery:params.Encode()}
	req,err:=http.NewRequest(method,u.String(),bytes.NewReader(body))
	if err!=nil {return nil,errors.New("invalid local RPC request")}
	if method==http.MethodPost {req.Header.Set("Content-Type","application/json")}
	res,err:=r.client.Do(req)
	if err!=nil{return nil,errors.New("local RPC transport uncertain")}
	defer res.Body.Close()
	if res.StatusCode!=http.StatusOK{return nil,errors.New("local RPC HTTP rejection")}
	b,err:=io.ReadAll(io.LimitReader(res.Body,maxReply+1))
	if err!=nil||len(b)>maxReply{return nil,errors.New("local RPC response unavailable")}
	var e envelope
	if json.Unmarshal(b,&e)!=nil || len(e.Result)==0 || bytes.Equal(e.Result,[]byte("null")) ||
		(len(e.Error)!=0&&!bytes.Equal(e.Error,[]byte("null"))){return nil,errors.New("local RPC rejected request")}
	return e.Result,nil
}
func (r *Relay) height() (uint64,error) {
	b,err:=r.request(http.MethodGet,"/status",nil,nil)
	if err!=nil{return 0,err}
	var s struct{
		NodeInfo struct{Network string `json:"network"`} `json:"node_info"`
		SyncInfo struct{Height string `json:"latest_block_height"`; CatchingUp *bool `json:"catching_up"`} `json:"sync_info"`
	}
	if json.Unmarshal(b,&s)!=nil||s.NodeInfo.Network!=chain||s.SyncInfo.CatchingUp==nil||*s.SyncInfo.CatchingUp{return 0,errors.New("wrong or unsynchronized chain")}
	n,err:=strconv.ParseUint(s.SyncInfo.Height,10,64)
	if err!=nil||n==0{return 0,errors.New("invalid block height")}
	return n,nil
}
func (r *Relay) query(path string, msg, reply proto.Message) error {
	b,err:=proto.Marshal(msg);if err!=nil{return errors.New("query encoding failed")}
	result,err:=r.request(http.MethodGet,"/abci_query",url.Values{"path":{strconv.Quote(path)},"data":{"0x"+hex.EncodeToString(b)},"prove":{"false"}},nil)
	if err!=nil{return err}
	var q struct{Response *struct{Code uint32 `json:"code"`;Value string `json:"value"`} `json:"response"`}
	if json.Unmarshal(result,&q)!=nil||q.Response==nil||q.Response.Code!=0||q.Response.Value==""{return errors.New("account or balance query rejected")}
	raw,err:=base64.StdEncoding.DecodeString(q.Response.Value)
	if err!=nil||proto.Unmarshal(raw,reply)!=nil{return errors.New("invalid query response")}
	return nil
}
func addresses(from,to string) bool {
	a,e:=sdk.AccAddressFromBech32(from)
	b,f:=sdk.AccAddressFromBech32(to)
	return e==nil&&f==nil&&len(a)==20&&len(b)==20&&a.String()==from&&b.String()==to&&!bytes.Equal(a,b)
}
func (r *Relay) metadata(from string,amount int64)(uint64,uint64,error){
	var info authtypes.QueryAccountInfoResponse
	if err:=r.query("/cosmos.auth.v1beta1.Query/AccountInfo",&authtypes.QueryAccountInfoRequest{Address:from},&info);err!=nil{return 0,0,err}
	if info.Info==nil||info.Info.Address!=from{return 0,0,errors.New("account identity mismatch")}
	var bal banktypes.QueryBalanceResponse
	if err:=r.query("/cosmos.bank.v1beta1.Query/Balance",&banktypes.QueryBalanceRequest{Address:from,Denom:"uhotx"},&bal);err!=nil{return 0,0,err}
	if bal.Balance==nil||bal.Balance.Denom!="uhotx"||bal.Balance.Amount.IsNil()||bal.Balance.Amount.LT(sdk.NewInt64Coin("uhotx",amount).Amount){
		return 0,0,errors.New("insufficient private-testnet balance")
	}
	return info.Info.AccountNumber,info.Info.Sequence,nil
}
func (r *Relay) Prepare(from,to string,amount int64)(Intent,error){
	if !addresses(from,to)||amount<1||amount>10000{return Intent{},errors.New("invalid private-testnet transfer")}
	h,err:=r.height();if err!=nil{return Intent{},err}
	if h>^uint64(0)-expiryWindow{return Intent{},errors.New("invalid expiry")}
	account,seq,err:=r.metadata(from,amount);if err!=nil{return Intent{},err}
	return Intent{Chain:chain,Sender:from,Recipient:to,Amount:amount,AccountNumber:account,Sequence:seq,Expiry:h+expiryWindow},nil
}
func digest(raw []byte)string{h:=sha256.Sum256(raw);return strings.ToUpper(hex.EncodeToString(h[:]))}
func (r *Relay) path()string{return filepath.Join(r.home,"pending-transfer.json")}
// Serialize journal mutation even across native helper processes. A crash
// leaves a fail-closed lock; recovery is an explicit future operation.
func (r *Relay) lock()(func(),error){
	path:=filepath.Join(r.home,"relay-operation.lock")
	f,err:=os.OpenFile(path,os.O_CREATE|os.O_EXCL|os.O_WRONLY,0600)
	if err!=nil{return nil,errors.New("relay busy or recovery required")}
	if f.Close()!=nil{return nil,errors.New("relay lock unavailable")}
	return func(){_ = os.Remove(path)},nil
}
func (r *Relay) record(p Pending) error {
	f,err:=os.OpenFile(r.path(),os.O_WRONLY|os.O_CREATE|os.O_EXCL,0600)
	if err!=nil{return errors.New("pending transfer exists or journal unavailable")}
	// Any partial journal remains present and blocks further submissions.
	if err=json.NewEncoder(f).Encode(p);err!=nil{f.Close();return errors.New("pending journal write failed")}
	if err=f.Sync();err!=nil{f.Close();return errors.New("pending journal sync failed")}
	if err=f.Close();err!=nil{return errors.New("pending journal close failed")}
	d,err:=os.Open(r.home);if err!=nil{return errors.New("pending directory unavailable")}
	defer d.Close()
	if d.Sync()!=nil{return errors.New("pending directory sync failed")}
	return nil
}
func (r *Relay) Pending()(Pending,error){
	f,err:=os.Open(r.path());if err!=nil{return Pending{},err}
	defer f.Close()
	b,err:=io.ReadAll(io.LimitReader(f,4097));if err!=nil||len(b)>4096{return Pending{},errors.New("pending journal invalid")}
	var p Pending
	if json.Unmarshal(b,&p)!=nil||len(p.Hash)!=64||p.Hash!=strings.ToUpper(p.Hash)||p.Intent.Chain!=chain{return Pending{},errors.New("pending journal invalid")}
	if _,err=hex.DecodeString(p.Hash);err!=nil{return Pending{},errors.New("pending hash invalid")}
	return p,nil
}
// Submit revalidates a previously reviewed intent, signs locally, persists the
// exact transaction hash, and submits at most once. An unresolved journal
// blocks another send; no raw signed bytes are persisted or exported.
func (r *Relay) Submit(kr keyring.Keyring,in Intent)(Submission,error){
	unlock,err:=r.lock();if err!=nil{return Submission{},err};defer unlock()
	if _,err:=os.Stat(r.path());!os.IsNotExist(err){return Submission{},errors.New("resolve pending transfer before sending")}
	if in.Chain!=chain||!addresses(in.Sender,in.Recipient)||in.Amount<1||in.Amount>10000{return Submission{},errors.New("invalid reviewed intent")}
	h,err:=r.height();if err!=nil{return Submission{},err}
	if in.Expiry<=h||in.Expiry-h>expiryWindow{return Submission{},errors.New("reviewed expiry invalid")}
	n,s,err:=r.metadata(in.Sender,in.Amount);if err!=nil{return Submission{},err}
	if n!=in.AccountNumber||s!=in.Sequence{return Submission{},errors.New("account metadata changed; review again")}
	key,err:=kr.Key("hotx-app-test")
	if err!=nil{return Submission{},errors.New("wallet authentication failed")}
	a,err:=key.GetAddress()
	if err!=nil||a.String()!=in.Sender{return Submission{},errors.New("wallet sender mismatch")}
	raw,err:=signinglab.SignTransfer(kr,chain,in.Recipient,in.Amount,in.AccountNumber,in.Sequence,in.Expiry)
	if err!=nil{return Submission{},errors.New("local signing rejected")}
	hash:=digest(raw)
	if err:=r.record(Pending{Hash:hash,Intent:in});err!=nil{return Submission{},err}
	out:=Submission{Hash:hash,State:"unknown"}
	payload,err:=json.Marshal(map[string]interface{}{"jsonrpc":"2.0","id":1,"method":"broadcast_tx_sync","params":map[string]string{"tx":base64.StdEncoding.EncodeToString(raw)}})
	if err!=nil{return out,errors.New("submission encoding failed; check pending receipt")}
	result,err:=r.request(http.MethodPost,"/",nil,payload)
	if err!=nil{return out,errors.New("submission uncertain; check receipt; do not resend")}
	var res struct{Hash string `json:"hash"`;Code *uint32 `json:"code"`}
	if json.Unmarshal(result,&res)!=nil||res.Hash!=hash||res.Code==nil{return out,errors.New("submission uncertain; check receipt; do not resend")}
	out.Code=*res.Code
	if out.Code==0{out.State="accepted"}else{out.State="rejected"}
	return out,nil
}
func (r *Relay) CheckReceipt()(Receipt,error){
	p,err:=r.Pending();if err!=nil{return Receipt{},err}
	if _,err=r.height();err!=nil{return Receipt{},err}
	b,err:=r.request(http.MethodGet,"/tx",url.Values{"hash":{"0x"+p.Hash},"prove":{"false"}},nil)
	if err!=nil{return Receipt{},errors.New("pending receipt unavailable; do not resend")}
	var res struct {
		Hash string `json:"hash"`
		Height string `json:"height"`
		Tx string `json:"tx"`
		TxResult *struct{Code uint32 `json:"code"`} `json:"tx_result"`
	}
	if json.Unmarshal(b,&res)!=nil||res.Hash!=p.Hash||res.TxResult==nil{return Receipt{},errors.New("receipt identity mismatch")}
	h,err:=strconv.ParseUint(res.Height,10,64);if err!=nil||h==0{return Receipt{},errors.New("transaction not committed")}
	raw,err:=base64.StdEncoding.DecodeString(res.Tx);if err!=nil||digest(raw)!=p.Hash{return Receipt{},errors.New("receipt transaction bytes mismatch")}
	return Receipt{Hash:p.Hash,Height:h,Code:res.TxResult.Code},nil
}
// Acknowledge verifies the committed receipt before removing a pending gate.
// No timeout/transport failure or mempool rejection is treated as settlement.
func (r *Relay) Acknowledge() (Receipt,error) {
	unlock,err:=r.lock();if err!=nil{return Receipt{},err};defer unlock()
	x,err:=r.CheckReceipt();if err!=nil{return Receipt{},err}
	if err=os.Remove(r.path());err!=nil{return Receipt{},fmt.Errorf("receipt verified but pending journal could not be removed")}
	return x,nil
}
