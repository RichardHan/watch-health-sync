package dev.watchhealth.sync;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;

import java.util.List;

/** Watch HRV: latest value, stress estimate, and which readings worked with the screen on or off. */
public final class HrvActivity extends AppCompatActivity {
    private static final int RECENT = 12;
    /** A reading takes about 90 s plus sending; after this the watch counts as not answering. */
    private static final long WAIT_MS = 180_000;
    private static final String ASKED_AT = "askedAt";
    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable timeout = this::refresh;

    private TextView value;
    private TextView stress;
    private TextView baseline;
    private TextView last;
    private TextView status;
    private TextView stats;
    private TextView recent;
    private MaterialButton measure;
    private WatchLink link;
    private final BroadcastReceiver updated = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { refresh(); }
    };

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_hrv);
        View root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        value = findViewById(R.id.hrv_value);
        stress = findViewById(R.id.hrv_stress);
        baseline = findViewById(R.id.hrv_baseline);
        last = findViewById(R.id.hrv_last);
        status = findViewById(R.id.hrv_status);
        stats = findViewById(R.id.hrv_stats);
        recent = findViewById(R.id.hrv_recent);
        measure = findViewById(R.id.hrv_measure);
        link = WatchLink.get();
        measure.setVisibility(link == null ? View.GONE : View.VISIBLE);
        measure.setOnClickListener(v -> measureNow());
    }

    private void measureNow() {
        measure.setEnabled(false);
        status.setText(R.string.hrv_asking);
        long asked = System.currentTimeMillis();
        link.measureNow(this, result -> runOnUiThread(() -> {
            measure.setEnabled(true);
            if (result == WatchLink.SENT) {
                getPreferences(MODE_PRIVATE).edit().putLong(ASKED_AT, asked).apply();
                refresh();
            } else {
                status.setText(result == WatchLink.NO_WATCH ? R.string.hrv_no_watch
                        : result == WatchLink.NO_APP ? R.string.hrv_no_app : R.string.hrv_send_failed);
            }
        }));
    }

    /** While a reading asked from here is on its way: waiting, arrived, or the watch did not answer. */
    private void showAsked(List<HrvReading> readings) {
        long asked = getPreferences(MODE_PRIVATE).getLong(ASKED_AT, 0);
        if (asked == 0) return;
        main.removeCallbacks(timeout);
        boolean arrived = false;
        for (HrvReading r : readings) if (r.start >= asked - 5_000) arrived = true;
        if (arrived) {
            status.setText(R.string.hrv_arrived);
            getPreferences(MODE_PRIVATE).edit().remove(ASKED_AT).apply();
        } else if (System.currentTimeMillis() - asked > WAIT_MS) {
            status.setText(R.string.hrv_no_answer);
            getPreferences(MODE_PRIVATE).edit().remove(ASKED_AT).apply();
        } else {
            status.setText(R.string.hrv_asked);
            main.postDelayed(timeout, WAIT_MS - (System.currentTimeMillis() - asked) + 500);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        ContextCompat.registerReceiver(this, updated, new IntentFilter(HrvStore.UPDATED), ContextCompat.RECEIVER_NOT_EXPORTED);
        refresh();
        if (link != null) link.pull(this, () -> runOnUiThread(this::refresh));
    }

    @Override protected void onPause() {
        main.removeCallbacks(timeout);
        unregisterReceiver(updated);
        super.onPause();
    }

    private void refresh() {
        List<HrvReading> readings = HrvStore.all(this);
        HrvReading latestOk = null;
        for (int i = readings.size() - 1; i >= 0 && latestOk == null; i--) if (readings.get(i).ok()) latestOk = readings.get(i);
        if (latestOk == null) {
            value.setText(R.string.hrv_none);
            stress.setText(R.string.hrv_card_empty);
            baseline.setText("");
            last.setText("");
        } else {
            value.setText(getString(R.string.hrv_value, Math.round(latestOk.rmssd)));
            stress.setText(stressText(this, latestOk));
            baseline.setText(latestOk.baselineCount >= dev.watchhealth.hrv.Stress.MIN_BASELINE
                    ? getString(R.string.hrv_baseline, Math.round(latestOk.baselineRmssd), latestOk.baselineCount)
                    : getString(R.string.hrv_learning, latestOk.baselineCount, dev.watchhealth.hrv.Stress.MIN_BASELINE));
            last.setText(getString(R.string.hrv_when, when(latestOk), screenText(latestOk)));
        }

        int offOk = 0, off = 0, onOk = 0, on = 0;
        for (HrvReading r : readings) {
            if ("off".equals(r.screenStart)) { off++; if (r.ok()) offOk++; }
            else { on++; if (r.ok()) onOk++; }
        }
        stats.setText(readings.isEmpty() ? getString(R.string.hrv_no_readings)
                : getString(R.string.hrv_stats, offOk, off, onOk, on));

        StringBuilder lines = new StringBuilder();
        for (int i = readings.size() - 1; i >= 0 && readings.size() - i <= RECENT; i--) {
            HrvReading r = readings.get(i);
            if (lines.length() > 0) lines.append('\n');
            lines.append(when(r)).append(" · ").append(screenText(r)).append(" · ")
                    .append(r.ok() ? getString(R.string.hrv_value, Math.round(r.rmssd)) : resultText(this, r.result));
        }
        recent.setText(lines);
        recent.setVisibility(lines.length() == 0 ? View.GONE : View.VISIBLE);
        showAsked(readings);
    }

    private String when(HrvReading r) {
        return DateUtils.formatDateTime(this, r.start,
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME | DateUtils.FORMAT_ABBREV_MONTH);
    }

    private String screenText(HrvReading r) {
        switch (r.screen()) {
            case "on": return getString(R.string.hrv_screen_on);
            case "off": return getString(R.string.hrv_screen_off);
            default: return getString(R.string.hrv_screen_changed);
        }
    }

    static String stressText(Context context, HrvReading r) {
        switch (r.stressLevel) {
            case "low": return context.getString(R.string.hrv_stress_low, r.stressScore);
            case "medium": return context.getString(R.string.hrv_stress_medium, r.stressScore);
            case "high": return context.getString(R.string.hrv_stress_high, r.stressScore);
            default: return context.getString(R.string.hrv_stress_learning);
        }
    }

    static String resultText(Context context, String code) {
        switch (code) {
            case "no_data": return context.getString(R.string.hrv_result_no_data);
            case "no_ibi": return context.getString(R.string.hrv_result_no_ibi);
            case "not_worn": return context.getString(R.string.hrv_result_not_worn);
            case "too_few_beats": return context.getString(R.string.hrv_result_too_few);
            case "no_permission":
            case "tracker_permission_error": return context.getString(R.string.hrv_result_permission);
            case "start_blocked": return context.getString(R.string.hrv_result_blocked);
            default: return context.getString(R.string.hrv_result_failed);
        }
    }
}
