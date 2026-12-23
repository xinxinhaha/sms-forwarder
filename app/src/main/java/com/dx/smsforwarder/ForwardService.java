package com.dx.smsforwarder;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.IBinder;
import android.os.PowerManager;
import android.support.v4.media.MediaMetadataCompat;
import android.support.v4.media.session.MediaSessionCompat;
import android.support.v4.media.session.PlaybackStateCompat;

import androidx.core.app.NotificationCompat;
import androidx.media.app.NotificationCompat.MediaStyle;

/** 前台服务：常驻保活 + 无声音乐 + 注册 ContentObserver + 周期性恢复卡死消息 */
public class ForwardService extends Service {

    private static final String CH = "forwarder";
    private SmsObserver observer;
    private MediaSessionCompat session;
    private MediaPlayer player;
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
        startForeground(1, buildMediaNotification());

        if (observer == null) {
            observer = new SmsObserver(this);
            observer.initIfNeeded();
            try {
                getContentResolver().registerContentObserver(
                        Uri.parse("content://sms/inbox"), true, observer);
            } catch (SecurityException ignored) { }
        }
        Sender.kick(this);
        startSilentMusic();
        startService(new Intent(this, GuardService.class));
        handler.removeCallbacks(periodic);
        handler.postDelayed(periodic, 60_000L);

        if (!Prefs.enabled(this)) stopSelf();
        return START_STICKY;
    }

    /**
     * 媒体样式通知：伪装成音乐播放器「正在播放」。
     * 系统对 MediaSession STATE_PLAYING 的应用不套用后台冻结/电池优化，
     * 锁屏界面显示播放条样式，点「停止」可真正停掉转发。
     */
    private Notification buildMediaNotification() {
        if (session == null) {
            session = new MediaSessionCompat(this, "SmsForwarder");
            session.setActive(true);
            // 播放状态：正在播放 —— 保活的关键伪装
            session.setPlaybackState(new PlaybackStateCompat.Builder()
                    .setActions(PlaybackStateCompat.ACTION_STOP)
                    .setState(PlaybackStateCompat.STATE_PLAYING, 0, 1f)
                    .build());
            session.setMetadata(new MediaMetadataCompat.Builder()
                    .putString(MediaMetadataCompat.METADATA_KEY_TITLE, "短信转发运行中")
                    .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "全量转发已开启 · 验证码必达")
                    .build());
        }

        // 通知上的「停止」按钮 → StopReceiver
        Intent stopIt = new Intent(this, StopReceiver.class).setAction("com.dx.smsforwarder.STOP");
        PendingIntent stopPi = PendingIntent.getBroadcast(this, 1, stopIt,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new NotificationCompat.Builder(this, CH)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle("短信转发运行中")
                .setContentText("验证码等全部短信将自动转发")
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(PendingIntent.getActivity(this, 0,
                        new Intent(this, MainActivity.class),
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE))
                .addAction(R.drawable.ic_stat, "停止转发", stopPi)
                .setStyle(new MediaStyle()
                        .setMediaSession(session.getSessionToken())
                        .setShowActionsInCompactView(0))
                .build();
    }

    /**
     * 无声音乐循环（Cactus 机制）： MediaPlayer 持续播放 1 秒静音音频，
     * 进程从「前台服务级」提升到「可感知级」(oom_adj≈2)，
     * 搭配 MediaSession 播放态，系统省电策略不会冻结本进程。
     */
    private void startSilentMusic() {
        try {
            if (player == null) {
                player = MediaPlayer.create(this, R.raw.silence);
                if (player == null) return;
                player.setLooping(true);
                player.setWakeMode(this, PowerManager.PARTIAL_WAKE_LOCK);
                player.start();
            } else if (!player.isPlaying()) {
                player.start();
            }
        } catch (Exception ignored) { }
    }

    @Override
    public void onDestroy() {
        if (observer != null) {
            try { getContentResolver().unregisterContentObserver(observer); } catch (Exception ignored) { }
        }
        if (player != null) {
            try { player.stop(); player.release(); } catch (Exception ignored) { }
            player = null;
        }
        if (session != null) {
            try { session.setActive(false); session.release(); } catch (Exception ignored) { }
            session = null;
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
