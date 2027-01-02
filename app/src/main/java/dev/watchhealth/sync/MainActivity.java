package dev.watchhealth.sync;

import android.app.usage.UsageStatsManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.View;
import android.widget.ImageView;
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
 * The home screen: today's body (summary, sleep, heart rate, steps) read on the phone, sync status, AI analysis,
 * the setup steps, background sync, alerts and (folded away) the tools for checking the setup.
 */
public final class MainActivity extends AppCompatActivity {
    private static final int PICK = 101, PICK_REAL = 102;
    private Text text;
    private SharedPreferences state;
    private View root;
    private TextView syncChip, syncHeadline, realStep, realStatus, intervalValue, backgroundStatus;
    private TextView alertsChip, bodyStatus, inventoryStatus, testStatus;
    private LinearProgressIndicator realProgress;
    private MaterialButton realRun, realStop, bodyAllow, bodyCheck, inventoryButton;
    private MaterialButton testSelect, testRun, testDelayed;
    private Step stepHealth, stepSheet, stepBattery;
    private TextView todaySummary;
    private MaterialButton todayAllow, energyButton;
    /** Set while Samsung Health's permission screen is up, so the energy card is not read twice. */
    private boolean energyAsking;
    /** Set while the body cards are being read, so onResume does not start a second read. */
    private boolean todayLoading;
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

        todaySummary = findViewById(R.id.today_summary);
        todayAllow = findViewById(R.id.today_allow);
        Runnable allowBody = WatchHealth.register(this, false, this::loadToday);
        todayAllow.setOnClickListener(v -> {
            if (WatchHealth.available(this)) allowBody.run();
            else todaySummary.setText(R.string.body_missing);
        });

        energyButton = findViewById(R.id.today_energy_button);
        energyButton.setOnClickListener(v -> askSamsung());

        View.OnClickListener openAi = v -> startActivity(new Intent(this, AnalysisActivity.class));
        findViewById(R.id.ai_card).setOnClickListener(openAi);
        findViewById(R.id.ai_open).setOnClickListener(openAi);
        HrvCard.attach(this, findViewById(R.id.content), R.id.ai_card);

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
        loadToday();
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
        // The setup check card is for troubleshooting; it only shows in developer mode (see the privacy screen).
        findViewById(R.id.advanced_card).setVisibility(DevMode.on(this) ? View.VISIBLE : View.GONE);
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

    /** Reads the body cards off the main thread; shows Allow when Health Connect has not allowed them yet. */
    private void loadToday() {
        if (todayLoading || isDestroyed() || isFinishing()) return;
        if (!WatchHealth.available(this)) {
            todaySummary.setText(R.string.body_missing);
            todayAllow.setVisibility(View.GONE);
            showToday(null);
            return;
        }
        todayLoading = true;
        Context app = getApplicationContext();
        new Thread(() -> {
            // Samsung's energy score comes from Samsung Health itself, so it shows even without Health Connect.
            SamsungHealth.Today energy = SamsungHealth.today(app, LocalDate.now(SyncWorker.zone()));
            runOnUiThread(() -> {
                if (!isDestroyed() && !isFinishing()) showEnergy(energy);
            });
            BodyToday read = null;
            int message = 0;
            try {
                if (!WatchHealth.bodyAllowed(app)) message = R.string.body_allow_text;
                else read = WatchHealth.body(app, LocalDate.now(SyncWorker.zone()));
            } catch (Exception e) {
                message = R.string.body_failed;
            }
            BodyToday body = read;
            int problem = message;
            runOnUiThread(() -> {
                todayLoading = false;
                if (isDestroyed() || isFinishing()) return;
                todayAllow.setVisibility(problem == R.string.body_allow_text ? View.VISIBLE : View.GONE);
                if (problem != 0) {
                    todaySummary.setText(problem);
                    showToday(null);
                    return;
                }
                String summary = BodyToday.summary(text, body);
                todaySummary.setText(summary != null ? summary : getString(R.string.body_nothing));
                showToday(body);
            });
        }, "health-today").start();
    }

