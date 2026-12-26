package org.hotxgenesis.walletlab;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;

/** CI-only test APK, never included in the delivered wallet artifact. */
public final class WalletLabInstrumentation extends Instrumentation {
    private Bundle args;
    @Override public void onCreate(Bundle b){super.onCreate(b);args=b;start();}
    @Override public void onStart(){
        super.onStart();
        Bundle result=new Bundle();
        char[] correct="HotxFixturePassword2026".toCharArray();
        char[] wrong="WrongFixturePassword".toCharArray();
        try{
            Context context=getTargetContext();
            Class<?> backend=context.getClassLoader().loadClass("org.hotxgenesis.walletlab.LocalWallet");
            Constructor<?> ctor=backend.getDeclaredConstructor(Context.class);
            ctor.setAccessible(true);
            Object wallet=ctor.newInstance(context);
            Method create=backend.getDeclaredMethod("create",char[].class);
            Method address=backend.getDeclaredMethod("address",char[].class);
            create.setAccessible(true);address.setAccessible(true);
            String phase=args.getString("phase","");
            String actual;
            if("create".equals(phase)){
                actual=(String)create.invoke(wallet,(Object)correct);
            } else if("reopen".equals(phase)){
                boolean rejected=false;
                try {address.invoke(wallet,(Object)wrong);}
                catch(InvocationTargetException e) {
                    // Wrong password must reject; a subsequent correct lookup is the positive control.
                    rejected=true;
                }
                if(!rejected)throw new IllegalStateException("Wrong fixture password accepted");
                actual=(String)address.invoke(wallet,(Object)correct);
                if(!actual.equals(args.getString("expected","")))throw new IllegalStateException("Public address changed after restart");
            } else throw new IllegalStateException("Invalid fixture phase");
            if(!actual.matches("cosmos1[a-z0-9]{38}"))throw new IllegalStateException("Invalid public address");
            result.putString("public_address",actual);
            result.putString("stream","\nPASS native keyring "+phase+"\n");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable e){
            Throwable cause=e instanceof InvocationTargetException && e.getCause()!=null?e.getCause():e;
            String detail=cause.getMessage();
            // Only allow known non-secret diagnostic messages from the app.
            if(detail==null||!(detail.startsWith("Native engine could not execute")||detail.startsWith("Key creation rejected")||
                detail.startsWith("Address lookup rejected")||detail.startsWith("Key creation timed out")||
                detail.startsWith("Address lookup timed out")||detail.startsWith("Wallet address unavailable")||
                detail.startsWith("Wallet already initialized")||detail.startsWith("Native wallet engine unavailable")||
                detail.startsWith("Wrong fixture password accepted")||detail.startsWith("Public address changed")))detail="";
            result.putString("stream","\nFAIL native keyring: "+cause.getClass().getSimpleName()+" "+detail+"\n");
            finish(Activity.RESULT_CANCELED,result);
        }finally{Arrays.fill(correct,'\0');Arrays.fill(wrong,'\0');}
    }
}
