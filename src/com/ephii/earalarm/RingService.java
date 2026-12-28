package com.ephii.earalarm;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.AudioFocusRequest;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.VibrationAttributes;
import android.os.VibrationEffect;
import android.os.Vibrator;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Locale;

/**
 * 响铃前台服务：声音选路（双响/只耳机/只扬声器）+ 媒体音量拉满 + 渐强
 * + 打不死循环（响10分钟停5分钟）+ 耳机断连自动切扬声器
 */
public class RingService extends Service {
    public static final String ACTION_START = "com.ephii.earalarm.START";
    public static final String ACTION_STOP = "com.ephii.earalarm.STOP";
    public static final String ACTION_SNOOZE = "com.ephii.earalarm.SNOOZE";
    public static final String EXTRA_ID = "id";

    private static final String CH = "ring";
    private static final String TAG = "earalarm";
    private static final int NID = 1001;
    public static final int NID_SNOOZE = 1002;
    private static final long RING_PHASE_MS = 10 * 60_000L;   // 每轮最多响 10 分钟
    private static final long REST_PHASE_MS = 5 * 60_000L;    // 停 5 分钟后再拉响

    private final ArrayList<MediaPlayer> mediaPlayers = new ArrayList<>(); // 走媒体道（进耳机）
    private final ArrayList<MediaPlayer> alarmPlayers = new ArrayList<>(); // 走闹钟道（扬声器）
    private final Handler handler = new Handler(Looper.getMainLooper());
    private AudioFocusRequest focusRequest;
    private PowerManager.WakeLock wakeLock;
    private AudioManager audioManager;
    private Vibrator vibrator;
    private long alarmId = -1;
    private long ringStartAt = 0;
    private int prevMediaVol = -1;
    private boolean resting = false;
    private HeadsetChangeReceiver headsetRx;
    private final Runnable fadeTick = new Runnable() {
        @Override public void run() { stepFade(); }
    };
    private final Runnable restPhase = new Runnable() {
        @Override public void run() { startRingPhase(); }
    };
    private final Runnable ringPhase = new Runnable() {
        @Override public void run() { stopRingPhase(); }
    };

