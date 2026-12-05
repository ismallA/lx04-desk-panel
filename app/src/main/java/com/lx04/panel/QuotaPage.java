package com.lx04.panel;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 额度页。DeepSeek 是预充值制，没有"5 小时窗口配额"，
 * 所以显示的是余额 + 是否可用，而不是百分比进度条 —— 别做成误导性的进度圈。
 */
public class QuotaPage extends LinearLayout {

    private TextView balanceView;
    private TextView stateView;
    private TextView updatedView;

    public QuotaPage(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setBackgroundColor(Theme.BG);

        TextView title = new TextView(context);
        title.setText("DeepSeek 余额");
        title.setTextSize(20);
        title.setTextColor(Theme.MUTED);
        title.setGravity(Gravity.CENTER);
        addView(title, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        balanceView = new TextView(context);
        balanceView.setText("—");
        balanceView.setTextSize(76);
        balanceView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        balanceView.setTextColor(Theme.FG);
        balanceView.setGravity(Gravity.CENTER);
        LayoutParams blp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        blp.topMargin = 24;
        addView(balanceView, blp);

        stateView = new TextView(context);
        stateView.setText("等待 Mac 推送…");
        stateView.setTextSize(18);
        stateView.setTextColor(Theme.MUTED);
        stateView.setGravity(Gravity.CENTER);
        LayoutParams slp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        slp.topMargin = 20;
        addView(stateView, slp);

        updatedView = new TextView(context);
        updatedView.setText("");
        updatedView.setTextSize(13);
        updatedView.setTextColor(Theme.DIM);
        updatedView.setGravity(Gravity.CENTER);
        LayoutParams ulp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        ulp.topMargin = 12;
        addView(updatedView, ulp);
    }

    /**
     * @param balance   形如 "¥92.50" 或 "92.50"
     * @param available 账号是否可继续调用
     */
    public void update(String balance, boolean available, String updated) {
        String b = balance == null || balance.isEmpty() ? "—" : balance;
        if (b.matches("^[0-9.]+$")) b = "¥" + b;
        balanceView.setText(b);
        balanceView.setTextColor(available ? Theme.FG : Theme.DANGER);

        if (available) {
            stateView.setText("可用");
            stateView.setTextColor(Theme.ACCENT);
        } else {
            stateView.setText("不可用（余额不足或受限）");
            stateView.setTextColor(Theme.DANGER);
        }
        updatedView.setText(updated == null ? "" : "更新于 " + updated);
    }
}