    /** The energy card: Samsung Health's score, or what to do to see it. Hidden in builds without the Samsung SDK. */
    private void showEnergy(SamsungHealth.Today e) {
        View card = findViewById(R.id.today_energy_card);
        card.setVisibility(e.state == SamsungHealth.Today.HIDDEN ? View.GONE : View.VISIBLE);
        TextView value = findViewById(R.id.today_energy_value);
        TextView detail = findViewById(R.id.today_energy_detail);
        value.setVisibility(e.score != null ? View.VISIBLE : View.GONE);
        energyButton.setVisibility(View.GONE);
        if (e.state == SamsungHealth.Today.ASK) {
            detail.setText(R.string.energy_allow_text);
            energyButton.setText(R.string.energy_allow);
            energyButton.setVisibility(View.VISIBLE);
        } else if (e.state == SamsungHealth.Today.FAILED) {
            String text = getString(R.string.energy_failed);
            if (DevMode.on(this) && e.error != null) text += "\n" + e.error;
            detail.setText(text);
            energyButton.setText(R.string.energy_retry);
            energyButton.setVisibility(View.VISIBLE);
        } else if (e.score == null) {
            detail.setText(R.string.energy_none);
        } else {
            value.setText(String.valueOf(e.score));
            LocalDate today = LocalDate.now(SyncWorker.zone());
            StringBuilder line = new StringBuilder();
            if (!e.scoreDate.equals(today)) {
                line.append(e.scoreDate.equals(today.minusDays(1)) ? getString(R.string.energy_yesterday)
                        : getString(R.string.energy_on_day, e.scoreDate.getMonthValue(), e.scoreDate.getDayOfMonth()));
            }
            if (e.days >= 3) {
                if (line.length() > 0) line.append("  ·  ");
                line.append(getString(R.string.energy_week_average, e.average));
            }
            detail.setText(line);
            detail.setVisibility(line.length() > 0 ? View.VISIBLE : View.GONE);
            return;
        }
        detail.setVisibility(View.VISIBLE);
    }

    /** Opens Samsung Health's permission screen (or tries again), then reads the card again. */
    private void askSamsung() {
        SamsungHealth.Reader reader = SamsungHealth.reader();
        if (reader == null || energyAsking) return;
        energyAsking = true;
        energyButton.setEnabled(false);
        new Thread(() -> {
            boolean before = false, after = false;
            try {
                before = reader.granted(this);
                if (!before) reader.request(this);
                after = reader.granted(this);
            } catch (Throwable ignored) {
                // The card shows the failure on the next read.
            }
            boolean newlyAllowed = !before && after;
            runOnUiThread(() -> {
                energyAsking = false;
                energyButton.setEnabled(true);
                if (isDestroyed() || isFinishing()) return;
                if (newlyAllowed) {
                    // Fill the energy score into every day already in the sheet.
                    SharedPreferences.Editor edit = state.edit();
                    SyncWorker.resetBackfill(edit);
                    edit.apply();
                    if (state.getBoolean("realEnabled", false)) SyncWorker.queueReal(this);
                }
                loadToday();
            });
        }, "samsung-ask").start();
    }

