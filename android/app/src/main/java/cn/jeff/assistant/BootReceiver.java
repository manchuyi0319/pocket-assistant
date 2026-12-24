package cn.jeff.assistant;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/** 手机重启后，把还没到点的提醒重新排上（AlarmManager 的闹钟重启会丢）。 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (ctx == null || intent == null) return;
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        try {
            SharedPreferences sp = ctx.getSharedPreferences(AlarmReceiver.PREFS, Context.MODE_PRIVATE);
            JSONArray arr = new JSONArray(sp.getString(AlarmReceiver.KEY_LIST, "[]"));
            long now = System.currentTimeMillis();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                long at = o.optLong("at", 0);
                if (at > now) {
                    int id = o.optInt("id", 0);
                    AlarmReceiver.schedule(ctx, id, at, o.optString("title", ""), o.optString("body", ""), o.optBoolean("daily", false), o.optInt("nid", id));
                }
            }
        } catch (Exception ignore) {}
    }
}
