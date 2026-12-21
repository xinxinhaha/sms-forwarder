package com.dx.smsforwarder;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;

/** 前台服务：常驻保活 + 注册 ContentObserver + 周期性恢复卡死消息 */
public class ForwardService extends Service {

    private static final String CH = "forwarder";
    private SmsObserver observer;
    private final Handler handler = new Handler();

    private final Runnable periodic = new Runnable() {
        @Override
        public void run() {
            try {
                Db.recoverStale(ForwardService.this);
                Sender.kick(ForwardService.this);
            } catch (Exception ignored) { }
            handler.postDelayed(this, 60_000L);
        }
    };

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        createChannel();
        Notification n = new Notification.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("短信转发运行中")
                .setContentText("验证码等全部短信将自动转发")
                .setOngoing(true)
                .build();
        startForeground(1, n);

        if (observer == null) {
            observer = new SmsObserver(this);
            observer.initIfNeeded();
            try {
                getContentResolver().registerContentObserver(
                        Uri.parse("content://sms/inbox"), true, observer);
            } catch (SecurityException ignored) { }
        }
        Sender.kick(this);
        handler.removeCallbacks(periodic);
        handler.postDelayed(periodic, 60_000L);

        if (!Prefs.enabled(this)) stopSelf();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        if (observer != null) {
            try { getContentResolver().unregisterContentObserver(observer); } catch (Exception ignored) { }
        }
        handler.removeCallbacks(periodic);
        super.onDestroy();
    }

    private void createChannel() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm.getNotificationChannel(CH) == null) {
            NotificationChannel ch = new NotificationChannel(CH, "转发状态",
                    NotificationManager.IMPORTANCE_LOW);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
    }
}
