package org.hotxgenesis.devicewallet;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.TextView;
import org.json.JSONObject;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.util.Arrays;

/** Actual app controls and persistent device credentials on an isolated CI emulator. */
public final class WalletLabInstrumentation extends Instrumentation {
    private Bundle args;
    @Override public void onCreate(Bundle b){super.onCreate(b);args=b;start();}
    private static Method method(Class<?> c,String name,Class<?>... p)throws Exception {Method m=c.getDeclaredMethod(name,p);m.setAccessible(true);return m;}
    private String uiText(Activity a,int id){
        final String[] value={""};
        runOnMainSync(()->{View v=a.findViewById(id);if(v instanceof TextView)value[0]=((TextView)v).getText().toString();});
        return value[0];
    }
    private void uiClick(Activity a,int id)throws Exception{
        final boolean[] clicked={false};
        runOnMainSync(()->{View v=a.findViewById(id);if(v!=null&&v.isEnabled())clicked[0]=v.performClick();});
        if(!clicked[0])throw new IllegalStateException("UI action unavailable");
        waitForIdleSync();
    }
    private boolean enabled(Activity a,int id){
        final boolean[] value={false};
        runOnMainSync(()->{View v=a.findViewById(id);value[0]=v!=null&&v.isEnabled();});
        return value[0];
    }
    private String awaitStatus(Activity a,String prefix)throws Exception{
        for(int n=0;n<180;n++){
            String status=uiText(a,0x101007);
            if(status.startsWith(prefix))return status;
            if(status.contains("rejected"))throw new IllegalStateException("Device wallet UI operation rejected");
            SystemClock.sleep(250);
        }
        throw new IllegalStateException("Device wallet UI operation timed out");
    }
    private String createThroughUI(Context ctx)throws Exception{
        Intent intent=new Intent();
        intent.setClassName(ctx.getPackageName(),"org.hotxgenesis.devicewallet.MainActivity");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        Activity a=startActivitySync(intent);
        try{
            waitForIdleSync();
            uiClick(a,0x101001);
            awaitStatus(a,"PASS device-protected source authentication.");
            String displayed=uiText(a,0x101006);
            if(!displayed.matches("Wallet address: cosmos1[a-z0-9]{38}"))throw new IllegalStateException("Invalid device fixture address");
            if(enabled(a,0x101001)||enabled(a,0x101008))throw new IllegalStateException("Duplicate create or unverified send enabled");
            uiClick(a,0x101002);
            awaitStatus(a,"PASS device-protected source authentication.");
            if(!displayed.equals(uiText(a,0x101006)))throw new IllegalStateException("Device wallet unlock identity changed");
            uiClick(a,0x101003);awaitStatus(a,"PASS encrypted backup saved locally.");
            uiClick(a,0x101004);awaitStatus(a,"PASS restored separate keyring.");
            if(enabled(a,0x101008))throw new IllegalStateException("Unverified send enabled");
            uiClick(a,0x101005);awaitStatus(a,"PASS recovered signing identity.");
            if(!enabled(a,0x101008))throw new IllegalStateException("Verified transfer not enabled");
            return displayed.substring("Wallet address: ".length());
        }finally{runOnMainSync(a::finish);waitForIdleSync();}
    }
    private void tamperCheck(Context ctx)throws Exception{
        File original=new File(ctx.getNoBackupFilesDir(),"device-credentials-v1.bin");
        byte[] sealed=Files.readAllBytes(original.toPath());
        if(sealed.length!=177)throw new IllegalStateException("Credential envelope format rejected");
        File fixture=Files.createTempDirectory(ctx.getCacheDir().toPath(),"device-envelope-test-").toFile();
        File altered=new File(fixture,original.getName());
        try{
            byte[] tampered=sealed.clone();tampered[tampered.length-1]^=1;
            Files.write(altered.toPath(),tampered);
            Context copy=new ContextWrapper(ctx){@Override public File getNoBackupFilesDir(){return fixture;}};
            Class<?> cred=ctx.getClassLoader().loadClass("org.hotxgenesis.devicewallet.DeviceCredentials");
            boolean refused=false;
            try{
                Object opened=method(cred,"load",Context.class).invoke(null,copy);
                if(opened instanceof AutoCloseable)((AutoCloseable)opened).close();
            }catch(InvocationTargetException e){refused=true;}
            if(!refused)throw new IllegalStateException("Tampered credential envelope accepted");
            if(!Arrays.equals(sealed,Files.readAllBytes(original.toPath())))throw new IllegalStateException("Original envelope changed");
        }finally{altered.delete();fixture.delete();}
    }
    @Override public void onStart(){
        super.onStart();
        Bundle result=new Bundle();
        try{
            Context ctx=getTargetContext();
            Class<?> c=ctx.getClassLoader().loadClass("org.hotxgenesis.devicewallet.DeviceWallet");
            Constructor<?> ctor=c.getDeclaredConstructor(Context.class);ctor.setAccessible(true);Object wallet=ctor.newInstance(ctx);
            Method create=method(c,"create"),unlock=method(c,"unlock"),proof=method(c,"proof",String.class);
            Method prepare=method(c,"prepare",String.class,String.class,String.class);
            Method submit=method(c,"submit",JSONObject.class),pending=method(c,"pending"),ack=method(c,"acknowledge");
            String phase=args.getString("phase","");
            if("create".equals(phase)){
                String a=createThroughUI(ctx);
                if(!a.equals(unlock.invoke(wallet)))throw new IllegalStateException("Device source reopen failed");
                boolean refused=false;
                try{create.invoke(wallet);}catch(InvocationTargetException e){refused=true;}
                if(!refused||!a.equals(unlock.invoke(wallet)))throw new IllegalStateException("Duplicate device creation not rejected");
                tamperCheck(ctx);
                result.putString("public_address",a);
                result.putString("device_gate","PASS actual create, unlock, backup, restore and proof buttons; disabled duplicate creation; tampered credential envelope rejected");
            }else if("send".equals(phase)){
                String a=(String)unlock.invoke(wallet);
                if(!a.equals(args.getString("expected"))||!a.equals(proof.invoke(wallet,a)))throw new IllegalStateException("Device source/recovered identity after process restart mismatch");
                JSONObject in=(JSONObject)prepare.invoke(wallet,a,args.getString("recipient"),"1000");
                if(!in.getString("sequence").equals("0"))throw new IllegalStateException("Unexpected fixture sequence");
                JSONObject s=(JSONObject)submit.invoke(wallet,in);
                if(!"accepted".equals(s.getString("state")))throw new IllegalStateException("CheckTx acceptance unavailable");
                String hash=s.getString("hash");
                if(!hash.matches("[0-9A-F]{64}"))throw new IllegalStateException("Invalid transaction hash");
                boolean refused=false;
                try{submit.invoke(wallet,in);}catch(InvocationTargetException e){refused=true;}
                if(!refused||!hash.equals(((JSONObject)pending.invoke(wallet)).getString("hash")))throw new IllegalStateException("Duplicate pending submission not fenced");
                result.putString("tx_hash",hash);
                result.putString("restart_gate","PASS encrypted device credentials and recovery proof survived process restart");
            }else if("receipt".equals(phase)){
                JSONObject p=(JSONObject)pending.invoke(wallet);
                if(!args.getString("hash").equals(p.getString("hash")))throw new IllegalStateException("Pending hash lost across restart");
                JSONObject x=(JSONObject)ack.invoke(wallet);
                if(!p.getString("hash").equals(x.getString("hash"))||x.getInt("code")!=0||Long.parseLong(x.getString("height"))<=0)throw new IllegalStateException("Receipt mismatch");
                if(!"none".equals(((JSONObject)pending.invoke(wallet)).optString("state")))throw new IllegalStateException("Verified journal not acknowledged");
                result.putString("tx_hash",x.getString("hash"));
            }else throw new IllegalStateException("Unknown fixture phase");
            result.putString("stream","\nPASS device-managed APK "+phase+"\n");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable e){
            Throwable cause=e instanceof InvocationTargetException&&e.getCause()!=null?e.getCause():e;
            // No key material, credentials, raw error contents or exception stack in CI output.
            String detail=cause.getClass().getSimpleName();
            String d=cause.getMessage();
            if(d!=null&&(d.startsWith("Device wallet UI")||d.startsWith("UI action")||d.startsWith("Device source")||d.startsWith("Duplicate")||d.startsWith("Credential envelope")||d.startsWith("Tampered")||d.startsWith("Original envelope")||d.startsWith("Invalid device fixture")||d.startsWith("Unverified")||d.startsWith("Verified transfer")))detail+=" "+d;
            result.putString("stream","\nFAIL device-managed APK: "+detail+"\n");finish(Activity.RESULT_CANCELED,result);
        }
    }
}
