package org.hotxgenesis.recoverydiag;

import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

/** Private sandbox only. All commands return only a public Cosmos address. */
final class LocalWallet {
    static final class Failure extends IOException { Failure(String message){super(message);} }
    private final File executable,root,cache;
    LocalWallet(Context c){
        executable=new File(c.getApplicationInfo().nativeLibraryDir,"libhotxkey.so");
        root=new File(c.getNoBackupFilesDir(),"hotx-recovery-fixture");
        cache=c.getCacheDir();
    }
    static void validate(char[] p,boolean backup)throws IOException{
        if(p.length<(backup?16:12)||p.length>64)throw new Failure(backup?"Backup password: 16–64 characters":"Wallet password: 12–64 characters");
        for(char c:p)if(c<32||c>126)throw new Failure("Use printable ASCII");
    }
    static void separate(char[] a,char[] b)throws IOException{
        validate(a,false);validate(b,true);if(Arrays.equals(a,b))throw new Failure("Use a different backup password");
    }
    boolean source(){return new File(root,"source").isDirectory();}
    boolean backup(){return new File(root,"recovery.json").isFile();}
    boolean restored(){return new File(root,"restored").isDirectory();}
    synchronized String create(char[] pass)throws Exception{
        validate(pass,false);if(source())throw new Failure("Source already exists");
        if(!root.isDirectory()&&!root.mkdir())throw new Failure("Private storage unavailable");
        return run("create",null,pass,null);
    }
    synchronized String address(char[] pass)throws Exception{
        validate(pass,false);return run("address",null,pass,null);
    }
    synchronized String backup(String expected,char[] pass,char[] secret)throws Exception{
        separate(pass,secret);if(backup())throw new Failure("Backup already exists");
        return run("backup",expected,pass,secret);
    }
    synchronized String restore(String expected,char[] pass,char[] secret)throws Exception{
        separate(pass,secret);if(restored())throw new Failure("Recovered key already exists");
        return run("restore",expected,pass,secret);
    }
    synchronized String proof(String expected,char[] pass)throws Exception{
        validate(pass,false);return run("proof",expected,pass,null);
    }
    private static byte[] bounded(InputStream i)throws IOException{
        try(InputStream in=i;ByteArrayOutputStream b=new ByteArrayOutputStream()){
            byte[] buf=new byte[256];int n;boolean large=false;
            while((n=in.read(buf))!=-1){if(b.size()+n>4096)large=true;if(!large)b.write(buf,0,n);}
            if(large)throw new Failure("Invalid response");return b.toByteArray();
        }
    }
    private static String category(byte[] raw){
        String s=new String(raw,StandardCharsets.UTF_8);
        // Never expose raw stderr, password prompts, filesystem paths, args or key output.
        String[][] categories={
            {"INPUT","Invalid operation input."},{"ROOT_STORAGE","Private app storage unavailable."},
            {"OPERATION_LOCK","A previous operation was interrupted or is busy. Do not clear app data."},
            {"BACKUP_INPUT","Backup password input rejected."},{"SOURCE_STORAGE","Source keyring unavailable."},
            {"SOURCE_CREATE","Source wallet creation rejected."},{"SOURCE_LOOKUP","Source wallet could not be unlocked. Verify the original source password."},
            {"SOURCE_IDENTITY","Entered original address does not match the source wallet."},
            {"BACKUP_EXISTS","Encrypted backup already exists."},{"BACKUP_ENCRYPT","Encrypted backup creation rejected."},
            {"BACKUP_STORAGE","Encrypted backup file unavailable or storage failed."},{"DEST_EXISTS","Recovered keyring already exists."},
            {"DEST_STORAGE","Recovered keyring storage unavailable."},{"RESTORE_AUTH","Recovery rejected. Verify backup password and original address."},
            {"DEST_LOOKUP","Recovered keyring could not be unlocked or address differs."},{"PROOF","Recovered signing proof rejected."},
            {"NATIVE_RUNTIME","Native engine runtime failure."}
        };
        for(String[] item:categories)if(s.contains("\nHOTX_DIAG:"+item[0]+"\n"))return item[1];
        return "Native operation rejected without a recognized diagnostic.";
    }
    private String run(String op,String expected,char[] pass,char[] secret)throws Exception{
        if(expected!=null&&!expected.matches("cosmos1[a-z0-9]{38}"))throw new Failure("Enter the original public address");
        if(!executable.canExecute()||!root.isDirectory())throw new Failure("Local engine unavailable");
        String[] cmd=expected==null?new String[]{executable.getAbsolutePath(),op,root.getAbsolutePath()}:
           new String[]{executable.getAbsolutePath(),op,root.getAbsolutePath(),expected};
        ProcessBuilder pb=new ProcessBuilder(cmd);pb.directory(root);
        pb.environment().put("HOME",root.getAbsolutePath());pb.environment().put("TMPDIR",cache.getAbsolutePath());
        Process process=pb.start();
        FutureTask<byte[]> out=new FutureTask<>(()->bounded(process.getInputStream()));
        FutureTask<byte[]> err=new FutureTask<>(()->bounded(process.getErrorStream()));
        Thread t=new Thread(out,"recovery-public");t.setDaemon(true);t.start();
        Thread dt=new Thread(err,"recovery-diagnostics");dt.setDaemon(true);dt.start();
        byte[] input=new byte[(secret==null?0:secret.length+1)+(pass.length+1)*12];int j=0;
        try{
            if(secret!=null){for(char c:secret)input[j++]=(byte)c;input[j++]=(byte)'\n';}
            for(int n=0;n<12;n++){for(char c:pass)input[j++]=(byte)c;input[j++]=(byte)'\n';}
            try(OutputStream stdin=process.getOutputStream()){stdin.write(input);stdin.flush();}catch(IOException ignored){}
            if(!process.waitFor(60,TimeUnit.SECONDS))throw new Failure("Local operation timed out");
            String reason="Native operation rejected without a recognized diagnostic.";
            try{byte[] diagnostic=err.get(3,TimeUnit.SECONDS);try{reason=category(diagnostic);}finally{Arrays.fill(diagnostic,(byte)0);}}catch(Exception ignored){}
            if(process.exitValue()!=0)throw new Failure(reason);
            byte[] b=out.get(3,TimeUnit.SECONDS);
            try{
                String a=new String(b,StandardCharsets.UTF_8).trim();
                if(!a.matches("cosmos1[a-z0-9]{38}")||(expected!=null&&!a.equals(expected)))throw new Failure("Identity verification failed");
                return a;
            }finally{Arrays.fill(b,(byte)0);}
        }finally{Arrays.fill(input,(byte)0);if(process.isAlive())process.destroyForcibly();if(!out.isDone())out.cancel(true);if(!err.isDone())err.cancel(true);}
    }
}
