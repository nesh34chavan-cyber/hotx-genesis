package org.hotxgenesis.devicewallet;

import android.content.Context;
import org.json.JSONObject;
import java.io.IOException;

/** One device-bound disposable wallet, never imports or touches other packages. */
final class DeviceWallet {
    private final Context context;
    private final LocalWallet wallet;
    DeviceWallet(Context c){context=c.getApplicationContext();wallet=new LocalWallet(context);}
    boolean initialized(){return wallet.initialized();}
    boolean hasBackup(){return wallet.hasBackup();}
    boolean hasRestored(){return wallet.hasRestored();}
    synchronized String create()throws Exception{
        if(initialized())throw new IOException("Existing wallet preserved");
        final String created;
        try(DeviceCredentials p=DeviceCredentials.forNewWallet(context)){created=wallet.create(p.source);}
        // Test persistence and authentication using a separate decryption and helper invocation.
        String reopened=unlock();
        if(!created.equals(reopened))throw new IOException("Created identity mismatch");
        return reopened;
    }
    synchronized String unlock()throws Exception{
        try(DeviceCredentials p=DeviceCredentials.load(context)){return wallet.address(p.source);}
    }
    private void source(String expected,DeviceCredentials p)throws Exception{
        if(!expected.equals(wallet.address(p.source)))throw new IOException("Source identity mismatch");
    }
    synchronized String backup(String expected)throws Exception{
        try(DeviceCredentials p=DeviceCredentials.load(context)){source(expected,p);return wallet.createBackup(expected,p.source,p.backup);}
    }
    synchronized String restore(String expected)throws Exception{
        try(DeviceCredentials p=DeviceCredentials.load(context)){source(expected,p);return wallet.restoreBackup(expected,p.recovered,p.backup);}
    }
    synchronized String proof(String expected)throws Exception{
        try(DeviceCredentials p=DeviceCredentials.load(context)){source(expected,p);return wallet.recoveredProof(expected,p.recovered);}
    }
    synchronized String selfTest()throws Exception{return wallet.selfTest();}
    synchronized JSONObject prepare(String sender,String recipient,String amount)throws Exception{
        if(!hasBackup()||!hasRestored()||!sender.equals(proof(sender)))throw new IOException("Recovery proof required");
        return wallet.prepare(sender,recipient,amount);
    }
    synchronized JSONObject submit(JSONObject in)throws Exception{
        String sender=in.getString("sender");
        if(!hasBackup()||!hasRestored()||!sender.equals(proof(sender)))throw new IOException("Recovery proof required");
        try(DeviceCredentials p=DeviceCredentials.load(context)){source(sender,p);return wallet.submit(p.source,in);}
    }
    synchronized JSONObject pending()throws Exception{return wallet.pending();}
    synchronized JSONObject acknowledge()throws Exception{return wallet.acknowledge();}
}
