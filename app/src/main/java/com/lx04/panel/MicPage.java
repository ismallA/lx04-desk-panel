package com.lx04.panel;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 麦克风页：一个大按钮 + 当前状态 + 延迟/格式提示。 */
public class MicPage extends LinearLayout {

    private TextView stateView;
    private TextView levelView;
    private Button toggle;
    private MicStreamer mic;

    public MicPage(Context context) {
        super(context);
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER);
        setBackgroundColor(Theme.BG);

        TextView title = new TextView(context);
        title.setText("麦克风");
        title.setTextSize(30);
        title.setTextColor(Theme.FG);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        addView(title, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        stateView = new TextView(context);
        stateView.setText("已停止");
        stateView.setTextSize(22);
        stateView.setTextColor(Theme.MUTED);
        stateView.setGravity(Gravity.CENTER);
        LayoutParams slp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        slp.topMargin = 20;
        addView(stateView, slp);

        levelView = new TextView(context);
        levelView.setText("—");
        levelView.setTextSize(15);
        levelView.setTextColor(Theme.MUTED);
        levelView.setGravity(Gravity.CENTER);
        LayoutParams llp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        llp.topMargin = 8;
        addView(levelView, llp);

        toggle = new Button(context);
        toggle.setText("开始推流");
        toggle.setTextSize(20);
        toggle.setAllCaps(false);
        LayoutParams blp = new LayoutParams(360, 120);
        blp.topMargin = 36;
        blp.gravity = Gravity.CENTER_HORIZONTAL;
        addView(toggle, blp);

        TextView hint = new TextView(context);
        hint.setText("PCM 48 kHz / 单声道 / 16bit → Mac 的 BlackHole\n"
                + "Mac 端执行 adb forward tcp:17890 tcp:17890");
        hint.setTextSize(13);
        hint.setTextColor(Theme.DIM);
        hint.setGravity(Gravity.CENTER);
        LayoutParams hlp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        hlp.topMargin = 28;
        addView(hint, hlp);

        toggle.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (mic == null) return;
                if (mic.isActive()) {
                    mic.stop();
                    render(false, false);
                } else {
                    boolean ok = mic.start();
                    render(ok, false);
                }
            }
        });
    }

    public void setMic(MicStreamer m) {
        this.mic = m;
    }

    /** @param streaming 是否在推流 @param connected Mac 是否已连上音频通道 */
    public void render(boolean streaming, boolean connected) {
        if (streaming) {
            toggle.setText("停止");
            stateView.setText(connected ? "推流中 → Mac" : "推流中（Mac 未连接）");
            stateView.setTextColor(connected ? Theme.ACCENT : Theme.WARN);
        } else {
            toggle.setText("开始推流");
            stateView.setText("已停止");
            stateView.setTextColor(Theme.MUTED);
        }
        levelView.setText(connected ? "链路：USB adb forward" : "链路：未建立");
    }
}
