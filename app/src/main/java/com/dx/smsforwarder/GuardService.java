package com.dx.smsforwarder;

import android.app.ActivityManager;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.SystemClock;

/**
 * 双进程守护（Cactus 机制）：运行在独立 :guard 进程，
 * 每 15 秒检查 ForwardService 是否存活，被杀立即拉活。
 * 两个进程都是前台服务（共享同一个通知 ID，通知栏只显示一条）。
 */
public class GuardService extends Service {

    private static final String CH = "forwarder";
    private final Handler handler = new Handler();

    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            try {
                if (!Prefs.enabled(GuardService.this)) {
                    stopSelf();
                    return;
                }
                if (!serviceRunning(GuardService.this, ForwardService.class)) {
                    startService(new Intent(GuardService.this, ForwardService.class));
                }
            } catch (Exception ignored) { }
            handler.postDelayed(this, 15_000L);
        }
    };

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CH) == null) {
            NotificationChannel ch = new NotificationChannel(CH, "转发状态",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Notification n = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("短信转发运行中")
                .setOngoing(true)
                .build();
        startForeground(1, n);
        handler.removeCallbacks(watch);
        handler.postDelayed(watch, 15_000L);
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(watch);
        // 被杀前用闹钟兜底拉活自己
        try {
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            Intent it = new Intent(this, GuardService.class);
            PendingIntent pi = PendingIntent.getService(this, 2, it,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + 10_000L, pi);
        } catch (Exception ignored) { }
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    static boolean serviceRunning(Context c, Class<?> cls) {
        ActivityManager am = (ActivityManager) c.getSystemService(Context.ACTIVITY_SERVICE);
        for (ActivityManager.RunningServiceInfo s : am.getRunningServices(Integer.MAX_VALUE)) {
            if (s.service.getClassName().equals(cls.getName())) return true;
        }
        return false;
    }
}
