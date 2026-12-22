package cn.jeff.assistant;

import android.Manifest;
import android.app.AlarmManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.CalendarContract;
import android.provider.MediaStore;
import android.provider.Settings;

import com.getcapacitor.JSObject;
import com.getcapacitor.PermissionState;
import com.getcapacitor.Plugin;
import com.getcapacitor.PluginCall;
import com.getcapacitor.PluginMethod;
import com.getcapacitor.annotation.CapacitorPlugin;
import com.getcapacitor.annotation.Permission;
import com.getcapacitor.annotation.PermissionCallback;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.TimeZone;

/**
 * 本机能力桥：原生录音（绕开 WebView 的麦克风授权坑）、到点闹钟、写入日历、权限状态与设置页跳转。
 * JS 侧通过 Capacitor.Plugins.PaNative 调用。
 */
@CapacitorPlugin(
    name = "PaNative",
    permissions = {
        @Permission(alias = "mic", strings = { Manifest.permission.RECORD_AUDIO }),
        @Permission(alias = "notif", strings = { Manifest.permission.POST_NOTIFICATIONS })
    }
)
public class PaNativePlugin extends Plugin {

    private static final int SR = 16000; // 16k 单声道 16bit，和 DeepSeek ASR 的要求一致

    private AudioRecord rec = null;
    private volatile Thread recThread = null;
    private volatile boolean recording = false;
    private volatile File pcmFile = null;
    private volatile long recStartAt = 0;

    /* ====================== 麦克风权限 ====================== */

    private boolean micGranted() {
        return getPermissionState("mic") == PermissionState.GRANTED;
    }

    @PluginMethod
    public void micStatus(PluginCall call) {
        PermissionState st = getPermissionState("mic");
        JSObject r = new JSObject();
        r.put("granted", st == PermissionState.GRANTED);
        r.put("state", st == null ? "unknown" : st.toString().toLowerCase());
        call.resolve(r);
    }

    @PluginMethod
    public void requestMic(PluginCall call) {
        if (micGranted()) {
            JSObject r = new JSObject();
            r.put("granted", true);
            call.resolve(r);
            return;
        }
        requestPermissionForAlias("mic", call, "micPermCb");
    }

    @PermissionCallback
    private void micPermCb(PluginCall call) {
        JSObject r = new JSObject();
        r.put("granted", micGranted());
        call.resolve(r);
    }

    /* ====================== 通知权限 ====================== */

    private boolean notifGranted() {
        if (Build.VERSION.SDK_INT < 33) return true;
        return getPermissionState("notif") == PermissionState.GRANTED;
    }

    @PluginMethod
    public void notifStatus(PluginCall call) {
        JSObject r = new JSObject();
        r.put("granted", notifGranted());
        boolean exact = true;
        if (Build.VERSION.SDK_INT >= 31) {
            AlarmManager am = (AlarmManager) getContext().getSystemService(Context.ALARM_SERVICE);
            exact = am != null && am.canScheduleExactAlarms();
        }
        r.put("exact", exact);
        call.resolve(r);
    }

    @PluginMethod
    public void requestNotif(PluginCall call) {
        if (Build.VERSION.SDK_INT < 33 || notifGranted()) {
            JSObject r = new JSObject();
            r.put("granted", notifGranted());
            call.resolve(r);
            return;
        }
        requestPermissionForAlias("notif", call, "notifPermCb");
    }

    @PermissionCallback
    private void notifPermCb(PluginCall call) {
        JSObject r = new JSObject();
        r.put("granted", notifGranted());
        call.resolve(r);
    }

    /* ====================== 系统设置页 ====================== */

    @PluginMethod
    public void openAppSettings(PluginCall call) {
        try {
            Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
            i.setData(Uri.fromParts("package", getContext().getPackageName(), null));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            getContext().startActivity(i);
            call.resolve();
        } catch (Exception e) {
            call.reject("打不开系统设置：" + e.getMessage());
        }
    }

