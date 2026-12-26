package signinglab

import (
	"bufio"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"testing"

	"github.com/cosmos/cosmos-sdk/codec/types"
	"github.com/cosmos/cosmos-sdk/crypto/keyring"
	sdk "github.com/cosmos/cosmos-sdk/types"
	"github.com/cosmos/cosmos-sdk/types/tx"
	banktypes "github.com/cosmos/cosmos-sdk/x/bank/types"
)

// All persisted keys in this file are fresh, disposable GitHub Actions fixtures.
func ciDirectory(t *testing.T) string {
	t.Helper()
	d := os.Getenv("HOTX_SIGN_CI_FIXTURE_DIR")
	if os.Getenv("GITHUB_ACTIONS") != "true" || d == "" {
		t.Skip("isolated settlement runner only")
	}
	rel, err := filepath.Rel(os.Getenv("RUNNER_TEMP"), d)
	if err != nil || rel == "." || rel == ".." || strings.HasPrefix(rel, ".."+string(filepath.Separator)) {
		t.Fatal("fixture must reside under runner temp")
	}
	return d
}
func ciKeyring(t *testing.T, d string) keyring.Keyring {
	t.Helper()
	kr,err := keyring.New("hotx-wallet-lab",keyring.BackendFile,d,bufio.NewReader(strings.NewReader(strings.Repeat("DisposableCiFixturePassword2026\n",12))),codecFixture())
	if err!=nil {t.Fatal("fixture keyring unavailable")}
	return kr
}
func TestGenerateSettlementFixture(t *testing.T) {
	d:=ciDirectory(t)
	if err:=os.Mkdir(d,0700);err!=nil {t.Fatal("refusing to reuse a wallet directory")}
	a:=addr(t,fixture(t,ciKeyring(t,d),walletName))
	if err:=os.WriteFile(filepath.Join(d,"address"),[]byte(a),0600);err!=nil {t.Fatal("fixture address unavailable")}
}
func TestSignSettlementFixture(t *testing.T) {
	d:=ciDirectory(t)
	readUint:=func(name string) uint64 {
		n,err:=strconv.ParseUint(os.Getenv(name),10,64)
		if err!=nil {t.Fatal("missing fixture metadata: "+name)}
		return n
	}
	raw,err:=SignTransfer(ciKeyring(t,d),chainID,os.Getenv("HOTX_SIGN_CI_RECIPIENT"),1000,readUint("HOTX_SIGN_CI_ACCOUNT"),readUint("HOTX_SIGN_CI_SEQUENCE"),readUint("HOTX_SIGN_CI_TIMEOUT"))
	if err!=nil {t.Fatal(err)}
	var x tx.TxRaw
	unmarshal(t,raw,&x)
	var b tx.TxBody
	unmarshal(t,x.BodyBytes,&b)
	var msg banktypes.MsgSend
	unmarshal(t,b.Messages[0].Value,&msg)
	msg.Amount=sdk.NewCoins(sdk.NewInt64Coin(denom,1001))
	mod,err:=types.NewAnyWithValue(&msg)
	if err!=nil {t.Fatal("tampered fixture serialization failed")}
	b.Messages=[]*types.Any{mod}
	x.BodyBytes=marshal(t,&b)
	for name,data:=range map[string][]byte{"signed.bin":raw,"tampered.bin":marshal(t,&x)} {
		if err:=os.WriteFile(filepath.Join(d,name),data,0600);err!=nil {t.Fatal("fixture transaction unavailable")}
	}
}
