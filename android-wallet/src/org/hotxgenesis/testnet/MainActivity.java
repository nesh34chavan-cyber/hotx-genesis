package org.hotxgenesis.testnet;

import android.app.Activity;
import android.os.Bundle;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int BG=0xFF111318, PANEL=0xFF1D2129, GOLD=0xFFE9BE61, WHITE=0xFFF4F5F7, MUTED=0xFFB6BAC4;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final HotxRpc rpc = new HotxRpc();
    private TextView output;
    private Button network, balance, receipt;
    private EditText address, hash;
    private int dp(float n) { return (int)(getResources().getDisplayMetrics().density*n+0.5f); }
    private TextView label(String s,int size,int color) {
        TextView t=new TextView(this); t.setText(s); t.setTextSize(size); t.setTextColor(color); return t;
    }
    private GradientDrawable bg(int color) {
        GradientDrawable d=new GradientDrawable(); d.setColor(color); d.setCornerRadius(dp(10)); return d;
    }
    private void add(LinearLayout l,View v,int margin) {
        LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);
        p.topMargin=dp(margin); l.addView(v,p);
    }
    private EditText field(String hint) {
        EditText e=new EditText(this); e.setSingleLine(true); e.setHint(hint);
        e.setContentDescription(hint + " input"); e.setTextColor(WHITE); e.setHintTextColor(MUTED);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setTextSize(14); e.setPadding(dp(14),dp(12),dp(14),dp(12)); e.setBackground(bg(PANEL)); return e;
    }
    private Button button(String text) {
        Button b=new Button(this); b.setText(text); b.setAllCaps(false); b.setTextColor(BG);
        b.setBackground(bg(GOLD)); b.setPadding(dp(10),dp(12),dp(10),dp(12)); return b;
    }
    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        getWindow().setStatusBarColor(BG); getWindow().setNavigationBarColor(BG);
        ScrollView scroll=new ScrollView(this); scroll.setBackgroundColor(BG);
        LinearLayout content=new LinearLayout(this); content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20),dp(24),dp(20),dp(28));
        TextView title=label("HOTX",34,GOLD); title.setTypeface(Typeface.DEFAULT,Typeface.BOLD); add(content,title,0);
        add(content,label("Private testnet monitor",18,WHITE),0);
        add(content,label("Read-only · Local node · No keys or signing",13,MUTED),8);
        network=button("Check network"); add(content,network,16);
        add(content,label("Wallet address",14,WHITE),20);
        address=field("cosmos1 address"); add(content,address,6);
        balance=button("Check balance"); add(content,balance,8);
        add(content,label("Transaction hash",14,WHITE),20);
        hash=field("Transaction hash"); add(content,hash,6);
        receipt=button("Verify receipt"); add(content,receipt,8);
        output=label("Checking local testnet…",15,WHITE); output.setTextIsSelectable(true);
        output.setPadding(dp(14),dp(14),dp(14),dp(14)); output.setBackground(bg(PANEL));
        add(content,output,18); scroll.addView(content); setContentView(scroll);
        network.setOnClickListener(v->run(()->rpc.status()));
        balance.setOnClickListener(v->{String a=address.getText().toString();run(()->rpc.balance(a));});
        receipt.setOnClickListener(v->{String h=hash.getText().toString();run(()->rpc.receipt(h));});
        run(()->rpc.status());
    }
    private interface Task { String execute() throws Exception; }
    private void run(Task task) {
        network.setEnabled(false);balance.setEnabled(false);receipt.setEnabled(false);
        output.setText("Checking local testnet…");
        worker.execute(()->{
            String result;
            try { result=task.execute(); }
            catch(Exception e){ result="Verification unavailable: "+(e.getMessage()==null?"RPC error":e.getMessage()); }
            final String text=result;
            runOnUiThread(()->{
                if(isFinishing()||isDestroyed())return;
                output.setText(text);
                network.setEnabled(true);balance.setEnabled(true);receipt.setEnabled(true);
            });
        });
    }
    @Override public void onDestroy(){worker.shutdownNow();super.onDestroy();}
}
