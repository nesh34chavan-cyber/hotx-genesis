package org.hotxgenesis.walletlab;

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
    private LocalWallet wallet;
    private TextView status;
    private Button create,unlock;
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
        add(l,text("Offline wallet lab",22,WHITE),6);
        add(l,text("Disposable test wallet only. No backup, import, internet access or transfer signing. Never deposit real assets.",15,MUTED),14);
        create=button("Create test wallet");unlock=button("Read wallet address");
        add(l,create,24);add(l,unlock,10);
        status=text(wallet.initialized()?"Local keyring present":"No local wallet",16,WHITE);
        status.setPadding(dp(14),dp(14),dp(14),dp(14));status.setBackground(bg(PANEL));status.setTextIsSelectable(true);
        add(l,status,22);scroll.addView(l);setContentView(scroll);
        refresh();
        create.setOnClickListener(v->prompt(true));unlock.setOnClickListener(v->prompt(false));
    }
    private EditText passwordField(String hint){
        EditText e=new EditText(this);e.setSingleLine(true);e.setHint(hint);e.setContentDescription(hint);
        e.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_PASSWORD);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);e.setSaveEnabled(false);
        return e;
    }
    private static char[] copy(EditText e){char[] c=new char[e.length()];e.getText().getChars(0,e.length(),c,0);return c;}
    private void refresh(){boolean exists=wallet.initialized();create.setEnabled(!exists);unlock.setEnabled(exists);}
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
        create.setEnabled(false);unlock.setEnabled(false);status.setText("Working locally…");
        worker.execute(()->{
            String result;
            try{result="Wallet address: "+(make?wallet.create(p):wallet.address(p));}
            catch(Exception e){result="Wallet operation unavailable: "+(e.getMessage()==null?"local error":e.getMessage());}
            finally{Arrays.fill(p,'\0');}
            final String display=result;
            runOnUiThread(()->{if(isFinishing()||isDestroyed())return;status.setText(display);refresh();});
        });
    }
    @Override public void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
