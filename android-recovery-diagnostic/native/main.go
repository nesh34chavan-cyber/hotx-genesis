// Offline private sandbox recovery fixture. No network, arbitrary file picker,
// mnemonic display, transaction signing, clipboard, or user-key import.
package main

import (
 "bufio"
 "fmt"
 "io"
 "os"
 "path/filepath"
 "strings"

 "github.com/cosmos/cosmos-sdk/codec"
 codectypes "github.com/cosmos/cosmos-sdk/codec/types"
 cryptocodec "github.com/cosmos/cosmos-sdk/crypto/codec"
 "github.com/cosmos/cosmos-sdk/crypto/hd"
 "github.com/cosmos/cosmos-sdk/crypto/keyring"
 recovery "github.com/cosmos/cosmos-sdk/hotx-recovery-lab"
 sdk "github.com/cosmos/cosmos-sdk/types"
 signing "github.com/cosmos/cosmos-sdk/types/tx/signing"
)

const name = "hotx-app-test"
var stage = "INPUT"
func fail() {fmt.Fprintln(os.Stderr,"\nHOTX_DIAG:"+stage);os.Exit(1)}
func open(home string,in *bufio.Reader)(keyring.Keyring,error){
 reg:=codectypes.NewInterfaceRegistry();cryptocodec.RegisterInterfaces(reg)
 return keyring.New("hotx-recovery-lab",keyring.BackendFile,home,in,codec.NewProtoCodec(reg))
}
func address(kr keyring.Keyring)(string,error){
 x,e:=kr.Key(name);if e!=nil{return "",e}
 a,e:=x.GetAddress();if e!=nil{return "",e};return a.String(),nil
}
func syncDir(path string)error{f,e:=os.Open(path);if e!=nil{return e};defer f.Close();return f.Sync()}
func writeExclusive(root,path string,b []byte)error{
 f,e:=os.OpenFile(path,os.O_WRONLY|os.O_CREATE|os.O_EXCL,0600);if e!=nil{return e}
 if _,e=f.Write(b);e!=nil{f.Close();return e};if e=f.Sync();e!=nil{f.Close();return e}
 if e=f.Close();e!=nil{return e};return syncDir(root)
}
func work() (string,error) {
 if len(os.Args)<3||len(os.Args)>4{return "",fmt.Errorf("invalid operation")}
 op,root:=os.Args[1],os.Args[2]
 if !filepath.IsAbs(root){return "",fmt.Errorf("invalid directory")}
 stage="ROOT_STORAGE"
 st,e:=os.Stat(root);if e!=nil||!st.IsDir(){return "",fmt.Errorf("directory unavailable")}
 expected:=""
 if op=="backup"||op=="restore"||op=="proof" {if len(os.Args)!=4{return "",fmt.Errorf("missing expected address")};expected=os.Args[3]}else if len(os.Args)!=3{return "",fmt.Errorf("unexpected arguments")}
 source:=filepath.Join(root,"source")
 dest:=filepath.Join(root,"restored")
 bundle:=filepath.Join(root,"recovery.json")
 lock:=filepath.Join(root,"mutation.lock")
 if op=="create"||op=="backup"||op=="restore"{
  stage="OPERATION_LOCK"
  if e=os.Mkdir(lock,0700);e!=nil{return "",e}
  defer os.Remove(lock)
 }
 in:=bufio.NewReader(os.Stdin)
 backupPassword:=""
 if op=="backup"||op=="restore" {
  stage="BACKUP_INPUT"
  line,e:=in.ReadString('\n');if e!=nil{return "",e}
  backupPassword=strings.TrimSuffix(line,"\n")
  if len(backupPassword)<16||len(backupPassword)>64{return "",fmt.Errorf("invalid backup password")}
 }
 switch op{
 case "create":
  stage="SOURCE_STORAGE"
  if e=os.Mkdir(source,0700);e!=nil{return "",e}
  kr,e:=open(source,in);if e!=nil{return "",e}
  stage="SOURCE_CREATE"
  k,_,e:=kr.NewMnemonic(name,keyring.English,sdk.FullFundraiserPath,keyring.DefaultBIP39Passphrase,hd.Secp256k1);if e!=nil{return "",e}
  a,e:=k.GetAddress();if e!=nil{return "",e};return a.String(),nil
 case "address":
  stage="SOURCE_STORAGE"
  if _,e=os.Stat(filepath.Join(source,"keyring-file"));e!=nil{return "",e}
  kr,e:=open(source,in);if e!=nil{return "",e};stage="SOURCE_LOOKUP";return address(kr)
 case "backup":
  stage="SOURCE_STORAGE"
  if _,e=os.Stat(filepath.Join(source,"keyring-file"));e!=nil{return "",e}
  stage="BACKUP_EXISTS"
  if _,e=os.Stat(bundle);!os.IsNotExist(e){return "",fmt.Errorf("backup already exists")}
  stage="SOURCE_STORAGE"
  kr,e:=open(source,in);if e!=nil{return "",e}
  stage="SOURCE_LOOKUP"
  a,e:=address(kr);if e!=nil{return "",e}
  stage="SOURCE_IDENTITY"
  if a!=expected{return "",fmt.Errorf("original address mismatch")}
  stage="BACKUP_ENCRYPT"
  b,e:=recovery.Create(kr,expected,backupPassword);if e!=nil{return "",e}
  stage="BACKUP_STORAGE"
  if e=writeExclusive(root,bundle,b);e!=nil{return "",e}
  return expected,nil
 case "restore":
  stage="DEST_EXISTS"
  if _,e=os.Stat(dest);!os.IsNotExist(e){return "",fmt.Errorf("restored keyring already exists")}
  stage="BACKUP_STORAGE"
  f,e:=os.Open(bundle);if e!=nil{return "",e}
  b,e:=io.ReadAll(io.LimitReader(f,8193));f.Close()
  if e!=nil||len(b)>8192{return "",fmt.Errorf("backup unavailable")}
  stage="DEST_STORAGE"
  staging,e:=os.MkdirTemp(root,"restore-private-");if e!=nil{return "",e}
  defer os.RemoveAll(staging)
  kr,e:=open(staging,in);if e!=nil{return "",e}
  stage="RESTORE_AUTH"
  a,e:=recovery.Restore(kr,b,expected,backupPassword);if e!=nil{return "",e}
  stage="DEST_STORAGE"
  if e=os.Rename(staging,dest);e!=nil{return "",e}
  if e=syncDir(root);e!=nil{return "",e}
  return a,nil
 case "proof":
  stage="DEST_STORAGE"
  if _,e=os.Stat(filepath.Join(dest,"keyring-file"));e!=nil{return "",e}
  kr,e:=open(dest,in);if e!=nil{return "",e}
  stage="DEST_LOOKUP"
  a,e:=address(kr);if e!=nil||a!=expected{return "",fmt.Errorf("identity mismatch")}
  stage="PROOF"
  msg:=[]byte("HOTX offline recovery fixture proof v1")
  sig,pub,e:=kr.Sign(name,msg,signing.SignMode_SIGN_MODE_DIRECT)
  if e!=nil||pub==nil||sdk.AccAddress(pub.Address()).String()!=expected||!pub.VerifySignature(msg,sig){return "",fmt.Errorf("proof rejected")}
  return a,nil
 default:return "",fmt.Errorf("unknown operation")
 }
}
func main(){
 defer func(){if recover()!=nil{stage="NATIVE_RUNTIME";fail()}}()
 a,e:=work();if e!=nil{fail()};fmt.Println(a)
}
