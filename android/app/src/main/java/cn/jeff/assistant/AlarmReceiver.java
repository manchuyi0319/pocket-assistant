package cn.jeff.assistant;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.os.Build;
import android.provider.Settings;

import androidx.core.app.NotificationCompat;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 到点提醒：AlarmManager 精确闹钟 → 高优先级通知（响铃 + 振动）。
 * 同时提供静态的排期 / 取消方法给插件和开机重排用。
 */
public class AlarmReceiver extends BroadcastReceiver {

    public static final String ACTION = "cn.jeff.assistant.ALARM";
    public static final String PREFS = "pa_alarms";
    public static final String KEY_LIST = "list";
    public static final String CH_ID = "pa_reminders";

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (ctx == null || intent == null) return;
        int id = intent.getIntExtra("id", 0);
        int nid = intent.getIntExtra("nid", id);
        boolean daily = intent.getBooleanExtra("daily", false);
        long at = intent.getLongExtra("at", 0L);
        String title = intent.getStringExtra("title");
        String body = intent.getStringExtra("body");
        if (title == null || title.isEmpty()) title = "该做待办了";
        if (body == null) body = "";
        showNotification(ctx, nid, title, body);
        // 逾期未完成的待办：响过之后排下一天同一时间，直到 App 那边勾完成（同步闹钟时会撤掉并把它从清单里删掉）
        if (daily) {
            long now = System.currentTimeMillis();
            long next = (at > 0L ? at : now) + 24L * 60L * 60L * 1000L;
            while (next <= now + 1000L) next += 24L * 60L * 60L * 1000L;
            if (updatePrefsAt(ctx, id, next)) {
                schedule(ctx, id, next, title, body, true, nid);
            }
        }
    }

    /** 把开机重排清单里这条闹钟的时间改到下一次；清单里已经没有它（任务已完成/改期）就返回 false。 */
    private static boolean updatePrefsAt(Context ctx, int id, long nextAt) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        try {
            JSONArray arr = new JSONArray(sp.getString(KEY_LIST, "[]"));
            boolean found = false;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o != null && o.optInt("id", 0) == id) {
                    o.put("at", nextAt);
                    found = true;
                    break;
                }
            }
            if (found) sp.edit().putString(KEY_LIST, arr.toString()).apply();
            return found;
        } catch (Exception e) {
            return false;
        }
    }

    private static void showNotification(Context ctx, int id, String title, String body) {
        NotificationManager nm = (NotificationManager) ctx.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel(CH_ID, "待办闹钟提醒", NotificationManager.IMPORTANCE_HIGH);
            ch.setDescription("到点提醒该去做的事项");
            ch.enableVibration(true);
            ch.setVibrationPattern(new long[]{ 0, 500, 250, 500 });
            ch.setLockscreenVisibility(android.app.Notification.VISIBILITY_PUBLIC);
            try {
                ch.setSound(
                    Settings.System.DEFAULT_NOTIFICATION_URI,
                    new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                );
            } catch (Exception ignore) {}
            nm.createNotificationChannel(ch);
        }

        Intent open = new Intent(ctx, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(
            ctx,
            id,
            open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder b = new NotificationCompat.Builder(ctx, CH_ID)
            .setSmallIcon(R.drawable.ic_stat_pa)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(new NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setVibrate(new long[]{ 0, 500, 250, 500 })
            .setAutoCancel(true)
            .setContentIntent(content);

        try {
            nm.notify(id, b.build());
        } catch (SecurityException ignore) {
            // 用户没给通知权限：静默跳过，JS 那边有横幅提示
        }
    }

    private static PendingIntent pending(Context ctx, int id, int nid, String title, String body, boolean daily, long at) {
        Intent it = new Intent(ctx, AlarmReceiver.class)
            .setAction(ACTION)
            .putExtra("id", id)
            .putExtra("nid", nid)
            .putExtra("daily", daily)
            .putExtra("at", at)
            .putExtra("title", title == null ? "" : title)
            .putExtra("body", body == null ? "" : body);
        return PendingIntent.getBroadcast(ctx, id, it, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    public static void schedule(Context ctx, int id, long at, String title, String body) {
        schedule(ctx, id, at, title, body, false, id);
    }

    /**
     * @param daily  true = 逾期每日重复提醒：响过后自动续下一天
     * @param notifyId 通知栏里用哪个 id（同一条待办的首次提醒和每日提醒共用一个通知位）
     */
    public static void schedule(Context ctx, int id, long at, String title, String body, boolean daily, int notifyId) {
        if (ctx == null || id == 0 || at <= 0) return;
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = pending(ctx, id, notifyId, title, body, daily, at);
        boolean exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms();
        try {
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            }
        } catch (SecurityException e) {
            try {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi);
            } catch (Exception ignore) {}
        }
    }

    public static void cancel(Context ctx, int id) {
        if (ctx == null || id == 0) return;
        AlarmManager am = (AlarmManager) ctx.getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        PendingIntent pi = PendingIntent.getBroadcast(
            ctx,
            id,
            new Intent(ctx, AlarmReceiver.class).setAction(ACTION),
            PendingIntent.FLAG_NO_CREATE | PendingIntent.FLAG_IMMUTABLE
        );
        if (pi != null) {
            am.cancel(pi);
            pi.cancel();
        }
    }

    /**
     * 按 JS 传来的完整闹钟清单重建全部闹钟：先撤旧的，再排新的，并把清单存下来给开机重排用。
     * 返回实际排上的条数。
     */
    public static int rescheduleAll(Context ctx, String json) {
        SharedPreferences sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        try {
            JSONArray old = new JSONArray(sp.getString(KEY_LIST, "[]"));
            for (int i = 0; i < old.length(); i++) {
                JSONObject o = old.optJSONObject(i);
                if (o != null) cancel(ctx, o.optInt("id", 0));
            }
        } catch (Exception ignore) {}

        JSONArray keep = new JSONArray();
        int n = 0;
        try {
            JSONArray arr = new JSONArray(json == null ? "[]" : json);
            long now = System.currentTimeMillis();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                int id = o.optInt("id", 0);
                long at = o.optLong("at", 0);
                if (id == 0 || at <= now + 500) continue;
                schedule(ctx, id, at, o.optString("title", ""), o.optString("body", ""), o.optBoolean("daily", false), o.optInt("nid", id));
                keep.put(o);
                n++;
            }
        } catch (Exception ignore) {}
        sp.edit().putString(KEY_LIST, keep.toString()).apply();
        return n;
    }
}
