package com.dx.smsforwarder;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.telephony.SmsManager;
import android.telephony.SubscriptionManager;
import android.text.format.DateFormat;

import java.util.ArrayList;
import java.util.Date;

/** 发送器：串行发送 + 回执确认 + 失败退避重试，保证验证码必达 */
public class Sender {
    public static final String ACTION_SENT = "com.dx.smsforwarder.SENT";
    public static final String EXTRA_ID = "id";
    public static final String EXTRA_PART = "part";
    public static final String EXTRA_PARTS = "parts";

    private static volatile boolean busy = false;

    /** 驱动队列：取下一条待发消息发出，回执回来后继续下一条 */
    public static synchronized void kick(Context ctx) {
        if (busy) return;
        Context c = ctx.getApplicationContext();
        Db.Entry e = Db.nextPending(c);
        if (e == null) return;
        busy = true;
        sendOne(c, e);
    }

    private static void sendOne(Context c, Db.Entry e) {
        try {
            SmsManager sm = smsManager();
            if (sm == null) throw new IllegalStateException("no sms manager");
            String text = "[转发] " + e.address + " "
                    + DateFormat.format("MM-dd HH:mm", new Date(e.date)) + "\n" + e.body;
            ArrayList<String> parts = sm.divideMessage(text);
            int n = parts.size();
            Db.markSending(c, e.id, n);

            ArrayList<PendingIntent> sents = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                Intent it = new Intent(ACTION_SENT).setPackage(c.getPackageName());
                it.putExtra(EXTRA_ID, e.id);
                it.putExtra(EXTRA_PART, i);
                it.putExtra(EXTRA_PARTS, n);
                // sentIntent 必须可变（系统要填回执码），Android 12+ 强制要求
                sents.add(PendingIntent.getBroadcast(c,
                        (int) (e.id * 10 + i), it,
                        PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE));
            }
            if (n == 1) {
                sm.sendTextMessage(e.target, null, text, sents.get(0), null);
            } else {
                sm.sendMultipartTextMessage(e.target, null, parts, sents, null);
            }
        } catch (Exception ex) {
            // 无卡/无信号/权限缺失等：记录原因，标记重试并闹钟兜底
            Db.setLastError(c, e.id, "EXC: " + ex.getClass().getSimpleName() + " " + ex.getMessage());
            Db.retry(c, e.id);
            busy = false;
            scheduleRetry(c);
        }
    }

    /** SentReceiver 回调 */
    public static void onSent(Context c, long id, int parts, int part, int result) {
        Context app = c.getApplicationContext();
        if (result == android.app.Activity.RESULT_OK) {
            if (Db.countPartOk(app, id, parts)) {
                Db.markSent(app, id);
                busy = false;
                kick(app); // 发下一条
            }
        } else {
            Db.setLastError(app, id, describeResult(result));
            Db.retry(app, id);
            busy = false;
            scheduleRetry(app);
            kick(app); // 先发队列里能发的
        }
    }

    private static String describeResult(int r) {
        switch (r) {
            case android.telephony.SmsManager.RESULT_ERROR_GENERIC_FAILURE: return "发送失败(generic)";
            case android.telephony.SmsManager.RESULT_ERROR_NO_SERVICE: return "无信号";
            case android.telephony.SmsManager.RESULT_ERROR_RADIO_OFF: return "无线电关闭/无SIM";
            case android.telephony.SmsManager.RESULT_ERROR_NULL_PDU: return "PDU为空";
            case android.telephony.SmsManager.RESULT_ERROR_LIMIT_EXCEEDED: return "超出发送限制";
            case android.telephony.SmsManager.RESULT_ERROR_FDN_CHECK_FAILURE: return "FDN限制";
            case 8: return "运营商拒发(短号/费用)";
            default: return "错误码 " + r;
        }
    }

    /** 闹钟兜底：即使回执丢失/进程休眠，也保证重试发生 */
    public static void scheduleRetry(Context c) {
        try {
            AlarmManager am = (AlarmManager) c.getSystemService(Context.ALARM_SERVICE);
            Intent it = new Intent(c, RetryReceiver.class).setAction("com.dx.smsforwarder.KICK");
            PendingIntent pi = PendingIntent.getBroadcast(c, 0, it,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    android.os.SystemClock.elapsedRealtime() + 120_000L, pi);
        } catch (Exception ignored) { }
    }

    @SuppressWarnings({"deprecation"})
    private static SmsManager smsManager() {
        SmsManager base = SmsManager.getDefault();
        int subId = SmsManager.getDefaultSmsSubscriptionId();
        if (subId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            return base.getSmsManagerForSubscriptionId(subId);
        }
        return base;
    }

    /** App 内测试发送 */
    public static long sendTest(Context c, String target) {
        long id = Db.enqueue(c, "SELF-TEST", "短信转发测试消息 " + DateFormat.format("MM-dd HH:mm", new Date()), System.currentTimeMillis(), target);
        if (id >= 0) kick(c);
        return id;
    }
}
