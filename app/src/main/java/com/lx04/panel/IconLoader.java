package com.lx04.panel;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * 应用图标懒加载。
 *
 * 图从 Mac 来：host 起一个本地 HTTP 服务（127.0.0.1:17892），用 `adb reverse` 映射到设备，
 * 设备滚到哪格就 GET 哪个图标。比把 98 个图标塞进控制通道的 JSON 划算得多，
 * 而且带磁盘缓存，第二次开机直接用。
 */
final class IconLoader {

    private static final String TAG = "lx04.icons";
    private static final String DEFAULT_BASE = "http://127.0.0.1:17892/icon?p=";
    private static String BASE = DEFAULT_BASE;

    /** host 会在 apps 消息里下发图标基址（WiFi 直连时是 Mac 的局域网地址）。 */
    static void setBase(String base) {
        if (base != null && !base.isEmpty()) BASE = base;
    }

    private static LruCache<String, Bitmap> mem;
    private static File diskDir;
    private static final Set<String> inFlight =
            Collections.synchronizedSet(new HashSet<String>());
    private static ThreadPoolExecutor pool;

    private IconLoader() {
    }

    static void init(Context ctx) {
        if (mem != null) return;
        int maxKb = (int) (Runtime.getRuntime().maxMemory() / 1024 / 8);
        mem = new LruCache<String, Bitmap>(maxKb) {
            @Override
            protected int sizeOf(String key, Bitmap value) {
                return value.getByteCount() / 1024;
            }
        };
        diskDir = new File(ctx.getCacheDir(), "icons");
        if (!diskDir.exists()) diskDir.mkdirs();
        pool = new ThreadPoolExecutor(3, 3, 30, TimeUnit.SECONDS,
                new LinkedBlockingQueue<Runnable>());
    }

    /** 只查内存/磁盘缓存（同步、很快）。没有就返回 null 并触发后台下载。 */
    static Bitmap get(Context ctx, String appPath, Runnable onLoaded) {
        return get(ctx, appPath, 0, onLoaded);
    }

    /**
     * ver 是 Mac 上 .app 的修改时间。缓存键里带上它，图标换了（应用升级）就会
     * 自然失效重下 —— 只按路径缓存的话，图标永远停在第一次的样子。
     */
    static Bitmap get(Context ctx, String appPath, int ver, Runnable onLoaded) {
        init(ctx);
        if (appPath == null || appPath.isEmpty()) return null;
        final String cacheKey = appPath + "@" + ver;
        Bitmap b = mem.get(cacheKey);
        if (b != null) return b;

        File f = new File(diskDir, key(cacheKey));
        if (f.exists()) {
            Bitmap cached = BitmapFactory.decodeFile(f.getAbsolutePath());
            if (cached != null) {
                mem.put(cacheKey, cached);
                return cached;
            }
        }
        if (inFlight.add(cacheKey)) {
            final String path = appPath;
            final int v = ver;
            pool.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        Bitmap bmp = download(path, v);
                        if (bmp != null) {
                            mem.put(cacheKey, bmp);
                            saveToDisk(cacheKey, bmp);
                            if (onLoaded != null) onLoaded.run();
                        }
                    } catch (Exception e) {
                        Log.w(TAG, "下载图标失败 " + path + ": " + e);
                    } finally {
                        inFlight.remove(cacheKey);
                    }
                }
            });
        }
        return null;
    }

    private static Bitmap download(String appPath, int ver) throws Exception {
        String url = BASE + URLEncoder.encode(appPath, "UTF-8") + (ver > 0 ? "&v=" + ver : "");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(1500);
        c.setReadTimeout(3000);
        try {
            if (c.getResponseCode() != 200) return null;
            InputStream in = c.getInputStream();
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] tmp = new byte[8192];
            int n;
            while ((n = in.read(tmp)) > 0) buf.write(tmp, 0, n);
            in.close();
            byte[] data = buf.toByteArray();
            return BitmapFactory.decodeByteArray(data, 0, data.length);
        } finally {
            c.disconnect();
        }
    }

    private static void saveToDisk(String appPath, Bitmap bmp) {
        try {
            FileOutputStream out = new FileOutputStream(new File(diskDir, key(appPath)));
            bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
            out.close();
        } catch (Exception ignored) {
        }
    }

    private static String key(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString() + ".png";
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode()) + ".png";
        }
    }
}
