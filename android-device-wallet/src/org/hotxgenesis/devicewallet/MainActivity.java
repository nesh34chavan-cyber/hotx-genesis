package org.hotxgenesis.devicewallet;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int BG=0xFF111318,PANEL=0xFF1D2129,GOLD=0xFFE9BE61,WHITE=0xFFF4F5F7,MUTED=0xFFB6BAC4;
    private static final int ID_CREATE=0x101001,ID_UNLOCK=0x101002,ID_BACKUP=0x101003,ID_RESTORE=0x101004,ID_PROOF=0x101005,ID_ADDRESS=0x101006,ID_STATUS=0x101007;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private DeviceWallet wallet;
    private TextView status,address;
    private Button create,unlock,backup,restore,proof,send,receipt,selftest;
    private String currentAddress;
    private boolean verifiedRecovery;
    private int dp(float n){return (int)(getResources().getDisplayMetrics().density*n+0.5f);}
    private GradientDrawable bg(int c){GradientDrawable d=new GradientDrawable();d.setColor(c);d.setCornerRadius(dp(10));return d;}
    private TextView text(String s,int sz,int c){TextView t=new TextView(this);t.setText(s);t.setTextSize(sz);t.setTextColor(c);return t;}
    private void add(LinearLayout l,View v,int margin){LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.topMargin=dp(margin);l.addView(v,p);}
    private Button button(String s,int id){Button b=new Button(this);b.setId(id);b.setText(s);b.setAllCaps(false);b.setTextColor(BG);b.setBackground(bg(GOLD));b.setPadding(dp(12),dp(14),dp(12),dp(14));return b;}
    private void enabled(Button b,boolean value){b.setEnabled(value);b.setAlpha(value?1f:.45f);}
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);wallet=new DeviceWallet(this);
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(BG);
        LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);l.setPadding(dp(20),dp(28),dp(20),dp(28));
        TextView title=text("HOTX",34,GOLD);title.setTypeface(Typeface.DEFAULT,Typeface.BOLD);add(l,title,0);
        add(l,text("Device-managed testnet wallet",22,WHITE),6);
        add(l,text("Disposable hotx-dev-1 wallet. Credentials are generated locally and protected by Android Keystore. No passwords to type; access to this app can authorize test transactions. No external backup or migration. Never deposit real assets.",15,MUTED),14);
        create=button("Create new test wallet",ID_CREATE);unlock=button("Unlock test wallet",ID_UNLOCK);
        backup=button("Create encrypted backup",ID_BACKUP);restore=button("Restore separate proof keyring",ID_RESTORE);proof=button("Verify recovered identity",ID_PROOF);
        send=button("Prepare transfer",0x101008);receipt=button("Check pending receipt",0x101009);selftest=button("Run isolated engine self-test",0x10100a);
        add(l,create,20);add(l,unlock,10);add(l,backup,10);add(l,restore,10);add(l,proof,10);add(l,send,10);add(l,receipt,10);add(l,selftest,10);
        address=text("",16,WHITE);address.setId(ID_ADDRESS);address.setTextIsSelectable(true);add(l,address,12);
        status=text(wallet.initialized()?"Existing test wallet present. Tap Unlock test wallet.":"No test wallet. Tap Create new test wallet.",16,WHITE);status.setId(ID_STATUS);
        status.setPadding(dp(14),dp(14),dp(14),dp(14));status.setBackground(bg(PANEL));status.setTextIsSelectable(true);
        add(l,status,12);scroll.addView(l);setContentView(scroll);
        create.setOnClickListener(v->keyStep(true));unlock.setOnClickListener(v->keyStep(false));
        backup.setOnClickListener(v->recover("backup"));restore.setOnClickListener(v->recover("restore"));proof.setOnClickListener(v->recover("proof"));
        send.setOnClickListener(v->draft());receipt.setOnClickListener(v->checkReceipt());selftest.setOnClickListener(v->runSelfTest());
        refresh();
    }
    private void refresh(){
        boolean exists=wallet.initialized(),unlocked=currentAddress!=null,b=wallet.hasBackup(),r=wallet.hasRestored();
        enabled(create,!exists);enabled(unlock,exists);
        enabled(backup,exists&&unlocked&&!b);enabled(restore,unlocked&&b&&!r);enabled(proof,unlocked&&r);
        enabled(send,exists&&unlocked&&verifiedRecovery);enabled(receipt,exists);enabled(selftest,true);
    }
    private void busy(String s){for(Button b:new Button[]{create,unlock,backup,restore,proof,send,receipt,selftest})enabled(b,false);status.setText(s);}
    private LinearLayout panel(){LinearLayout l=new LinearLayout(this);l.setOrientation(LinearLayout.VERTICAL);l.setPadding(dp(20),dp(8),dp(20),dp(8));return l;}
    private EditText field(String hint,int type){EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setContentDescription(hint);e.setInputType(type);e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);e.setSaveEnabled(false);return e;}
    private void keyStep(boolean make){
        currentAddress=null;verifiedRecovery=false;address.setText("");
        busy(make?"Generating and reopening device-protected disposable credentials…":"Reopening device-protected test wallet…");
        worker.execute(()->{
            String result=null;
            try{result=make?wallet.create():wallet.unlock();}catch(Exception ignored){}
            final String a=result;
            runOnUiThread(()->{if(isFinishing()||isDestroyed())return;
                if(a!=null){currentAddress=a;address.setText("Wallet address: "+a);status.setText("PASS device-protected source authentication.\n"+(wallet.hasRestored()?"Verify recovered identity.":wallet.hasBackup()?"Restore separate proof keyring.":"Create encrypted backup."));}
                else status.setText(make?"Device credential creation or source verification rejected. Existing data preserved.":"Device-protected wallet unlock rejected. Existing data preserved.");
                refresh();
            });
        });
    }
    private void recover(String op){
        if(currentAddress==null)return;
        String expected=currentAddress;verifiedRecovery=false;
        busy("Working locally: "+op+"…");
        worker.execute(()->{
            boolean ok=false;
            try{
                String a=op.equals("backup")?wallet.backup(expected):op.equals("restore")?wallet.restore(expected):wallet.proof(expected);
                ok=expected.equals(a);
            }catch(Exception ignored){}
            final boolean success=ok;
            runOnUiThread(()->{if(isFinishing()||isDestroyed())return;
                if(success){
                    verifiedRecovery=op.equals("proof");
                    status.setText((op.equals("backup")?"PASS encrypted backup saved locally.":op.equals("restore")?"PASS restored separate keyring.":"PASS recovered signing identity.")+"\nAddress: "+expected);
                }else status.setText("Device-managed "+op+" rejected. Existing wallet and recovery data preserved.");
                refresh();
            });
        });
    }
    private void runSelfTest(){
        busy("Running isolated native recovery fixture…");
        worker.execute(()->{
            String result;try{result=wallet.selfTest();}catch(Exception e){result="Isolated self-test failed. No user wallet was modified.";}
            final String msg=result;
            runOnUiThread(()->{if(isFinishing()||isDestroyed())return;status.setText(msg);refresh();});
        });
    }
    private void draft(){
        if(currentAddress==null||!verifiedRecovery)return;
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
        add(l,text("Chain: hotx-dev-1\nSender: "+in.optString("sender")+"\nRecipient: "+in.optString("recipient")+"\nAmount: "+in.optString("amount")+" uHOTX\nFee: 0 uHOTX\nAccount: "+in.optString("account_number")+"\nSequence: "+in.optString("sequence")+"\nExpiry block: "+in.optString("expiry")+"\n\nOnly a disposable test transfer will be submitted to the local node.",16,WHITE),0);
        ScrollView scroll=new ScrollView(this);scroll.addView(l);
        AlertDialog d=new AlertDialog.Builder(this).setTitle("Confirm and send test transfer").setView(scroll).setNegativeButton("Cancel",null).setPositiveButton("Send test transfer",null).create();
        d.show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{d.dismiss();submit(in);});
    }
    private void submit(JSONObject in){
        busy("Signing and submitting once…");
        worker.execute(()->{
            String result;
            try{
                JSONObject s=wallet.submit(in);
                String state=s.getString("state");
                result=("accepted".equals(state)?"Accepted for processing.":"rejected".equals(state)?"CheckTx rejected.":"Submission uncertain.")+"\nHash: "+s.getString("hash")+"\nCheck pending receipt. Do not resend.";
            }catch(Exception e){result="Submission unavailable or uncertain. Check pending receipt before attempting another transfer.";}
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
    @Override public void onDestroy(){worker.shutdown();super.onDestroy();}
}
