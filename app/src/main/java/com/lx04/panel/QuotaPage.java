package com.lx04.panel;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 主页：DeepSeek 余额为主，麦克风推流缩成底部一行（小按钮 + 状态文字 + 开机自启勾选）。
 *
 * DeepSeek 是预充值制，没有"5 小时窗口配额"，所以显示余额而不是百分比进度条。
 */
public class QuotaPage extends LinearLayout {

    public static final String PREFS = "lx04";
    public static final String KEY_AUTO_STREAM = "auto_stream_on_boot";
    public static final String KEY_ALWAYS_FRONT = "always_front";

    private TextView balanceView;
    private TextView stateView;
    private TextView updatedView;
    private TextView usageView;
    private Button chartBtn;

    private TextView micState;
    private Button micToggle;
    private CheckBox autoBox;
    private CheckBox alwaysBox;
    private MicStreamer mic;

    public QuotaPage(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER_HORIZONTAL);
        setBackgroundColor(Theme.BG);
        setPadding(0, 0, 0, 12);

        // ---- 余额区 ----
        TextView title = new TextView(context);
        title.setText("DeepSeek 余额");
        title.setTextSize(17);
        title.setTextColor(Theme.MUTED);
        title.setGravity(Gravity.CENTER);
        LayoutParams tlp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        tlp.topMargin = 10;
        addView(title, tlp);

        balanceView = new TextView(context);
        balanceView.setText("—");
        balanceView.setTextSize(46);
        balanceView.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        balanceView.setTextColor(Theme.FG);
        balanceView.setGravity(Gravity.CENTER);
        LayoutParams blp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        blp.topMargin = 0;
        addView(balanceView, blp);

        stateView = new TextView(context);
        stateView.setText("等待 Mac 推送…");
        stateView.setTextSize(15);
        stateView.setTextColor(Theme.MUTED);
        stateView.setGravity(Gravity.CENTER);
        addView(stateView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        updatedView = new TextView(context);
        updatedView.setText("");
        updatedView.setTextSize(11);
        updatedView.setTextColor(Theme.DIM);
        updatedView.setGravity(Gravity.CENTER);
        LayoutParams ulp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        ulp.topMargin = 4;
        addView(updatedView, ulp);

        LinearLayout usageRow = new LinearLayout(context);
        usageRow.setOrientation(HORIZONTAL);
        usageRow.setGravity(Gravity.CENTER_VERTICAL);
        usageRow.setPadding(24, 0, 16, 0);
        LayoutParams uslp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        uslp.topMargin = 6;
        addView(usageRow, uslp);

        usageView = new TextView(context);
        usageView.setText("");
        usageView.setTextSize(13);
        usageView.setTextColor(Theme.DIM);
        usageView.setSingleLine(true);
        usageRow.addView(usageView, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        chartBtn = new Button(context);
        chartBtn.setText("图表 ›");
        chartBtn.setTextSize(12);
        chartBtn.setAllCaps(false);
        chartBtn.setMinWidth(0);
        chartBtn.setMinimumWidth(0);
        chartBtn.setPadding(20, 2, 20, 2);
        LayoutParams cblp = new LayoutParams(LayoutParams.WRAP_CONTENT, 56);
        cblp.leftMargin = 8;
        usageRow.addView(chartBtn, cblp);

        // ---- 麦克风一行（不抢占主视觉）----
        LinearLayout micRow = new LinearLayout(context);
        micRow.setOrientation(HORIZONTAL);
        micRow.setGravity(Gravity.CENTER_VERTICAL);
        micRow.setPadding(12, 0, 12, 0);
        micRow.setMinimumHeight(76);
        // 480p 小屏 + 屏幕边缘触摸不灵敏：控件要够大、还要离边远一点
        LayoutParams rlp = new LayoutParams(LayoutParams.MATCH_PARENT, 76);
        addView(micRow, rlp);

        micState = new TextView(context);
        micState.setText("麦克风：已停止");
        micState.setTextSize(15);
        micState.setTextColor(Theme.MUTED);
        micState.setSingleLine(true);
        micRow.addView(micState, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        micToggle = new Button(context);
        micToggle.setText("推流");
        micToggle.setTextSize(15);
        micToggle.setAllCaps(false);
        micToggle.setMinWidth(0);
        micToggle.setMinimumWidth(0);
        micToggle.setPadding(36, 10, 36, 10);
        LayoutParams mlp = new LayoutParams(LayoutParams.WRAP_CONTENT, 66);
        mlp.leftMargin = 10;
        micRow.addView(micToggle, mlp);

        alwaysBox = new CheckBox(context);
        alwaysBox.setText("常驻前台");
        alwaysBox.setTextSize(14);
        alwaysBox.setTextColor(Theme.MUTED);
        alwaysBox.setGravity(Gravity.CENTER_VERTICAL);
        // 勾选框本身很小，把整个 View 撑高撑宽来扩大可点区域
        alwaysBox.setPadding(18, 12, 14, 12);
        alwaysBox.setMinWidth(150);
        micRow.addView(alwaysBox, new LayoutParams(LayoutParams.WRAP_CONTENT, 66));
        // 默认开启：面板就是这台机器的"主界面"，被更多桌面挤掉要能自动回来；
        // 想临时用更多桌面，把这个勾去掉即可
        alwaysBox.setChecked(prefs(context).getBoolean(KEY_ALWAYS_FRONT, true));
        alwaysBox.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs(getContext()).edit()
                        .putBoolean(KEY_ALWAYS_FRONT, alwaysBox.isChecked())
                        .apply();
            }
        });

