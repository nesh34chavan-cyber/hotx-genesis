package org.hotxgenesis.recoverydiag;
import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.WindowManager;
import android.view.View;
import android.widget.*;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
 private static final int BG=0xFF111318,PANEL=0xFF1D2129,GOLD=0xFFE9BE61,WHITE=0xFFF4F5F7,MUTED=0xFFB6BAC4;
 private final ExecutorService worker=Executors.newSingleThreadExecutor();
 private LocalWallet wallet; private TextView status; private Button create,read,backup,restore,proof;
 private String original="";
 private int dp(float n){return (int)(getResources().getDisplayMetrics().density*n+0.5f);}
 private GradientDrawable bg(int c){GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(10));return d;}
 private TextView text(String s,int sz,int c){TextView t=new TextView(this);t.setText(s);t.setTextSize(sz);t.setTextColor(c);return t;}
 private void add(LinearLayout l,View v,int margin){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(margin);l.addView(v,p);}
 private Button button(String s){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTextColor(BG);b.setBackground(bg(GOLD));b.setPadding(dp(12),dp(14),dp(12),dp(14));return b;}
 @Override public void onCreate(Bundle saved){
  super.onCreate(saved);wallet=new LocalWallet(this);
  getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
  ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(BG);
  LinearLayout l=new LinearLayout(this);l.setOrientation(1);l.setPadding(dp(20),dp(28),dp(20),dp(28));
  TextView title=text("HOTX",34,GOLD);title.setTypeface(Typeface.DEFAULT,Typeface.BOLD);add(l,title,0);
  add(l,text("Offline recovery diagnostics",22,WHITE),6);
  add(l,text("Separate disposable test wallet. Backup stays inside this app. No internet, real assets, transfer signing or external backup. Uninstalling deletes this lab.",15,MUTED),14);
  create=button("Create recovery test wallet");read=button("Read source address");backup=button("Create encrypted backup");restore=button("Restore into separate keyring");proof=button("Verify recovered identity");
  add(l,create,24);add(l,read,10);add(l,backup,10);add(l,restore,10);add(l,proof,10);
  status=text("Offline fixture · "+(wallet.restored()?"recovered keyring present":wallet.backup()?"encrypted backup present":wallet.source()?"source wallet present":"no source wallet"),16,WHITE);
  status.setPadding(dp(14),dp(14),dp(14),dp(14));status.setBackground(bg(PANEL));status.setTextIsSelectable(true);add(l,status,22);
  scroll.addView(l);setContentView(scroll);
  create.setOnClickListener(v->prompt("create"));read.setOnClickListener(v->prompt("address"));backup.setOnClickListener(v->prompt("backup"));restore.setOnClickListener(v->prompt("restore"));proof.setOnClickListener(v->prompt("proof"));refresh();
 }
 private void refresh(){create.setEnabled(!wallet.source());read.setEnabled(wallet.source());backup.setEnabled(wallet.source()&&!wallet.backup());restore.setEnabled(wallet.backup()&&!wallet.restored());proof.setEnabled(wallet.restored());}
 private void busy(){for(Button b:new Button[]{create,read,backup,restore,proof})b.setEnabled(false);status.setText("Working offline…");}
 private EditText field(String hint,boolean secret){
  EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setContentDescription(hint);
  e.setInputType(secret?InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);e.setSaveEnabled(false);return e;
 }
 private static char[] copy(EditText e){char[] c=new char[e.length()];e.getText().getChars(0,e.length(),c,0);return c;}
 private void prompt(String op){
  boolean hasBackup=op.equals("backup")||op.equals("restore"),hasAddress=hasBackup||op.equals("proof"),confirm=op.equals("create")||op.equals("restore"),confirmBackup=op.equals("backup");
  LinearLayout l=new LinearLayout(this);l.setOrientation(1);l.setPadding(dp(20),dp(8),dp(20),dp(8));
  EditText a=field("Original public address",false),p=field(op.equals("restore")||op.equals("proof")?"Recovered wallet password":"Source wallet password",true);
  EditText q=field("Confirm wallet password",true),s=field("Separate backup password",true),z=field("Confirm backup password",true);
  TextView help=text(op.equals("create")?"Set a new source-wallet password; remember it exactly.":op.equals("address")?"Enter the SAME password you chose when creating the source wallet.":op.equals("backup")?"Use the original source-wallet password plus a different backup password.":op.equals("restore")?"Enter a NEW recovered-wallet password and the SAME backup password used for encryption.": "Enter the recovered-wallet password you chose during restore.",14,MUTED);
  add(l,help,0);
  if(hasAddress){a.setText(original);add(l,a,8);}add(l,p,8);if(confirm)add(l,q,4);if(hasBackup)add(l,s,4);if(confirmBackup)add(l,z,4);
  CheckBox show=new CheckBox(this);show.setText("Show passwords on this screen only");add(l,show,6);
  show.setOnCheckedChangeListener((button,checked)->{
   for(EditText e:new EditText[]{p,q,s,z}){
    e.setTransformationMethod(checked?android.text.method.HideReturnsTransformationMethod.getInstance():android.text.method.PasswordTransformationMethod.getInstance());
    e.setSelection(e.length());
   }
  });
  ScrollView sc=new ScrollView(this);sc.addView(l);
  AlertDialog d=new AlertDialog.Builder(this).setTitle(op.equals("create")?"Create disposable wallet":op.equals("address")?"Read source wallet":op.equals("backup")?"Encrypt local fixture backup":op.equals("restore")?"Recover into a new keyring":"Verify recovered signing identity")
   .setView(sc).setNegativeButton("Cancel",null).setPositiveButton("Continue",null).create();
  d.setOnDismissListener(v->{p.getText().clear();q.getText().clear();s.getText().clear();z.getText().clear();});
  d.show();d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
  d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
   char[] pass=copy(p),repeat=copy(q),secret=copy(s),repeatSecret=copy(z);String expected=a.getText().toString().trim();
   try{
    LocalWallet.validate(pass,false);
    if(confirm&&!Arrays.equals(pass,repeat))throw new IllegalArgumentException("Wallet passwords differ");
    if(hasBackup)LocalWallet.separate(pass,secret);
    if(confirmBackup&&!Arrays.equals(secret,repeatSecret))throw new IllegalArgumentException("Backup passwords differ");
    if(hasAddress&&!expected.matches("cosmos1[a-z0-9]{38}"))throw new IllegalArgumentException("Enter original public address");
   }catch(Exception e){p.setError(e.getMessage());Arrays.fill(pass,'\0');Arrays.fill(secret,'\0');Arrays.fill(repeat,'\0');Arrays.fill(repeatSecret,'\0');return;}
   Arrays.fill(repeat,'\0');Arrays.fill(repeatSecret,'\0');d.dismiss();operate(op,expected,pass,secret);
  });
 }
 private void operate(String op,String expected,char[] pass,char[] secret){
  busy();worker.execute(()->{
   String a=null,msg;
   try{
    switch(op){
     case "create":a=wallet.create(pass);msg="Source wallet address: ";break;
     case "address":a=wallet.address(pass);msg="Source wallet address: ";break;
     case "backup":a=wallet.backup(expected,pass,secret);msg="Encrypted backup saved locally.\nOriginal address: ";break;
     case "restore":a=wallet.restore(expected,pass,secret);msg="Restoration successful.\nRecovered address: ";break;
     default:a=wallet.proof(expected,pass);msg="PASS recovered signing identity.\nRecovered address: ";break;
    }
    msg+=a;
   }catch(Exception e){msg=(e instanceof LocalWallet.Failure?e.getMessage():"Local operation unavailable.")+"\nDo not clear app data.";}
   finally{Arrays.fill(pass,'\0');Arrays.fill(secret,'\0');}
   final String address=a,display=msg;
   runOnUiThread(()->{if(isFinishing()||isDestroyed())return;if(address!=null)original=address;status.setText(display);refresh();});
  });
 }
 @Override public void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
