package signinglab

import (
	"bytes"
	"errors"

	"github.com/cosmos/cosmos-sdk/codec/types"
	"github.com/cosmos/cosmos-sdk/crypto/keyring"
	sdk "github.com/cosmos/cosmos-sdk/types"
	"github.com/cosmos/cosmos-sdk/types/tx"
	"github.com/cosmos/cosmos-sdk/types/tx/signing"
	banktypes "github.com/cosmos/cosmos-sdk/x/bank/types"
	"github.com/cosmos/gogoproto/proto"
)

const (
	chainID = "hotx-dev-1"
	walletName = "hotx-app-test"
	denom = "uhotx"
	maxAmount = int64(10000)
)

// SignTransfer creates only a single bounded private-testnet bank send. No
// arbitrary messages, raw signing input, key export, or broadcasting is exposed.
// Account metadata and timeout must eventually be checked by the caller against
// the intended live testnet and shown to the user before requesting a signature.
func SignTransfer(kr keyring.Keyring, chain, recipient string, amount int64, account, sequence, timeout uint64) ([]byte, error) {
	if chain != chainID || amount <= 0 || amount > maxAmount || timeout == 0 {
		return nil, errors.New("invalid private test transfer")
	}
	to, err := sdk.AccAddressFromBech32(recipient)
	if err != nil || len(to) != 20 || recipient != to.String() {
		return nil, errors.New("invalid recipient")
	}
	record, err := kr.Key(walletName)
	if err != nil {
		return nil, errors.New("wallet authentication failed")
	}
	from, err := record.GetAddress()
	if err != nil || len(from) != 20 || bytes.Equal(from, to) {
		return nil, errors.New("invalid sender or self transfer")
	}
	pub, err := record.GetPubKey()
	if err != nil || pub == nil {
		return nil, errors.New("wallet public key unavailable")
	}
	msg, err := types.NewAnyWithValue(&banktypes.MsgSend{
		FromAddress: from.String(), ToAddress: to.String(),
		Amount: sdk.NewCoins(sdk.NewInt64Coin(denom, amount)),
	})
	if err != nil { return nil, errors.New("message encoding failed") }
	pubAny, err := types.NewAnyWithValue(pub)
	if err != nil { return nil, errors.New("public key encoding failed") }
	body, err := proto.Marshal(&tx.TxBody{Messages: []*types.Any{msg}, TimeoutHeight: timeout})
	if err != nil { return nil, errors.New("body encoding failed") }
	auth, err := proto.Marshal(&tx.AuthInfo{
		SignerInfos: []*tx.SignerInfo{{
			PublicKey: pubAny,
			ModeInfo: &tx.ModeInfo{Sum: &tx.ModeInfo_Single_{Single: &tx.ModeInfo_Single{Mode: signing.SignMode_SIGN_MODE_DIRECT}}},
			Sequence: sequence,
		}},
		Fee: &tx.Fee{GasLimit: 200000},
	})
	if err != nil { return nil, errors.New("authorization encoding failed") }
	doc, err := proto.Marshal(&tx.SignDoc{BodyBytes: body, AuthInfoBytes: auth, ChainId: chainID, AccountNumber: account})
	if err != nil { return nil, errors.New("sign document encoding failed") }
	sig, signedPub, err := kr.Sign(walletName, doc, signing.SignMode_SIGN_MODE_DIRECT)
	if err != nil || signedPub == nil || !bytes.Equal(pub.Bytes(), signedPub.Bytes()) || !pub.VerifySignature(doc, sig) {
		return nil, errors.New("signature rejected")
	}
	raw, err := proto.Marshal(&tx.TxRaw{BodyBytes: body, AuthInfoBytes: auth, Signatures: [][]byte{sig}})
	if err != nil { return nil, errors.New("signed transaction encoding failed") }
	return raw, nil
}
