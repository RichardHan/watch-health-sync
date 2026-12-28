package dev.watchhealth.sync;

import android.app.usage.UsageStatsManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.ApiException;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.color.MaterialColors;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.snackbar.Snackbar;

import java.text.DateFormat;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * The home screen: sync status first, then the last three days read on the phone, AI analysis,
 * the setup steps, background sync, alerts and (folded away) the tools for checking the setup.
 */
public final class MainActivity extends AppCompatActivity {
    private static final int PICK = 101, PICK_REAL = 102;
    private Text text;
    private SharedPreferences state;
    private View root;
    private TextView syncChip, syncHeadline, realStep, realStatus, previewStatus, intervalValue, backgroundStatus;
    private TextView alertsChip, bodyStatus, inventoryStatus, testStatus;
    private LinearLayout previewTable;
    private LinearProgressIndicator realProgress;
    private MaterialButton realRun, realStop, previewButton, bodyAllow, bodyCheck, inventoryButton;
    private MaterialButton testSelect, testRun, testDelayed;
    private Step stepHealth, stepSheet, stepBattery;
    private Runnable requestHealth;
    /** Whether Health Connect currently allows any data type, checked off the main thread; null until known. */
    private Boolean healthAllowed;
    /** Latest real-sync work list from WorkManager, and when the button was last tapped. */
    private List<WorkInfo> realWork = List.of();
    private long tappedAt;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener = (prefs, key) -> render();
    private final ActivityResultLauncher<String> notifyPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                // Once Android stops showing the dialog, the only way left is the app's notification settings.
                if (!granted) openNotificationSettings();
                render();
            });

    /** One row of the setup card: number (or a tick), title, explanation and a button. */
    private static final class Step {
        final TextView number;
        final MaterialButton button;

        Step(View row, int index, String title, String detail, View.OnClickListener click) {
            number = row.findViewById(R.id.step_number);
            button = row.findViewById(R.id.step_button);
            number.setText(String.valueOf(index));
            ((TextView) row.findViewById(R.id.step_title)).setText(title);
            ((TextView) row.findViewById(R.id.step_text)).setText(detail);
            button.setOnClickListener(click);
        }
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_main);
        text = Text.of(this);
        state = SyncWorker.prefs(this);
        root = findViewById(R.id.scroll);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        ((TextView) findViewById(R.id.app_title)).setText(getApplicationInfo().loadLabel(getPackageManager()));
        syncChip = findViewById(R.id.sync_chip);
        syncHeadline = findViewById(R.id.sync_headline);
        realStep = findViewById(R.id.real_step);
        realProgress = findViewById(R.id.real_progress);
        realStatus = findViewById(R.id.real_status);
        realRun = findViewById(R.id.real_run);
        realStop = findViewById(R.id.real_stop);
        realRun.setOnClickListener(v -> syncNow());
        realStop.setOnClickListener(v -> confirmStop());

        previewTable = findViewById(R.id.preview_table);
        previewStatus = findViewById(R.id.preview_status);
        previewButton = findViewById(R.id.preview_button);
        Runnable foreground = WatchHealth.register(this, false, this::previewHealth);
        previewButton.setOnClickListener(v -> {
            if (WatchHealth.available(this)) foreground.run();
            else previewStatus.setText(R.string.health_connect_missing);
        });

        View.OnClickListener openAi = v -> startActivity(new Intent(this, AnalysisActivity.class));
        findViewById(R.id.ai_card).setOnClickListener(openAi);
        findViewById(R.id.ai_open).setOnClickListener(openAi);

        requestHealth = WatchHealth.register(this, true, () -> {
            SharedPreferences.Editor edit = state.edit()
                    .putString("realStatus", getString(R.string.real_after_permissions)).remove("realStatusAt");
            // New permissions (for example older history) may reveal more days: rescan from the oldest record.
            SyncWorker.resetBackfill(edit);
            edit.apply();
            if (state.getBoolean("realEnabled", false)) SyncWorker.queueReal(this);
            checkHealthAccess();
            render();
        });
        stepHealth = new Step(findViewById(R.id.step_health), 1, getString(R.string.step_health_title),
                getString(R.string.step_health_text), v -> {
                    if (WatchHealth.available(this)) requestHealth.run();
                    else snack(getString(R.string.health_connect_missing));
                });
        stepSheet = new Step(findViewById(R.id.step_sheet), 2, getString(R.string.step_sheet_title),
                getString(R.string.step_sheet_text), v -> confirmReal());
        stepBattery = new Step(findViewById(R.id.step_battery), 3, getString(R.string.step_battery_title),
                getString(R.string.step_battery_text), v -> allowBackground());
        TextView setupDetail = findViewById(R.id.setup_detail);
        MaterialButton setupMore = findViewById(R.id.setup_more);
        setupMore.setOnClickListener(v -> {
            boolean show = setupDetail.getVisibility() != View.VISIBLE;
            setupDetail.setVisibility(show ? View.VISIBLE : View.GONE);
            setupMore.setText(show ? R.string.setup_how_hide : R.string.setup_how);
            setupMore.setIconResource(show ? R.drawable.ic_expand_less : R.drawable.ic_expand);
        });

        intervalValue = findViewById(R.id.interval_value);
        backgroundStatus = findViewById(R.id.background_status);
        findViewById(R.id.interval_row).setOnClickListener(v -> chooseInterval());
        if ("samsung".equalsIgnoreCase(Build.MANUFACTURER)) findViewById(R.id.samsung_tip).setVisibility(View.VISIBLE);

        alertsChip = findViewById(R.id.alerts_chip);
        bodyStatus = findViewById(R.id.body_status);
        bodyAllow = findViewById(R.id.body_allow);
        bodyCheck = findViewById(R.id.body_check);
        bodyAllow.setOnClickListener(v -> allowAlerts());
        bodyCheck.setOnClickListener(v -> checkBody());

        View advancedBody = findViewById(R.id.advanced_body);
        ImageView advancedArrow = findViewById(R.id.advanced_arrow);
        findViewById(R.id.advanced_header).setOnClickListener(v -> {
            boolean show = advancedBody.getVisibility() != View.VISIBLE;
            advancedBody.setVisibility(show ? View.VISIBLE : View.GONE);
            advancedArrow.setImageResource(show ? R.drawable.ic_expand_less : R.drawable.ic_expand);
        });
        inventoryStatus = findViewById(R.id.inventory_status);
        inventoryButton = findViewById(R.id.inventory_button);
        inventoryButton.setOnClickListener(v -> inventory());
        // The OAuth fingerprint and the synthetic test are for whoever builds the app, not for Play users.
        boolean debuggable = (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        findViewById(R.id.dev_tools).setVisibility(debuggable ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.oauth_info)).setText(OAuthClientInfo.setupText(this));
        findViewById(R.id.oauth_copy).setOnClickListener(v -> copyOAuthInfo());
        testStatus = findViewById(R.id.test_status);
        testSelect = findViewById(R.id.test_select);
        testRun = findViewById(R.id.test_run);
        testDelayed = findViewById(R.id.test_delayed);
        testSelect.setOnClickListener(v -> choose(false));
        testRun.setOnClickListener(v -> SyncWorker.queue(this, 0));
        testDelayed.setOnClickListener(v -> SyncWorker.queue(this, 1));
        StringBuilder samples = new StringBuilder(getString(R.string.test_samples));
        for (List<String> row : Summaries.fixtures(LocalDate.now(SyncWorker.zone()))) {
            boolean sleep = row.get(0).endsWith("/sleep");
            samples.append("\n").append(row.get(2)).append(" · ").append(sleep
                    ? getString(R.string.test_sample_sleep, row.get(7))
                    : getString(R.string.test_sample_day, row.get(4), row.get(5)));
        }
        ((TextView) findViewById(R.id.test_samples)).setText(samples);

        findViewById(R.id.privacy_link).setOnClickListener(v -> startActivity(new Intent(this, HealthPrivacyActivity.class)));

        WorkManager.getInstance(this).getWorkInfosByTagLiveData(SyncWorker.TAG_REAL).observe(this, infos -> {
            realWork = infos == null ? List.of() : infos;
            showRealWork();
        });
        render();
    }

    @Override protected void onStart() {
        super.onStart();
        state.registerOnSharedPreferenceChangeListener(listener);
        if (state.contains("file")) SyncWorker.schedule(this);
        if (state.getBoolean("realEnabled", false)) SyncWorker.scheduleReal(this);
        AiJobs.schedule(this);
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        checkHealthAccess();
        render();
    }

    @Override protected void onStop() {
        state.unregisterOnSharedPreferenceChangeListener(listener);
        super.onStop();
    }

    private int color(int attr) { return MaterialColors.getColor(root, attr); }

    private void chip(TextView chip, boolean on) {
        chip.setText(on ? R.string.state_on : R.string.state_off);
        chip.setBackgroundTintList(ColorStateList.valueOf(on ? ContextCompat.getColor(this, R.color.status_ok_container)
                : color(com.google.android.material.R.attr.colorSurfaceContainerHighest)));
        chip.setTextColor(on ? ContextCompat.getColor(this, R.color.status_ok)
                : color(com.google.android.material.R.attr.colorOnSurfaceVariant));
    }

    /** Marks a setup step done (a tick on green) or still to do (its number). */
    private void step(Step step, boolean done, int index, int buttonText, boolean keepButton) {
        step.number.setText(done ? "✓" : String.valueOf(index));
        step.number.setBackgroundTintList(ColorStateList.valueOf(done ? ContextCompat.getColor(this, R.color.status_ok_container)
                : color(com.google.android.material.R.attr.colorSurfaceContainerHighest)));
        step.number.setTextColor(done ? ContextCompat.getColor(this, R.color.status_ok)
                : color(com.google.android.material.R.attr.colorOnSurfaceVariant));
        step.number.setContentDescription(getString(done ? R.string.step_done : R.string.step_todo));
        step.button.setText(buttonText);
        step.button.setVisibility(done && !keepButton ? View.GONE : View.VISIBLE);
    }

    private void render() {
        boolean realActive = state.getBoolean("realEnabled", false);
        chip(syncChip, realActive);
        long lastReal = state.getLong("realVerified", 0);
        if (!realActive) syncHeadline.setText(R.string.sync_headline_off);
        else if (lastReal == 0) syncHeadline.setText(R.string.sync_headline_never);
        else syncHeadline.setText(getString(R.string.sync_headline_last,
                BackgroundCheck.ago(text, lastReal, System.currentTimeMillis())));
        realStatus.setText(lastResult());
        realStop.setVisibility(realActive ? View.VISIBLE : View.GONE);

        boolean exempt = batteryExempt();
        step(stepHealth, Boolean.TRUE.equals(healthAllowed), 1, R.string.step_health_button, true);
        step(stepSheet, realActive, 2, realActive ? R.string.step_sheet_change : R.string.step_sheet_button, true);
        step(stepBattery, exempt, 3, R.string.step_battery_button, false);

        intervalValue.setText(capitalized(SyncInterval.label(text, SyncWorker.interval(this))));
        backgroundStatus.setText(backgroundText(exempt));
        showRealWork();

        boolean alerts = BodyAlerts.allowed(this);
        chip(alertsChip, alerts);
        bodyAllow.setText(alerts ? R.string.alerts_settings : R.string.alerts_turn_on);
        long bodyChecked = state.getLong("bodyChecked", 0);
        bodyStatus.setText(state.getString("bodyStatus", getString(R.string.alerts_never_checked)) + "\n"
                + getString(R.string.alerts_last_checked, bodyChecked == 0 ? getString(R.string.never)
                : DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(new Date(bodyChecked))));

        boolean connected = state.contains("file");
        boolean active = connected && !state.getBoolean("paused", false);
        testRun.setEnabled(active);
        testDelayed.setEnabled(active);
        if (connected) testSelect.setEnabled(!active);
        long verified = state.getLong("verified", 0);
        testStatus.setText(state.getString("status", getString(R.string.test_waiting)) + "\n"
                + getString(R.string.test_last_verified, verified == 0 ? getString(R.string.never)
                : DateFormat.getDateTimeInstance().format(new Date(verified))));
    }

    /** Health Connect access, read off the main thread because the permission call blocks. */
    private void checkHealthAccess() {
        if (!WatchHealth.available(this)) {
            healthAllowed = false;
            return;
        }
        new Thread(() -> {
            boolean allowed;
            try {
                allowed = !WatchHealth.grantedTypes(getApplicationContext()).isEmpty();
            } catch (RuntimeException e) {
                allowed = false;
            }
            boolean result = allowed;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                healthAllowed = result;
                render();
            });
        }, "health-access").start();
    }

    private boolean batteryExempt() {
        PowerManager power = getSystemService(PowerManager.class);
        return power != null && power.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void snack(String message) {
        Snackbar.make(root, message, Snackbar.LENGTH_LONG).show();
    }

    private void previewHealth() {
        if (isDestroyed() || isFinishing()) return;
        previewButton.setEnabled(false);
        previewStatus.setText(R.string.preview_reading);
        new Thread(() -> {
            List<List<String>> rows = null;
            String error = null;
            try {
                rows = WatchHealth.completedDays(getApplicationContext(), LocalDate.now(SyncWorker.zone()));
                if (rows.isEmpty()) error = getString(R.string.preview_empty);
            } catch (RuntimeException e) {
                error = getString(R.string.preview_failed);
            }
            List<List<String>> found = rows;
            String problem = error;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                previewButton.setEnabled(true);
                if (problem != null) {
                    previewTable.setVisibility(View.GONE);
                    previewStatus.setText(problem);
                    return;
                }
                showPreview(found);
                previewStatus.setText(R.string.preview_note);
            });
        }, "health-local-preview").start();
    }

    /** Three completed days as a small table: date, steps, median heart rate, sleep in hours. */
    private void showPreview(List<List<String>> rows) {
        previewTable.removeAllViews();
        previewTable.addView(previewRow(true, getString(R.string.preview_col_day), getString(R.string.preview_col_steps),
                getString(R.string.preview_col_heart), getString(R.string.preview_col_sleep)));
        for (List<String> row : rows) {
            LocalDate day = LocalDate.parse(row.get(2).substring(0, 10));
            String date = day.getMonthValue() + "/" + day.getDayOfMonth() + " " + AiAnalysis.weekday(day, Locale.getDefault());
            Double sleep = AiAnalysis.number(row.get(7));
            previewTable.addView(previewRow(false, date, shown(row.get(4)), shown(row.get(5)), sleep == null ? "—"
                    : getString(R.string.hours_short, String.format(Locale.getDefault(), "%.1f", sleep / 60.0))));
        }
        previewTable.setVisibility(View.VISIBLE);
    }

    private View previewRow(boolean header, String... values) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(0, dp(header ? 0 : 6), 0, dp(header ? 4 : 6));
        for (String value : values) {
            TextView cell = new TextView(this);
            cell.setTextAppearance(header ? com.google.android.material.R.style.TextAppearance_Material3_LabelSmall
                    : com.google.android.material.R.style.TextAppearance_Material3_TitleMedium);
            cell.setTextColor(color(header ? com.google.android.material.R.attr.colorOnSurfaceVariant
                    : com.google.android.material.R.attr.colorOnSurface));
            cell.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            cell.setText(value);
            row.addView(cell, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        }
        return row;
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private void inventory() {
        if (!WatchHealth.available(this)) {
            inventoryStatus.setText(R.string.health_connect_missing);
            return;
        }
        inventoryButton.setEnabled(false);
        inventoryStatus.setText(R.string.inventory_reading);
        new Thread(() -> {
            String result;
            try {
                result = WatchHealth.inventory(getApplicationContext());
            } catch (RuntimeException e) {
                result = getString(R.string.inventory_error);
            }
            String found = result;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                inventoryStatus.setText(found);
                inventoryButton.setEnabled(true);
            });
        }, "health-inventory").start();
    }

    private void allowAlerts() {
        if (!BodyAlerts.allowed(this) && Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS);
        } else {
            openNotificationSettings();
        }
    }

    private void openNotificationSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        } catch (ActivityNotFoundException e) {
            snack(getString(R.string.alerts_settings_missing));
        }
    }

    /** Runs the sleep and resting heart-rate check now; a new run of off days also notifies. */
    private void checkBody() {
        if (!WatchHealth.available(this)) {
            bodyStatus.setText(R.string.health_connect_missing);
            return;
        }
        bodyCheck.setEnabled(false);
        bodyStatus.setText(R.string.alerts_checking);
        new Thread(() -> {
            try {
                BodyAlerts.run(getApplicationContext());
            } catch (RuntimeException e) {
                state.edit().putString("bodyStatus", getString(R.string.alerts_unreadable)).apply();
            }
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                bodyCheck.setEnabled(true);
                render();
            });
        }, "body-alert-check").start();
    }

    /** The last real-sync result with when it ended. */
    private String lastResult() {
        String result = state.getString("realStatus", getString(R.string.real_off));
        long at = state.getLong("realStatusAt", 0);
        if (at == 0 || !state.getBoolean("realEnabled", false)) return result;
        String outcome = state.getString("realOutcome", "done");
        int word = "failed".equals(outcome) ? R.string.outcome_failed : "retry".equals(outcome) ? R.string.outcome_retry
                : "partial".equals(outcome) ? R.string.outcome_partial : R.string.outcome_done;
        return getString(R.string.last_result, DateFormat.getTimeInstance(DateFormat.SHORT).format(new Date(at)),
                getString(word), result);
    }

    private void syncNow() {
        tappedAt = System.currentTimeMillis();
        SyncWorker.queueReal(this);
        showRealWork();
    }

    private void confirmStop() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.stop_title)
                .setMessage(R.string.stop_text)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.sync_stop, (dialog, which) -> SyncWorker.stopReal(this))
                .show();
    }

    /**
     * Shows what the real sync is doing right now, from WorkManager: the step the worker published
     * (with a bar while it reads days), "queued" while it waits for the network or the scheduler,
     * and nothing once it has ended (the result line then has the outcome and time).
     */
    private void showRealWork() {
        if (realProgress == null) return;
        WorkInfo running = null;
        WorkInfo queued = null;
        for (WorkInfo info : realWork) {
            if (info.getState() == WorkInfo.State.RUNNING) {
                if (running == null || info.getTags().contains(SyncWorker.TAG_MANUAL)) running = info;
            } else if (info.getState() == WorkInfo.State.ENQUEUED && info.getTags().contains(SyncWorker.TAG_ONCE)) {
                if (queued == null || info.getTags().contains(SyncWorker.TAG_MANUAL)) queued = info;
            }
        }
        boolean manualActive = false;
        for (WorkInfo info : realWork) {
            if (info.getTags().contains(SyncWorker.TAG_MANUAL) && !info.getState().isFinished()) manualActive = true;
        }
        // Between the tap and WorkManager recording the request, or if a quick run ended before the
        // list refreshed: wait for a result newer than the tap, at most a minute.
        boolean justTapped = false;
        if (tappedAt > 0) {
            if (manualActive || state.getLong("realStatusAt", 0) >= tappedAt
                    || System.currentTimeMillis() - tappedAt > 60_000) tappedAt = 0;
            else justTapped = true;
        }
        String line;
        int done = 0, total = 0;
        if (running != null) {
            String step = running.getProgress().getString(SyncWorker.STEP);
            done = running.getProgress().getInt(SyncWorker.DONE, 0);
            total = running.getProgress().getInt(SyncWorker.TOTAL, 0);
            line = getString(running.getTags().contains(SyncWorker.TAG_MANUAL) ? R.string.syncing : R.string.syncing_background,
                    step == null ? getString(R.string.step_starting) : step);
            if (total > 0) line = getString(R.string.with_percent, line, Math.min(100, done * 100 / total));
        } else if (queued != null) {
            line = getString(queued.getTags().contains(SyncWorker.TAG_MANUAL) ? R.string.sync_queued : R.string.sync_queued_next);
        } else if (justTapped) {
            line = getString(R.string.sync_sent);
        } else {
            line = null;
        }
        boolean busy = line != null;
        realStep.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (busy) {
            realStep.setText(line);
            if (total > 0) {
                if (realProgress.isIndeterminate()) {
                    // A visible bar cannot switch mode; hide it for the change.
                    realProgress.setVisibility(View.INVISIBLE);
                    realProgress.setIndeterminate(false);
                }
                realProgress.setMax(total);
                realProgress.setProgressCompat(Math.min(done, total), true);
            } else if (!realProgress.isIndeterminate()) {
                realProgress.setVisibility(View.INVISIBLE);
                realProgress.setIndeterminate(true);
            }
        }
        realProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        boolean realActive = state.getBoolean("realEnabled", false);
        realRun.setEnabled(realActive && !manualActive && !justTapped);
        realRun.setText(manualActive || justTapped ? R.string.syncing_button : R.string.sync_now);
    }

    private void chooseInterval() {
        String[] labels = new String[SyncInterval.MINUTES.length];
        for (int i = 0; i < labels.length; i++) {
            int minutes = SyncInterval.MINUTES[i];
            String label = SyncInterval.label(text, minutes);
            if (minutes == SyncInterval.DEFAULT) label = getString(R.string.interval_default, label);
            else if (minutes == 15) label = getString(R.string.interval_most_battery, label);
            labels[i] = capitalized(label);
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.interval_title)
                .setSingleChoiceItems(labels, SyncInterval.indexOf(SyncWorker.interval(this)), (dialog, which) -> {
                    SyncWorker.setInterval(this, SyncInterval.MINUTES[which]);
                    dialog.dismiss();
                    render();
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    private String backgroundText(boolean exempt) {
        long now = System.currentTimeMillis();
        String result = BackgroundCheck.summary(text, state.getString("realRuns", ""), state.getLong("realLastRun", 0), now,
                SyncWorker.interval(this));
        result += "\n" + getString(exempt ? R.string.battery_exempt : R.string.battery_optimized);
        UsageStatsManager usage = getSystemService(UsageStatsManager.class);
        if (usage != null) result += "\n" + getString(R.string.standby_bucket, BackgroundCheck.bucket(text, usage.getAppStandbyBucket()));
        return result;
    }

    /**
     * Opens this app's system settings, where Battery can be set to Unrestricted. Play only allows the direct
     * exemption dialog for a few kinds of apps, so the app no longer asks for it.
     */
    private void allowBackground() {
        if (batteryExempt()) {
            snack(getString(R.string.battery_already));
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (ActivityNotFoundException ignored) {
                snack(getString(R.string.battery_settings_missing));
            }
        }
    }

    /** "every hour" becomes "Every hour" where the language has capitals. */
    private static String capitalized(String value) {
        if (value.isEmpty()) return value;
        return value.substring(0, 1).toUpperCase(Locale.getDefault()) + value.substring(1);
    }

    private static String shown(String value) { return value.isEmpty() ? "—" : value; }

    private void confirmReal() {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.sheet_dialog_title)
                .setMessage(R.string.sheet_dialog_text)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.sheet_dialog_continue, (dialog, which) -> choose(true))
                .show();
    }

    private void choose(boolean real) {
        if (!real) testSelect.setEnabled(false);
        Identity.getAuthorizationClient(this).authorize(SyncWorker.request(true))
                .addOnSuccessListener(this, auth -> {
                    if (!auth.hasResolution()) { selected(auth, real); return; }
                    try {
                        startIntentSenderForResult(auth.getPendingIntent().getIntentSender(), real ? PICK_REAL : PICK,
                                null, 0, 0, 0);
                    } catch (IntentSender.SendIntentException e) { message(getString(R.string.picker_failed), real); }
                }).addOnFailureListener(this, e -> authError(e, real));
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != PICK && code != PICK_REAL) return;
        boolean real = code == PICK_REAL;
        if (data == null) {
            message(getString(R.string.picker_closed, result), real);
            return;
        }
        try {
            AuthorizationResult auth = Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data);
            if (result == RESULT_OK) selected(auth, real);
            else message(getString(R.string.picker_incomplete, result), real);
        }
        catch (ApiException e) { authError(e, real); }
    }

    private void selected(AuthorizationResult result, boolean real) {
        Bundle params = result.getTokenResponseParams();
        String file = params == null ? null : params.getString("picked_file_ids");
        if (file == null || !file.matches("[A-Za-z0-9_-]+")) {
            message(getString(R.string.picker_select_one), real);
            return;
        }
        if (file.equals(state.getString(real ? "file" : "realFile", ""))) {
            message(getString(R.string.picker_different), real);
            return;
        }
        if (real) {
            SharedPreferences.Editor edit = state.edit().putString("realFile", file).putBoolean("realEnabled", true)
                    .remove("realVerified").putString("realStatus", getString(R.string.real_sheet_selected)).remove("realStatusAt");
            SyncWorker.resetBackfill(edit);
            edit.apply();
            SyncWorker.scheduleReal(this);
            SyncWorker.queueReal(this);
            return;
        }
        SharedPreferences.Editor edit = state.edit();
        if (!file.equals(state.getString("file", ""))) edit.remove("verified");
        edit.putString("file", file).putBoolean("paused", false).apply();
        testSelect.setEnabled(true);
        SyncWorker.schedule(this);
        SyncWorker.queue(this, 0);
    }

    private void authError(Exception e, boolean real) {
        if (e instanceof ApiException api) {
            int code = api.getStatusCode();
            String reason = com.google.android.gms.common.api.CommonStatusCodes.getStatusCodeString(code);
            String shown = getString(R.string.auth_incomplete, code, reason);
            if (code == com.google.android.gms.common.api.CommonStatusCodes.INTERNAL_ERROR
                    || code == com.google.android.gms.common.api.CommonStatusCodes.DEVELOPER_ERROR) {
                shown += " " + getString(R.string.auth_check_setup, getPackageName());
            }
            message(shown, real);
        } else {
            message(getString(R.string.auth_no_code), real);
        }
    }

    private void copyOAuthInfo() {
        android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("OAuth client",
                getPackageName() + "\n" + OAuthClientInfo.sha1(this)));
        snack(getString(R.string.oauth_copied));
    }

    private void message(String message, boolean real) {
        if (!real) testSelect.setEnabled(true);
        snack(message);
        SharedPreferences.Editor edit = state.edit().putString(real ? "realStatus" : "status", message);
        if (real) edit.remove("realStatusAt");
        edit.apply();
    }
}
