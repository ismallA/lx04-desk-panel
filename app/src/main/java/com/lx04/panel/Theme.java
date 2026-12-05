package com.lx04.panel;

import android.graphics.Color;

/** 一套极简深色配色，避免到处写魔法数字。 */
final class Theme {
    private Theme() {
    }

    static final int BG = Color.parseColor("#0E1116");
    static final int CARD = Color.parseColor("#161B22");
    static final int BORDER = Color.parseColor("#21262D");
    static final int FG = Color.parseColor("#E6EDF3");
    static final int MUTED = Color.parseColor("#8B949E");
    static final int DIM = Color.parseColor("#6E7681");
    static final int ACCENT = Color.parseColor("#3DDC97");
    static final int WARN = Color.parseColor("#F0B429");
    static final int DANGER = Color.parseColor("#FF5C7A");

    /** 由 label 稳定地算一个色相，保证同一个应用每次都是同一个颜色。 */
    static int colorFor(String label) {
        int h = Math.abs((label == null ? "" : label).hashCode()) % 360;
        return Color.HSVToColor(new float[]{h, 0.45f, 0.62f});
    }
}
