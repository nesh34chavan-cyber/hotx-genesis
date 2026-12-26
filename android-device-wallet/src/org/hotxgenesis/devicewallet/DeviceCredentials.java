package org.hotxgenesis.devicewallet;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Disposable lab credentials only; app/device access authorizes test operations. */
final class DeviceCredentials implements AutoCloseable {
    private static final String ALIAS="hotx-device-fixture-v1";
    private static final byte[] AAD={72,79,84,88,1};
    private static final int SIZE=48,IV_SIZE=12,RAW_SIZE=SIZE*3,SEALED_SIZE=RAW_SIZE+16;
    final char[] source,backup,recovered;
    private DeviceCredentials(byte[] raw)throws IOException{
        if(raw.length!=RAW_SIZE)throw new IOException("Invalid device credentials");
        for(byte b:raw)if(!((b>='0'&&b<='9')||(b>='a'&&b<='f')))throw new IOException("Invalid device credentials");
        source=new char[SIZE];backup=new char[SIZE];recovered=new char[SIZE];
        for(int i=0;i<SIZE;i++){source[i]=(char)raw[i];backup[i]=(char)raw[SIZE+i];recovered[i]=(char)raw[2*SIZE+i];}
        if(Arrays.equals(source,backup)||Arrays.equals(source,recovered)||Arrays.equals(backup,recovered)){close();throw new IOException("Invalid device credentials");}
    }
    @Override public void close(){Arrays.fill(source,'\0');Arrays.fill(backup,'\0');Arrays.fill(recovered,'\0');}
    private static File envelope(Context c){return new File(c.getNoBackupFilesDir(),"device-credentials-v1.bin");}
    static boolean exists(Context c){return envelope(c).exists();}
    private static SecretKey key(boolean allowCreate)throws Exception{
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        if(ks.containsAlias(ALIAS)){
            java.security.Key k=ks.getKey(ALIAS,null);
            if(!(k instanceof SecretKey))throw new IOException("Device credential key unavailable");
            return (SecretKey)k;
        }
        if(!allowCreate)throw new IOException("Device credential key unavailable");
        KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build());
        return g.generateKey();
    }
    private static byte[] randomRaw(){
        SecureRandom rng=new SecureRandom();
        byte[] random=new byte[RAW_SIZE/2],raw=new byte[RAW_SIZE];
        rng.nextBytes(random);
        byte[] hex="0123456789abcdef".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        for(int i=0;i<random.length;i++){int b=random[i]&255;raw[i*2]=hex[b>>>4];raw[i*2+1]=hex[b&15];}
        Arrays.fill(random,(byte)0);return raw;
    }
    /** Only call when no wallet keyring exists. Never replace an existing envelope. */
    static synchronized DeviceCredentials forNewWallet(Context c)throws Exception{
        File dst=envelope(c);
        if(dst.exists())return load(c);
        byte[] raw=randomRaw();
        File temp=null;
        try{
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE,key(true));
            cipher.updateAAD(AAD);
            byte[] iv=cipher.getIV(),sealed=cipher.doFinal(raw);
            if(iv.length!=IV_SIZE||sealed.length!=SEALED_SIZE)throw new IOException("Device credential encryption failed");
            temp=File.createTempFile("device-credentials-",".tmp",dst.getParentFile());
            try(FileOutputStream out=new FileOutputStream(temp)){
                out.write(AAD);out.write(iv);out.write(sealed);out.getFD().sync();
            }
            if(dst.exists())throw new IOException("Existing device credentials preserved");
            Files.move(temp.toPath(),dst.toPath(),StandardCopyOption.ATOMIC_MOVE);
            // Reopen the durable envelope, not the in-memory generated password.
            return load(c);
        }finally{Arrays.fill(raw,(byte)0);if(temp!=null&&temp.exists())temp.delete();}
    }
    static synchronized DeviceCredentials load(Context c)throws Exception{
        File file=envelope(c);
        if(!file.isFile()||file.length()!=AAD.length+IV_SIZE+SEALED_SIZE)throw new IOException("Device credential envelope unavailable");
        byte[] blob=Files.readAllBytes(file.toPath());
        byte[] raw=null;
        try{
            if(blob.length!=AAD.length+IV_SIZE+SEALED_SIZE||!Arrays.equals(AAD,Arrays.copyOfRange(blob,0,AAD.length)))throw new IOException("Invalid credential envelope");
            Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,blob,AAD.length,IV_SIZE));
            cipher.updateAAD(AAD);
            raw=cipher.doFinal(blob,AAD.length+IV_SIZE,SEALED_SIZE);
            return new DeviceCredentials(raw);
        }finally{if(raw!=null)Arrays.fill(raw,(byte)0);Arrays.fill(blob,(byte)0);}
    }
}
