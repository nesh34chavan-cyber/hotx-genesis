package org.hotxgenesis.testnet;

import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Locale;

/** Read-only adapter. No arbitrary RPC destinations or transaction broadcasting. */
final class HotxRpc {
    static final String CHAIN = "hotx-dev-1";
    private static final String RPC = "http://127.0.0.1:26657";
    private static final int MAX_REPLY = 2 * 1024 * 1024;

    private static void require(boolean ok, String message) {
        if (!ok) throw new IllegalArgumentException(message);
    }
    private static String encode(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }
    private static String hex(byte[] bytes) {
        StringBuilder b = new StringBuilder(bytes.length * 2);
        for (byte item : bytes) b.append(String.format(Locale.ROOT, "%02X", item & 255));
        return b.toString();
    }
    private JSONObject get(String path) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(RPC + path).openConnection();
        c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(6000); c.setReadTimeout(6000);
        c.setUseCaches(false); c.setRequestMethod("GET");
        try {
            require(c.getResponseCode() == 200, "RPC HTTP error");
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[4096]; int count;
                while ((count = in.read(chunk)) != -1) {
                    require(buffer.size() + count <= MAX_REPLY, "RPC response too large");
                    buffer.write(chunk, 0, count);
                }
                JSONObject j = new JSONObject(new String(buffer.toByteArray(), StandardCharsets.UTF_8));
                require(j.isNull("error"), "RPC rejected query");
                return j.getJSONObject("result");
            }
        } finally { c.disconnect(); }
    }
    private static String height(JSONObject j, String key) throws Exception {
        String h = j.getString(key);
        require(h.matches("[1-9][0-9]{0,18}"), "Invalid block height");
        return h;
    }
    private JSONObject network() throws Exception {
        JSONObject s = get("/status");
        require(CHAIN.equals(s.getJSONObject("node_info").getString("network")), "Unexpected chain ID");
        height(s.getJSONObject("sync_info"), "latest_block_height");
        return s;
    }
    String status() throws Exception {
        JSONObject sync = network().getJSONObject("sync_info");
        return "Connected to " + CHAIN + "\nBlock height: " + height(sync, "latest_block_height") +
            "\nCatching up: " + sync.getBoolean("catching_up");
    }
    String receipt(String input) throws Exception {
        String hash = input.trim().replaceFirst("(?i)^0x", "").toUpperCase(Locale.ROOT);
        require(hash.matches("[0-9A-F]{64}"), "Invalid transaction hash");
        network();
        JSONObject t = get("/tx?hash=0x" + hash + "&prove=false");
        require(hash.equals(t.getString("hash")), "Transaction identity mismatch");
        String h = height(t, "height"); int index = t.getInt("index");
        require(index >= 0, "Invalid transaction index");
        JSONObject txResult = t.getJSONObject("tx_result");
        int code = txResult.has("code") ? txResult.getInt("code") : 0;
        require(code >= 0, "Invalid execution code");
        String raw = t.getString("tx");
        byte[] bytes = Base64.decode(raw, Base64.DEFAULT);
        require(hash.equals(hex(MessageDigest.getInstance("SHA-256").digest(bytes))), "Transaction digest mismatch");
        JSONObject block = get("/block?height=" + h);
        JSONObject header = block.getJSONObject("block").getJSONObject("header");
        require(CHAIN.equals(header.getString("chain_id")) && h.equals(height(header, "height")), "Block identity mismatch");
        JSONArray txs = block.getJSONObject("block").getJSONObject("data").getJSONArray("txs");
        require(index < txs.length() && raw.equals(txs.getString(index)), "Transaction absent from block");
        String blockHash = block.getJSONObject("block_id").getString("hash");
        require(blockHash.matches("[0-9A-Fa-f]{64}"), "Invalid block hash");
        JSONObject signed = get("/commit?height=" + h).getJSONObject("signed_header");
        JSONObject committedHeader = signed.getJSONObject("header");
        require(CHAIN.equals(committedHeader.getString("chain_id")) && h.equals(height(committedHeader,"height"))
            && blockHash.equals(signed.getJSONObject("commit").getJSONObject("block_id").getString("hash")), "Commit identity mismatch");
        return (code == 0 ? "Execution: success" : "Execution: failed") + "\nBlock height: " + h +
            "\nExecution code: " + code + "\nHash: " + hash + "\nLocal RPC block and commit reconciled (not independent consensus proof).";
    }
    // Cosmos bank QueryBalanceRequest: address field 1, denom field 2.
    private static void field(ByteArrayOutputStream out, int tag, String value) {
        byte[] b = value.getBytes(StandardCharsets.UTF_8);
        require(b.length < 128, "Invalid query value");
        out.write((tag << 3) | 2); out.write(b.length); out.write(b, 0, b.length);
    }
    private static int varint(byte[] b, int[] p) {
        int value = 0;
        for (int shift = 0; shift <= 28; shift += 7) {
            require(p[0] < b.length, "Truncated protobuf");
            int v = b[p[0]++] & 255;
            require(shift != 28 || (v & 0xF0) == 0, "Oversized protobuf");
            value |= (v & 127) << shift;
            if ((v & 128) == 0) return value;
        }
        throw new IllegalArgumentException("Invalid protobuf");
    }
    private static byte[] value(byte[] b, int target) {
        int[] p = {0}; byte[] result = null;
        while (p[0] < b.length) {
            int tag = varint(b,p);
            require((tag & 7) == 2 && tag > 0, "Unexpected protobuf field");
            int n = varint(b,p);
            require(n >= 0 && n <= b.length - p[0], "Invalid protobuf length");
            if ((tag >>> 3) == target) {
                require(result == null, "Duplicate protobuf field");
                result = Arrays.copyOfRange(b, p[0], p[0] + n);
            }
            p[0] += n;
        }
        require(result != null, "Missing protobuf field");
        return result;
    }
    String balance(String input) throws Exception {
        String address = input.trim();
        require(address.matches("cosmos1[a-z0-9]{38}"), "Invalid Cosmos address format");
        network();
        ByteArrayOutputStream q = new ByteArrayOutputStream();
        field(q, 1, address); field(q, 2, "uhotx");
        JSONObject r = get("/abci_query?path=" + encode("\"/cosmos.bank.v1beta1.Query/Balance\"") +
            "&data=0x" + hex(q.toByteArray()) + "&prove=false").getJSONObject("response");
        require(!r.has("code") || r.getInt("code") == 0, "Balance query rejected");
        byte[] coin = value(Base64.decode(r.getString("value"), Base64.DEFAULT), 1);
        String denom = new String(value(coin,1), StandardCharsets.UTF_8);
        String amount = new String(value(coin,2), StandardCharsets.UTF_8);
        require("uhotx".equals(denom) && amount.matches("[0-9]{1,100}"), "Invalid bank balance response");
        return "Balance: " + amount + " uhotx\nAddress: " + address + "\nChain: " + CHAIN;
    }
}