    @Override
    public IBinder onBind(Intent intent) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent != null ? intent.getAction() : ACTION_START;
        if (ACTION_STOP.equals(action)) {
            cleanup();
            return START_NOT_STICKY;
        }
        if (ACTION_SNOOZE.equals(action)) {
            doSnooze(intent);
            return START_NOT_STICKY;
        }
        alarmId = intent.getLongExtra(EXTRA_ID, -1);
        startForeground(NID, buildNotification());
        beginRing();
        return START_NOT_STICKY;
    }

    // ---------- 响铃主流程 ----------

    private void beginRing() {
        // 两个闹钟同时触发：先清掉上一场铃声层（接收器/唤醒锁保留，避免重复注册与引用失衡）
        if (mediaPlayers.size() + alarmPlayers.size() > 0) {
            android.util.Log.i(TAG, "并发闹钟触发，清掉上一场铃声层");
            handler.removeCallbacksAndMessages(null);
            stopPlayers();
        }
        android.util.Log.i(TAG, "响铃开始: id=" + alarmId);
        if (audioManager == null) audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (vibrator == null) vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);

        if (wakeLock == null) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "earalarm:ring");
            wakeLock.setReferenceCounted(false);
        }
        wakeLock.acquire(15 * 60_000L);

        try {
            if (focusRequest == null) {
                focusRequest = new AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_ALARM)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                        .build();
            }
            audioManager.requestAudioFocus(focusRequest);
        } catch (Exception ignored) {}

        // 媒体音量抬升到安全唤醒档（约 72% 上限，保护入耳式耳机听力，且结束后恢复原音量）
        try {
            if (prevMediaVol < 0) {
                prevMediaVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC);
            }
            int max = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
            float pct = Math.max(20, Math.min(100, AppSettings.mediaVolPercent(this))) / 100f;
            int targetVol = Math.max(prevMediaVol, Math.max(1, Math.round(max * pct)));
            audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0);
        } catch (Exception ignored) {}

        // 耳机/有线拔出监听：只注册一次，避免并发触发导致 IntentReceiverLeaked；适配 Android 14 导出标志
        if (headsetRx == null) {
            headsetRx = new HeadsetChangeReceiver();
            IntentFilter f = new IntentFilter();
            f.addAction(BluetoothDevice_ACL_DISCONNECTED());
            f.addAction(AudioManager.ACTION_HEADSET_PLUG);
            if (Build.VERSION.SDK_INT >= 33) {
                registerReceiver(headsetRx, f, Context.RECEIVER_EXPORTED);
            } else {
                registerReceiver(headsetRx, f);
            }
        }

        startRingPhase();
    }

    private static String BluetoothDevice_ACL_DISCONNECTED() {
        return "android.bluetooth.device.action.ACL_DISCONNECTED";
    }

    private void startRingPhase() {
        resting = false;
        // 震动随每轮铃声走（休息期静默），附带 USAGE_ALARM 属性避免被勿扰模式拦截
        try {
            if (vibrator != null && vibrator.hasVibrator()) {
                VibrationEffect eff = VibrationEffect.createWaveform(new long[]{0, 500, 500}, 0);
                if (Build.VERSION.SDK_INT >= 33) {
                    vibrator.vibrate(eff, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM));
                } else {
                    vibrator.vibrate(eff, new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build());
                }
            }
        } catch (Exception ignored) {}
        JSONObject a = alarmId > 0 ? AlarmStore.get(this, alarmId) : null;
        String ring = a != null ? a.optString("ring", "raw:gentle") : "raw:gentle";
        String route = AppSettings.route(this);
        boolean bt = btConnected();
        android.util.Log.i(TAG, "选路: route=" + route + " 蓝牙连接=" + bt + " ring=" + ring);

        // 选路
        if ("both".equals(route)) {
            playOne(ring, true);   // 媒体道 → 耳机
            playOne(ring, false);  // 闹钟道 → 扬声器
        } else if ("bt".equals(route)) {
            playOne(ring, bt);     // 耳机连着进耳机，没连走扬声器
        } else {
            playOne(ring, false);  // 只扬声器
        }

        // 渐强
        ringStartAt = System.currentTimeMillis();
        handler.post(fadeTick);

        // 打不死：响 RING_PHASE_MS 后停 REST_PHASE_MS，无限循环
        handler.postDelayed(ringPhase, RING_PHASE_MS);
        // 每轮开始把全屏响铃界面拉起来（锁屏上方弹出）
        notifyAgain();
    }

    private void stopRingPhase() {
        stopPlayers();
        try { vibrator.cancel(); } catch (Exception ignored) {} // 休息期静默
        resting = true;
        handler.postDelayed(restPhase, REST_PHASE_MS);
    }

    private void stepFade() {
        int fadeMs = Math.max(1, AppSettings.fadeSeconds(this)) * 1000;
        long el = System.currentTimeMillis() - ringStartAt;
        float p = Math.min(1f, (float) el / fadeMs);
        // 前 15% 起步音量 0.03，避免 0 音量听不见起点
        float vol = 0.03f + 0.97f * p * p * (3f - 2f * p); // smoothstep 曲线
        for (MediaPlayer mp : mediaPlayers) try { mp.setVolume(vol, vol); } catch (Exception ignored) {}
        for (MediaPlayer mp : alarmPlayers) try { mp.setVolume(vol, vol); } catch (Exception ignored) {}
        if (p < 1f) handler.postDelayed(fadeTick, 250);
    }

    /** 播一路：asMedia=true 走媒体道（蓝牙耳机），false 走闹钟道（扬声器） */
    private void playOne(String ring, boolean asMedia) {
        MediaPlayer mp = new MediaPlayer();
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(asMedia ? AudioAttributes.USAGE_MEDIA : AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build());
            boolean ok = false;
            try {
                if (ring.startsWith("uri:")) {
                    mp.setDataSource(this, Uri.parse(ring.substring(4)));
                    ok = true;
                }
            } catch (Exception e) { ok = false; }
            if (!ok) {
                String name = ring.startsWith("raw:") ? ring.substring(4) : "gentle";
                int id = getResources().getIdentifier(name, "raw", getPackageName());
                if (id == 0) id = R.raw.gentle;
                AssetFileDescriptor fd = getResources().openRawResourceFd(id);
                mp.setDataSource(fd.getFileDescriptor(), fd.getStartOffset(), fd.getLength());
                fd.close();
            }
            mp.setLooping(true);
            mp.prepare();
            mp.setVolume(0.03f, 0.03f);
            mp.start();
            if (asMedia) mediaPlayers.add(mp); else alarmPlayers.add(mp);
        } catch (Exception e) {
            try { mp.release(); } catch (Exception ignored) {}
        }
    }

    private void stopPlayers() {
        for (MediaPlayer mp : mediaPlayers) try { mp.stop(); mp.release(); } catch (Exception ignored) {}
        for (MediaPlayer mp : alarmPlayers) try { mp.stop(); mp.release(); } catch (Exception ignored) {}
        mediaPlayers.clear();
        alarmPlayers.clear();
    }

    private void doSnooze(Intent intent) {
        if (alarmId <= 0 && intent != null) {
            alarmId = intent.getLongExtra(EXTRA_ID, -1);
        }
        android.util.Log.i(TAG, "贪睡: id=" + alarmId);
        if (alarmId > 0) {
            JSONObject a = AlarmStore.get(this, alarmId);
            if (a != null) {
                int count = a.optInt("snoozeCount", 0) + 1;
                AlarmStore.setSnoozeCount(this, alarmId, count);
                AlarmUtil.scheduleSnooze(this, alarmId, AppSettings.snoozeGapMin(this));
                notifySnooze();
            }
        }
        cleanup();
    }

    /** 贪睡中通知：常驻展示再响时刻，带「取消贪睡」按钮 */
    private void notifySnooze() {
        int gap = AppSettings.snoozeGapMin(this);
        Calendar c = Calendar.getInstance();
        c.add(Calendar.MINUTE, gap);
        String hhmm = String.format(Locale.getDefault(), "%02d:%02d",
                c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE));

        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        ensureChannel(nm);
        Intent ci = new Intent(this, AlarmReceiver.class);
        ci.setAction(AlarmReceiver.ACTION_CANCEL_SNOOZE);
        ci.setData(Uri.parse("earalarm://cancel_snooze/" + alarmId));
        ci.putExtra(EXTRA_ID, alarmId);
        PendingIntent cpi = PendingIntent.getBroadcast(this, (int) (alarmId & 0x7fffffff) ^ 0x20000000, ci,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent mi = new Intent(this, MainActivity.class);
        mi.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PendingIntent mpi = PendingIntent.getActivity(this, 3, mi,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification b = new Notification.Builder(this, CH)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle("贪睡中")
                .setContentText(hhmm + " 再响 · 后悔了点「取消贪睡」")
                .setContentIntent(mpi)
                .addAction(0, "取消贪睡", cpi)
                .setOngoing(true)
                .setCategory(Notification.CATEGORY_ALARM)
                .build();
        nm.notify(NID_SNOOZE, b);
    }

    private void cleanup() {
        android.util.Log.i(TAG, "响铃结束/清理");
        handler.removeCallbacksAndMessages(null);
        stopPlayers();
        try { if (vibrator != null) vibrator.cancel(); } catch (Exception ignored) {}
        try {
            if (audioManager != null && prevMediaVol >= 0) {
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, prevMediaVol, 0);
                prevMediaVol = -1;
            }
        } catch (Exception ignored) {}
        try {
            if (focusRequest != null && audioManager != null) audioManager.abandonAudioFocusRequest(focusRequest);
            focusRequest = null;
        } catch (Exception ignored) {}
        try {
            if (headsetRx != null) {
                unregisterReceiver(headsetRx);
                headsetRx = null;
            }
        } catch (Exception ignored) {}
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
            wakeLock = null;
        } catch (Exception ignored) {}
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) nm.cancel(NID);
        stopForeground(true);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        stopPlayers();
        try { if (vibrator != null) vibrator.cancel(); } catch (Exception ignored) {}
        try {
            if (headsetRx != null) {
                unregisterReceiver(headsetRx);
                headsetRx = null;
            }
        } catch (Exception ignored) {}
        try {
            if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
            wakeLock = null;
        } catch (Exception ignored) {}
        super.onDestroy();
    }

    /** 蓝牙耳机（A2DP/通话式）连接状态；无权限按未连接处理（自动走扬声器，安全方向） */
    private boolean btConnected() {
        try {
            android.bluetooth.BluetoothAdapter adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) return false;
            if (checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED) return false;
            int s1 = adapter.getProfileConnectionState(android.bluetooth.BluetoothProfile.A2DP);
            int s2 = adapter.getProfileConnectionState(android.bluetooth.BluetoothProfile.HEADSET);
            return s1 == android.bluetooth.BluetoothProfile.STATE_CONNECTED
                    || s2 == android.bluetooth.BluetoothProfile.STATE_CONNECTED;
        } catch (SecurityException e) {
            return false;
        }
    }

    private class HeadsetChangeReceiver extends BroadcastReceiver {
        @Override public void onReceive(Context ctx, Intent intent) {
            if (resting || alarmPlayers.size() > 0) return; // 已有扬声器兜底，不用切
            if (!btConnected()) {
                // 耳机没了且现在只往媒体道响 → 立刻补扬声器
                JSONObject a = alarmId > 0 ? AlarmStore.get(RingService.this, alarmId) : null;
                String ring = a != null ? a.optString("ring", "raw:gentle") : "raw:gentle";
                playOne(ring, false);
                long el = System.currentTimeMillis() - ringStartAt;
                int fadeMs = Math.max(1, AppSettings.fadeSeconds(RingService.this)) * 1000;
                float vol = el >= fadeMs ? 1f : 0.6f; // 追加的路直接给高音量
                for (MediaPlayer mp : alarmPlayers) try { mp.setVolume(vol, vol); } catch (Exception ignored) {}
            }
        }
    }

    // ---------- 通知（含全屏 intent） ----------

    private void ensureChannel(NotificationManager nm) {
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel(CH, getString(R.string.notif_chan),
                NotificationManager.IMPORTANCE_HIGH);
        ch.setDescription("响铃时显示全屏界面");
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        ensureChannel(nm);

        Intent fi = new Intent(this, RingActivity.class);
        fi.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        fi.putExtra(EXTRA_ID, alarmId);
        PendingIntent fpi = PendingIntent.getActivity(this, 0, fi,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = new Notification.Builder(this, CH)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(getString(R.string.app_name))
                .setContentText("闹钟响了")
                .setContentIntent(fpi)
                .setCategory(Notification.CATEGORY_ALARM)
                .setOngoing(true)
                .setFullScreenIntent(fpi, true)
                .setVisibility(Notification.VISIBILITY_PUBLIC);
        return b.build();
    }

    private void notifyAgain() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.notify(NID, buildNotification());
    }
}
