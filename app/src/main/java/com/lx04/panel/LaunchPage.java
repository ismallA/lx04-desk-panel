package com.lx04.panel;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 应用快捷启动页：5 列网格，点一下让 Mac 执行 open -a <name>。
 *
 * 右侧是首字索引条：点/滑到某个字就直接跳到那一组。
 * 因为列表里绝大多数是中文名（天气、备忘录…），索引显示的是"首字"本身而不是 A–Z ——
 * 中文名做拼音首字母需要内嵌拼音表，收益不值得；首字更直观也更好点。
 */
public class LaunchPage extends LinearLayout {

    private final ControlChannel ctrl;
    private final AppAdapter adapter;
    private final TextView statusView;
    private final GridView grid;
    private final IndexBar indexBar;

    public LaunchPage(Context context, ControlChannel ctrl) {
        super(context);
        this.ctrl = ctrl;
        setOrientation(VERTICAL);
        setBackgroundColor(Theme.BG);

        statusView = new TextView(context);
        statusView.setText("等待 Mac 推送应用列表…");
        statusView.setTextSize(15);
        statusView.setTextColor(Theme.MUTED);
        statusView.setPadding(28, 18, 28, 14);
        addView(statusView, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        // 网格 + 右侧索引条
        LinearLayout body = new LinearLayout(context);
        body.setOrientation(HORIZONTAL);

        adapter = new AppAdapter(context);

        grid = new GridView(context);
        grid.setAdapter(adapter);
        grid.setNumColumns(5);
        grid.setVerticalSpacing(14);
        grid.setHorizontalSpacing(14);
        grid.setPadding(28, 4, 8, 24);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        // Android 8.1 的 GridView 改高度后不会重测，必须补 forceLayout()
        grid.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
            @Override
            public void onChildViewAdded(View parent, View child) {
                parent.requestLayout();
            }

            @Override
            public void onChildViewRemoved(View parent, View child) {
            }
        });
        body.addView(grid, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));

        indexBar = new IndexBar(context);
        indexBar.setOnSelectListener(new IndexBar.OnSelectListener() {
            @Override
            public void onSelect(int position) {
                // 触摸模式下 setSelection 不会滚动，必须先抢焦点（Android 老坑）
                grid.requestFocusFromTouch();
                grid.setSelection(position);
                grid.smoothScrollToPosition(position);
            }
        });
        // 离屏幕右缘留 12px：贴边的触摸区容易被系统的边缘手势吞掉，点不中
        LayoutParams ilp = new LayoutParams(72, LayoutParams.MATCH_PARENT);
        ilp.rightMargin = 28;   // 贴边缘的触摸区在实体屏上很难点中
        ilp.topMargin = 6;
        ilp.bottomMargin = 6;
        body.addView(indexBar, ilp);

        addView(body, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        grid.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                AppItem item = adapter.getItem(position);
                if (item == null) return;
                JSONObject o = new JSONObject();
                try {
                    o.put("type", "launch");
                    o.put("app", item.name);
                } catch (Exception ignored) {
                }
                boolean ok = ctrl.send(o);
                statusView.setText(ok ? "已发送：" + item.label : "发送失败：Mac 未连接");
                statusView.setTextColor(ok ? Theme.ACCENT : Theme.WARN);
            }
        });
    }

    /** 收到 Mac 的 {"type":"apps","list":[…], "icon_base":"http://…"} 后调用。 */
    public void applyApps(JSONArray list, String iconBase) {
        if (iconBase != null && iconBase.startsWith("http")) {
            IconLoader.setBase(iconBase);
        }
        applyApps(list);
    }

    public void applyApps(JSONArray list) {
        List<AppItem> next = new ArrayList<AppItem>();
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                Object o = list.opt(i);
                String name;
                String label;
                String idx = "";
                String appPath = "";
                int ver = 0;
                if (o instanceof JSONObject) {
                    // 新格式：{"name": 包名用于 open -a, "label": 中文显示名}
                    JSONObject obj = (JSONObject) o;
                    name = obj.optString("name", "");
                    label = obj.optString("label", name);
                    idx = obj.optString("idx", "");
                    appPath = obj.optString("path", "");
                    ver = obj.optInt("v", 0);
                } else {
                    // 老格式：纯字符串，兼容
                    name = list.optString(i, "");
                    label = name;
                }
                if (name == null || name.isEmpty()) continue;
                next.add(new AppItem(AppItem.prettyName(name),
                        AppItem.prettyName(label == null || label.isEmpty() ? name : label),
                        idx, appPath, ver));
            }
        }
        adapter.setItems(next);
        statusView.setText(next.size() + " 个应用，点击启动");
        statusView.setTextColor(Theme.MUTED);

        // 重建索引：连续同首字的只留第一个位置
        List<String> keys = new ArrayList<String>();
        List<Integer> pos = new ArrayList<Integer>();
        String last = null;
        for (int i = 0; i < next.size(); i++) {
            String k = next.get(i).idx;
            if (k == null || k.isEmpty()) k = firstKey(next.get(i).label);
            if (k == null) continue;
            if (!k.equals(last)) {
                keys.add(k);
                // 对齐到整行（5 列），跳过去时整行都是该字母的应用，不会只露半行
                pos.add((i / 5) * 5);
                last = k;
            }
        }
        indexBar.setEntries(keys, pos);
    }

    /** 取首字：拉丁字母转大写，中文原样，其余归到 #。 */
    private static String firstKey(String label) {
        if (label == null) return null;
        String s = label.trim();
        if (s.isEmpty()) return null;
        int cp = s.codePointAt(0);
        if (Character.isLetterOrDigit(cp)) {
            if (cp < 128) return s.substring(0, 1).toUpperCase();
            return new String(Character.toChars(cp));
        }
        return "#";
    }

    /**
     * 右侧首字索引条。自绘而不是堆 TextView：98 个应用可能有 30+ 个首字，
     * 一列 TextView 在 480px 高度里会挤成一团，而且触摸要逐个命中。
     */
    static class IndexBar extends View {

        interface OnSelectListener {
            void onSelect(int position);
        }

        private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private List<String> keys = new ArrayList<String>();
        private List<Integer> positions = new ArrayList<Integer>();
        private OnSelectListener listener;
        private int active = -1;

        IndexBar(Context c) {
            super(c);
            textPaint.setColor(Theme.MUTED);
            textPaint.setTextAlign(Paint.Align.CENTER);
            bgPaint.setColor(Theme.CARD);
            // 自定义 View 默认不可点击时，父容器不会把触摸派发过来
            setClickable(true);
            setFocusable(true);
        }

        void setOnSelectListener(OnSelectListener l) {
            this.listener = l;
        }

        void setEntries(List<String> keys, List<Integer> positions) {
            this.keys = keys == null ? new ArrayList<String>() : keys;
            this.positions = positions == null ? new ArrayList<Integer>() : positions;
            active = -1;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (keys.isEmpty()) return;
            int w = getWidth(), h = getHeight();
            canvas.drawRect(0, 0, w, h, bgPaint);
            float slot = (float) h / keys.size();
            float size = Math.min(22f, Math.max(14f, slot * 0.72f));
            textPaint.setTextSize(size);
            float baselineOff = size / 3f;
            for (int i = 0; i < keys.size(); i++) {
                String k = keys.get(i);
                textPaint.setColor(i == active ? Theme.ACCENT : Theme.MUTED);
                canvas.drawText(k, w / 2f, i * slot + slot / 2f + baselineOff, textPaint);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (keys.isEmpty()) return false;
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                // 用屏幕坐标减去控件自身位置，避免窗口/状态栏偏移导致的错位
                int[] loc = new int[2];
                getLocationOnScreen(loc);
                float localY = e.getRawY() - loc[1];
                float slot = (float) getHeight() / keys.size();
                int idx = (int) (localY / slot);
                if (idx < 0) idx = 0;
                if (idx >= keys.size()) idx = keys.size() - 1;
                if (idx != active) {
                    active = idx;
                    invalidate();
                    if (listener != null && idx < positions.size()) {
                        listener.onSelect(positions.get(idx));
                    }
                }
                return true;
            }
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                active = -1;
                invalidate();
                return true;
            }
            return super.onTouchEvent(e);
        }
    }
}
