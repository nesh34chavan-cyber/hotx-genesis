package org.hotxgenesis.unifiedux;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.WindowManager;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.view.inputmethod.EditorInfo;
import android.content.Context;
import android.widget.*;
import org.json.JSONObject;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int BG=0xFF111318,PANEL=0xFF1D2129,GOLD=0xFFE9BE61,WHITE=0xFFF4F5F7,MUTED=0xFFB6BAC4;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private LocalWallet wallet;
    private TextView status,address;
    private Button create,unlock,send,receipt,selftest,backup,restore,proof;
    private String currentAddress;
    private boolean keyScreen;
    private EditText activePassword, activeConfirmation;
    private static final int ID_CREATE=0x100001, ID_READ=0x100002, ID_ADDRESS=0x100003, ID_STATUS=0x100004,
        ID_PASSWORD=0x100005, ID_CONFIRM=0x100006, ID_FORM_ERROR=0x100007, ID_CONFIRM_ACTION=0x100008;
    private int dp(float n){return (int)(getResources().getDisplayMetrics().density*n+0.5f);}
    private GradientDrawable bg(int c){GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(10));return d;}
    private TextView text(String s,int sz,int c){TextView t=new TextView(this);t.setText(s);t.setTextSize(sz);t.setTextColor(c);return t;}
    private void add(LinearLayout l,View v,int margin){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(margin);l.addView(v,p);}
    private Button button(String s){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTextColor(BG);b.setBackground(bg(GOLD));b.setPadding(dp(12),dp(14),dp(12),dp(14));return b;}
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);wallet=new LocalWallet(this);
        homeScreen();
    }
    private void homeScreen(){
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(BG);
        LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);l.setPadding(dp(20),dp(28),dp(20),dp(28));
        TextView title=text("HOTX",34,GOLD);title.setTypeface(Typeface.DEFAULT,Typeface.BOLD);add(l,title,0);
        add(l,text("Unified testnet wallet",22,WHITE),6);
        add(l,text("Disposable wallet · hotx-dev-1 · Local node only. Encrypted recovery proof stays inside this app; no external backup or migration. Never use real assets.",15,MUTED),14);
        selftest=button("Run device self-test");create=button("Create test wallet");unlock=button("Read wallet address");send=button("Prepare transfer");receipt=button("Check pending receipt");backup=button("Create encrypted backup");restore=button("Restore into separate keyring");proof=button("Verify recovered identity");
        add(l,selftest,24);add(l,create,10);add(l,unlock,10);add(l,send,10);add(l,receipt,10);add(l,backup,10);add(l,restore,10);add(l,proof,10);
        create.setId(ID_CREATE);unlock.setId(ID_READ);
        address=text(currentAddress==null?"":"Wallet address: "+currentAddress,16,WHITE);address.setId(ID_ADDRESS);address.setTextIsSelectable(true);add(l,address,12);
        status=text(wallet.initialized()?"Local keyring present":"No local wallet",16,WHITE);status.setId(ID_STATUS);
        status.setPadding(dp(14),dp(14),dp(14),dp(14));status.setBackground(bg(PANEL));status.setTextIsSelectable(true);
        add(l,status,12);scroll.addView(l);setContentView(scroll);
        refresh();
        create.setOnClickListener(v->promptKey(true));unlock.setOnClickListener(v->promptKey(false));
        send.setOnClickListener(v->draft());receipt.setOnClickListener(v->checkReceipt());
        selftest.setOnClickListener(v->runSelfTest());backup.setOnClickListener(v->promptRecovery("backup"));restore.setOnClickListener(v->promptRecovery("restore"));proof.setOnClickListener(v->promptRecovery("proof"));
    }
    private void refresh(){boolean exists=wallet.initialized(),unlocked=currentAddress!=null;selftest.setEnabled(true);create.setEnabled(!exists);unlock.setEnabled(exists);send.setEnabled(exists&&unlocked);receipt.setEnabled(exists);backup.setEnabled(exists&&unlocked&&!wallet.hasBackup());restore.setEnabled(unlocked&&wallet.hasBackup()&&!wallet.hasRestored());proof.setEnabled(unlocked&&wallet.hasRestored());}
    private void busy(String s){for(Button b:new Button[]{selftest,create,unlock,send,receipt,backup,restore,proof})b.setEnabled(false);status.setText(s);}
    private LinearLayout panel(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);l.setPadding(dp(20),dp(8),dp(20),dp(8));return l;}
    private EditText field(String hint,int type){
        EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setContentDescription(hint);e.setInputType(type);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);e.setSaveEnabled(false);return e;
    }
    private EditText password(String h){return field(h,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);}
    private static char[] chars(EditText e){char[] c=new char[e.length()];e.getText().getChars(0,e.length(),c,0);return c;}
    private void secure(AlertDialog d){d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);}
    private void visibility(LinearLayout l,EditText... fields){
        CheckBox show=new CheckBox(this);show.setText("Show passwords on this protected screen only");add(l,show,6);
        show.setOnCheckedChangeListener((button,checked)->{
            for(EditText e:fields){e.setTransformationMethod(checked?android.text.method.HideReturnsTransformationMethod.getInstance():android.text.method.PasswordTransformationMethod.getInstance());e.setSelection(e.length());}
        });
    }
    private void runSelfTest(){
        busy("Running isolated native recovery fixture…");
        worker.execute(()->{
            String result;try{result=wallet.selfTest();}catch(Exception e){result="Device self-test failed. No user wallet was modified.";}
            final String msg=result;
            runOnUiThread(()->{if(isFinishing()||isDestroyed())return;status.setText(msg);refresh();});
        });
    }
    private void promptRecovery(String op){
        if(currentAddress==null)return;
        final String expected=currentAddress;
        boolean hasBackupSecret=!op.equals("proof"),confirmLocal=op.equals("restore"),confirmBackup=op.equals("backup");
        LinearLayout l=panel();
        add(l,text("Original address: "+expected,15,WHITE),0);
        add(l,text(op.equals("backup")?"Use your existing wallet password and choose a separate backup password.":op.equals("restore")?"Choose a new recovered-wallet password and enter your existing backup password.":"Enter the recovered-wallet password used during restoration.",14,WHITE),6);
        EditText p=password(op.equals("backup")?"Existing wallet password":"Recovered wallet password");
        EditText q=password("Confirm recovered wallet password"),s=password("Backup password"),z=password("Confirm backup password");
        add(l,p,6);if(confirmLocal)add(l,q,4);if(hasBackupSecret)add(l,s,4);if(confirmBackup)add(l,z,4);
        visibility(l,p,q,s,z);
        ScrollView scroll=new ScrollView(this);scroll.addView(l);
        AlertDialog d=new AlertDialog.Builder(this).setTitle(op.equals("backup")?"Create local encrypted backup":op.equals("restore")?"Restore separate proof keyring":"Verify offline restored identity").setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Continue",null).create();
        d.setOnDismissListener(v->{p.getText().clear();q.getText().clear();s.getText().clear();z.getText().clear();});
        d.show();secure(d);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            char[] pass=chars(p),repeat=chars(q),secret=chars(s),confirm=chars(z);
            try{
                LocalWallet.validate(pass);
                if(hasBackupSecret)LocalWallet.validateBackup(pass,secret);
                if(confirmLocal&&!Arrays.equals(pass,repeat))throw new IllegalArgumentException("Recovered passwords do not match");
                if(confirmBackup&&!Arrays.equals(secret,confirm))throw new IllegalArgumentException("Backup passwords do not match");
            }catch(Exception e){p.setError(e.getMessage());for(char[] x:new char[][]{pass,repeat,secret,confirm})Arrays.fill(x,'\0');return;}
            Arrays.fill(repeat,'\0');Arrays.fill(confirm,'\0');d.dismiss();recoveryOperation(op,expected,pass,secret);
        });
    }
    private void recoveryOperation(String op,String expected,char[] p,char[] b){
        busy("Working in private recovery storage…");
        worker.execute(()->{
            String msg;
            try{
                String recovered;
                if(op.equals("backup")){recovered=wallet.createBackup(expected,p,b);msg="Encrypted backup saved locally.";}
                else if(op.equals("restore")){recovered=wallet.restoreBackup(expected,p,b);msg="Restoration successful. Offline proof keyring ready.";}
                else{recovered=wallet.recoveredProof(expected,p);msg="PASS recovered signing identity.";}
                msg+="\nAddress: "+recovered;
            }catch(Exception e){
                // IOException from LocalWallet includes only fixed validated diagnostics.
                String reason=e.getMessage();
                if(reason!=null&&reason.startsWith("Connected wallet operation rejected"))msg=reason;
                else msg="Recovery rejected. Check password, original address and pending receipt.";
                msg+="\nDo not clear app data.";
            }finally{Arrays.fill(p,'\0');Arrays.fill(b,'\0');}
            final String result=msg;
            runOnUiThread(()->{if(isFinishing()||isDestroyed())return;status.setText(result);refresh();});
        });
    }
    private void promptKey(boolean make){
        if(keyScreen)return;
        keyScreen=true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        LinearLayout screen=new LinearLayout(this);screen.setOrientation(LinearLayout.VERTICAL);screen.setBackgroundColor(BG);screen.setPadding(dp(20),dp(16),dp(20),dp(12));
        TextView title=text(make?"Create test wallet":"Unlock test wallet",25,GOLD);title.setTypeface(Typeface.DEFAULT,Typeface.BOLD);add(screen,title,0);
        ScrollView scroll=new ScrollView(this);scroll.setFillViewport(true);
        screen.addView(scroll,new LinearLayout.LayoutParams(-1,0,1f));
        LinearLayout form=panel();form.setPadding(0,dp(12),0,dp(8));scroll.addView(form);
        add(form,text("Use a disposable password with 12–64 printable ASCII characters. Keep it private.",16,WHITE),0);
        add(form,text("Wallet password",15,WHITE),14);
        EditText p=password("Enter test password"),q=password("Repeat test password");
        activePassword=p;activeConfirmation=q;
        p.setId(ID_PASSWORD);q.setId(ID_CONFIRM);
        for(EditText e:new EditText[]{p,q}){
            e.setTextColor(WHITE);e.setHintTextColor(MUTED);e.setBackground(bg(PANEL));
            e.setPadding(dp(14),dp(12),dp(14),dp(12));e.setMinHeight(dp(52));
        }
        p.setImeOptions((make?EditorInfo.IME_ACTION_NEXT:EditorInfo.IME_ACTION_DONE)|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        q.setImeOptions(EditorInfo.IME_ACTION_DONE|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        add(form,p,6);if(make){add(form,text("Confirm wallet password",15,WHITE),14);add(form,q,6);}
        visibility(form,make?new EditText[]{p,q}:new EditText[]{p});
        TextView error=text("",15,0xFFFFB4AB);error.setId(ID_FORM_ERROR);error.setMinHeight(dp(30));add(screen,error,4);
        Button action=button(make?"Create wallet":"Unlock wallet");action.setId(ID_CONFIRM_ACTION);add(screen,action,4);
        Button cancel=button("Cancel");add(screen,cancel,8);
        cancel.setOnClickListener(v->leaveKeyScreen());
        action.setOnClickListener(v->{
            char[] a=chars(p),b=chars(q);
            try{
                LocalWallet.validate(a);
                if(make&&!Arrays.equals(a,b))throw new IllegalArgumentException("Passwords do not match. Enter the same password in both fields.");
            }catch(Exception e){
                error.setText(e.getMessage());
                Arrays.fill(a,'\0');Arrays.fill(b,'\0');
                return;
            }
            Arrays.fill(b,'\0');
            leaveKeyScreen();
            keyOperation(make,a);
        });
        p.setOnEditorActionListener((v,id,event)->{
            if(make&&id==EditorInfo.IME_ACTION_NEXT){q.requestFocus();return true;}
            if(!make&&id==EditorInfo.IME_ACTION_DONE){action.performClick();return true;}
            return false;
        });
        q.setOnEditorActionListener((v,id,event)->{if(id==EditorInfo.IME_ACTION_DONE){action.performClick();return true;}return false;});
        screen.setFocusableInTouchMode(true);
        setContentView(screen);
        screen.requestFocus();
    }
    private void leaveKeyScreen(){
        if(!keyScreen)return;
        if(activePassword!=null){
            InputMethodManager im=(InputMethodManager)getSystemService(Context.INPUT_METHOD_SERVICE);
            if(im!=null)im.hideSoftInputFromWindow(activePassword.getWindowToken(),0);
            activePassword.getText().clear();
        }
        if(activeConfirmation!=null)activeConfirmation.getText().clear();
        activePassword=null;activeConfirmation=null;keyScreen=false;
        homeScreen();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE|WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
    }
    @Override public void onBackPressed(){if(keyScreen){leaveKeyScreen();return;}super.onBackPressed();}
    private void keyOperation(boolean make,char[] p){
        currentAddress=null;address.setText("");
        busy("Working locally…");
        worker.execute(()->{
            String result=null;
            try{result=make?wallet.create(p):wallet.address(p);}catch(Exception ignored){}
            finally{Arrays.fill(p,'\0');}
            final String a=result;
            runOnUiThread(()->{if(isFinishing()||isDestroyed())return;if(a!=null){currentAddress=a;address.setText("Wallet address: "+a);status.setText("Wallet ready. Prepare a disposable transfer.");}else{currentAddress=null;address.setText("");status.setText("Source authentication rejected. Verify the original wallet password.");}refresh();});
        });
    }
    private void draft(){
        if(currentAddress==null)return;
        final String from=currentAddress;
        LinearLayout l=panel();EditText to=field("Recipient address",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS),amount=field("Amount in uHOTX",InputType.TYPE_CLASS_NUMBER);
        add(l,to,0);add(l,amount,4);add(l,text("The local node supplies account, sequence and expiry automatically.",15,WHITE),8);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Prepare private transfer").setView(l).setNegativeButton("Cancel",null).setPositiveButton("Review",null).create();
        d.show();d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String r=to.getText().toString().trim(),a=amount.getText().toString().trim();
            try{LocalWallet.validateDraft(from,r,a);}catch(Exception e){amount.setError(e.getMessage());return;}
            d.dismiss();prepare(from,r,a);
        });
    }
    private void prepare(String from,String to,String amount){
        busy("Reading local account and balance…");
        worker.execute(()->{
            JSONObject result=null;try{result=wallet.prepare(from,to,amount);}catch(Exception ignored){}
            final JSONObject in=result;
            runOnUiThread(()->{if(isFinishing()||isDestroyed())return;refresh();if(in==null){status.setText("Preparation rejected. Check the local node, recipient and balance.");return;}status.setText("Transfer ready for review; nothing submitted.");review(in);});
        });
    }
    private void review(JSONObject in){
        LinearLayout l=panel();
        add(l,text("Chain: hotx-dev-1\nSender: "+in.optString("sender")+"\nRecipient: "+in.optString("recipient")+"\nAmount: "+in.optString("amount")+" uHOTX\nFee: 0 uHOTX\nAccount: "+in.optString("account_number")+"\nSequence: "+in.optString("sequence")+"\nExpiry block: "+in.optString("expiry")+"\n\nThis will submit once to your local node.",16,WHITE),0);
        EditText p=password("Existing wallet password");add(l,p,8);visibility(l,p);
        ScrollView scroll=new ScrollView(this);scroll.addView(l);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Confirm and send").setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Send test transfer",null).create();
        d.setOnDismissListener(v->p.getText().clear());d.show();secure(d);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            char[] pass=chars(p);try{LocalWallet.validate(pass);}catch(Exception e){p.setError(e.getMessage());Arrays.fill(pass,'\0');return;}
            d.dismiss();submit(pass,in);
        });
    }
    private void submit(char[] p,JSONObject in){
        busy("Signing and submitting once…");
        worker.execute(()->{
            String result;
            try{
                JSONObject s=wallet.submit(p,in);
                String state=s.getString("state");
                result=("accepted".equals(state)?"Accepted for processing.":"rejected".equals(state)?"CheckTx rejected.":"Submission uncertain.")+"\nHash: "+s.getString("hash")+"\nCheck pending receipt. Do not resend.";
            }catch(Exception e){result="Submission unavailable or uncertain. Check pending receipt before attempting another transfer.";}
            finally{Arrays.fill(p,'\0');}
            final String msg=result;
            runOnUiThread(()->{if(isFinishing()||isDestroyed())return;status.setText(msg);refresh();});
        });
    }
    private void checkReceipt(){
        busy("Checking local committed receipt…");
        worker.execute(()->{
            String result;
            try{
                JSONObject p=wallet.pending();
                if("none".equals(p.optString("state")))result="No pending transfer.";
                else{
                    String hash=p.getString("hash");
                    try{JSONObject x=wallet.acknowledge();result=(x.getInt("code")==0?"Execution successful":"Execution failed")+"\nHash: "+x.getString("hash")+"\nBlock height: "+x.getString("height")+"\nExecution code: "+x.getInt("code")+"\nLocal receipt verified.";}
                    catch(Exception e){result="Receipt not yet verified. Do not resend.\nPending hash: "+hash;}
                }
            }catch(Exception e){result="Pending state unavailable; recovery required. Do not resend.";}
            final String msg=result;
            runOnUiThread(()->{if(isFinishing()||isDestroyed())return;status.setText(msg);refresh();});
        });
    }
    @Override public void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
