package com.dx.smsforwarder;

import android.content.Context;
import android.database.ContentObserver;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 第二道保险：监听系统短信库。
 * 即使广播被 OEM 系统吞掉或时序异常，只要短信进了收件箱就能捞到，保证验证码不漏。
 */
public class SmsObserver extends ContentObserver {

    private static final Uri INBOX = Uri.parse("content://sms/inbox");
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor();
    private final Context ctx;

    public SmsObserver(Context c) {
        super(new Handler(Looper.getMainLooper()));
        ctx = c.getApplicationContext();
    }

    /** 初始化水位：首次启动只记录当前时间，不转发历史短信 */
    public void initIfNeeded() {
        if (Prefs.lastSeen(ctx) == 0) {
            Prefs.setLastSeen(ctx, System.currentTimeMillis());
        }
    }

    @Override
    public void onChange(boolean selfChange) { scan(); }

    @Override
    public void onChange(boolean selfChange, Uri uri) { scan(); }

    private void scan() {
        if (!Prefs.enabled(ctx)) return;
        POOL.execute(() -> {
            long last = Prefs.lastSeen(ctx);
            if (last == 0) { initIfNeeded(); return; }
            Cursor cur = null;
            try {
                cur = ctx.getContentResolver().query(INBOX,
                        new String[]{"_id", "address", "body", "date"},
                        "date>?", new String[]{String.valueOf(last)}, "date ASC");
                long max = last;
                while (cur != null && cur.moveToNext()) {
                    String addr = cur.getString(1);
                    String body = cur.getString(2);
                    long date = cur.getLong(3);
                    if (date > max) max = date;
                    SmsReceiver.dispatch(ctx, addr, body == null ? "" : body, date);
                }
                if (max > last) Prefs.setLastSeen(ctx, max);
            } catch (Exception ignored) {
            } finally {
                if (cur != null) cur.close();
            }
        });
    }
}
