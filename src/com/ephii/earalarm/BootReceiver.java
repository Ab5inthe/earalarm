package com.ephii.earalarm;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** 开机完成：把所有启用中的闹钟重新排上（系统重启会清空 AlarmManager） */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context ctx, Intent intent) {
        String act = intent != null ? intent.getAction() : null;
        if (Intent.ACTION_BOOT_COMPLETED.equals(act)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(act)
                || Intent.ACTION_TIME_CHANGED.equals(act)
                || Intent.ACTION_TIMEZONE_CHANGED.equals(act)) {
            AlarmUtil.rescheduleAll(ctx);
        }
    }
}
