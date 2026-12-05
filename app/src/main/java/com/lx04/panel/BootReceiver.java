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
 * 开机第二个启动。
 *
 * LX04 开机顺序：系统先起 HOME（更多桌面 gkidshow），随后派发 BOOT_COMPLETED。
 * 我们在收到广播后用 AlarmManager 定一个 30 秒后的 PendingIntent，把面板拉到前台，
 * 视觉上就是「桌面先出现，面板随后接管」。
 *
 * 为什么不用 Thread.sleep：onReceive 返回后进程没有组件就会被系统当"空进程"回收
 * （logcat: Killing ... empty #1），sleep 的线程跟着一起死，面板永远起不来。
 * AlarmManager 的 PendingIntent 由系统托管，进程死了照样能触发。
 */
public class BootReceiver extends BroadcastReceiver {

    private static final String TAG = "lx04.boot";
    private static final long DELAY_MS = 30000L;

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (intent == null || !Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) {
            return;
        }
        Log.i(TAG, "BOOT_COMPLETED，安排 " + (DELAY_MS / 1000) + " 秒后启动面板");

        Intent launch = new Intent(ctx, MainActivity.class);
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(ctx, 0, launch,
                PendingIntent.FLAG_UPDATE_CURRENT);

        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            Log.e(TAG, "拿不到 AlarmManager");
            return;
        }
        long at = SystemClock.elapsedRealtime() + DELAY_MS;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            } else {
                am.setExact(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            }
            Log.i(TAG, "定时器已设置");
        } catch (SecurityException e) {
            // 没有精确闹钟权限时退化成不精确闹钟，晚几秒也能接受
            am.set(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi);
            Log.w(TAG, "退化为非精确闹钟: " + e);
        }
    }
}
