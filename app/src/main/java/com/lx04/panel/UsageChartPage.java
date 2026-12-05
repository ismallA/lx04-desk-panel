package com.lx04.panel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 用量图表页：按天画柱状图（有效 token），顶部给本月合计。
 *
 * 为什么自绘：项目约定零依赖（无 AndroidX、无图表库），
 * 31 根柱子的需求用 Canvas 画几十行就够，引 MPAndroidChart 反而拖大 APK。
 */
public class UsageChartPage extends LinearLayout {

    private final UsageChartView chart;
    private final TextView summary;
    private final TextView hint;

    public UsageChartPage(Context context, final Runnable onBack) {
        super(context);
        setOrientation(VERTICAL);
        setBackgroundColor(Theme.BG);

        LinearLayout bar = new LinearLayout(context);
        bar.setOrientation(HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(24, 14, 24, 10);

        TextView title = new TextView(context);
        title.setText("用量趋势");
        title.setTextSize(20);
        title.setTextColor(Theme.FG);
        bar.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        Button back = new Button(context);
        back.setText("返回");
        back.setTextSize(13);
        back.setAllCaps(false);
        back.setMinWidth(0);
        back.setMinimumWidth(0);
        back.setPadding(28, 4, 28, 4);
        back.setOnClickListener(new OnClickListener() {
            @Override
            public void onClick(View v) {
                if (onBack != null) onBack.run();
            }
        });
        bar.addView(back, new LayoutParams(LayoutParams.WRAP_CONTENT, 60));

        addView(bar, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        summary = new TextView(context);
        summary.setText("等待数据…");
        summary.setTextSize(14);
        summary.setTextColor(Theme.MUTED);
        summary.setPadding(28, 0, 28, 6);
        addView(summary, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        chart = new UsageChartView(context);
        LayoutParams clp = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
        clp.setMargins(20, 0, 20, 0);
        addView(chart, clp);

        hint = new TextView(context);
        hint.setText("柱高 = 当日有效 token（不含缓存命中）；黄色为今天");
        hint.setTextSize(11);
        hint.setTextColor(Theme.DIM);
        hint.setPadding(28, 4, 28, 12);
        addView(hint, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
    }

    /** 用 host 推来的 usage 对象刷新。 */
    public void applyUsage(JSONObject usage) {
        if (usage == null) return;
        JSONArray days = usage.optJSONArray("days");
        List<UsageChartView.Day> rows = new ArrayList<UsageChartView.Day>();
        if (days != null) {
            for (int i = 0; i < days.length(); i++) {
                JSONObject d = days.optJSONObject(i);
                if (d == null) continue;
                rows.add(new UsageChartView.Day(
                        d.optString("d", ""),
                        d.optDouble("c", 0),
                        d.optLong("t", 0),
                        d.optLong("e", 0)));
            }
        }
        chart.setDays(rows);

        long total = usage.optLong("month_tokens", 0);
        long eff = usage.optLong("month_tokens_eff", 0);
        double cost = usage.optDouble("month_cost", 0);
        String month = usage.optString("month", "");
        if (!usage.optBoolean("ok", false)) {
            summary.setText("用量暂时取不到（" + usage.optString("note", "") + "）");
            summary.setTextColor(Theme.DIM);
            return;
        }
        summary.setText(month + "　花费 ¥" + String.format(java.util.Locale.US, "%.2f", cost)
                + "　总 token " + fmt(total) + "　有效 " + fmt(eff)
                + "（缓存占 " + pct(total, eff) + "）");
        summary.setTextColor(Theme.MUTED);
    }

    private static String fmt(long n) {
        if (n >= 1_000_000L) return String.format(java.util.Locale.US, "%.2fM", n / 1_000_000.0);
        if (n >= 1_000L) return String.format(java.util.Locale.US, "%.1fK", n / 1_000.0);
        return String.valueOf(n);
    }

    private static String pct(long total, long eff) {
        if (total <= 0) return "0%";
        return String.format(java.util.Locale.US, "%.0f%%", (total - eff) * 100.0 / total);
    }

    /** 自绘柱状图。 */
    static class UsageChartView extends View {

        static class Day {
            final String label;
            final double cost;
            final long tokens;
            final long eff;

            Day(String label, double cost, long tokens, long eff) {
                this.label = label;
                this.cost = cost;
                this.tokens = tokens;
                this.eff = eff;
            }
        }

        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint todayPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint axisPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private List<Day> days = new ArrayList<Day>();

        UsageChartView(Context c) {
            super(c);
            barPaint.setColor(Theme.ACCENT);
            todayPaint.setColor(Theme.WARN);
            axisPaint.setColor(Theme.BORDER);
            axisPaint.setStrokeWidth(1.5f);
            textPaint.setColor(Theme.DIM);
            textPaint.setTextSize(20f);
        }

        void setDays(List<Day> rows) {
            this.days = rows == null ? new ArrayList<Day>() : rows;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int w = getWidth(), h = getHeight();
            int padL = 8, padR = 8, padT = 8, padB = 34;
            float plotW = w - padL - padR;
            float plotH = h - padT - padB;

            canvas.drawLine(padL, h - padB, w - padR, h - padB, axisPaint);

            if (days.isEmpty()) {
                textPaint.setTextSize(22f);
                textPaint.setTextAlign(Paint.Align.CENTER);
                canvas.drawText("暂无数据", w / 2f, h / 2f, textPaint);
                return;
            }

            long max = 1;
            for (Day d : days) max = Math.max(max, Math.max(d.eff, d.tokens > 0 ? 1 : 0));

            int n = days.size();
            float slot = plotW / n;
            float barW = Math.max(4f, slot * 0.62f);
            java.util.Calendar cal = java.util.Calendar.getInstance();
            int todayDay = cal.get(java.util.Calendar.DAY_OF_MONTH);

            for (int i = 0; i < n; i++) {
                Day d = days.get(i);
                long v = d.eff > 0 ? d.eff : d.tokens;
                float bh = max <= 0 ? 0 : (float) v / max * plotH;
                float left = padL + i * slot + (slot - barW) / 2f;
                RectF r = new RectF(left, h - padB - bh, left + barW, h - padB);

                int dayNum = parseDay(d.label);
                boolean isToday = dayNum == todayDay;
                canvas.drawRoundRect(r, 3f, 3f, isToday ? todayPaint : barPaint);

                // 每 5 天标一下日期
                if (dayNum > 0 && (dayNum % 5 == 0 || dayNum == 1)) {
                    textPaint.setTextAlign(Paint.Align.CENTER);
                    canvas.drawText(dayNum == 1 ? d.label : d.label.substring(3),
                            left + barW / 2f, h - 10, textPaint);
                }
            }

            // 峰值的数值标在柱顶
            long peak = 0;
            int peakIdx = -1;
            for (int i = 0; i < n; i++) {
                long v = days.get(i).eff > 0 ? days.get(i).eff : days.get(i).tokens;
                if (v > peak) {
                    peak = v;
                    peakIdx = i;
                }
            }
            if (peakIdx >= 0 && peak > 0) {
                float left = padL + peakIdx * slot + (slot - barW) / 2f;
                textPaint.setTextAlign(Paint.Align.CENTER);
                textPaint.setTextSize(18f);
                canvas.drawText(fmtShort(peak), left + barW / 2f, padT + 14, textPaint);
                textPaint.setTextSize(20f);
            }
        }

        private static int parseDay(String label) {
            try {
                int idx = label.indexOf('-');
                return idx >= 0 ? Integer.parseInt(label.substring(idx + 1)) : 0;
            } catch (Exception e) {
                return 0;
            }
        }

        private static String fmtShort(long n) {
            if (n >= 1_000_000L) return String.format(java.util.Locale.US, "%.1fM", n / 1_000_000.0);
            if (n >= 1_000L) return String.format(java.util.Locale.US, "%.0fK", n / 1_000.0);
            return String.valueOf(n);
        }
    }
}
