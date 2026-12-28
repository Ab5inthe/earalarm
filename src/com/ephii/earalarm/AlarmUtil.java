package com.ephii.earalarm;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import org.json.JSONObject;
import java.util.Calendar;

/** 排程/取消/下次触发时间计算 */
public class AlarmUtil {
    /** 贪睡的 requestCode 偏移，避免与正常闹钟撞 id */
    public static final int SNOOZE_OFFSET = 1000000;

    /** mask bit0=周一 ... bit6=周日；mask=0 表示每天 */
    static int bitFor(int calendarDow) { // Calendar.DAY_OF_WEEK: SUN=1..SAT=7
        return 1 << ((calendarDow + 5) % 7);
    }

    /** 计算下一次触发时间（严格在未来），找不到返回 -1 */
    public static long nextTrigger(int hour, int minute, int mask) {
        Calendar base = Calendar.getInstance();
        base.set(Calendar.SECOND, 0);
        base.set(Calendar.MILLISECOND, 0);
        for (int day = 0; day < 8; day++) {
            Calendar t = (Calendar) base.clone();
            t.add(Calendar.DAY_OF_YEAR, day);
            t.set(Calendar.HOUR_OF_DAY, hour);
            t.set(Calendar.MINUTE, minute);
            if (t.getTimeInMillis() <= System.currentTimeMillis()) continue;
            if (mask == 0 || (mask & bitFor(t.get(Calendar.DAY_OF_WEEK))) != 0) {
                return t.getTimeInMillis();
            }
        }
        return -1;
    }

    static PendingIntent pi(Context ctx, long id, boolean snooze) {
        Intent i = new Intent(ctx, AlarmReceiver.class);
        i.setData(android.net.Uri.parse("earalarm://" + (snooze ? "snooze/" : "alarm/") + id));
        i.putExtra("id", id);
        if (snooze) i.putExtra("snooze", true);
        int code = (int) (id & 0x7fffffff) ^ (snooze ? 0x10000000 : 0);
        return PendingIntent.getBroadcast(ctx, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    /** 排一个闹钟（按其小时/分钟/星期掩码取下一次） */
    public static void schedule(Context ctx, JSONObject a) {
        long id = a.optLong("id");
        long at = nextTrigger(a.optInt("hour"), a.optInt("minute"), a.optInt("mask", 0));
        if (at <= 0) return;
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        PendingIntent p = pi(ctx, id, false);
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
        } catch (SecurityException e) {
            // 无精确闹钟权限时降级为窗口闹钟（慢一点但不至于完全失效）
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
        }
    }

    /** 贪睡：从现在起 + gap 分钟响一次（mask 不参与） */
    public static void scheduleSnooze(Context ctx, long id, int gapMin) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        long at = System.currentTimeMillis() + gapMin * 60_000L;
        PendingIntent p = pi(ctx, id, true);
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
        } catch (SecurityException e) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, p);
        }
    }

    public static void cancel(Context ctx, long id) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        am.cancel(pi(ctx, id, false));
        am.cancel(pi(ctx, id, true));
    }

    /** 只撤销贪睡排程，不动正常闹钟 */
    public static void cancelSnooze(Context ctx, long id) {
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        am.cancel(pi(ctx, id, true));
    }

    /** 开机/重排全部启用的闹钟 */
    public static void rescheduleAll(Context ctx) {
        org.json.JSONArray arr = AlarmStore.list(ctx);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject a = arr.optJSONObject(i);
            if (a != null && a.optBoolean("enabled")) schedule(ctx, a);
        }
    }
}
