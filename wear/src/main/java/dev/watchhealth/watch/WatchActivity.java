package dev.watchhealth.watch;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONObject;

import java.text.DateFormat;
import java.util.Date;
import java.util.List;

/** Last reading, a "measure now" button and the timed-readings switch. */
public final class WatchActivity extends Activity {
    private static final int[] AUTO_CHOICES = {0, 15, 30, 60};
    private static final int ASK_FOREGROUND = 1;
    private static final int ASK_BACKGROUND = 2;

    private TextView value;
    private TextView detail;
    private TextView stats;
    private Button measure;
    private Button auto;
    private Button background;
    private final BroadcastReceiver updated = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { refresh(); }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        int side = (int) (getResources().getDisplayMetrics().widthPixels * 0.12);
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setPadding(side, side, side, side);

        TextView title = text(14, false);
        title.setText(R.string.title);
        value = text(34, true);
        detail = text(13, false);
        measure = button(R.string.measure);
        measure.setOnClickListener(v -> measureNow());
        auto = button(R.string.auto_off);
        auto.setOnClickListener(v -> nextAuto());
        background = button(R.string.allow_background);
        background.setOnClickListener(v -> askBackground());
        stats = text(12, false);
        TextView hint = text(12, false);
        hint.setText(SamsungSource.included() ? R.string.hint_keep_still : R.string.hint_no_sdk);

        for (View view : new View[]{title, value, detail, measure, auto, background, stats, hint}) column.addView(view);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(column);
        setContentView(scroll);

        String[] missing = Permissions.missing(this, Permissions.foreground());
        if (missing.length > 0) requestPermissions(missing, ASK_FOREGROUND);
    }

    private TextView text(int sp, boolean bold) {
        TextView view = new TextView(this);
        view.setGravity(Gravity.CENTER);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        if (bold) view.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(4);
        view.setLayoutParams(params);
        return view;
    }

    private Button button(int label) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(6);
        button.setLayoutParams(params);
        return button;
    }

    private int dp(int value) { return (int) (value * getResources().getDisplayMetrics().density); }

    private void measureNow() {
        if (!Permissions.heartRate(this)) {
            requestPermissions(Permissions.missing(this, Permissions.foreground()), ASK_FOREGROUND);
            return;
        }
        MeasureService.start(this, "watch");
        refresh();
    }

    private void nextAuto() {
        int current = WatchStore.autoMinutes(this);
        int next = AUTO_CHOICES[0];
        for (int i = 0; i < AUTO_CHOICES.length; i++)
            if (AUTO_CHOICES[i] == current) next = AUTO_CHOICES[(i + 1) % AUTO_CHOICES.length];
        WatchStore.setAutoMinutes(this, next);
        Schedule.next(this);
        if (next > 0 && !Permissions.backgroundGranted(this)) askBackground();
        refresh();
    }

    private void askBackground() {
        if (!Permissions.heartRate(this)) {
            requestPermissions(Permissions.missing(this, Permissions.foreground()), ASK_FOREGROUND);
            return;
        }
        String name = Permissions.background();
        if (name != null) requestPermissions(new String[]{name}, ASK_BACKGROUND);
    }

    @Override public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        super.onRequestPermissionsResult(code, names, results);
        refresh();
    }

    @Override protected void onResume() {
        super.onResume();
        IntentFilter filter = new IntentFilter(WatchStore.UPDATED);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(updated, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(updated, filter);
        refresh();
    }

    @Override protected void onPause() {
        unregisterReceiver(updated);
        super.onPause();
    }

    private void refresh() {
        List<JSONObject> readings = WatchStore.readings(this);
        boolean measuring = WatchStore.measuring(this);
        measure.setEnabled(!measuring);
        int minutes = WatchStore.autoMinutes(this);
        auto.setText(minutes == 0 ? getString(R.string.auto_off) : getString(R.string.auto_every, minutes));
        background.setVisibility(minutes > 0 && !Permissions.backgroundGranted(this) ? View.VISIBLE : View.GONE);

        JSONObject last = readings.isEmpty() ? null : readings.get(readings.size() - 1);
        JSONObject lastOk = null;
        for (int i = readings.size() - 1; i >= 0 && lastOk == null; i--)
            if ("ok".equals(readings.get(i).optString("result"))) lastOk = readings.get(i);
        value.setText(lastOk == null ? "--" : getString(R.string.value_ms, Math.round(lastOk.optDouble("rmssd"))));
        if (measuring) detail.setText(R.string.measuring);
        else if (!Permissions.heartRate(this)) detail.setText(R.string.result_no_permission);
        else if (last == null) detail.setText(R.string.no_reading);
        else {
            String when = DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(last.optLong("start")));
            detail.setText(getString(R.string.last_line, when, screen(last), result(last.optString("result"))));
        }

        int offOk = 0, off = 0, onOk = 0, on = 0;
        for (JSONObject reading : readings) {
            boolean ok = "ok".equals(reading.optString("result"));
            if ("off".equals(reading.optString("screenStart"))) { off++; if (ok) offOk++; }
            else { on++; if (ok) onOk++; }
        }
        stats.setText(readings.isEmpty() ? "" : getString(R.string.stats, offOk, off, onOk, on));
    }

    private String screen(JSONObject reading) {
        String start = reading.optString("screenStart"), end = reading.optString("screenEnd");
        if (start.equals(end)) return getString("on".equals(start) ? R.string.screen_on : R.string.screen_off);
        return getString(R.string.screen_mixed);
    }

    private String result(String code) {
        switch (code) {
            case "ok": return getString(R.string.result_ok);
            case "no_data": return getString(R.string.result_no_data);
            case "no_ibi": return getString(R.string.result_no_ibi);
            case "not_worn": return getString(R.string.result_not_worn);
            case "too_few_beats": return getString(R.string.result_too_few);
            case "no_permission":
            case "tracker_permission_error": return getString(R.string.result_no_permission);
            case "no_sensor": return getString(R.string.result_no_sensor);
            case "start_blocked": return getString(R.string.result_start_blocked);
            case "tracker_sdk_policy_error": return getString(R.string.result_developer_mode);
            default: return getString(R.string.result_other, code);
        }
    }
}
