package org.hotxgenesis.transferlab;

import android.content.Context;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Offline disposable test key. Only bounded private-testnet sends; no network or arbitrary signing. */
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
    synchronized String sign(char[] password,String recipient,String amount,String account,String sequence,String timeout) throws Exception {
        validate(password);validateTransfer(recipient,amount,account,sequence,timeout);
        if(!initialized())throw new IOException("Create a disposable wallet first");
        String hex=run("sign",password,true,recipient,amount,account,sequence,timeout).trim();
        if(hex.length()<100||hex.length()>4096||(hex.length()%2)!=0||!hex.matches("[0-9a-f]+"))
            throw new IOException("Signed test transaction unavailable");
        return hex;
    }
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
                for(String stage:new String[]{"validate","codec","open-keyring","new-mnemonic","read-key","public-address","sign-private-transfer"})
                    if(text.contains("stage "+stage))return "native runtime error at "+stage;
                return "native runtime error";
            }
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
        String stage=operation.equals("sign")?"Test transfer signing":(captureAddress?"Address lookup":"Key creation");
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
            if(!process.waitFor(30,TimeUnit.SECONDS))throw new IOException(stage+" timed out");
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
