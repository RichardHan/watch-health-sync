package dev.watchhealth.watch;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** The watch's own settings and its last readings (the phone keeps the full history). */
final class WatchStore {
    static final String UPDATED = "dev.watchhealth.watch.UPDATED";
    private static final int KEEP = 40;

    static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("watch_hrv", Context.MODE_PRIVATE);
    }

    static int autoMinutes(Context context) { return prefs(context).getInt("autoMinutes", 0); }

    static void setAutoMinutes(Context context, int minutes) { prefs(context).edit().putInt("autoMinutes", minutes).apply(); }

    static boolean measuring(Context context) {
        long since = prefs(context).getLong("measuringSince", 0);
        return since > 0 && System.currentTimeMillis() - since < MeasureService.DURATION_MS + 60_000;
    }

    static void setMeasuring(Context context, boolean on) {
        prefs(context).edit().putLong("measuringSince", on ? System.currentTimeMillis() : 0).apply();
        changed(context);
    }

    static synchronized void add(Context context, JSONObject reading) {
        List<JSONObject> list = readings(context);
        list.add(reading);
        while (list.size() > KEEP) list.remove(0);
        JSONArray array = new JSONArray();
        for (JSONObject item : list) array.put(item);
        prefs(context).edit().putString("readings", array.toString()).apply();
        changed(context);
    }

    static synchronized List<JSONObject> readings(Context context) {
        List<JSONObject> out = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs(context).getString("readings", "[]"));
            for (int i = 0; i < array.length(); i++) out.add(array.getJSONObject(i));
        } catch (JSONException broken) {
            // Start over rather than fail.
        }
        return out;
    }

    private static void changed(Context context) {
        context.sendBroadcast(new Intent(UPDATED).setPackage(context.getPackageName()));
    }

    private WatchStore() {}
}
