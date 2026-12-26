package org.hotxgenesis.walletlab;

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

/** Offline disposable test key. No network, arbitrary CLI, recovery phrase or signing interface. */
final class LocalWallet {
    private final File executable, home, cache;
    private static final String NAME = "hotx-app-test";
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
        run(new String[]{"keys", "add", NAME, "--no-backup", "--output", "json"}, password, false);
        return address(password);
    }
    synchronized String address(char[] password) throws Exception {
        validate(password);
        if(!initialized()) throw new IOException("Create a disposable wallet first");
        String address = run(new String[]{"keys", "show", NAME, "-a"}, password, true).trim();
        if(!address.matches("cosmos1[a-z0-9]{38}")) throw new IOException("Wallet address unavailable");
        return address;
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
    private String run(String[] operation,char[] password,boolean captureAddress) throws Exception {
        if(!executable.isFile() || !executable.canExecute()) throw new IOException("Native wallet engine unavailable");
        String[] command=new String[operation.length+5];
        command[0]=executable.getAbsolutePath();
        System.arraycopy(operation,0,command,1,operation.length);
        int p=operation.length+1;
        command[p++]="--home";command[p++]=home.getAbsolutePath();
        command[p++]="--keyring-backend";command[p]="file";
        ProcessBuilder builder=new ProcessBuilder(command);
        builder.directory(home);
        builder.environment().put("HOME",home.getAbsolutePath());
        builder.environment().put("TMPDIR",cache.getAbsolutePath());
        builder.redirectError(new File("/dev/null"));
        if(!captureAddress) builder.redirectOutput(new File("/dev/null"));
        Process process=builder.start();
        FutureTask<byte[]> reader=null;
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
            try(OutputStream stdin=process.getOutputStream()){stdin.write(input);stdin.flush();}
            if(!process.waitFor(30,TimeUnit.SECONDS))throw new IOException("Wallet operation timed out");
            if(process.exitValue()!=0)throw new IOException("Wallet operation rejected (password or local keyring)");
            if(!captureAddress)return "";
            byte[] response=reader.get(3,TimeUnit.SECONDS);
            try {return new String(response,StandardCharsets.UTF_8);}
            finally {Arrays.fill(response,(byte)0);}
        } finally {
            Arrays.fill(input,(byte)0);
            if(process.isAlive())process.destroyForcibly();
            if(reader!=null && !reader.isDone())reader.cancel(true);
        }
    }
}
