package main

import (
 "bufio"
 "errors"
 "io"
 "os"
 "path/filepath"
 "strings"

 "github.com/cosmos/cosmos-sdk/codec"
 codectypes "github.com/cosmos/cosmos-sdk/codec/types"
 cryptocodec "github.com/cosmos/cosmos-sdk/crypto/codec"
 "github.com/cosmos/cosmos-sdk/crypto/keyring"
 recovery "github.com/cosmos/cosmos-sdk/hotx-recovery-lab"
 sdk "github.com/cosmos/cosmos-sdk/types"
 signing "github.com/cosmos/cosmos-sdk/types/tx/signing"
)

func recError(msg string)(string,error){return "",errors.New(msg)}
func recOpen(home string,in *bufio.Reader)(keyring.Keyring,error){
 reg:=codectypes.NewInterfaceRegistry();cryptocodec.RegisterInterfaces(reg)
 return keyring.New("hotx-wallet-lab",keyring.BackendFile,home,in,codec.NewProtoCodec(reg))
}
func recAddress(kr keyring.Keyring)(string,error){
 k,e:=kr.Key(walletName);if e!=nil{return "",e}
 a,e:=k.GetAddress();if e!=nil{return "",e};return a.String(),nil
}
func syncRecDir(home string)error{f,e:=os.Open(home);if e!=nil{return e};defer f.Close();return f.Sync()}
func recWrite(home,path string,data []byte)error{
 f,e:=os.OpenFile(path,os.O_WRONLY|os.O_CREATE|os.O_EXCL,0600);if e!=nil{return e}
 if _,e=f.Write(data);e!=nil{f.Close();return e}
 if e=f.Sync();e!=nil{f.Close();return e}
 if e=f.Close();e!=nil{return e};return syncRecDir(home)
}
// Every error returned to main is a fixed sanitized category.
// Restored keys are offline-proof-only and cannot be used by the relay.
func localRecovery(op,home,expected string,in *bufio.Reader)(string,error){
 addr,e:=sdk.AccAddressFromBech32(expected)
 if e!=nil||len(addr)!=20||addr.String()!=expected{return recError("recovery original address invalid")}
 backup:=filepath.Join(home,"encrypted-recovery.json")
 dest:=filepath.Join(home,"recovered-proof")
 if op=="proof" {
  if _,e=os.Stat(filepath.Join(dest,"keyring-file"));e!=nil{return recError("recovered keyring unavailable")}
  kr,e:=recOpen(dest,in);if e!=nil{return recError("recovered keyring unavailable")}
  a,e:=recAddress(kr);if e!=nil||a!=expected{return recError("recovered password or address rejected")}
  msg:=[]byte("HOTX unified private test recovery proof v1")
  sig,pub,e:=kr.Sign(walletName,msg,signing.SignMode_SIGN_MODE_DIRECT)
  if e!=nil||pub==nil||sdk.AccAddress(pub.Address()).String()!=expected||!pub.VerifySignature(msg,sig){return recError("recovered signing proof rejected")}
  return a,nil
 }
 // Mutating recovery is serialized with the same lock used by the relay.
 lock:=filepath.Join(home,"relay-operation.lock")
 l,e:=os.OpenFile(lock,os.O_CREATE|os.O_EXCL|os.O_WRONLY,0600);if e!=nil{return recError("wallet busy or recovery required")}
 if l.Close()!=nil{return recError("wallet busy or recovery required")}
 defer os.Remove(lock)
 if _,e=os.Stat(filepath.Join(home,"pending-transfer.json"));!os.IsNotExist(e){return recError("resolve pending transfer before recovery")}
 line,e:=in.ReadString('\n');if e!=nil{return recError("backup password input rejected")}
 pass:=strings.TrimSuffix(line,"\n")
 if len(pass)<16||len(pass)>64{return recError("backup password input rejected")}
 switch op{
 case "backup":
  if _,e=os.Stat(backup);!os.IsNotExist(e){return recError("encrypted backup already exists")}
  kr,e:=recOpen(home,in);if e!=nil{return recError("source keyring unavailable")}
  a,e:=recAddress(kr);if e!=nil{return recError("source password or keyring rejected")}
  if a!=expected{return recError("recovery original address mismatch")}
  blob,e:=recovery.Create(kr,expected,pass);if e!=nil{return recError("backup encryption rejected")}
  if e=recWrite(home,backup,blob);e!=nil{return recError("backup storage rejected")}
  return expected,nil
 case "restore":
  if _,e=os.Stat(dest);!os.IsNotExist(e){return recError("recovered keyring already exists")}
  file,e:=os.Open(backup);if e!=nil{return recError("encrypted backup unavailable")}
  blob,e:=io.ReadAll(io.LimitReader(file,8193));file.Close();if e!=nil||len(blob)>8192{return recError("encrypted backup unavailable")}
  staging,e:=os.MkdirTemp(home,"restore-private-");if e!=nil{return recError("recovery storage rejected")}
  defer os.RemoveAll(staging)
  kr,e:=recOpen(staging,in);if e!=nil{return recError("recovery storage rejected")}
  a,e:=recovery.Restore(kr,blob,expected,pass);if e!=nil{return recError("backup password or address rejected")}
  if e=os.Rename(staging,dest);e!=nil{return recError("recovery storage rejected")}
  if e=syncRecDir(home);e!=nil{return recError("recovery storage rejected")}
  return a,nil
 default:return recError("recovery operation rejected")
 }
}
