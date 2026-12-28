package com.ephii.earalarm;

import android.app.Activity;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewParent;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.Random;

/** 全屏响铃界面：大时钟 + 关闭挑战（打地鼠/点亮圆点/长按）+ 贪睡 */
public class RingActivity extends Activity {
    private long alarmId = -1;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Random random = new Random();
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("HH:mm", Locale.getDefault());
    private final SimpleDateFormat dateFmt = new SimpleDateFormat("M月d日 EEEE", Locale.getDefault());
    private TextView hint;

    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            Date now = new Date();
            TextView t = findViewById(R.id.ring_time);
            TextView d = findViewById(R.id.ring_date);
            if (t != null) t.setText(timeFmt.format(now));
            if (d != null) d.setText(dateFmt.format(now));
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setShowWhenLocked(true);
        setTurnScreenOn(true);
        try {
            KeyguardManager km = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            km.requestDismissKeyguard(this, null);
        } catch (Exception ignored) {}
        setContentView(R.layout.activity_ring);
        hint = findViewById(R.id.challenge_hint);
        alarmId = getIntent().getLongExtra(RingService.EXTRA_ID, -1);
        buildChallenge();
        setupSnooze();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        long newId = intent.getLongExtra(RingService.EXTRA_ID, -1);
        // singleTask 复用旧界面时刷新为新闹钟的数据（否则贪睡/关闭会作用到上一场）
        if (newId > 0 && newId != alarmId) {
            alarmId = newId;
            buildChallenge();
            setupSnooze();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        clockTick.run();
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(clockTick);
    }

    @Override
    public void onBackPressed() {
        // 响铃界面不许退出；关闭必须完成挑战
    }

    private void setupSnooze() {
        Button snooze = findViewById(R.id.btn_snooze);
        int max = AppSettings.snoozeMax(this);
        int used = 0;
        if (alarmId > 0) {
            JSONObject a = AlarmStore.get(this, alarmId);
            if (a != null) used = a.optInt("snoozeCount", 0);
        }
        if (alarmId <= 0) {
            snooze.setText("测试模式（完成上方挑战关闭）");
            snooze.setEnabled(false);
            snooze.setAlpha(0.55f);
        } else if (max > 0 && used >= max) {
            snooze.setText(getString(R.string.snooze));
            snooze.setEnabled(false);
            snooze.setAlpha(0.4f);
        } else {
            snooze.setText(getString(R.string.snooze));
            snooze.setEnabled(true);
            snooze.setAlpha(1.0f);
        }
        snooze.setOnClickListener(v -> {
            if (alarmId <= 0) return;
            Intent i = new Intent(this, RingService.class);
            i.setAction(RingService.ACTION_SNOOZE);
            i.putExtra(RingService.EXTRA_ID, alarmId);
            startService(i);
            finish();
        });
    }

    private void dismiss() {
        Intent i = new Intent(this, RingService.class);
        i.setAction(RingService.ACTION_STOP);
        startService(i);
        finish();
    }

    /** 按设置里的挑战方式生成关闭挑战 */
    private void buildChallenge() {
        FrameLayout area = findViewById(R.id.challenge_area);
        area.removeAllViews();
        String mode = AppSettings.challenge(this);
        int strength = Math.max(1, AppSettings.strength(this));
        switch (mode) {
            case "dots": buildDots(area, strength); break;
            case "hold": buildHold(area, strength); break;
            default: buildWhack(area, strength); break;
        }
    }

    private void buildWhack(final FrameLayout area, final int times) {
        hint.setText(getString(R.string.challenge_hint) + "（" + times + " 次）");
        final Button btn = new Button(this);
        btn.setText("点我 0/" + times);
        btn.setTextSize(18);
        btn.setTextColor(Color.WHITE);
        btn.setAllCaps(false);
        btn.setPadding(48, 28, 48, 28);
        btn.setBackgroundResource(R.drawable.bg_ring_challenge_btn);
        final int[] hit = {0};
        btn.setOnClickListener(v -> {
            hit[0]++;
            if (hit[0] >= times) { dismiss(); return; }
            btn.setText("点我 " + hit[0] + "/" + times);
            placeRandom(area, btn);
        });
        area.addView(btn);
        area.post(() -> placeRandom(area, btn));
    }

    private void buildDots(final FrameLayout area, final int times) {
        hint.setText(getString(R.string.dots_hint) + "（" + times + " 个）");
        final int[] left = {times};
        for (int i = 0; i < times; i++) {
            View dot = new View(this);
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            gd.setColor(0xff4fd1b5);
            int size = (int) (56 * getResources().getDisplayMetrics().density);
            dot.setBackground(gd);
            area.addView(dot, new FrameLayout.LayoutParams(size, size));
            dot.setOnClickListener(v -> {
                v.setVisibility(View.GONE);
                left[0]--;
                if (left[0] <= 0) dismiss();
            });
            area.post(() -> placeRandom(area, dot));
        }
    }

    private void buildHold(final FrameLayout area, final int seconds) {
        hint.setText("按住按钮 " + seconds + " 秒即可关闭");
        final Button btn = new Button(this);
        btn.setTextSize(18);
        btn.setTextColor(Color.WHITE);
        btn.setAllCaps(false);
        btn.setPadding(48, 28, 48, 28);
        btn.setBackgroundResource(R.drawable.bg_ring_challenge_btn);
        final long[] downAt = {0};
        btn.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_DOWN) {
                downAt[0] = System.currentTimeMillis();
                return true;
            } else if (ev.getAction() == MotionEvent.ACTION_UP
                    || ev.getAction() == MotionEvent.ACTION_CANCEL) {
                long held = System.currentTimeMillis() - downAt[0];
                if (downAt[0] > 0 && held >= seconds * 1000L) {
                    dismiss();
                } else {
                    hint.setText("只按了 " + (held / 1000) + " 秒，重按 " + seconds + " 秒不松手");
                }
                downAt[0] = 0;
                return true;
            }
            return false;
        });
        btn.setText("按住不松手");
        area.addView(btn, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER));
    }

    /** 把 view 随机放到区域中央带（15%~85% 宽、15%~65% 高），躺着单手也够得着 */
    private void placeRandom(FrameLayout area, View v) {
        int w = area.getWidth(), h = area.getHeight();
        if (w == 0 || h == 0) return;
        int vw = v.getWidth() > 0 ? v.getWidth() : 300;
        int vh = v.getHeight() > 0 ? v.getHeight() : 140;
        int x = (int) (w * 0.15f + random.nextFloat() * w * 0.70f) - vw / 2;
        int y = (int) (h * 0.15f + random.nextFloat() * h * 0.50f) - vh / 2;
        x = Math.max(20, Math.min(x, w - vw - 20));
        y = Math.max(20, Math.min(y, h - vh - 20));
        v.setX(x);
        v.setY(y);
    }
}
