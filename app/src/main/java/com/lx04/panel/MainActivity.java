package com.lx04.panel;

import android.Manifest;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.app.Activity;
import android.view.Window;
import android.graphics.drawable.ColorDrawable;
import android.graphics.Color;
import android.app.Dialog;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import org.json.JSONObject;

/**
 * LX04 Desk Panel 主界面：顶部三个 tab，内容区切换。
 *
 * 只有三个页面，所以直接用 show/hide，不上 ViewPager —— 少一层依赖，也少一层坑。
 */
public class MainActivity extends Activity {

    private static final int REQ_MIC = 1001;
    private static final int PORT_AUDIO = 17890;
    private static final int PORT_CTRL = 17891;

    private ControlChannel ctrl;
    private AudioChannel audio;
    private MicStreamer mic;

    private LaunchPage launchPage;
    private QuotaPage quotaPage;
    private UsageChartPage chartPage;

    private FrameLayout content;
    private TextView connView;
    private TextView[] tabs = new TextView[2];
    private int currentTab = 0;

    private final Handler handler = new Handler(Looper.getMainLooper());
    /** 用户手动按过"停止"就不自动续流；按"推流"后恢复。 */
    private boolean userStopped = false;

    /** 亮度面板（-1 表示跟随系统）。窗口级亮度，不需要 WRITE_SETTINGS。 */
    private static final String KEY_BRIGHTNESS = "panel_brightness";
    private Dialog brightnessDialog;
    private SeekBar brightnessBar;
    private TextView brightnessValue;
    private long lastAutoStartAt = 0;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            // 自动续流：开机时守护服务可能把 Activity 重启一次，
            // onCreate 里那个 postDelayed 会跟着旧进程一起消失，
            // 所以这里每秒补一次（用户手动按停止后不再自动开）。
            if (!userStopped
                    && QuotaPage.prefs(MainActivity.this).getBoolean(QuotaPage.KEY_AUTO_STREAM, false)
                    && mic != null && !mic.isActive()
                    && SystemClock.elapsedRealtime() - lastAutoStartAt > 5000) {
                lastAutoStartAt = SystemClock.elapsedRealtime();
                mic.start();
            }
            if (quotaPage != null) {
                quotaPage.renderMic(mic != null && mic.isActive(),
                        audio != null && audio.isConnected());
            }
            handler.postDelayed(this, 800);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        // 注意顺序：通道必须先于 buildUi() 创建，
        // 因为 LaunchPage 的构造函数要持有 ctrl 引用（否则是 null，点按永远发不出去）。
        audio = new AudioChannel(PORT_AUDIO);
        ctrl = new ControlChannel(PORT_CTRL, new ControlChannel.Listener() {
            @Override
            public void onMessage(final JSONObject msg) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        handle(msg);
                    }
                });
            }

            @Override
            public void onClientConnected(final boolean on) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        connView.setText(on ? "● Mac 已连接" : "○ 等待 Mac 连接");
                        connView.setTextColor(on ? Theme.ACCENT : Theme.MUTED);
                    }
                });
            }
        });
        mic = new MicStreamer(audio);

        setContentView(buildUi());
        quotaPage.setMic(mic);
        quotaPage.micListener = new QuotaPage.MicListener() {
            @Override
            public void onMicToggled(boolean active) {
                userStopped = !active;
            }
        };

        audio.start();
        ctrl.start();
        cancelBootAlarms();
        PanelService.ensureRunning(this);
        handler.postDelayed(ticker, 800);

        applyBrightness(currentBrightness());
        ensureMicPermission();
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Theme.BG);

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(24, 14, 24, 14);
        bar.setBackgroundColor(Theme.CARD);

        tabs[0] = tab("额度");
        tabs[1] = tab("启动");
        for (int i = 0; i < tabs.length; i++) {
            final int idx = i;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            bar.addView(tabs[i], lp);
            tabs[i].setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    switchTab(idx);
                }
            });
        }

        connView = new TextView(this);
        connView.setText("○ 等待 Mac 连接");
        connView.setTextSize(12);
        connView.setTextColor(Theme.MUTED);
        connView.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = 16;
        bar.addView(connView, clp);

        // 亮度入口：常驻前台时系统下拉面板拉不出来，所以自己做一格
        TextView sunBtn = new TextView(this);
        sunBtn.setText("☀");
        sunBtn.setTextSize(19);
        sunBtn.setTextColor(Theme.MUTED);
        sunBtn.setGravity(Gravity.CENTER);
        sunBtn.setPadding(18, 4, 4, 4);
        sunBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (brightnessDialog == null) buildBrightnessSheet();
                brightnessDialog.show();
                syncBrightnessUi();
            }
        });
        bar.addView(sunBtn, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        root.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        content = new FrameLayout(this);

        launchPage = new LaunchPage(this, ctrl);
        quotaPage = new QuotaPage(this);

        content.addView(quotaPage, matchBoth());
        content.addView(launchPage, matchBoth());

        chartPage = new UsageChartPage(this, new Runnable() {
            @Override
            public void run() {
                showChart(false);
            }
        });
        chartPage.setVisibility(View.GONE);
        content.addView(chartPage, matchBoth());

        quotaPage.setOnChartClick(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showChart(true);
            }
        });

        root.addView(content, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        switchTab(0);
        return root;
    }

    private TextView tab(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(17);
        t.setGravity(Gravity.CENTER);
        t.setPadding(8, 10, 8, 10);
        return t;
    }

    private FrameLayout.LayoutParams matchBoth() {
        return new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT);
    }

    // ---------------- 亮度 ----------------

    /** 当前窗口亮度：-1 跟随系统，0..1 固定值。 */
    private float currentBrightness() {
        return QuotaPage.prefs(this).getFloat(KEY_BRIGHTNESS, -1f);
    }

    private void applyBrightness(float v) {
        // ① 系统亮度：真正调背光，别的应用/桌面也跟着变（需要 WRITE_SETTINGS）
        if (v >= 0 && Settings.System.canWrite(this)) {
            try {
                Settings.System.putInt(getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS_MODE,
                        Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL);
                int raw = Math.max(1, Math.round(v * 255f));
                Settings.System.putInt(getContentResolver(),
                        Settings.System.SCREEN_BRIGHTNESS, raw);
            } catch (Exception ignored) {
            }
        }
        // ② 窗口亮度兜底：没有写系统设置的权限时，至少让本应用看起来变了
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.screenBrightness = v;
        getWindow().setAttributes(lp);
    }

    /** 系统亮度当前值（0..255），拿不到就返回 -1。 */
    private int systemBrightness() {
        try {
            return Settings.System.getInt(getContentResolver(), Settings.System.SCREEN_BRIGHTNESS, -1);
        } catch (Exception e) {
            return -1;
        }
    }

    private void saveBrightness(float v) {
        QuotaPage.prefs(this).edit().putFloat(KEY_BRIGHTNESS, v).apply();
    }

    private void syncBrightnessUi() {
        if (brightnessBar == null) return;
        float v = currentBrightness();
        if (v < 0) {
            int sys = systemBrightness();
            if (sys >= 0) {
                brightnessValue.setText("跟随系统亮度（当前 " + Math.round(sys * 100f / 255f) + "%）");
                brightnessValue.setTextColor(Theme.MUTED);
                brightnessBar.setProgress(Math.round(sys * 100f / 255f));
                brightnessBar.setEnabled(true);
                return;
            }
        }
        boolean auto = v < 0;
        brightnessBar.setProgress(auto ? 80 : Math.round(v * 100));
        brightnessBar.setEnabled(!auto);
        if (brightnessValue != null) {
            brightnessValue.setText(auto ? "跟随系统亮度" : (Math.round(v * 100) + "%"));
            brightnessValue.setTextColor(auto ? Theme.MUTED : Theme.FG);
        }
    }

    /**
     * 常驻前台时系统状态栏下拉是拉不出来的，所以在应用内自己做一块亮度面板。
     * 用窗口亮度（screenBrightness）而不是改系统设置：不需要 WRITE_SETTINGS，
     * 退出应用也不影响系统。
     *
     * 用 Dialog 而不是往 content 里塞覆盖层 —— 覆盖层在 FrameLayout 里
     * 量出来尺寸是 0，卡片会缩成一条。Dialog 自成窗口，尺寸最可控。
     */
    private void buildBrightnessSheet() {
        brightnessDialog = new Dialog(this);
        Window w = brightnessDialog.getWindow();
        if (w != null) {
            w.requestFeature(Window.FEATURE_NO_TITLE);
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.dimAmount = 0.65f;
            w.setAttributes(lp);
            w.setLayout(WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT);
            w.setGravity(Gravity.CENTER);
        }
        // 打开它的那一下点击会被当成"点外部"，直接把对话框吃掉，所以关掉这个行为
        brightnessDialog.setCanceledOnTouchOutside(false);

        FrameLayout wrap = new FrameLayout(this);
        wrap.setBackgroundColor(Color.TRANSPARENT);
        wrap.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                brightnessDialog.dismiss();
            }
        });

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundColor(Theme.CARD);
        card.setPadding(44, 30, 44, 26);
        card.setClickable(true);

        TextView title = new TextView(this);
        title.setText("亮度");
        title.setTextSize(17);
        title.setTextColor(Theme.FG);
        card.addView(title);

        brightnessValue = new TextView(this);
        brightnessValue.setTextSize(12);
        brightnessValue.setTextColor(Theme.MUTED);
        LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        vlp.topMargin = 8;
        card.addView(brightnessValue, vlp);

        brightnessBar = new SeekBar(this);
        brightnessBar.setMax(100);
        brightnessBar.setPadding(0, 20, 0, 20);
        brightnessBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                if (!fromUser) return;
                float v = Math.max(0.05f, progress / 100f);  // 别拖到全黑找不回来
                applyBrightness(v);
                saveBrightness(v);
                syncBrightnessUi();
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {
            }
        });
        card.addView(brightnessBar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.END);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rlp.topMargin = 12;

        Button autoBtn = new Button(this);
        autoBtn.setText("跟随系统");
        autoBtn.setAllCaps(false);
        autoBtn.setTextSize(13);
        autoBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                applyBrightness(-1f);
                saveBrightness(-1f);
                syncBrightnessUi();
            }
        });
        row.addView(autoBtn);

        Button closeBtn = new Button(this);
        closeBtn.setText("关闭");
        closeBtn.setAllCaps(false);
        closeBtn.setTextSize(13);
        closeBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                brightnessDialog.dismiss();
            }
        });
        row.addView(closeBtn);
        card.addView(row, rlp);

        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(540,
                FrameLayout.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.CENTER;
        wrap.addView(card, clp);

        brightnessDialog.setContentView(wrap);
    }

    private void switchTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < tabs.length; i++) {
            boolean on = (i == idx);
            tabs[i].setTextColor(on ? Theme.ACCENT : Theme.MUTED);
            tabs[i].setBackgroundColor(on ? Theme.BORDER : Theme.CARD);
        }
        quotaPage.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        launchPage.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        if (chartPage != null) chartPage.setVisibility(View.GONE);
    }

    /** 显示/隐藏用量图表页（盖在额度页上，切 tab 会自动收起）。 */
    private void showChart(boolean show) {
        if (chartPage == null) return;
        chartPage.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show && currentTab == 0) quotaPage.setVisibility(View.GONE);
        if (!show && currentTab == 0) quotaPage.setVisibility(View.VISIBLE);
    }

    private void handle(JSONObject msg) {
        String type = msg.optString("type", "");
        if ("apps".equals(type)) {
            launchPage.applyApps(msg.optJSONArray("list"), msg.optString("icon_base", ""));
        } else if ("quota".equals(type)) {
            quotaPage.update(
                    msg.optString("balance", ""),
                    msg.optBoolean("available", true),
                    msg.optString("updated", ""),
                    msg.optString("reason", "ok"));
            applyUsage(msg.optJSONObject("usage"));
        } else if ("ping".equals(type)) {
            JSONObject pong = new JSONObject();
            try {
                pong.put("type", "pong");
            } catch (Exception ignored) {
            }
            ctrl.send(pong);
        }
    }

    /**
     * 面板已经在跑了，就把 BootReceiver 排的剩余闹钟全撤掉。
     * 不撤的话，第 12/22/34 秒的闹钟会再 start 一次 MainActivity，
     * 触发 onDestroy → mic.stop()，推流被切断两秒（实测断流 986KB 后重开）。
     */
    private void cancelBootAlarms() {
        AlarmManager am = (AlarmManager) getSystemService(ALARM_SERVICE);
        if (am == null) return;
        for (int i = 0; i < 4; i++) {
            Intent launch = new Intent(this, MainActivity.class);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent pi = PendingIntent.getActivity(this, 100 + i, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT);
            am.cancel(pi);
            pi.cancel();
        }
    }

    /** 把用量对象渲染成一行小字：本月 ¥x.xx · y.yM tokens（今日 ¥z）。 */
    private void applyUsage(JSONObject usage) {
        if (quotaPage == null) return;
        if (usage == null) {
            quotaPage.setUsage("", false);
            return;
        }
        if (!usage.optBoolean("ok", false)) {
            String note = usage.optString("note", "");
            boolean noToken = note.contains("NO USAGE TOKEN");
            quotaPage.setUsage(noToken ? "用量：未配置网页令牌（可选）" : "用量：暂时取不到", false);
            return;
        }
        StringBuilder sb = new StringBuilder();
        long monthTokens = usage.optLong("month_tokens", 0);
        long monthEff = usage.optLong("month_tokens_eff", 0);
        sb.append("本月 ¥").append(fmtMoney(usage.optDouble("month_cost", 0)))
          .append(" · ").append(fmtTokens(monthTokens))
          .append("（有效 ").append(fmtTokens(monthEff)).append("）");
        double todayCost = usage.optDouble("today_cost", 0);
        long todayTokens = usage.optLong("today_tokens", 0);
        if (todayTokens > 0 || todayCost > 0) {
            sb.append("　今日 ¥").append(fmtMoney(todayCost))
              .append(" · ").append(fmtTokens(todayTokens));
        }
        quotaPage.setUsage(sb.toString(), true);
        if (chartPage != null) chartPage.applyUsage(usage);
    }

    private String fmtMoney(double v) {
        return String.format(java.util.Locale.US, "%.2f", v);
    }

    private String fmtTokens(long n) {
        if (n >= 1_000_000L) return String.format(java.util.Locale.US, "%.2fM", n / 1_000_000.0);
        if (n >= 1_000L) return String.format(java.util.Locale.US, "%.1fK", n / 1_000.0);
        return String.valueOf(n);
    }

    private void ensureMicPermission() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED) {
            maybeAutoStream();
            return;
        }
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
    }

    /**
     * 「开机自启」勾选后自动开始推流。
     * 延迟 2 秒：等 AudioChannel 的 ServerSocket 和 adb forward 都就位，
     * 否则第一包会打空、Mac 端显示连接但没数据。
     */
    private void maybeAutoStream() {
        if (!QuotaPage.prefs(this).getBoolean(QuotaPage.KEY_AUTO_STREAM, false)) {
            return;
        }
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (mic != null && !mic.isActive()) {
                    mic.start();
                }
            }
        }, 2000);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_MIC && results.length > 0
                && results[0] == PackageManager.PERMISSION_GRANTED) {
            maybeAutoStream();
            return;
        }
        // 没给权限就明说，别让用户以为在推流
        if (quotaPage != null) {
            quotaPage.renderMic(false, false);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacks(ticker);
        if (mic != null) mic.stop();
        if (ctrl != null) ctrl.stop();
    }
}
