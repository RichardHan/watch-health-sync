package dev.watchhealth.sync;

import android.app.Activity;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.ApiException;

import java.text.DateFormat;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;

public final class MainActivity extends Activity {
    private static final int PICK = 101;
    private static final int INK = Color.rgb(26, 48, 50);
    private LinearLayout content;
    private TextView status;
    private Button select, run, delayed;
    private SharedPreferences state;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener = (prefs, key) -> render();

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.setBackgroundColor(Color.rgb(244, 249, 248));
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        int pad = dp(22);
        content.setPadding(pad, pad, pad, pad);
        scroll.addView(content);
        setContentView(scroll);
        state = SyncWorker.prefs(this);
        label("Watch Health Sync", 30);
        label("Synthetic data test", 21);
        label("Choose a private Google Sheet you own. The app writes six sample summaries to the Synthetic summaries tab and checks them daily.", 16);
        select = button("Choose private test sheet", v -> choose());
        run = button("Sync now", v -> SyncWorker.queue(this, 0));
        delayed = button("Test sync in 1 minute", v -> SyncWorker.queue(this, 1));
        status = label("", 16);
        label("Sample preview", 22);
        for (List<String> row : Summaries.fixtures(LocalDate.now(SyncWorker.TAIPEI))) {
            boolean sleep = row.get(0).endsWith("/sleep");
            label(row.get(2) + " · " + (sleep ? row.get(7) + " min sleep" :
                    row.get(4) + " steps · " + row.get(5) + " bpm"), 15);
        }
        render();
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private TextView label(String value, int size) {
        TextView text = new TextView(this);
        text.setTextColor(INK);
        text.setText(value);
        text.setTextSize(size);
        text.setPadding(0, dp(6), 0, dp(6));
        content.addView(text);
        return text;
    }
    private Button button(String title, View.OnClickListener click) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setOnClickListener(click);
        content.addView(button);
        return button;
    }
    @Override protected void onStart() {
        super.onStart();
        state.registerOnSharedPreferenceChangeListener(listener);
        if (state.contains("file")) SyncWorker.schedule(this);
        render();
    }
    @Override protected void onStop() {
        state.unregisterOnSharedPreferenceChangeListener(listener);
        super.onStop();
    }
    private void render() {
        boolean connected = state.contains("file");
        boolean active = connected && !state.getBoolean("paused", false);
        run.setEnabled(active);
        delayed.setEnabled(active);
        if (connected) select.setEnabled(!active);
        long verified = state.getLong("verified", 0);
        status.setText(state.getString("status", "Waiting for sheet selection") + "\nLast verified sync: "
                + (verified == 0 ? "Never" : DateFormat.getDateTimeInstance().format(new Date(verified))));
    }
    private void choose() {
        select.setEnabled(false);
        Identity.getAuthorizationClient(this).authorize(SyncWorker.request(true))
                .addOnSuccessListener(this, auth -> {
                    if (!auth.hasResolution()) { selected(auth); return; }
                    try {
                        startIntentSenderForResult(auth.getPendingIntent().getIntentSender(), PICK,
                                null, 0, 0, 0);
                    } catch (IntentSender.SendIntentException e) { message("Could not open Google Picker."); }
                }).addOnFailureListener(this, this::authError);
    }
    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != PICK) return;
        if (data == null) {
            message("Google 選表流程已結束，未提供原因（Android result " + result + "）。尚未連結試算表。");
            return;
        }
        try {
            AuthorizationResult auth = Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data);
            if (result == RESULT_OK) selected(auth);
            else message("Google 選表流程未完成（Android result " + result + "）。");
        }
        catch (ApiException e) { authError(e); }
    }
    private void selected(AuthorizationResult result) {
        Bundle params = result.getTokenResponseParams();
        String file = params == null ? null : params.getString("picked_file_ids");
        if (file == null || !file.matches("[A-Za-z0-9_-]+")) {
            message("Select one Google spreadsheet to continue.");
            return;
        }
        SharedPreferences.Editor edit = state.edit();
        if (!file.equals(state.getString("file", ""))) edit.remove("verified");
        edit.putString("file", file).putBoolean("paused", false).apply();
        select.setEnabled(true);
        SyncWorker.schedule(this);
        SyncWorker.queue(this, 0);
    }
    private void authError(Exception e) {
        if (e instanceof ApiException api) {
            int code = api.getStatusCode();
            String reason = com.google.android.gms.common.api.CommonStatusCodes.getStatusCodeString(code);
            message("Google 授權未完成（" + code + " · " + reason + "）。");
        } else {
            message("Google 授權未完成，沒有收到錯誤碼。");
        }
    }
    private void message(String message) {
        select.setEnabled(true);
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
        state.edit().putString("status", message).apply();
    }
}
