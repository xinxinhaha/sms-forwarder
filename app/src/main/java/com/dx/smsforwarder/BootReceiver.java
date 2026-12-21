package com.dx.smsforwarder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机自启 + 重启后补发队列 */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String a = intent.getAction();
        if (a == null) return;
        if (a.equals(Intent.ACTION_BOOT_COMPLETED)
                || a.equals("android.intent.action.QUICKBOOT_POWERON")) {
            if (Prefs.enabled(context)) {
                try {
                    context.startForegroundService(new Intent(context, ForwardService.class));
                } catch (Exception ignored) { }
                Sender.kick(context); // 重启前的未发消息立即补发
            }
        }
    }
}
