package com.lx04.panel;

import android.app.ActivityManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import java.util.List;

/**
 * 前台守护：把面板摁在前台。
 *
 * 为什么需要：HOME 是「更多桌面」(com.gkid.gkidshow)，它会在开机后和某些广播时
 * 自己弹回前台，把我们的 Activity 挤掉（logcat: `Killing … (adj 900): empty #1`）。
 * 光靠开机闹钟只能拉几次，之后一被挤就再也不回来。
 *
 * 做法：跑在**独立进程** `:guard` 里，所以即使面板进程被杀，守护还活着，能重新拉起。
 *
 * 两种强度（避免和用户抢屏幕）：
 * - **默认**：只在开机后的 120 秒窗口内强制回前台（覆盖更多桌面的启动期抢占）；
 * - **常驻**：用户在面板勾了「常驻」才一直强制。
 *
 * 判断「我们在不在前台」用 ActivityManager.getRunningAppProcesses() 的 importance，
 * 不需要 GET_TASKS 权限（普通应用也有）。
 */
public class PanelService extends Service {

    private static final String TAG = "lx04.guard";
    private static final String CHANNEL_ID = "lx04_guard";
    private static final long TICK_MS = 3000L;
    private static final long BOOT_WINDOW_MS = 120_000L;
    private static final long MIN_GAP_MS = 4000L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private long bootAt = 0;
    private long lastGrab = 0;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            try {
                maybeGrab();
            } catch (Exception e) {
                Log.w(TAG, "tick 异常: " + e);
            }
            handler.postDelayed(this, TICK_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        startForeground(1, buildNotification());
        bootAt = SystemClock.elapsedRealtime();
        handler.postDelayed(tick, 1500);
        Log.i(TAG, "守护服务启动");
    }

    private Notification buildNotification() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL_ID) == null) {
                NotificationChannel ch = new NotificationChannel(
                        CHANNEL_ID, "面板守护", NotificationManager.IMPORTANCE_MIN);
                ch.setShowBadge(false);
                nm.createNotificationChannel(ch);
            }
        }
        Notification.Builder b = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        return b.setContentTitle("LX04 面板守护")
                .setContentText("保持面板在前台")
                .setSmallIcon(android.R.drawable.ic_menu_view)
                .setOngoing(true)
                .build();
    }

    private void maybeGrab() {
        boolean always = QuotaPage.prefs(this).getBoolean(QuotaPage.KEY_ALWAYS_FRONT, true);
        boolean inWindow = SystemClock.elapsedRealtime() - bootAt < BOOT_WINDOW_MS;
        if (!always && !inWindow) {
            return;
        }
        if (isPanelForeground()) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (now - lastGrab < MIN_GAP_MS) {
            return;
        }
        lastGrab = now;
        Log.i(TAG, "面板不在前台，拉起");
        Intent i = new Intent(this, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            startActivity(i);
        } catch (RuntimeException e) {
            Log.e(TAG, "拉起失败: " + e);
        }
    }

    private boolean isPanelForeground() {
        ActivityManager am = (ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (am == null) return false;
        List<ActivityManager.RunningAppProcessInfo> procs = am.getRunningAppProcesses();
        if (procs == null) return false;
        for (ActivityManager.RunningAppProcessInfo p : procs) {
            if (getPackageName().equals(p.processName)) {
                return p.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND;
            }
        }
        return false;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(tick);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** 从 Activity / BootReceiver 启动守护。 */
    public static void ensureRunning(Context ctx) {
        try {
            Intent i = new Intent(ctx, PanelService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ctx.startForegroundService(i);
            } else {
                ctx.startService(i);
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "启动守护失败: " + e);
        }
    }
}
