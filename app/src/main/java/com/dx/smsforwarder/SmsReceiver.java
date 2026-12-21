package com.dx.smsforwarder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.provider.Telephony;
import android.telephony.SmsMessage;

/**
 * 第一道保险：系统短信有序广播，优先级 999（最高档）。
 * 只要收到即入队转发，绝不 abort —— 不影响短信进入系统收件箱。
 */
public class SmsReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!Prefs.enabled(context)) return;
        String action = intent.getAction();
        if (action == null) return;
        if (!action.equals("android.provider.Telephony.SMS_RECEIVED")
                && !action.equals("android.provider.Telephony.SMS_DELIVER")) return;

        SmsMessage[] msgs = Telephony.Sms.Intents.getMessagesFromIntent(intent);
        if (msgs == null || msgs.length == 0) return;
        StringBuilder body = new StringBuilder();
        String addr = null;
        long date = 0;
        for (SmsMessage m : msgs) {
            if (m == null) continue;
            if (addr == null) {
                addr = m.getDisplayOriginatingAddress();
                date = m.getTimestampMillis();
            }
            String b = m.getDisplayMessageBody();
            if (b != null) body.append(b);
        }
        if (addr == null) return;
        dispatch(context, addr, body.toString(), date);
        // 同步扫描水位，防止 ContentObserver 对同一条短信重复入队
        if (date > Prefs.lastSeen(context)) Prefs.setLastSeen(context, date);
    }

    /** 广播与 ContentObserver 共用的转发入口 */
    public static void dispatch(Context c, String address, String body, long date) {
        if (!Prefs.enabled(c)) return;
        String[] targets = Prefs.targetList(c);
        boolean enqueued = false;
        for (String t : targets) {
            long id = Db.enqueue(c, address, body, date, t);
            if (id >= 0) enqueued = true;
        }
        if (enqueued) Sender.kick(c);
    }
}
