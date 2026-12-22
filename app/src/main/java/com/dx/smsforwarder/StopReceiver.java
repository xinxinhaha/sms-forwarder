package com.dx.smsforwarder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 通知栏「停止转发」按钮：关闭开关 + 停服务（与 App 内清除进程等效） */
public class StopReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context c, Intent intent) {
        Prefs.setEnabled(c, false);
        c.stopService(new Intent(c, ForwardService.class));
    }
}
