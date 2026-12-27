package com.ephii.earalarm;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.TimePicker;

import android.widget.Toast;
import android.widget.ToggleButton;
import org.json.JSONObject;

/** 新建/编辑单个闹钟：时间 + 星期 + 铃声 */
public class EditAlarmActivity extends Activity {
    private long alarmId = -1;
    private String ring = "raw:gentle";
    private TextView ringName;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_edit);
        alarmId = getIntent().getLongExtra("id", -1);
        ringName = findViewById(R.id.ringtone_name);

        TimePicker tp = findViewById(R.id.time_picker);
        tp.setIs24HourView(true);

        final ToggleButton[] days = {
                findViewById(R.id.d1), findViewById(R.id.d2), findViewById(R.id.d3),
                findViewById(R.id.d4), findViewById(R.id.d5), findViewById(R.id.d6),
                findViewById(R.id.d7)};

        if (alarmId > 0) {
            JSONObject a = AlarmStore.get(this, alarmId);
            if (a != null) {
                tp.setCurrentHour(a.optInt("hour", 7));
                tp.setCurrentMinute(a.optInt("minute", 30));
                int mask = a.optInt("mask", 0);
                for (int b = 0; b < 7; b++) days[b].setChecked((mask & (1 << b)) != 0);
                ring = a.optString("ring", "raw:gentle");
            }
            findViewById(R.id.btn_delete).setVisibility(View.VISIBLE);
        } else {
            tp.setCurrentHour(7);
            tp.setCurrentMinute(30);
            findViewById(R.id.btn_delete).setVisibility(View.GONE);
        }
        updateRingName();

        findViewById(R.id.btn_pick_ringtone).setOnClickListener(v -> showRingPicker());
        findViewById(R.id.btn_save).setOnClickListener(v -> save());
        findViewById(R.id.btn_delete).setOnClickListener(v -> {
            AlarmStore.remove(this, alarmId);
            AlarmUtil.cancel(this, alarmId);
            finish();
        });
    }

    private void updateRingName() {
        if (ring.startsWith("uri:")) ringName.setText("铃声：" + queryName(Uri.parse(ring.substring(4))));
        else {
            String n = ring.startsWith("raw:") ? ring.substring(4) : ring;
            ringName.setText("铃声：" + builtinName(n));
        }
    }

    private String builtinName(String n) {
        switch (n) {
            case "gentle": return "轻柔琶音";
            case "alarm": return "硬核警报";
            case "beep": return "急促哔哔";
            case "chime": return "风铃";
            default: return n;
        }
    }

    private String queryName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) return c.getString(idx);
            }
        } catch (Exception ignored) {}
        return "本地音乐";
    }

    private void showRingPicker() {
        final String[] items = {"轻柔琶音", "硬核警报", "急促哔哔", "风铃", "本地音乐…"};
        new AlertDialog.Builder(this)
                .setTitle("选择铃声")
                .setItems(items, (DialogInterface d, int w) -> {
                    switch (w) {
                        case 0: ring = "raw:gentle"; break;
                        case 1: ring = "raw:alarm"; break;
                        case 2: ring = "raw:beep"; break;
                        case 3: ring = "raw:chime"; break;
                        default:
                            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                            i.addCategory(Intent.CATEGORY_OPENABLE);
                            i.setType("audio/*");
                            try { startActivityForResult(i, 42); } catch (Exception e) {
                                Toast.makeText(this, "没有可用的文件选择器", Toast.LENGTH_SHORT).show();
                            }
                            return;
                    }
                    updateRingName();
                }).show();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 42 && res == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (Exception ignored) {}
            ring = "uri:" + uri.toString();
            updateRingName();
        }
    }

    private void save() {
        TimePicker tp = findViewById(R.id.time_picker);
        final ToggleButton[] days = {
                findViewById(R.id.d1), findViewById(R.id.d2), findViewById(R.id.d3),
                findViewById(R.id.d4), findViewById(R.id.d5), findViewById(R.id.d6),
                findViewById(R.id.d7)};
        int mask = 0;
        for (int b = 0; b < 7; b++) if (days[b].isChecked()) mask |= (1 << b);

        JSONObject a = new JSONObject();
        try {
            a.put("id", alarmId > 0 ? alarmId : System.currentTimeMillis());
            a.put("hour", tp.getCurrentHour());
            a.put("minute", tp.getCurrentMinute());
            a.put("mask", mask);
            a.put("ring", ring);
            a.put("enabled", true);
            a.put("snoozeCount", alarmId > 0 ? AlarmStore.get(this, alarmId) != null
                    ? AlarmStore.get(this, alarmId).optInt("snoozeCount", 0) : 0 : 0);
        } catch (Exception e) {
            Toast.makeText(this, "保存失败", Toast.LENGTH_SHORT).show();
            return;
        }
        if (alarmId > 0) AlarmUtil.cancel(this, alarmId);
        AlarmStore.upsert(this, a);
        AlarmUtil.schedule(this, a);
        Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show();
        finish();
    }
}
