package com.lx04.panel;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** 快捷启动网格的适配器：每格是一个圆形字母/汉字 + 应用名。 */
public class AppAdapter extends BaseAdapter {

    private final Context context;
    private final List<AppItem> items = new ArrayList<AppItem>();
    private final int tileColor = Theme.CARD;
    private final Handler main = new Handler(Looper.getMainLooper());

    public AppAdapter(Context context) {
        this.context = context;
    }

    public void setItems(List<AppItem> next) {
        items.clear();
        if (next != null) items.addAll(next);
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return items.size();
    }

    @Override
    public AppItem getItem(int position) {
        return items.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        FrameLayout tile = (FrameLayout) convertView;
        if (tile == null) {
            tile = new FrameLayout(context);
            tile.setLayoutParams(new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 132));
            tile.setBackground(roundRect(tileColor, 16));
            tile.setPadding(0, 12, 0, 12);
        } else {
            tile.removeAllViews();
        }

        AppItem item = getItem(position);

        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER);
        tile.addView(column, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(72, 72);
        blp.gravity = Gravity.CENTER_HORIZONTAL;

        // 优先真实图标（Mac 传来的 PNG），没有就先显示字母/汉字占位
        Bitmap icon = IconLoader.get(context, item.path, item.ver, new Runnable() {
            @Override
            public void run() {
                main.post(new Runnable() {
                    @Override
                    public void run() {
                        notifyDataSetChanged();
                    }
                });
            }
        });
        if (icon != null) {
            ImageView iv = new ImageView(context);
            iv.setImageBitmap(icon);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            column.addView(iv, blp);
        } else {
            TextView badge = new TextView(context);
            badge.setText(item.monogram());
            badge.setTextSize(26);
            badge.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            badge.setGravity(Gravity.CENTER);
            badge.setTextColor(Color.WHITE);
            badge.setBackground(roundRect(Theme.colorFor(item.label), 40));
            column.addView(badge, blp);
        }

        TextView name = new TextView(context);
        name.setText(item.label);
        name.setTextSize(12);
        name.setMaxLines(1);
        name.setGravity(Gravity.CENTER);
        name.setTextColor(Theme.FG);
        LinearLayout.LayoutParams nlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        nlp.topMargin = 10;
        column.addView(name, nlp);

        return tile;
    }

    private static GradientDrawable roundRect(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.RECTANGLE);
        d.setColor(color);
        d.setCornerRadius(radiusDp);
        return d;
    }
}
