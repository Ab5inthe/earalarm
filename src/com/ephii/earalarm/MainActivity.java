package com.ephii.earalarm;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;
import java.util.Calendar;
import java.util.Locale;

/** 闹钟列表 + 设置 + 保活引导 */
public class MainActivity extends Activity {
    private static final String SP = "earalarm_settings";
    private LinearLayout list;
    private TextView emptyHint, keepaliveCard;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        list = findViewById(R.id.alarm_list);
        emptyHint = findViewById(R.id.empty_hint);
        keepaliveCard = findViewById(R.id.keepalive_card);
        keepaliveCard.setOnClickListener(v -> fixKeepalive());
        findViewById(R.id.btn_add).setOnClickListener(v ->
                startActivity(new Intent(this, EditAlarmActivity.class).putExtra("id", -1L)));
        findViewById(R.id.btn_settings).setOnClickListener(v -> showSettings());
        View testBtn = findViewById(R.id.btn_test);
        if (testBtn != null) testBtn.setOnClickListener(v -> triggerTestRing());
        askRuntimePermissions();
    }

    private void triggerTestRing() {
        Intent svc = new Intent(this, RingService.class);
        svc.setAction(RingService.ACTION_START);
        svc.putExtra(RingService.EXTRA_ID, -1L);
        startForegroundService(svc);
        Intent ui = new Intent(this, RingActivity.class);
        ui.putExtra(RingService.EXTRA_ID, -1L);
        startActivity(ui);
    }

    @Override
    protected void onResume() {
        super.onResume();
        renderList();
        renderKeepalive();
    }

    // ---------- 列表 ----------

    private void renderList() {
        list.removeAllViews();
        org.json.JSONArray arr = AlarmStore.list(this);
        emptyHint.setVisibility(arr.length() == 0 ? View.VISIBLE : View.GONE);
        LayoutInflater inf = LayoutInflater.from(this);
        for (int i = 0; i < arr.length(); i++) {
            final JSONObject a = arr.optJSONObject(i);
            if (a == null) continue;
            View item = inf.inflate(R.layout.item_alarm, list, false);
            TextView tvTime = item.findViewById(R.id.alarm_time);
            TextView tvRepeat = item.findViewById(R.id.alarm_repeat);
            TextView tvRing = item.findViewById(R.id.alarm_ringtone);
            Switch sw = item.findViewById(R.id.alarm_switch);
            final long id = a.optLong("id");

            tvTime.setText(String.format(Locale.getDefault(), "%02d:%02d",
                    a.optInt("hour"), a.optInt("minute")));
            tvRepeat.setText(repeatText(a.optInt("mask", 0)));
            tvRing.setText(ringText(a.optString("ring", "raw:gentle")));
            sw.setOnCheckedChangeListener(null);
            sw.setChecked(a.optBoolean("enabled", false));
            sw.setOnCheckedChangeListener((CompoundButton b, boolean en) -> {
                AlarmStore.setEnabled(this, id, en);
                JSONObject fresh = AlarmStore.get(this, id);
                if (fresh != null) {
                    if (en) AlarmUtil.schedule(this, fresh);
                    else AlarmUtil.cancel(this, id);
                }
            });
            item.setOnClickListener(v ->
                    startActivity(new Intent(this, EditAlarmActivity.class).putExtra("id", id)));
            item.setOnLongClickListener(v -> {
                new AlertDialog.Builder(this)
                        .setTitle("删除这个闹钟？")
                        .setPositiveButton("删除", (DialogInterface d, int w) -> {
                            AlarmStore.remove(this, id);
                            AlarmUtil.cancel(this, id);
                            renderList();
                        })
                        .setNegativeButton("取消", null).show();
                return true;
            });
            list.addView(item);
        }
    }

    private String repeatText(int mask) {
        if (mask == 0) return "只响一次";
        if (mask == 0x7F) return "每天";
        if (mask == 0x3E) return "工作日（一~五）";
        String[] names = {"一", "二", "三", "四", "五", "六", "日"};
        StringBuilder sb = new StringBuilder();
        for (int b = 0; b < 7; b++) if ((mask & (1 << b)) != 0) sb.append(names[b]).append(" ");
        return "每周 " + sb.toString().trim();
    }

    private String ringText(String ring) {
        if (ring.startsWith("uri:")) return "本地音乐";
        String n = ring.startsWith("raw:") ? ring.substring(4) : ring;
        switch (n) {
            case "gentle": return "轻柔琶音";
            case "alarm": return "硬核警报";
            case "beep": return "急促哔哔";
            case "chime": return "风铃";
            default: return n;
        }
    }

    // ---------- 保活 ----------

    private void renderKeepalive() {
        String tip = keepaliveProblem();
        keepaliveCard.setVisibility(tip == null ? View.GONE : View.VISIBLE);
        if (tip != null) keepaliveCard.setText(tip);
    }

    /** 返回第一个没给够的保活条件，全好了返回 null */
    private String keepaliveProblem() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (!pm.isIgnoringBatteryOptimizations(getPackageName()))
            return getString(R.string.battery_bad);
        if (Build.VERSION.SDK_INT >= 31) {
            AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
            if (!am.canScheduleExactAlarms())
                return "精确闹钟权限被限制，闹钟可能不准时！点此去授权";
        }
        if (Build.VERSION.SDK_INT >= 34) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && !nm.canUseFullScreenIntent())
                return "全屏响铃权限未开启，锁屏时可能无法弹出关闭界面！点此去授权";
        }
        return null;
    }

    private void fixKeepalive() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (!pm.isIgnoringBatteryOptimizations(getPackageName())) {
            try {
                @SuppressWarnings("BatteryOptimizations")
                Intent i = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            } catch (Exception ignored) {}
        }
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
                if (!am.canScheduleExactAlarms()) {
                    startActivity(new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + getPackageName())));
                    return;
                }
            } catch (Exception ignored) {}
        }
        if (Build.VERSION.SDK_INT >= 34) {
            try {
                NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null && !nm.canUseFullScreenIntent()) {
                    startActivity(new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                            Uri.parse("package:" + getPackageName())));
                    return;
                }
            } catch (Exception ignored) {}
        }
    }

    private void askRuntimePermissions() {
        boolean first = !getSharedPreferences(SP, MODE_PRIVATE).getBoolean("perm_asked", false);
        getSharedPreferences(SP, MODE_PRIVATE).edit().putBoolean("perm_asked", true).apply();
        java.util.ArrayList<String> perms = new java.util.ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33 &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (Build.VERSION.SDK_INT >= 31 &&
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (!perms.isEmpty()) {
            requestPermissions(perms.toArray(new String[0]), 1);
        }
        if (first) {
            Toast.makeText(this, getString(R.string.vivo_hint), Toast.LENGTH_LONG).show();
        }
    }

    // ---------- 设置对话框 ----------

    private void showSettings() {
        View v = LayoutInflater.from(this).inflate(R.layout.settings_dialog, null);
        final EditText fade = v.findViewById(R.id.fade_seconds);
        final EditText volPct = v.findViewById(R.id.media_vol_pct);
        final EditText snoozeMax = v.findViewById(R.id.snooze_max);
        final EditText snoozeGap = v.findViewById(R.id.snooze_gap);
        final EditText strength = v.findViewById(R.id.challenge_strength);

        int routeId;
        switch (AppSettings.route(this)) {
            case "bt": routeId = R.id.route_bt_only; break;
            case "spk": routeId = R.id.route_spk_only; break;
            default: routeId = R.id.route_both;
        }
        ((android.widget.RadioButton) v.findViewById(routeId)).setChecked(true);
        fade.setText(String.valueOf(AppSettings.fadeSeconds(this)));
        if (volPct != null) volPct.setText(String.valueOf(AppSettings.mediaVolPercent(this)));
        snoozeMax.setText(String.valueOf(AppSettings.snoozeMax(this)));
        snoozeGap.setText(String.valueOf(AppSettings.snoozeGapMin(this)));
        strength.setText(String.valueOf(AppSettings.strength(this)));

        int chId;
        switch (AppSettings.challenge(this)) {
            case "dots": chId = R.id.ch_dots; break;
            case "hold": chId = R.id.ch_hold; break;
            default: chId = R.id.ch_whack;
        }
        ((android.widget.RadioButton) v.findViewById(chId)).setChecked(true);

        new AlertDialog.Builder(this)
                .setTitle("设置")
                .setView(v)
                .setPositiveButton("保存", (DialogInterface d, int w) -> {
                    String route = ((android.widget.RadioButton) v.findViewById(R.id.route_both)).isChecked() ? "both"
                            : ((android.widget.RadioButton) v.findViewById(R.id.route_bt_only)).isChecked() ? "bt"
                            : "spk";
                    AppSettings.setRoute(this, route);
                    AppSettings.setFadeSeconds(this, parseInt(fade, 15, 1, 120));
                    if (volPct != null) AppSettings.setMediaVolPercent(this, parseInt(volPct, 70, 20, 100));
                    AppSettings.setSnoozeMax(this, parseInt(snoozeMax, 3, 0, 99));
                    AppSettings.setSnoozeGapMin(this, parseInt(snoozeGap, 5, 1, 60));
                    String ch = ((android.widget.RadioButton) v.findViewById(R.id.ch_dots)).isChecked() ? "dots"
                            : ((android.widget.RadioButton) v.findViewById(R.id.ch_hold)).isChecked() ? "hold"
                            : "whack";
                    AppSettings.setChallenge(this, ch);
                    AppSettings.setStrength(this, parseInt(strength, 5, 1, 30));
                    Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private static int parseInt(EditText et, int def, int min, int max) {
        try {
            int n = Integer.parseInt(et.getText().toString().trim());
            return Math.max(min, Math.min(max, n));
        } catch (Exception e) {
            return def;
        }
    }
}
