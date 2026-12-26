package org.hotxgenesis.recoverydiag;
import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.os.Bundle;
import java.lang.reflect.*;
import java.util.Arrays;

/** CI-only disposable emulator fixture; secrets and encrypted backup never leave sandbox. */
public final class WalletLabInstrumentation extends Instrumentation {
 private Bundle args;
 @Override public void onCreate(Bundle b){super.onCreate(b);args=b;start();}
 private static Method method(Class<?> cls,String n,Class<?>... t)throws Exception{Method m=cls.getDeclaredMethod(n,t);m.setAccessible(true);return m;}
 private static void rejected(Method m,Object w,String expectedDiagnostic,Object... a)throws Exception{
  try{m.invoke(w,a);}catch(InvocationTargetException e){if(e.getCause()!=null&&e.getCause().getMessage()!=null&&e.getCause().getMessage().contains(expectedDiagnostic))return;throw new IllegalStateException("Expected sanitized diagnostic missing");}
  throw new IllegalStateException("unexpected acceptance");
 }
 @Override public void onStart(){
  super.onStart();Bundle result=new Bundle();String stage="setup";
  char[] source="HotxFixturePassword2026".toCharArray(),backup="HotxFixtureBackupPassword2026".toCharArray(),dest="HotxFixtureDestination2026".toCharArray(),wrong="WrongFixturePassword2026".toCharArray();
  try{
   Context context=getTargetContext();
   Class<?> cls=context.getClassLoader().loadClass("org.hotxgenesis.recoverydiag.LocalWallet");
   Constructor<?> ctor=cls.getDeclaredConstructor(Context.class);ctor.setAccessible(true);Object wallet=ctor.newInstance(context);
   Method create=method(cls,"create",char[].class),address=method(cls,"address",char[].class);
   Method save=method(cls,"backup",String.class,char[].class,char[].class),restore=method(cls,"restore",String.class,char[].class,char[].class),proof=method(cls,"proof",String.class,char[].class);
   Method hasBackup=method(cls,"backup"),hasRestore=method(cls,"restored");
   String phase=args.getString("phase",""),expected=args.getString("expected",""),actual;
   if("create".equals(phase)){
    stage="create";actual=(String)create.invoke(wallet,(Object)source);
    stage="wrong source password";rejected(save,wallet,"Source wallet could not be unlocked",actual,wrong,backup);
    if((Boolean)hasBackup.invoke(wallet))throw new IllegalStateException("rejected backup persisted");
    stage="encrypted backup";if(!actual.equals(save.invoke(wallet,actual,source,backup)))throw new IllegalStateException("backup identity");
    stage="backup overwrite";rejected(save,wallet,"Backup already exists",actual,source,backup);
   }else if("restore".equals(phase)){
    stage="source reopen";if(!expected.equals(address.invoke(wallet,(Object)source)))throw new IllegalStateException("source address changed");
    stage="wrong backup password";rejected(restore,wallet,"Recovery rejected",expected,dest,wrong);
    if((Boolean)hasRestore.invoke(wallet))throw new IllegalStateException("rejected restore persisted");
    stage="restore";actual=(String)restore.invoke(wallet,expected,dest,backup);
    if(!expected.equals(actual))throw new IllegalStateException("recovery identity");
    stage="restore overwrite";rejected(restore,wallet,"Recovered key already exists",expected,dest,backup);
   }else if("proof".equals(phase)){
    stage="wrong recovered password";rejected(proof,wallet,"Recovered keyring could not be unlocked",expected,wrong);
    stage="recovered signing proof";actual=(String)proof.invoke(wallet,expected,dest);
    if(!expected.equals(actual))throw new IllegalStateException("proof identity");
    stage="source still present";if(!expected.equals(address.invoke(wallet,(Object)source)))throw new IllegalStateException("source changed");
   }else throw new IllegalStateException("unknown fixture phase");
   if(!actual.matches("cosmos1[a-z0-9]{38}"))throw new IllegalStateException("invalid public address");
   result.putString("public_address",actual);result.putString("stream","\nPASS recovery APK "+phase+"\n");finish(Activity.RESULT_OK,result);
  }catch(Throwable e){result.putString("stream","\nFAIL sanitized recovery stage: "+stage+"\n");finish(Activity.RESULT_CANCELED,result);}
  finally{for(char[] x:new char[][]{source,backup,dest,wrong})Arrays.fill(x,'\0');}
 }
}
