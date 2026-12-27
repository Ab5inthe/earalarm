package com.ephii.earalarm;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import org.json.JSONObject;

/** 闹钟触发入口：排下一次 + 拉起响铃前台服务；兼处理「取消贪睡」按钮 */
public class AlarmReceiver extends BroadcastReceiver {
    public static final String ACTION_CANCEL_SNOOZE = "com.ephii.earalarm.CANCEL_SNOOZE";

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (ACTION_CANCEL_SNOOZE.equals(intent.getAction())) {
            long cid = intent.getLongExtra("id", -1);
            AlarmUtil.cancelSnooze(ctx, cid);
            android.app.NotificationManager nm =
                    (android.app.NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
            nm.cancel(RingService.NID_SNOOZE);
            return;
        }
        long id = intent.getLongExtra("id", -1);
        boolean isSnooze = intent.getBooleanExtra("snooze", false);
        android.util.Log.i("earalarm", "闹钟触发: id=" + id + " 贪睡触发=" + isSnooze);
        JSONObject a = AlarmStore.get(ctx, id);
        if (a == null) return;

        // 正常触发（非贪睡）：有星期掩码排下一场，全不选（mask=0）是一次性闹钟、响完即关；贪睡计数清零
        if (!isSnooze) {
            int mask = a.optInt("mask", 0);
            if (mask != 0) {
                AlarmUtil.schedule(ctx, a);
            } else {
                a.remove("enabled"); try { a.put("enabled", false); } catch (Exception ignored) {}
                AlarmStore.upsert(ctx, a);
            }
            try { a.put("snoozeCount", 0); } catch (Exception ignored) {}
            AlarmStore.upsert(ctx, a);
        }

        Intent svc = new Intent(ctx, RingService.class);
        svc.setAction(RingService.ACTION_START);
        svc.putExtra("id", id);
        if (isSnooze) svc.putExtra("snooze", true);
        ctx.startForegroundService(svc);
    }
}
