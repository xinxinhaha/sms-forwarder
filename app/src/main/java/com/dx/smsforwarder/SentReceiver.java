package com.dx.smsforwarder;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 系统发送回执：成功计数 / 失败退避重试 */
public class SentReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        long id = intent.getLongExtra(Sender.EXTRA_ID, -1);
        if (id < 0) return;
        int part = intent.getIntExtra(Sender.EXTRA_PART, 0);
        int parts = intent.getIntExtra(Sender.EXTRA_PARTS, 1);
        Sender.onSent(context, id, parts, part, getResultCode());
    }
}
