package com.lx04.panel;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 应用快捷启动页：5 列网格，点一下让 Mac 执行 open -a <name>。
 *
 * 刻意不自己造图标系统：图标从 Mac 拉取需要额外传输和缓存，先首字母色块占位，
 * 等整条链路跑通再考虑（见 docs/ROADMAP.md）。
 */
public class LaunchPage extends LinearLayout {

    private final ControlChannel ctrl;
    private final AppAdapter adapter;
    private final TextView statusView;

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

        adapter = new AppAdapter(context);

        GridView grid = new GridView(context);
        grid.setAdapter(adapter);
        grid.setNumColumns(5);
        grid.setVerticalSpacing(14);
        grid.setHorizontalSpacing(14);
        grid.setPadding(28, 4, 28, 24);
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
        addView(grid, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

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

    /** 收到 Mac 的 {"type":"apps","list":["Cursor.app", ...]} 后调用。 */
    public void applyApps(JSONArray list) {
        java.util.List<AppItem> next = new java.util.ArrayList<AppItem>();
        if (list != null) {
            for (int i = 0; i < list.length(); i++) {
                Object o = list.opt(i);
                String name;
                String label;
                if (o instanceof JSONObject) {
                    // 新格式：{"name": 包名用于 open -a, "label": 中文显示名}
                    JSONObject obj = (JSONObject) o;
                    name = obj.optString("name", "");
                    label = obj.optString("label", name);
                } else {
                    // 老格式：纯字符串，兼容
                    name = list.optString(i, "");
                    label = name;
                }
                if (name == null || name.isEmpty()) continue;
                next.add(new AppItem(AppItem.prettyName(name),
                        AppItem.prettyName(label == null || label.isEmpty() ? name : label)));
            }
        }
        adapter.setItems(next);
        statusView.setText(next.size() + " 个应用，点击启动");
        statusView.setTextColor(Theme.MUTED);
    }
}
