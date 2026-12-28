package com.ephii.earalarm;

import android.content.Context;
import android.content.SharedPreferences;

/** 全局设置：路由三挡 / 渐强秒数 / 贪睡上限与间隔 / 关闭挑战方式与强度 */
public class AppSettings {
    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("earalarm_settings", Context.MODE_PRIVATE);
    }

    /** both=双响 bt=只耳机 spk=只扬声器 */
    public static String route(Context c) { return sp(c).getString("route", "both"); }
    public static void setRoute(Context c, String r) { sp(c).edit().putString("route", r).apply(); }

    public static int fadeSeconds(Context c) { return sp(c).getInt("fade", 15); }
    public static void setFadeSeconds(Context c, int s) { sp(c).edit().putInt("fade", s).apply(); }

    /** 耳机媒体通道唤醒音量上限（20~100%，默认 70%） */
    public static int mediaVolPercent(Context c) { return sp(c).getInt("mediaVolPct", 70); }
    public static void setMediaVolPercent(Context c, int p) { sp(c).edit().putInt("mediaVolPct", p).apply(); }

    /** 0 = 不限次数 */
    public static int snoozeMax(Context c) { return sp(c).getInt("snoozeMax", 3); }
    public static void setSnoozeMax(Context c, int n) { sp(c).edit().putInt("snoozeMax", n).apply(); }

    public static int snoozeGapMin(Context c) { return sp(c).getInt("snoozeGap", 5); }
    public static void setSnoozeGapMin(Context c, int n) { sp(c).edit().putInt("snoozeGap", n).apply(); }

    /** whack=打地鼠 dots=点亮圆点 hold=长按 */
    public static String challenge(Context c) { return sp(c).getString("challenge", "whack"); }
    public static void setChallenge(Context c, String s) { sp(c).edit().putString("challenge", s).apply(); }

    /** 地鼠/圆点=次数，长按=秒数 */
    public static int strength(Context c) { return sp(c).getInt("strength", 5); }
    public static void setStrength(Context c, int n) { sp(c).edit().putInt("strength", n).apply(); }
}
