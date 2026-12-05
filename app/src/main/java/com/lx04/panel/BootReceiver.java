package com.lx04.panel;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

/**
 * 开机拉起面板。
 *
 * 实测时序：BOOT_COMPLETED 之后，更多桌面还要十几秒才画完首屏，
 * 期间它会自己弹一次前台，把当时在前台的活动挤掉。
 *
 * 策略：排一串延迟闹钟（5s / 12s / 22s / 34s），每个都把面板拉到前台 ——
 * 被挤掉就再拉一次，已经在前面就无副作用（同 Intent + CLEAR_TOP）。
 *
 * 为什么用 AlarmManager 而不是 Thread.sleep：onReceive 返回后进程没有组件会被
 * 系统当空进程回收（logcat: "Killing ... empty #1"），sleep 线程跟着一起死。
 * PendingIntent 由系统托管，进程死了照样能触发。
 */
public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "lx04.boot";
    private static final long[] DELAYS_MS = {5_000L, 12_000L, 22_000L, 34_000L};

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            Log.e(TAG, "拿不到 AlarmManager");
            return;
        }
        long now = SystemClock.elapsedRealtime();
        for (int i = 0; i < DELAYS_MS.length; i++) {
            Intent launch = new Intent(ctx, MainActivity.class);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            // 每个闹钟用不同 requestCode，否则会互相覆盖，只剩最后一个
            PendingIntent pi = PendingIntent.getActivity(ctx, 100 + i, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT);
            long at = now + DELAYS_MS[i];
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
                } else {
                    am.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
                }
            } catch (SecurityException e) {
                // 没有精确闹钟权限时退化成不精确闹钟，晚几秒也能接受
                am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            }
        }
        Log.i(TAG, "已排 " + DELAYS_MS.length + " 个启动闹钟");
    }
}
