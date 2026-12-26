// End-to-end disposable test of backup-only recovery followed by connected
// settlement on a fresh CI-local patched node. Never use real wallet data.
package recoverysettlement

import (
 "os"
 "path/filepath"
 "strings"
 "testing"
 "time"

 "github.com/cosmos/cosmos-sdk/codec"
 codectypes "github.com/cosmos/cosmos-sdk/codec/types"
 cryptocodec "github.com/cosmos/cosmos-sdk/crypto/codec"
 "github.com/cosmos/cosmos-sdk/crypto/hd"
 "github.com/cosmos/cosmos-sdk/crypto/keyring"
 connected "github.com/cosmos/cosmos-sdk/hotx-connected-lab"
 recovery "github.com/cosmos/cosmos-sdk/hotx-recovery-lab"
 sdk "github.com/cosmos/cosmos-sdk/types"
)

const backupPassword="CI-only-recovery-backup-2026"
const destPassword="CI-only-recovered-file-keyring-2026"
const alias="hotx-app-test"

func codecForFixture()codec.Codec{
 reg:=codectypes.NewInterfaceRegistry()
 cryptocodec.RegisterInterfaces(reg)
 return codec.NewProtoCodec(reg)
}
func root(t *testing.T)string{
 t.Helper()
 d:=os.Getenv("HOTX_RECOVERY_CI_DIR")
 if os.Getenv("GITHUB_ACTIONS")!="true"||!filepath.IsAbs(d){t.Skip("fresh CI fixture only")}
 return d
}
func write(t *testing.T,path string,data []byte){
 t.Helper()
 f,e:=os.OpenFile(path,os.O_WRONLY|os.O_CREATE|os.O_EXCL,0600)
 if e!=nil{t.Fatal("fixture creation refused")}
 if _,e=f.Write(data);e!=nil{f.Close();t.Fatal("fixture write failed")}
 if e=f.Sync();e!=nil{f.Close();t.Fatal("fixture sync failed")}
 if f.Close()!=nil{t.Fatal("fixture close failed")}
}
func fileRing(t *testing.T,home string)keyring.Keyring{
 t.Helper()
 kr,e:=keyring.New("hotx-recovery-settlement-ci",keyring.BackendFile,home,strings.NewReader(strings.Repeat(destPassword+"\n",16)),codecForFixture())
 if e!=nil{t.Fatal("fixture destination keyring unavailable")}
 return kr
}

// This process holds the source key only in memory. Once it exits, the next
// process receives only the encrypted backup file and independent address.
func TestGenerateRecoverySettlementFixture(t *testing.T){
 d:=root(t)
 if e:=os.Mkdir(d,0700);e!=nil{t.Fatal("fixture directory refused")}
 kr:=keyring.NewInMemory(codecForFixture())
 record,_,e:=kr.NewMnemonic(alias,keyring.English,sdk.FullFundraiserPath,keyring.DefaultBIP39Passphrase,hd.Secp256k1)
 if e!=nil{t.Fatal("disposable source key generation failed")}
 a,e:=record.GetAddress();if e!=nil{t.Fatal("source identity unavailable")}
 blob,e:=recovery.Create(kr,a.String(),backupPassword)
 if e!=nil{t.Fatal("encrypted fixture export failed")}
 write(t,filepath.Join(d,"encrypted-backup.json"),blob)
 write(t,filepath.Join(d,"address"),[]byte(a.String()))
 t.Log("PASS disposable backup-only source fixture created; process exits without exporting cleartext key")
}

func TestRecoveredConnectedSettlement(t *testing.T){
 d:=root(t)
 recipient:=os.Getenv("HOTX_RECOVERY_CI_RECIPIENT")
 a,e:=os.ReadFile(filepath.Join(d,"address"));if e!=nil{t.Fatal("independent source address missing")}
 sender:=string(a)
 blob,e:=os.ReadFile(filepath.Join(d,"encrypted-backup.json"));if e!=nil{t.Fatal("encrypted backup missing")}
 home:=filepath.Join(d,"destination")
 if os.Mkdir(home,0700)!=nil{t.Fatal("destination already exists")}
 kr:=fileRing(t,home)
 if _,e=recovery.Restore(kr,blob,sender,"CI-only-incorrect-backup-password");e==nil{t.Fatal("wrong backup password accepted")}
 keys,e:=kr.List();if e!=nil||len(keys)!=0{t.Fatal("rejected restore changed keyring")}
 restored,e:=recovery.Restore(kr,blob,sender,backupPassword)
 if e!=nil||restored!=sender{t.Fatal("restored identity mismatch")}
 kr=fileRing(t,home) // reopen independent encrypted destination
 r,e:=connected.NewRelay(home);if e!=nil{t.Fatal("local relay unavailable")}
 in,e:=r.Prepare(sender,recipient,1000)
 if e!=nil||in.Sequence!=0||in.Chain!="hotx-dev-1"||in.Sender!=sender||in.Recipient!=recipient||in.Amount!=1000{t.Fatal("recovered key preflight rejected")}
 s,e:=r.Submit(kr,in)
 if e!=nil||s.State!="accepted"||s.Hash==""||s.Code!=0{t.Fatal("recovered key transfer not accepted")}
 if _,e=r.Submit(kr,in);e==nil{t.Fatal("pending duplicate was accepted")}
 // Reopen relay before checking receipt to exercise persistent journal use.
 r,e=connected.NewRelay(home);if e!=nil{t.Fatal("relay reopen failed")}
 deadline:=time.Now().Add(60*time.Second)
 var receipt connected.Receipt
 for time.Now().Before(deadline){
  receipt,e=r.Acknowledge()
  if e==nil{break}
  time.Sleep(time.Second)
 }
 if e!=nil||receipt.Hash!=s.Hash||receipt.Height==0||receipt.Code!=0{t.Fatal("recovered transaction receipt not verified")}
 if _,e=r.Pending();!os.IsNotExist(e){t.Fatal("settled journal still pending")}
 write(t,filepath.Join(d,"txhash"),[]byte(s.Hash))
 t.Log("PASS only restored key signed and submitted a real local transaction; pending duplicate fenced and receipt verified")
}