        autoBox = new CheckBox(context);
        autoBox.setText("开机自启");
        autoBox.setTextSize(14);
        autoBox.setTextColor(Theme.MUTED);
        autoBox.setGravity(Gravity.CENTER_VERTICAL);
        autoBox.setPadding(18, 12, 14, 12);
        autoBox.setMinWidth(150);
        micRow.addView(autoBox, new LayoutParams(LayoutParams.WRAP_CONTENT, 66));

        autoBox.setChecked(prefs(context).getBoolean(KEY_AUTO_STREAM, false));
        autoBox.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                prefs(getContext()).edit()
                        .putBoolean(KEY_AUTO_STREAM, autoBox.isChecked())
                        .apply();
            }
        });

        micToggle.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mic == null) return;
                if (mic.isActive()) {
                    mic.stop();
                    renderMic(false, false);
                    if (micListener != null) micListener.onMicToggled(false);
                } else {
                    boolean ok = mic.start();
                    renderMic(ok, false);
                    if (ok && micListener != null) micListener.onMicToggled(true);
                }
            }
        });
    }

    public static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 用户手动开/关推流时回调，给 MainActivity 用来区分"自动续流"和"用户主动关"。 */
    public interface MicListener {
        void onMicToggled(boolean active);
    }

    public MicListener micListener;

    public void setMic(MicStreamer m) {
        this.mic = m;
    }

    /**
     * @param balance   形如 "¥92.50" 或 "92.50"
     * @param available 账号是否可继续调用
     */
    public void update(String balance, boolean available, String updated, String reason) {
        if ("no_key".equals(reason) || "error".equals(reason)) {
            // 没配 key / 查询失败 不是「余额不足」，用中性色，别吓人
            balanceView.setText("—");
            balanceView.setTextColor(Theme.MUTED);
            stateView.setText("no_key".equals(reason)
                    ? "Mac 端未配置 API Key"
                    : "Mac 端查询失败");
            stateView.setTextColor(Theme.MUTED);
            updatedView.setText(updated == null ? "" : "更新于 " + updated);
            return;
        }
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

    /** 图表按钮点击（由 MainActivity 决定切到哪个页面）。 */
    public void setOnChartClick(OnClickListener l) {
        chartBtn.setOnClickListener(l);
    }

    /**
     * 本月/今日用量。
     * @param text 已经格式化好的文字
     * @param ok   false 时用灰字（没配网页 token，属正常情况，别标红）
     */
    public void setUsage(String text, boolean ok) {
        usageView.setText(text == null ? "" : text);
        usageView.setTextColor(ok ? Theme.MUTED : Theme.DIM);
    }

    /** @param streaming 是否在推流 @param connected Mac 是否已连上音频通道 */
    public void renderMic(boolean streaming, boolean connected) {
        if (streaming) {
            micToggle.setText("停止");
            micState.setText(connected ? "麦克风：推流中 → Mac" : "麦克风：推流中（Mac 未连接）");
            micState.setTextColor(connected ? Theme.ACCENT : Theme.WARN);
        } else {
            micToggle.setText("推流");
            micState.setText("麦克风：已停止");
            micState.setTextColor(Theme.MUTED);
        }
    }
}
