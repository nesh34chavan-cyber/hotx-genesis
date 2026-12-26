# QueryAccountInfoResponse wraps a concrete protobuf BaseAccount in .info.
# ProtoJSON omits zero-valued uint64 fields. Only absent fields default to "0";
# explicit nulls, malformed values, mismatched addresses and wrong shapes reject.
def valid_u64:
  if type != "string" then false
  else test("^(0|[1-9][0-9]*)$") and
    (length < 20 or (length == 20 and . <= "18446744073709551615"))
  end;
if (.info|type) != "object" or .info.address != $address
then error("AccountInfo address mismatch or missing info")
else .info end
| if has("accountNumber") then error("unexpected account field encoding") else . end
| {address,account_number:(if has("account_number") then .account_number else "0" end),
   sequence:(if has("sequence") then .sequence else "0" end)}
| if (.account_number|valid_u64) and (.sequence|valid_u64)
  then . else error("invalid account number or sequence") end