    @PluginMethod
    public void openExactAlarmSettings(PluginCall call) {
        try {
            if (Build.VERSION.SDK_INT >= 31) {
                Intent i = new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM);
                i.setData(Uri.fromParts("package", getContext().getPackageName(), null));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                getContext().startActivity(i);
            }
            call.resolve();
        } catch (Exception e) {
            call.reject("打不开闹钟设置：" + e.getMessage());
        }
    }

    /* ====================== 原生录音 ====================== */

    @PluginMethod
    public void startRec(PluginCall call) {
        if (!micGranted()) {
            JSObject r = new JSObject();
            r.put("started", false);
            r.put("needPermission", true);
            call.resolve(r);
            return;
        }
        if (recording) {
            JSObject r = new JSObject();
            r.put("started", true);
            call.resolve(r);
            return;
        }
        try {
            int min = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) min = 3200;
            final int bufSize = Math.max(min, SR / 10 * 2); // 至少 100ms 一拍
            final AudioRecord ar = new AudioRecord(
                MediaRecorder.AudioSource.MIC,
                SR,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize * 2
            );
            if (ar.getState() != AudioRecord.STATE_INITIALIZED) {
                try { ar.release(); } catch (Exception ignore) {}
                call.reject("麦克风初始化失败，可能被别的应用占用了");
                return;
            }
            final File pcm = new File(getContext().getCacheDir(), "pa_rec_" + System.currentTimeMillis() + ".pcm");
            pcmFile = pcm;
            rec = ar;
            recording = true;
            recStartAt = System.currentTimeMillis();
            ar.startRecording();
            recThread = new Thread(new Runnable() {
                @Override
                public void run() {
                    byte[] buf = new byte[bufSize];
                    long total = 0;
                    final long maxBytes = 300L * SR * 2; // 最长 5 分钟，和 JS 的上限一致
                    try (FileOutputStream fos = new FileOutputStream(pcm)) {
                        while (recording && total < maxBytes) {
                            int n = ar.read(buf, 0, buf.length);
                            if (n > 0) {
                                fos.write(buf, 0, n);
                                total += n;
                            } else if (n < 0) {
                                break;
                            }
                        }
                    } catch (Exception ignore) {}
                    try { ar.stop(); } catch (Exception ignore) {}
                    try { ar.release(); } catch (Exception ignore) {}
                }
            }, "pa-rec");
            recThread.start();
            JSObject r = new JSObject();
            r.put("started", true);
            call.resolve(r);
        } catch (Exception e) {
            recording = false;
            try { if (rec != null) rec.release(); } catch (Exception ignore) {}
            rec = null;
            call.reject("录音启动失败：" + e.getMessage());
        }
    }

    @PluginMethod
    public void stopRec(final PluginCall call) {
        final File pcm = pcmFile;
        final Thread th = recThread;
        if (!recording && th == null) {
            call.reject("现在没有在录音");
            return;
        }
        recording = false;
        final long ms = System.currentTimeMillis() - recStartAt;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try { if (th != null) th.join(4000); } catch (InterruptedException ignore) {}
                JSObject r = new JSObject();
                try {
                    if (pcm == null || !pcm.exists() || pcm.length() < 3200) {
                        r.put("ok", false);
                        r.put("reason", "too_short");
                        call.resolve(r);
                        return;
                    }
                    File wav = new File(pcm.getParentFile(), pcm.getName().replace(".pcm", ".wav"));
                    writeWav(pcm, wav);
                    pcm.delete();
                    r.put("ok", true);
                    r.put("path", wav.getAbsolutePath());
                    r.put("bytes", wav.length());
                    r.put("ms", ms);
                    call.resolve(r);
                } catch (Exception e) {
                    r.put("ok", false);
                    r.put("reason", String.valueOf(e.getMessage()));
                    call.resolve(r);
                } finally {
                    recThread = null;
                }
            }
        }, "pa-rec-stop").start();
    }

    private static void writeWav(File pcm, File wav) throws Exception {
        long dataLen = pcm.length();
        byte[] h = new byte[44];
        ByteBuffer bb = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN);
        bb.put("RIFF".getBytes("US-ASCII"));
        bb.putInt((int) (36 + dataLen));
        bb.put("WAVE".getBytes("US-ASCII"));
        bb.put("fmt ".getBytes("US-ASCII"));
        bb.putInt(16);
        bb.putShort((short) 1);        // PCM
        bb.putShort((short) 1);        // 单声道
        bb.putInt(SR);
        bb.putInt(SR * 2);             // 字节率
        bb.putShort((short) 2);        // 块对齐
        bb.putShort((short) 16);       // 位深
        bb.put("data".getBytes("US-ASCII"));
        bb.putInt((int) dataLen);
        try (FileOutputStream out = new FileOutputStream(wav)) {
            out.write(h);
            try (FileInputStream in = new FileInputStream(pcm)) {
                byte[] buf = new byte[16 * 1024];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
        }
    }

    /* ====================== 到点闹钟 ====================== */

    @PluginMethod
    public void syncAlarms(PluginCall call) {
        String json = call.getString("alarms", "[]");
        Context ctx = getContext().getApplicationContext();
        int n = AlarmReceiver.rescheduleAll(ctx, json);
        JSObject r = new JSObject();
        r.put("scheduled", n);
        call.resolve(r);
    }

    /* ====================== 写入手机日历 ====================== */

    @PluginMethod
    public void addToCalendar(PluginCall call) {
        String title = call.getString("title", "");
        String desc = call.getString("desc", "");
        Long begin = call.getLong("begin");
        Long end = call.getLong("end");
        Boolean allDay = call.getBoolean("allDay", false);
        if (title == null || title.trim().isEmpty()) title = "待办";
        if (begin == null) {
            JSObject r = new JSObject();
            r.put("ok", false);
            r.put("msg", "缺少日期");
            call.resolve(r);
            return;
        }
        long b = begin.longValue();
        long e = (end == null || end.longValue() <= b) ? b + 30 * 60 * 1000L : end.longValue();
        try {
            Intent i = new Intent(Intent.ACTION_INSERT);
            i.setData(CalendarContract.Events.CONTENT_URI);
            i.putExtra(CalendarContract.Events.TITLE, title.trim());
            i.putExtra(CalendarContract.Events.DESCRIPTION, desc == null ? "" : desc);
            i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, b);
            i.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, e);
            if (Boolean.TRUE.equals(allDay)) i.putExtra(CalendarContract.Events.ALL_DAY, true);
            i.putExtra(CalendarContract.Events.EVENT_TIMEZONE, TimeZone.getDefault().getID());
            getActivity().startActivity(i);
            JSObject r = new JSObject();
            r.put("ok", true);
            call.resolve(r);
        } catch (Exception ex) {
            JSObject r = new JSObject();
            r.put("ok", false);
            r.put("msg", "打不开手机日历：" + ex.getMessage());
            call.resolve(r);
        }
    }

    /* ====================== 备份存成文件（存到手机「下载」里，卸载 App 也不丢） ====================== */

    @PluginMethod
    public void saveBackup(PluginCall call) {
        String name = call.getString("name", "backup.json");
        String content = call.getString("content", "{}");
        if (name == null || name.trim().isEmpty()) name = "backup.json";
        name = name.replaceAll("[\\\\/:*?\"<>|]", "_");
        JSObject r = new JSObject();
        try {
            byte[] bytes = (content == null ? "{}" : content).getBytes(StandardCharsets.UTF_8);
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Downloads.DISPLAY_NAME, name);
                v.put(MediaStore.Downloads.MIME_TYPE, "application/json");
                v.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/AI私人助理");
                Uri uri = getContext().getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) throw new Exception("系统没让创建文件");
                OutputStream os = getContext().getContentResolver().openOutputStream(uri);
                if (os == null) throw new Exception("打不开文件");
                os.write(bytes);
                os.flush();
                os.close();
                r.put("ok", true);
                r.put("path", "下载/AI私人助理/" + name);
                call.resolve(r);
                return;
            }
            File dir = getContext().getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS);
            if (dir == null) dir = getContext().getFilesDir();
            if (!dir.exists()) dir.mkdirs();
            File f = new File(dir, name);
            FileOutputStream fos = new FileOutputStream(f);
            fos.write(bytes);
            fos.flush();
            fos.close();
            r.put("ok", true);
            r.put("path", f.getAbsolutePath());
            call.resolve(r);
        } catch (Exception ex) {
            r.put("ok", false);
            r.put("msg", ex.getMessage() == null ? "保存失败" : ex.getMessage());
            call.resolve(r);
        }
    }

    /* ====================== 页面要求退出应用（首页再返回） ====================== */

    @PluginMethod
    public void exitApp(PluginCall call) {
        call.resolve();
        try {
            if (getActivity() != null) getActivity().finish();
        } catch (Exception ignore) {}
    }

    /* ====================== 回到前台通知 JS 刷新状态 ====================== */

    @Override
    protected void handleOnResume() {
        super.handleOnResume();
        try {
            notifyListeners("resumed", new JSObject());
        } catch (Exception ignore) {}
    }
}
