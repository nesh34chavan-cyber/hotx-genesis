package org.hotxgenesis.connectedlab;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.WindowManager;
import android.view.View;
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
    private Button create,unlock,send,receipt;
    private String currentAddress;
    private int dp(float n){return (int)(getResources().getDisplayMetrics().density*n+0.5f);}
    private GradientDrawable bg(int c){GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(10));return d;}
    private TextView text(String s,int sz,int c){TextView t=new TextView(this);t.setText(s);t.setTextSize(sz);t.setTextColor(c);return t;}
    private void add(LinearLayout l,View v,int margin){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(margin);l.addView(v,p);}
    private Button button(String s){Button b=new Button(this);b.setText(s);b.setAllCaps(false);b.setTextColor(BG);b.setBackground(bg(GOLD));b.setPadding(dp(12),dp(14),dp(12),dp(14));return b;}
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);wallet=new LocalWallet(this);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(BG);
        LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);l.setPadding(dp(20),dp(28),dp(20),dp(28));
        TextView title=text("HOTX",34,GOLD);title.setTypeface(Typeface.DEFAULT,Typeface.BOLD);add(l,title,0);
        add(l,text("Connected testnet wallet",22,WHITE),6);
        add(l,text("Disposable wallet · hotx-dev-1 · Local Termux node only. No backup or import. Never use real assets.",15,MUTED),14);
        create=button("Create test wallet");unlock=button("Read wallet address");send=button("Prepare transfer");receipt=button("Check pending receipt");
        add(l,create,24);add(l,unlock,10);add(l,send,10);add(l,receipt,10);
        address=text("",16,WHITE);address.setTextIsSelectable(true);add(l,address,12);
        status=text(wallet.initialized()?"Local keyring present":"No local wallet",16,WHITE);
        status.setPadding(dp(14),dp(14),dp(14),dp(14));status.setBackground(bg(PANEL));status.setTextIsSelectable(true);
        add(l,status,12);scroll.addView(l);setContentView(scroll);
        refresh();
        create.setOnClickListener(v->promptKey(true));unlock.setOnClickListener(v->promptKey(false));
        send.setOnClickListener(v->draft());receipt.setOnClickListener(v->checkReceipt());
    }
    private void refresh(){boolean exists=wallet.initialized();create.setEnabled(!exists);unlock.setEnabled(exists);send.setEnabled(exists&&currentAddress!=null);receipt.setEnabled(exists);}
    private void busy(String s){create.setEnabled(false);unlock.setEnabled(false);send.setEnabled(false);receipt.setEnabled(false);status.setText(s);}
    private LinearLayout panel(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);l.setPadding(dp(20),dp(8),dp(20),dp(8));return l;}
    private EditText field(String hint,int type){
        EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setContentDescription(hint);e.setInputType(type);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);e.setSaveEnabled(false);return e;
    }
    private EditText password(String h){return field(h,InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);}
    private static char[] chars(EditText e){char[] c=new char[e.length()];e.getText().getChars(0,e.length(),c,0);return c;}
    private void secure(AlertDialog d){d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);}
    private void promptKey(boolean make){
        LinearLayout l=panel();EditText p=password("Test password"),q=password("Confirm test password");
        add(l,p,0);if(make)add(l,q,4);
        AlertDialog d=new AlertDialog.Builder(this).setTitle(make?"Create disposable wallet":"Unlock test wallet").setView(l).setNegativeButton("Cancel",null).setPositiveButton(make?"Create":"Unlock",null).create();
        d.setOnDismissListener(v->{p.getText().clear();q.getText().clear();});
        d.show();secure(d);p.requestFocus();
        d.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE|WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            char[] a=chars(p),b=chars(q);
            try{LocalWallet.validate(a);if(make&&!Arrays.equals(a,b))throw new IllegalArgumentException("Passwords do not match");}
            catch(Exception e){p.setError(e.getMessage());Arrays.fill(a,'\0');Arrays.fill(b,'\0');return;}
            Arrays.fill(b,'\0');d.dismiss();keyOperation(make,a);
        });
    }
    private void keyOperation(boolean make,char[] p){
        busy("Working locally…");
        worker.execute(()->{
            String result=null;
            try{result=make?wallet.create(p):wallet.address(p);}catch(Exception ignored){}
            finally{Arrays.fill(p,'\0');}
            final String a=result;
            runOnUiThread(()->{if(isFinishing()||isDestroyed())return;if(a!=null){currentAddress=a;address.setText("Wallet address: "+a);status.setText("Wallet ready. Prepare a disposable transfer.");}else{currentAddress=null;address.setText("");status.setText("Wallet operation unavailable.");}refresh();});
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
        EditText p=password("Test password");add(l,p,8);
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
