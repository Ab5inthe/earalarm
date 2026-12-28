package com.ephii.earalarm;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;

/** 闹钟列表持久化（SharedPreferences + JSON 数组，条目少够用） */
public class AlarmStore {
    private static final String SP = "earalarm";
    private static final String KEY = "alarms";

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    public static JSONArray list(Context c) {
        try { return new JSONArray(sp(c).getString(KEY, "[]")); }
        catch (Exception e) { return new JSONArray(); }
    }

    private static void saveList(Context c, JSONArray arr) {
        sp(c).edit().putString(KEY, arr.toString()).commit();
    }

    public static JSONObject get(Context c, long id) {
        JSONArray arr = list(c);
        for (int i = 0; i < arr.length(); i++) {
            JSONObject a = arr.optJSONObject(i);
            if (a != null && a.optLong("id") == id) return a;
        }
        return null;
    }

    /** 按 id 覆盖或追加 */
    public static void upsert(Context c, JSONObject alarm) {
        JSONArray arr = list(c);
        JSONArray out = new JSONArray();
        long id = alarm.optLong("id");
        boolean replaced = false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject a = arr.optJSONObject(i);
            if (a == null || a.optLong("id") == id) {
                if (!replaced) { out.put(alarm); replaced = true; }
            } else out.put(a);
        }
        if (!replaced) out.put(alarm);
        saveList(c, out);
    }

    public static void remove(Context c, long id) {
        JSONArray arr = list(c);
        JSONArray out = new JSONArray();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject a = arr.optJSONObject(i);
            if (a != null && a.optLong("id") != id) out.put(a);
        }
        saveList(c, out);
    }

    public static void setEnabled(Context c, long id, boolean en) {
        JSONObject a = get(c, id);
        if (a == null) return;
        try { a.put("enabled", en); upsert(c, a); } catch (Exception ignored) {}
    }

    public static void setSnoozeCount(Context c, long id, int n) {
        JSONObject a = get(c, id);
        if (a == null) return;
        try { a.put("snoozeCount", n); upsert(c, a); } catch (Exception ignored) {}
    }
}
