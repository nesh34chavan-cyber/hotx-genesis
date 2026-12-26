package org.hotxgenesis.connectedlab;

import android.content.Context;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Connected disposable test key. Fixed local private-node operations only. */
final class LocalWallet {
    private final File executable, home, cache;
    LocalWallet(Context context) {
        executable = new File(context.getApplicationInfo().nativeLibraryDir, "libhotxkey.so");
        home = new File(context.getNoBackupFilesDir(), "hotx-test-keyring");
        cache = context.getCacheDir();
    }
    static void validate(char[] password) throws IOException {
        if (password.length < 12 || password.length > 64) throw new IOException("Use a 12–64 character test password");
        for(char c:password) if(c < 32 || c > 126) throw new IOException("Use printable ASCII characters");
    }
    boolean initialized() { return home.isDirectory(); }
    synchronized String create(char[] password) throws Exception {
        validate(password);
        if(home.exists() || !home.mkdir()) throw new IOException("Wallet already initialized or storage unavailable; do not overwrite it");
        run("create", password, false);
        return address(password);
    }
    synchronized String address(char[] password) throws Exception {
        validate(password);
        if(!initialized()) throw new IOException("Create a disposable wallet first");
        String address = run("address", password, true).trim();
        if(!address.matches("cosmos1[a-z0-9]{38}")) throw new IOException("Wallet address unavailable");
        return address;
    }
    static void validateTransfer(String recipient,String amount,String account,String sequence,String timeout) throws IOException {
        if(!recipient.matches("cosmos1[a-z0-9]{38}"))throw new IOException("Invalid recipient format");
        try {
            for(String v:new String[]{amount,account,sequence,timeout}) {
                if(!v.matches("0|[1-9][0-9]{0,19}"))throw new NumberFormatException();
                Long.parseUnsignedLong(v);
            }
            long n=Long.parseLong(amount);
            if(n<1||n>10000||timeout.equals("0"))throw new NumberFormatException();
        }catch(NumberFormatException e){throw new IOException("Use amount 1–10000 and valid account, sequence and expiry");}
    }
    static void validateDraft(String from,String recipient,String amount) throws IOException {
        if(!from.matches("cosmos1[a-z0-9]{38}")||from.equals(recipient))throw new IOException("Invalid sender or self transfer");
        validateTransfer(recipient,amount,"0","0","1");
    }
    static void validateIntent(JSONObject in) throws Exception {
        if(!"hotx-dev-1".equals(in.getString("chain")))throw new IOException("Unexpected chain");
        validateDraft(in.getString("sender"),in.getString("recipient"),in.getString("amount"));
        validateTransfer(in.getString("recipient"),in.getString("amount"),in.getString("account_number"),in.getString("sequence"),in.getString("expiry"));
    }
    synchronized JSONObject prepare(String from,String recipient,String amount) throws Exception {
        validateDraft(from,recipient,amount);
        JSONObject in=new JSONObject(run("prepare",new char[0],true,from,recipient,amount));
        validateIntent(in);
        if(!from.equals(in.getString("sender"))||!recipient.equals(in.getString("recipient"))||!amount.equals(in.getString("amount")))throw new IOException("Prepared transfer differs from draft");
        return in;
    }
    synchronized JSONObject submit(char[] password,JSONObject in) throws Exception {
        validate(password);validateIntent(in);
        JSONObject s=new JSONObject(run("submit",password,true,in.getString("sender"),in.getString("recipient"),in.getString("amount"),in.getString("account_number"),in.getString("sequence"),in.getString("expiry")));
        if(!s.getString("hash").matches("[0-9A-F]{64}")||!s.getString("state").matches("accepted|rejected|unknown"))throw new IOException("Unknown submission; check pending receipt");
        return s;
    }
    synchronized JSONObject pending() throws Exception {return new JSONObject(run("pending",new char[0],true));}
    synchronized JSONObject acknowledge() throws Exception {return new JSONObject(run("ack",new char[0],true));}
    private static byte[] readBounded(InputStream in) throws IOException {
        try(InputStream input=in; ByteArrayOutputStream kept=new ByteArrayOutputStream()) {
            byte[] chunk=new byte[256]; int n; boolean oversized=false;
            while((n=input.read(chunk))!=-1) {
                if(kept.size()+n>4096) oversized=true;
                if(!oversized) kept.write(chunk,0,n);
            }
            if(oversized) throw new IOException("Unexpected wallet response");
            return kept.toByteArray();
        }
    }
    // Never print raw native output or exceptions. Return only an allowlisted failure category.
    private static String category(byte[] response) {
        try {
            String text = new String(response, StandardCharsets.UTF_8).toLowerCase(java.util.Locale.ROOT);
            if(text.contains("unknown flag"))return "unsupported CLI flag";
            if(text.contains("permission denied"))return "native permission denied";
            if(text.contains("no such file")||text.contains("not found"))return "local file or key unavailable";
            if(text.contains("panic")){
                for(String stage:new String[]{"validate","codec","open-keyring","new-mnemonic","read-key","public-address","local-relay-query","local-relay-submit"})
                    if(text.contains("stage "+stage))return "native runtime error at "+stage;
                return "native runtime error";
            }
            if(text.contains("local relay preparation rejected"))return "check local node, recipient and balance";
            if(text.contains("local relay submission rejected"))return "review rejected or pending state; check receipt";
            if(text.contains("pending receipt unavailable"))return "receipt unavailable; do not resend";
            if(text.contains("pending journal requires recovery"))return "pending journal requires recovery";
            if(text.contains("password")||text.contains("passphrase"))return "keyring authentication";
            if(text.contains("keyring"))return "keyring error";
            return "native command error";
        } finally {Arrays.fill(response,(byte)0);}
    }
    private String run(String operation,char[] password,boolean captureAddress,String... publicArgs) throws Exception {
        if(!executable.isFile() || !executable.canExecute()) throw new IOException("Native wallet engine unavailable");
        String[] command=new String[3+publicArgs.length];
        command[0]=executable.getAbsolutePath();command[1]=operation;command[2]=home.getAbsolutePath();
        System.arraycopy(publicArgs,0,command,3,publicArgs.length);
        ProcessBuilder builder=new ProcessBuilder(command);
        builder.directory(home);
        builder.environment().put("HOME",home.getAbsolutePath());
        builder.environment().put("TMPDIR",cache.getAbsolutePath());
        // Drain diagnostics privately and reduce them to an allowlisted category; never log raw stderr.
        if(!captureAddress) builder.redirectOutput(new File("/dev/null"));
        Process process;
        try {process=builder.start();}
        catch(IOException e){throw new IOException("Native engine could not execute ("+e.getClass().getSimpleName()+")");}
        String stage=operation.equals("create")?"Key creation":operation.equals("address")?"Address lookup":"Connected wallet operation";
        FutureTask<byte[]> reader=null;
        FutureTask<byte[]> diagnostic=new FutureTask<>(()->readBounded(process.getErrorStream()));
        Thread errorThread=new Thread(diagnostic,"wallet-private-diagnostic");
        errorThread.setDaemon(true);errorThread.start();
        byte[] input=new byte[(password.length+1)*12];
        try {
            if(captureAddress) {
                reader=new FutureTask<>(()->readBounded(process.getInputStream()));
                Thread thread=new Thread(reader,"wallet-public-address");
                thread.setDaemon(true);thread.start();
            }
            // The SDK may request multiple password entries; never put them in argv or logs.
            for(int i=0;i<12;i++){
                for(int j=0;j<password.length;j++)input[i*(password.length+1)+j]=(byte)password[j];
                input[(i+1)*(password.length+1)-1]=(byte)'\n';
            }
            // A native command can reject input and close stdin immediately. Inspect its exit code.
            try(OutputStream stdin=process.getOutputStream()){stdin.write(input);stdin.flush();}
            catch(IOException ignored) { /* result determined by native exit status */ }
            if(!process.waitFor(75,TimeUnit.SECONDS))throw new IOException(stage+" timed out");
            String reason="native command error";
            try {reason=category(diagnostic.get(3,TimeUnit.SECONDS));}
            catch(Exception ignored) { /* no raw diagnostics */ }
            if(process.exitValue()!=0)throw new IOException(stage+" rejected (exit "+process.exitValue()+": "+reason+")");
            if(!captureAddress)return "";
            byte[] response=reader.get(3,TimeUnit.SECONDS);
            try {return new String(response,StandardCharsets.UTF_8);}
            finally {Arrays.fill(response,(byte)0);}
        } finally {
            Arrays.fill(input,(byte)0);
            if(process.isAlive())process.destroyForcibly();
            if(reader!=null && !reader.isDone())reader.cancel(true);
            if(!diagnostic.isDone())diagnostic.cancel(true);
        }
    }
}
