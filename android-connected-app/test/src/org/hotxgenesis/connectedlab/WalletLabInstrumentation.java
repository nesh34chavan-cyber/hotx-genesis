package org.hotxgenesis.connectedlab;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import org.json.JSONObject;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;

/** CI-only instrumentation. No fixture keys or passwords leave the emulator. */
public final class WalletLabInstrumentation extends Instrumentation {
    private Bundle args;
    @Override public void onCreate(Bundle b){super.onCreate(b);args=b;start();}
    private static Method method(Class<?> c,String name,Class<?>... p)throws Exception {Method m=c.getDeclaredMethod(name,p);m.setAccessible(true);return m;}
    @Override public void onStart(){
        super.onStart();
        Bundle result=new Bundle();
        char[] correct="HotxFixturePassword2026".toCharArray(),wrong="WrongFixturePassword".toCharArray();
        try{
            Context ctx=getTargetContext();
            Class<?> c=ctx.getClassLoader().loadClass("org.hotxgenesis.connectedlab.LocalWallet");
            Constructor<?> ctor=c.getDeclaredConstructor(Context.class);ctor.setAccessible(true);Object wallet=ctor.newInstance(ctx);
            Method create=method(c,"create",char[].class),address=method(c,"address",char[].class);
            Method prepare=method(c,"prepare",String.class,String.class,String.class);
            Method submit=method(c,"submit",char[].class,JSONObject.class);
            Method pending=method(c,"pending"),ack=method(c,"acknowledge");
            String phase=args.getString("phase","");
            if("create".equals(phase)){
                String a=(String)create.invoke(wallet,(Object)correct);
                if(!a.matches("cosmos1[a-z0-9]{38}"))throw new IllegalStateException("invalid fixture address");
                result.putString("public_address",a);
            }else if("send".equals(phase)){
                String a=(String)address.invoke(wallet,(Object)correct);
                if(!a.equals(args.getString("expected")))throw new IllegalStateException("fixture address changed");
                JSONObject in=(JSONObject)prepare.invoke(wallet,a,args.getString("recipient"),"1000");
                if(!in.getString("sequence").equals("0"))throw new IllegalStateException("unexpected fixture sequence");
                boolean refused=false;
                try{submit.invoke(wallet,wrong,in);}catch(InvocationTargetException e){refused=true;}
                if(!refused||!"none".equals(((JSONObject)pending.invoke(wallet)).optString("state")))throw new IllegalStateException("wrong-password send not rejected");
                JSONObject s=(JSONObject)submit.invoke(wallet,correct,in);
                if(!"accepted".equals(s.getString("state")))throw new IllegalStateException("submission did not report CheckTx acceptance");
                String hash=s.getString("hash");
                if(!hash.matches("[0-9A-F]{64}"))throw new IllegalStateException("invalid transaction hash");
                refused=false;
                try{submit.invoke(wallet,correct,in);}catch(InvocationTargetException e){refused=true;}
                if(!refused||!hash.equals(((JSONObject)pending.invoke(wallet)).getString("hash")))throw new IllegalStateException("duplicate pending submission not fenced");
                result.putString("tx_hash",hash);
            }else if("receipt".equals(phase)){
                JSONObject p=(JSONObject)pending.invoke(wallet);
                if(!args.getString("hash").equals(p.getString("hash")))throw new IllegalStateException("pending hash lost across restart");
                JSONObject x=(JSONObject)ack.invoke(wallet);
                if(!p.getString("hash").equals(x.getString("hash"))||x.getInt("code")!=0||Long.parseLong(x.getString("height"))<=0)throw new IllegalStateException("receipt mismatch");
                if(!"none".equals(((JSONObject)pending.invoke(wallet)).optString("state")))throw new IllegalStateException("verified journal not acknowledged");
                result.putString("tx_hash",x.getString("hash"));
            }else throw new IllegalStateException("unknown fixture phase");
            result.putString("stream","\nPASS connected APK "+phase+"\n");
            finish(Activity.RESULT_OK,result);
        }catch(Throwable e){
            Throwable cause=e instanceof InvocationTargetException&&e.getCause()!=null?e.getCause():e;
            String d=cause.getMessage();
            if(d==null||!(d.startsWith("Connected wallet operation")||d.startsWith("Key creation")||d.startsWith("Address lookup")||
                d.startsWith("invalid fixture")||d.startsWith("fixture address")||d.startsWith("unexpected fixture")||
                d.startsWith("wrong-password")||d.startsWith("submission did")||d.startsWith("invalid transaction")||
                d.startsWith("duplicate pending")||d.startsWith("pending hash")||d.startsWith("receipt mismatch")||d.startsWith("verified journal")))d="";
            result.putString("stream","\nFAIL connected APK: "+cause.getClass().getSimpleName()+" "+d+"\n");
            finish(Activity.RESULT_CANCELED,result);
        }finally{Arrays.fill(correct,'\0');Arrays.fill(wrong,'\0');}
    }
}
