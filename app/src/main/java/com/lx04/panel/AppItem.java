package com.lx04.panel;

/**
 * 一条可启动的应用。name 是 Mac 上的应用名（用于 open -a），label 是音箱上显示的短名。
 */
public class AppItem {
    public final String name;
    public final String label;
    /** 侧边索引用的键：拉丁/拼音首字母（A–Z），其它归 "#"。 */
    public final String idx;
    /** Mac 上的 .app 绝对路径，用来向 host 拉图标。 */
    public final String path;
    /** .app 的修改时间，图标缓存靠它失效（0 表示未知）。 */
    public final int ver;

    public AppItem(String name, String label) {
        this(name, label, "");
    }

    public AppItem(String name, String label, String idx) {
        this(name, label, idx, "");
    }

    public AppItem(String name, String label, String idx, String path) {
        this(name, label, idx, path, 0);
    }

    public AppItem(String name, String label, String idx, String path, int ver) {
        this.name = name;
        this.label = label;
        this.idx = idx == null ? "" : idx;
        this.path = path == null ? "" : path;
        this.ver = ver;
    }

    /** 从 "Cursor.app" 或 "Cursor" 都能提取出 "Cursor"。 */
    public static String prettyName(String raw) {
        if (raw == null) return "";
        String s = raw.endsWith(".app") ? raw.substring(0, raw.length() - 4) : raw;
        return s;
    }

    /** 首字母/前两字做图标占位，避免 800x480 小屏上一堆文字挤在一起。 */
    public String monogram() {
        String s = label == null ? "?" : label.trim();
        if (s.isEmpty()) return "?";
        // 中日韩字符取一个，拉丁字母取首字母大写
        int cp = s.codePointAt(0);
        if (Character.isIdeographic(cp) || isCjk(cp)) return new String(Character.toChars(cp));
        return s.substring(0, 1).toUpperCase();
    }

    private static boolean isCjk(int cp) {
        Character.UnicodeScript sc = Character.UnicodeScript.of(cp);
        return sc == Character.UnicodeScript.HAN
                || sc == Character.UnicodeScript.HIRAGANA
                || sc == Character.UnicodeScript.KATAKANA
                || sc == Character.UnicodeScript.HANGUL;
    }
}
