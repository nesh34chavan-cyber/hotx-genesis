package org.hotxgenesis.transferlab;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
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
    private LocalWallet wallet;
    private TextView status;
    private Button create,unlock,sign,copySigned;
    private String signedHex;
    private int dp(float n){return (int)(getResources().getDisplayMetrics().density*n+0.5f);}
    private GradientDrawable bg(int c){GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(10));return d;}
    private TextView text(String s,int sz,int c){TextView t=new TextView(this);t.setText(s);t.setTextSize(sz);t.setTextColor(c);return t;}
    private void add(LinearLayout l,View v,int margin){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(margin);l.addView(v,p);}
    private Button button(String s){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTextColor(BG);b.setBackground(bg(GOLD));b.setPadding(dp(12),dp(14),dp(12),dp(14));return b;}
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        wallet=new LocalWallet(this);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(BG);
        LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);l.setPadding(dp(20),dp(28),dp(20),dp(28));
        TextView title=text("HOTX",34,GOLD);title.setTypeface(Typeface.DEFAULT,Typeface.BOLD);add(l,title,0);
        add(l,text("Offline transfer lab",22,WHITE),6);
        add(l,text("Separate disposable wallet · hotx-dev-1 only. No network, backup or import. Sign 1–10,000 uHOTX for local Termux relay. Never deposit real assets.",15,MUTED),14);
        create=button("Create test wallet");unlock=button("Read wallet address");
        add(l,create,24);add(l,unlock,10);
        sign=button("Sign offline transfer");copySigned=button("Copy signed transaction");
        add(l,sign,10);add(l,copySigned,10);copySigned.setVisibility(View.GONE);
        status=text(wallet.initialized()?"Local keyring present":"No local wallet",16,WHITE);
        status.setPadding(dp(14),dp(14),dp(14),dp(14));status.setBackground(bg(PANEL));status.setTextIsSelectable(true);
        add(l,status,22);scroll.addView(l);setContentView(scroll);
        refresh();
        create.setOnClickListener(v->prompt(true));unlock.setOnClickListener(v->prompt(false));
        sign.setOnClickListener(v->transferForm());
        copySigned.setOnClickListener(v->{
            if(signedHex==null)return;
            ClipboardManager cm=(ClipboardManager)getSystemService(Context.CLIPBOARD_SERVICE);
            if(cm!=null){cm.setPrimaryClip(ClipData.newPlainText("HOTX signed test transaction",signedHex));
                Toast.makeText(this,"Public signed transaction copied for local relay",Toast.LENGTH_SHORT).show();}
        });
    }
    private EditText passwordField(String hint){
        EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setContentDescription(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);e.setSaveEnabled(false);
        return e;
    }
    private static char[] copy(EditText e){char[] c=new char[e.length()];e.getText().getChars(0,e.length(),c,0);return c;}
    private void refresh(){boolean exists=wallet.initialized();create.setEnabled(!exists);unlock.setEnabled(exists);sign.setEnabled(exists);copySigned.setEnabled(signedHex!=null);copySigned.setVisibility(signedHex==null?View.GONE:View.VISIBLE);}
    private void prompt(boolean make){
        LinearLayout dialog=new LinearLayout(this);dialog.setOrientation(LinearLayout.VERTICAL);
        dialog.setPadding(dp(20),dp(8),dp(20),dp(8));
        EditText first=passwordField("Test password");
        EditText second=passwordField("Confirm test password");
        add(dialog,first,0);if(make)add(dialog,second,4);
        AlertDialog d=new AlertDialog.Builder(this).setTitle(make?"Create disposable wallet":"Unlock test wallet")
           .setView(dialog).setNegativeButton("Cancel",null).setPositiveButton(make?"Create":"Unlock",null).create();
        d.setOnDismissListener(v->{first.getText().clear();second.getText().clear();});
        d.show();d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        first.requestFocus();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE |
          WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            char[] p=copy(first),q=copy(second);
            try{
                LocalWallet.validate(p);
                if(make&&!Arrays.equals(p,q))throw new IllegalArgumentException("Passwords do not match");
            }catch(Exception e){
                first.setError(e.getMessage());Arrays.fill(p,'\0');Arrays.fill(q,'\0');return;
            }
            Arrays.fill(q,'\0');d.dismiss();operate(make,p);
        });
    }
    private void operate(boolean make,char[] p){
        create.setEnabled(false);unlock.setEnabled(false);sign.setEnabled(false);copySigned.setEnabled(false);status.setText("Working locally…");
        worker.execute(()->{
            String result;
            try{result="Wallet address: "+(make?wallet.create(p):wallet.address(p));}
            catch(Exception e){result="Wallet operation unavailable: "+(e.getMessage()==null?"local error":e.getMessage());}
            finally{Arrays.fill(p,'\0');}
            final String display=result;
            runOnUiThread(()->{if(isFinishing()||isDestroyed())return;status.setText(display);refresh();});
        });
    }
    private EditText field(String hint,boolean numeric){
        EditText e=new EditText(this);e.setHint(hint);e.setContentDescription(hint);e.setSingleLine(true);
        e.setInputType(numeric?InputType.TYPE_CLASS_NUMBER:InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);e.setSaveEnabled(false);return e;
    }
    private String value(EditText e){return e.getText().toString().trim();}
    private void transferForm(){
        LinearLayout fields=new LinearLayout(this);fields.setOrientation(LinearLayout.VERTICAL);fields.setPadding(dp(20),dp(8),dp(20),dp(8));
        add(fields,text("Use fresh account metadata and expiry from your local Termux node. No RPC or transfer is performed here.",15,WHITE),0);
        EditText to=field("Recipient address",false),amount=field("Amount in uHOTX",true),account=field("Account number",true),seq=field("Sequence",true),expiry=field("Expiry block height",true);
        for(EditText e:new EditText[]{to,amount,account,seq,expiry})add(fields,e,4);
        ScrollView scroll=new ScrollView(this);scroll.addView(fields);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Private testnet transfer").setView(scroll)
            .setNegativeButton("Cancel",null).setPositiveButton("Review",null).create();
        d.show();d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String r=value(to),a=value(amount),n=value(account),s=value(seq),h=value(expiry);
            try{LocalWallet.validateTransfer(r,a,n,s,h);}
            catch(Exception e){amount.setError(e.getMessage());return;}
            d.dismiss();confirmTransfer(r,a,n,s,h);
        });
    }
    private void confirmTransfer(String recipient,String amount,String account,String seq,String expiry){
        LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);l.setPadding(dp(20),dp(8),dp(20),dp(8));
        add(l,text("Chain: hotx-dev-1\nRecipient: "+recipient+"\nAmount: "+amount+" uHOTX\nAccount: "+account+"\nSequence: "+seq+"\nExpiry height: "+expiry+"\nFee: 0 uHOTX\n\nAnyone holding the signed bytes can relay them before expiry. Copy only to your local Termux session.",16,WHITE),0);
        EditText pw=passwordField("Test password");add(l,pw,12);
        ScrollView scroll=new ScrollView(this);scroll.addView(l);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Confirm offline signing").setView(scroll)
            .setNegativeButton("Cancel",null).setPositiveButton("Sign",null).create();
        d.setOnDismissListener(v->pw.getText().clear());
        d.show();d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            char[] p=copy(pw);
            try{LocalWallet.validate(p);}
            catch(Exception e){pw.setError(e.getMessage());Arrays.fill(p,'\0');return;}
            d.dismiss();operateTransfer(p,recipient,amount,account,seq,expiry);
        });
    }
    private void operateTransfer(char[] p,String recipient,String amount,String account,String seq,String expiry){
        signedHex=null;copySigned.setVisibility(View.GONE);
        create.setEnabled(false);unlock.setEnabled(false);sign.setEnabled(false);status.setText("Signing locally…");
        worker.execute(()->{
            String result=null;String message;
            try{result=wallet.sign(p,recipient,amount,account,seq,expiry);message="Signed offline transfer ready.\n"+amount+" uHOTX to "+recipient+"\nNot broadcast. Expires at block "+expiry+".";}
            catch(Exception e){message="Transfer unavailable: "+(e.getMessage()==null?"local error":e.getMessage());}
            finally{Arrays.fill(p,'\0');}
            final String hex=result,display=message;
            runOnUiThread(()->{if(isFinishing()||isDestroyed())return;signedHex=hex;status.setText(display);refresh();});
        });
    }
    @Override public void onDestroy(){signedHex=null;worker.shutdownNow();super.onDestroy();}
}