    /** Fills the sleep, heart-rate and steps cards, hiding any card with nothing to show. */
    private void showToday(BodyToday b) {
        findViewById(R.id.today_sleep_card).setVisibility(b != null && b.hasSleep() ? View.VISIBLE : View.GONE);
        findViewById(R.id.today_heart_card).setVisibility(b != null && b.hasHeart() ? View.VISIBLE : View.GONE);
        findViewById(R.id.today_steps_card).setVisibility(b != null && b.hasSteps() ? View.VISIBLE : View.GONE);
        if (b == null) return;
        DateFormat clock = android.text.format.DateFormat.getTimeFormat(this);

        if (b.hasSleep()) {
            ((TextView) findViewById(R.id.today_sleep_value)).setText(BodyToday.duration(text, b.asleepMin));
            TextView label = findViewById(R.id.today_sleep_label);
            String word = BodyToday.sleepLabel(text, b);
            if (word == null) {
                label.setVisibility(View.GONE);
            } else {
                Integer c = BodyToday.compare(b.asleepMin, b.usualSleep);
                int tone = c != null && c < 0 ? ContextCompat.getColor(this, R.color.status_warn)
                        : c != null && c == 0 ? ContextCompat.getColor(this, R.color.status_ok)
                        : color(androidx.appcompat.R.attr.colorPrimary);
                SpannableStringBuilder line = new SpannableStringBuilder(word);
                line.setSpan(new ForegroundColorSpan(tone), 0, word.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                line.append("  ·  ").append(getString(R.string.body_usual_sleep, BodyToday.duration(text, b.usualSleep)));
                label.setText(line);
                label.setVisibility(View.VISIBLE);
            }
            BodyCharts.SleepStages chart = findViewById(R.id.today_sleep_chart);
            TextView legend = findViewById(R.id.today_sleep_legend);
            boolean stages = b.hasStages();
            chart.setVisibility(stages ? View.VISIBLE : View.GONE);
            legend.setVisibility(stages ? View.VISIBLE : View.GONE);
            chart.set(b.stages, b.sleepStart, b.sleepEnd);
            ((TextView) findViewById(R.id.today_sleep_start)).setText(clock.format(new Date(b.sleepStart)));
            ((TextView) findViewById(R.id.today_sleep_end)).setText(clock.format(new Date(b.sleepEnd)));
            if (stages) {
                int[] order = {BodyToday.DEEP, BodyToday.LIGHT, BodyToday.REM, BodyToday.AWAKE};
                int[] names = {R.string.body_stage_deep, R.string.body_stage_light, R.string.body_stage_rem, R.string.body_stage_awake};
                SpannableStringBuilder text2 = new SpannableStringBuilder();
                for (int i = 0; i < order.length; i++) {
                    if (i > 0) text2.append(i == 2 ? "\n" : "     ");
                    int at = text2.length();
                    text2.append("●");
                    text2.setSpan(new ForegroundColorSpan(BodyCharts.SleepStages.color(this, order[i])), at, at + 1,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    text2.append(" ").append(getString(names[i])).append(" ")
                            .append(BodyToday.duration(text, b.stageMin[order[i]]));
                }
                legend.setText(text2);
            }
        }

        if (b.hasHeart()) {
            TextView value = findViewById(R.id.today_heart_value);
            if (b.latestHr > 0) {
                String number = String.valueOf(b.latestHr);
                String full = getString(R.string.body_bpm, b.latestHr);
                SpannableStringBuilder big = new SpannableStringBuilder(full);
                int at = full.indexOf(number);
                if (at >= 0) {
                    if (at > 0) big.setSpan(new RelativeSizeSpan(0.45f), 0, at, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    int end = at + number.length();
                    if (end < full.length()) big.setSpan(new RelativeSizeSpan(0.45f), end, full.length(),
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                }
                value.setText(big);
                value.setVisibility(View.VISIBLE);
            } else {
                value.setVisibility(View.GONE);
            }
            StringBuilder detail = new StringBuilder();
            if (b.latestHr > 0) detail.append(getString(R.string.body_heart_at, clock.format(new Date(b.latestHrAt))));
            if (b.restingEstimate != null) {
                if (detail.length() > 0) detail.append("\n");
                detail.append(getString(R.string.body_heart_resting, (int) Math.round(b.restingEstimate)));
            }
            TextView detailView = findViewById(R.id.today_heart_detail);
            detailView.setText(detail);
            detailView.setVisibility(detail.length() > 0 ? View.VISIBLE : View.GONE);
            long sinceMidnight = (b.latestHr > 0 ? b.latestHrAt : System.currentTimeMillis()) - b.dayStart;
            int hour = (int) Math.max(0, Math.min(23, sinceMidnight / 3_600_000L));
            ((BodyCharts.HeartDay) findViewById(R.id.today_heart_chart))
                    .set(b.hourMin, b.hourMax, b.sleepSpans, b.dayStart, hour);
        }

        if (b.hasSteps()) {
            ((TextView) findViewById(R.id.today_steps_value))
                    .setText(String.format(Locale.getDefault(), "%,d", b.todaySteps()));
            TextView detail = findViewById(R.id.today_steps_detail);
            long usual = b.usualSteps();
            detail.setVisibility(usual >= 0 ? View.VISIBLE : View.GONE);
            if (usual >= 0) detail.setText(getString(R.string.body_steps_usual, String.format(Locale.getDefault(), "%,d", usual)));
            String[] labels = new String[b.steps.length];
            for (int i = 0; i < labels.length; i++) {
                labels[i] = String.valueOf(b.today.minusDays(labels.length - 1 - i).getDayOfMonth());
            }
            ((BodyCharts.DayBars) findViewById(R.id.today_steps_chart)).set(b.steps, labels);
        }
    }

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
