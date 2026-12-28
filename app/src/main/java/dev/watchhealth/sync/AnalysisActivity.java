package dev.watchhealth.sync;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioGroup;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.android.material.timepicker.MaterialTimePicker;
import com.google.android.material.timepicker.TimeFormat;

import java.text.DateFormat;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * AI summaries of the Daily tab: pick a day or week and run it now, choose where the model runs
 * (on this phone, a server on your own network, or a cloud service with your own key), schedule
 * summaries, and copy a prompt that lets another AI read the sheet.
 */
public final class AnalysisActivity extends AppCompatActivity {
    private Text text;
    private View root;
    private SharedPreferences ai;
    private LocalDate day;
    private boolean busy;
    private ModelSource source;
    private MaterialButtonToggleGroup period, sourceGroup;
    private TextView dateLabel, periodHint, resultTitle, result, sourceText, costNote, deviceStatus, settingsStatus;
    private View devicePanel, serverPanel;
    private TextInputLayout endpointLayout, modelLayout, keyLayout;
    private TextInputEditText endpoint, model, key;
    private MaterialButton previous, next, analyse, copy, share, save, test, clear, deviceDownload;
    private LinearLayout jobsList;
    private LinearProgressIndicator working;
    /** -1 unknown, else an {@link OnDeviceModel} status. */
    private int deviceState = -1;
    private String deviceProgress;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    /** What the running analysis is doing, shown with the seconds since it started. */
    private String stage = "";
    private boolean answering;
    private long startedAt;
    /** Latest streamed answer and whether a screen update for it is already posted. */
    private volatile String streamed;
    private final java.util.concurrent.atomic.AtomicBoolean redrawPosted = new java.util.concurrent.atomic.AtomicBoolean();
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!busy || startedAt == 0) return;
            long seconds = (android.os.SystemClock.elapsedRealtime() - startedAt) / 1000;
            resultTitle.setText(getString(R.string.with_seconds, stage, seconds));
            ui.postDelayed(this, 1000);
        }
    };
    private final ActivityResultLauncher<String> notifyPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                if (!granted) Snackbar.make(root, R.string.jobs_need_notifications, Snackbar.LENGTH_LONG).show();
            });

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        setContentView(R.layout.activity_analysis);
        text = Text.of(this);
        root = findViewById(R.id.root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()
                    | WindowInsetsCompat.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setNavigationOnClickListener(v -> finish());
        ai = SecretStore.prefs(this);
        LocalDate today = LocalDate.now(SyncWorker.zone());
        day = saved != null && saved.containsKey("day") ? LocalDate.parse(saved.getString("day")) : today.minusDays(1);

        dateLabel = findViewById(R.id.date_label);
        previous = findViewById(R.id.previous);
        next = findViewById(R.id.next);
        previous.setOnClickListener(v -> moveDay(-1));
        next.setOnClickListener(v -> moveDay(1));
        period = findViewById(R.id.period);
        periodHint = findViewById(R.id.period_hint);
        if (saved != null && saved.getBoolean("week")) period.check(R.id.period_week);
        period.addOnButtonCheckedListener((group, id, checked) -> { if (checked) render(); });
        analyse = findViewById(R.id.analyse);
        analyse.setOnClickListener(v -> analyse(period.getCheckedButtonId() == R.id.period_week, null));

        resultTitle = findViewById(R.id.result_title);
        resultTitle.setText(ai.getString("resultTitle", getString(R.string.result_none)));
        working = findViewById(R.id.working);
        result = findViewById(R.id.result);
        result.setText(styled(ai.getString("result", "")));
        copy = findViewById(R.id.copy);
        share = findViewById(R.id.share);
        copy.setOnClickListener(v -> copyText(shareText()));
        share.setOnClickListener(v -> shareText(shareText()));

        sourceGroup = findViewById(R.id.source);
        sourceText = findViewById(R.id.source_text);
        costNote = findViewById(R.id.cost_note);
        devicePanel = findViewById(R.id.device_panel);
        deviceStatus = findViewById(R.id.device_status);
        deviceDownload = findViewById(R.id.device_download);
        deviceDownload.setOnClickListener(v -> downloadDeviceModel());
        serverPanel = findViewById(R.id.server_panel);
        endpointLayout = findViewById(R.id.endpoint_layout);
        modelLayout = findViewById(R.id.model_layout);
        keyLayout = findViewById(R.id.key_layout);
        endpoint = findViewById(R.id.endpoint);
        model = findViewById(R.id.model);
        key = findViewById(R.id.key);
        settingsStatus = findViewById(R.id.settings_status);
        save = findViewById(R.id.save);
        test = findViewById(R.id.test);
        clear = findViewById(R.id.clear);
        save.setOnClickListener(v -> saveSettings(true));
        test.setOnClickListener(v -> testConnection());
        clear.setOnClickListener(v -> {
            SecretStore.clearKey(this, keySlot());
            key.setText("");
            showSettings(getString(R.string.key_cleared));
        });
        source = AnalysisRunner.source(this);
        sourceGroup.check(buttonFor(source));
        loadFields();
        sourceGroup.addOnButtonCheckedListener((group, id, checked) -> {
            if (!checked) return;
            ModelSource picked = id == R.id.source_cloud ? ModelSource.CLOUD : id == R.id.source_local ? ModelSource.LOCAL
                    : ModelSource.ON_DEVICE;
            if (picked == source) return;
            if (picked == ModelSource.CLOUD && !ai.getBoolean("cloudCostOk", false)) {
                confirmCloud(() -> pickSource(picked), () -> sourceGroup.check(buttonFor(source)));
            } else {
                pickSource(picked);
            }
        });
        checkDevice();

        jobsList = findViewById(R.id.jobs_list);
        findViewById(R.id.jobs_history).setOnClickListener(v -> showHistory());
        findViewById(R.id.other_ai_copy).setOnClickListener(v -> { String p = otherAiPrompt(); if (p != null) copyText(p); });
        findViewById(R.id.other_ai_share).setOnClickListener(v -> { String p = otherAiPrompt(); if (p != null) shareText(p); });
        renderJobs();
        render();
        handle(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        handle(intent);
    }

    /** Opened from a scheduled summary's notification: show that summary, or run one that needs the app on screen. */
    private void handle(Intent intent) {
        if (intent == null) return;
        long at = intent.getLongExtra(AiJobs.EXTRA_ENTRY, 0);
        if (at != 0) {
            for (AiHistory.Entry entry : AiJobs.history(this)) if (entry.at == at) showEntry(entry);
            intent.removeExtra(AiJobs.EXTRA_ENTRY);
        }
        String jobId = intent.getStringExtra(AiJobs.EXTRA_RUN_JOB);
        if (jobId != null && !busy) {
            intent.removeExtra(AiJobs.EXTRA_RUN_JOB);
            for (AiJob job : AiJobs.load(this)) {
                if (!job.id.equals(jobId)) continue;
                String target = intent.getStringExtra("target");
                day = target == null ? LocalDate.now(SyncWorker.zone()).minusDays(1) : LocalDate.parse(target);
                period.check(job.week ? R.id.period_week : R.id.period_day);
                render();
                analyse(job.week, job);
            }
        }
    }

    private int buttonFor(ModelSource value) {
        return value == ModelSource.CLOUD ? R.id.source_cloud : value == ModelSource.LOCAL ? R.id.source_local : R.id.source_device;
    }

    private void pickSource(ModelSource picked) {
        source = picked;
        ai.edit().putString("source", picked.key).apply();
        settingsStatus.setText("");
        loadFields();
        AiJobs.schedule(this);
        render();
    }

    /** A one-time note that a cloud model uses the person's own key and may cost money. */
    private void confirmCloud(Runnable yes, Runnable no) {
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.cloud_confirm_title)
                .setMessage(R.string.cloud_confirm_text)
                .setNegativeButton(R.string.cancel, (d, w) -> no.run())
                .setOnCancelListener(d -> no.run())
                .setPositiveButton(R.string.cloud_confirm_ok, (d, w) -> {
                    ai.edit().putBoolean("cloudCostOk", true).apply();
                    yes.run();
                })
                .show();
    }

    private String keySlot() { return source == ModelSource.LOCAL ? SecretStore.LOCAL : SecretStore.CLOUD; }

    private void loadFields() {
        boolean local = source == ModelSource.LOCAL;
        endpoint.setText(ai.getString(local ? "localEndpoint" : "endpoint", ""));
        model.setText(ai.getString(local ? "localModel" : "model", ""));
        key.setText("");
    }

    private String shareText() { return resultTitle.getText() + "\n\n" + result.getText(); }

    private void copyText(String value) {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null || value.trim().isEmpty()) return;
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.ai_title), value));
        Snackbar.make(root, R.string.copied, Snackbar.LENGTH_SHORT).show();
    }

    private void shareText(String value) {
        if (value.trim().isEmpty()) return;
        startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, value), getString(R.string.share)));
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("day", day.toString());
        out.putBoolean("week", period.getCheckedButtonId() == R.id.period_week);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    /** "Dec 27, 2026 Sun" in the phone's language. */
    static String longDate(LocalDate day) {
        return day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault()))
                + " " + AiAnalysis.weekday(day, Locale.getDefault());
    }

    private void render() {
        LocalDate today = LocalDate.now(SyncWorker.zone());
        if (day.isAfter(today)) day = today;
        String date = longDate(day);
        dateLabel.setText(day.equals(today) ? getString(R.string.date_today, date)
                : day.equals(today.minusDays(1)) ? getString(R.string.date_yesterday, date) : date);
        boolean week = period.getCheckedButtonId() == R.id.period_week;
        periodHint.setText(week ? getString(R.string.period_week_hint, longDate(day.minusDays(6)), longDate(day))
                : getString(R.string.period_day_hint));
        next.setEnabled(!busy && day.isBefore(today));
        for (View view : new View[]{save, test, previous, analyse, period, sourceGroup, deviceDownload}) view.setEnabled(!busy);
        copy.setEnabled(result.getText().length() > 0);
        share.setEnabled(result.getText().length() > 0);

        boolean device = source == ModelSource.ON_DEVICE, local = source == ModelSource.LOCAL;
        devicePanel.setVisibility(device ? View.VISIBLE : View.GONE);
        serverPanel.setVisibility(device ? View.GONE : View.VISIBLE);
        costNote.setVisibility(source.costsMoney() ? View.VISIBLE : View.GONE);
        sourceText.setText(device ? R.string.source_device_text : local ? R.string.source_local_text : R.string.model_cloud_text);
        endpointLayout.setHelperText(getString(local ? R.string.local_endpoint_helper : R.string.endpoint_helper));
        modelLayout.setHelperText(getString(local ? R.string.local_model_helper : R.string.model_helper));
        boolean hasKey = SecretStore.hasKey(this, keySlot());
        keyLayout.setHint(hasKey ? R.string.key_saved_hint : local ? R.string.key_optional_hint : R.string.key_hint);
        clear.setVisibility(device ? View.GONE : View.VISIBLE);
        clear.setEnabled(!busy && hasKey);
        if (device) {
            String status = deviceState == OnDeviceModel.AVAILABLE ? getString(R.string.device_ready)
                    : deviceState == OnDeviceModel.DOWNLOADABLE ? getString(R.string.device_downloadable)
                    : deviceState == OnDeviceModel.DOWNLOADING ? (deviceProgress != null ? deviceProgress : getString(R.string.device_downloading))
                    : deviceState == OnDeviceModel.UNAVAILABLE ? getString(R.string.device_unavailable)
                    : getString(R.string.device_checking);
            deviceStatus.setText(status);
            deviceDownload.setVisibility(deviceState == OnDeviceModel.DOWNLOADABLE ? View.VISIBLE : View.GONE);
        }
        if (settingsStatus.getText().length() == 0 && !device) {
            settingsStatus.setText(configured() ? R.string.settings_saved : local ? R.string.local_settings_fill : R.string.settings_fill);
        } else if (device && settingsStatus.getText().length() == 0) {
            settingsStatus.setText("");
        }
    }

    private boolean configured() {
        if (source == ModelSource.LOCAL) return !ai.getString("localEndpoint", "").isEmpty() && !ai.getString("localModel", "").isEmpty();
        return !ai.getString("endpoint", "").isEmpty() && !ai.getString("model", "").isEmpty() && SecretStore.hasKey(this);
    }

    private void moveDay(int delta) {
        day = day.plusDays(delta);
        render();
    }

    private void showSettings(String message) {
        settingsStatus.setText(message);
        render();
    }

    private static String typed(TextInputEditText field) {
        return field.getText() == null ? "" : field.getText().toString().trim();
    }

    /** Saves what is typed for the chosen source. Returns false (and says why) when something is missing or invalid. */
    private boolean saveSettings(boolean announce) {
        if (source == ModelSource.ON_DEVICE) return true;
        boolean local = source == ModelSource.LOCAL;
        String url;
        try {
            url = AiAnalysis.endpoint(typed(endpoint), local);
        } catch (IllegalStateException e) {
            showSettings(UserMessage.text(text, e));
            return false;
        }
        String name = typed(model);
        if (name.isEmpty()) {
            showSettings(getString(R.string.ai_model_missing));
            return false;
        }
        String typedKey = typed(key);
        if (!typedKey.isEmpty()) {
            try {
                SecretStore.saveKey(this, keySlot(), typedKey);
            } catch (java.security.GeneralSecurityException e) {
                showSettings(getString(R.string.key_store_failed));
                return false;
            }
            key.setText("");
        }
        if (!local && !SecretStore.hasKey(this, SecretStore.CLOUD)) {
            showSettings(getString(R.string.ai_key_missing));
            return false;
        }
        ai.edit().putString(local ? "localEndpoint" : "endpoint", typed(endpoint))
                .putString(local ? "localModel" : "model", name).putString("source", source.key).apply();
        if (announce) showSettings(getString(R.string.settings_saved_url, url));
        return true;
    }

    /** Reads whether the built-in model is ready, off the main thread. */
    private void checkDevice() {
        new Thread(() -> {
            int state = OnDeviceModel.status();
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                deviceState = state;
                render();
            });
        }, "device-model-status").start();
    }

    private void downloadDeviceModel() {
        deviceState = OnDeviceModel.DOWNLOADING;
        deviceProgress = null;
        render();
        new Thread(() -> {
            String problem = null;
            try {
                OnDeviceModel.download((done, total) -> runOnUiThread(() -> {
                    deviceProgress = total > 0 ? getString(R.string.device_downloading_percent, (int) (done * 100 / total))
                            : getString(R.string.device_downloading);
                    render();
                }));
            } catch (Exception e) {
                problem = e.getMessage();
            }
            String failed = problem;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                deviceProgress = null;
                if (failed != null) showSettings(getString(R.string.device_download_failed, failed));
                checkDevice();
            });
        }, "device-model-download").start();
    }

    private void testConnection() {
        if (!saveSettings(false)) return;
        setBusy(true);
        showSettings(getString(R.string.testing));
        new Thread(() -> {
            String line;
            AnalysisRunner.Model chosen = null;
            try {
                chosen = AnalysisRunner.model(getApplicationContext());
                String answer = chosen.source == ModelSource.ON_DEVICE
                        ? OnDeviceModel.generate("Reply with the single word OK.", "Connection test.")
                        : AiClient.chat(chosen.url, chosen.key, chosen.name, "Reply with the single word OK.", "Connection test.");
                line = getString(R.string.test_ok, chosen.label(text), AiAnalysis.scrub(answer, chosen.key));
            } catch (Exception e) {
                line = getString(R.string.test_failed, describe(text, e, chosen == null ? "" : chosen.key));
            }
            String shown = line;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                setBusy(false);
                showSettings(shown);
            });
        }, "ai-test").start();
    }

    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    /** Shows the step in the title, with a running seconds count so a long model answer never looks frozen. */
    private void stage(String line) {
        stage = line;
        resultTitle.setText(line);
        ui.removeCallbacks(tick);
        ui.postDelayed(tick, 1000);
    }

    /** Model Markdown as styled text: bold headings, "• " bullets with a hanging indent, bold words. */
    private CharSequence styled(String markdown) {
        android.text.SpannableStringBuilder out = new android.text.SpannableStringBuilder();
        List<Markdown.Line> lines = Markdown.parse(markdown);
        for (int i = 0; i < lines.size(); i++) {
            Markdown.Line line = lines.get(i);
            int start = out.length();
            if (line.kind == Markdown.Kind.BULLET) out.append("• ");
            int textStart = out.length();
            out.append(line.text);
            int end = out.length();
            int flags = android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE;
            if (line.kind == Markdown.Kind.HEADING && end > start) {
                out.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD), start, end, flags);
                out.setSpan(new android.text.style.RelativeSizeSpan(1.08f), start, end, flags);
            }
            for (int[] bold : line.bold) {
                out.setSpan(new android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                        textStart + bold[0], textStart + bold[1], flags);
            }
            if (i < lines.size() - 1) out.append('\n');
            if (line.kind == Markdown.Kind.BULLET) {
                out.setSpan(new android.text.style.LeadingMarginSpan.Standard(dp(4), dp(18)), start, out.length(),
                        android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
        return out;
    }

    /** Shows the newest streamed text, at most one screen update in flight. */
    private void showStreamed(String soFar, String title, String name) {
        streamed = soFar;
        if (!redrawPosted.compareAndSet(false, true)) return;
        ui.postDelayed(() -> {
            redrawPosted.set(false);
            if (isDestroyed() || isFinishing() || !busy) return;
            if (!answering) {
                answering = true;
                stage(getString(R.string.stage_answering, title, name));
            }
            result.setText(styled(streamed));
        }, 120);
    }

    /** Runs a summary now. {@code job} is set when a scheduled summary needed the app on screen. */
    private void analyse(boolean week, AiJob job) {
        if (SyncWorker.prefs(this).getString("realFile", "").isEmpty()) {
            Snackbar.make(root, R.string.ai_choose_sheet_first, Snackbar.LENGTH_LONG).show();
            return;
        }
        if (!saveSettings(false)) return;
        AnalysisRunner.Model chosen;
        try {
            chosen = AnalysisRunner.model(this);
        } catch (RuntimeException e) {
            showSettings(describe(text, e, ""));
            return;
        }
        LocalDate target = day;
        String title = week ? getString(R.string.title_weekly, longDate(target.minusDays(6)), longDate(target))
                : getString(R.string.title_daily, longDate(target));
        String name = chosen.label(text);
        startedAt = android.os.SystemClock.elapsedRealtime();
        answering = false;
        setBusy(true);
        stage(getString(R.string.stage_auth, title));
        new Thread(() -> {
            String heading, body;
            boolean done = false;
            try {
                body = AnalysisRunner.run(getApplicationContext(), chosen, target, week, new AnalysisRunner.Listener() {
                    @Override public void stage(AnalysisRunner.Stage stage) {
                        runOnUiThread(() -> {
                            if (stage == AnalysisRunner.Stage.READING) AnalysisActivity.this.stage(getString(R.string.stage_reading, title));
                            if (stage == AnalysisRunner.Stage.THINKING) {
                                AnalysisActivity.this.stage(getString(R.string.stage_thinking, title, name));
                                result.setText("");
                            }
                        });
                    }

                    @Override public void partial(String soFar) { showStreamed(soFar, title, name); }
                });
                heading = getString(R.string.result_heading, title, name,
                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date()));
                ai.edit().putString("resultTitle", heading).putString("result", body).apply();
                done = true;
            } catch (Exception e) {
                heading = getString(R.string.result_failed, title);
                body = describe(text, e, chosen.key);
            }
            if (job != null) {
                AiJobs.record(getApplicationContext(), new AiHistory.Entry(System.currentTimeMillis(), job.id, title, name, body,
                        done ? AiHistory.Status.DONE : AiHistory.Status.FAILED));
            }
            String shownHeading = heading, shownBody = body;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                setBusy(false);
                resultTitle.setText(shownHeading);
                result.setText(styled(shownBody));
                render();
            });
        }, "ai-analysis").start();
    }

    // ----- Scheduled summaries -----

    private String jobWhen(AiJob job) {
        String time = LocalTime.of(job.hour, job.minute).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
                .withLocale(Locale.getDefault()));
        String days;
        if (job.days == AiJob.EVERY_DAY) {
            days = getString(R.string.jobs_every_day);
        } else {
            List<String> names = new ArrayList<>();
            for (DayOfWeek d : DayOfWeek.values()) if (job.runsOn(d)) names.add(d.getDisplayName(TextStyle.SHORT, Locale.getDefault()));
            days = String.join(getString(R.string.list_separator), names);
        }
        return getString(R.string.jobs_when, days, time);
    }

    private String conditionText(AiJob.Condition condition) {
        switch (condition) {
            case CHARGING: return getString(R.string.condition_charging);
            case ANY: return getString(R.string.condition_any);
            default: return getString(R.string.condition_charging_or_full);
        }
    }

    private void renderJobs() {
        jobsList.removeAllViews();
        List<AiJob> jobs = AiJobs.load(this);
        for (AiJob job : jobs) {
            View row = LayoutInflater.from(this).inflate(R.layout.item_job, jobsList, false);
            ((TextView) row.findViewById(R.id.job_title)).setText(jobWhen(job));
            ((TextView) row.findViewById(R.id.job_text)).setText(getString(R.string.jobs_detail,
                    getString(job.week ? R.string.jobs_kind_week : R.string.jobs_kind_day), conditionText(job.condition)));
            MaterialSwitch toggle = row.findViewById(R.id.job_switch);
            toggle.setChecked(job.enabled);
            toggle.setContentDescription(jobWhen(job));
            toggle.setOnCheckedChangeListener((button, on) -> {
                if (on == job.enabled) return;
                Runnable apply = () -> {
                    job.enabled = on;
                    AiJobs.save(this, jobs);
                    AiJobs.reschedule(this, job);
                    if (on) askNotifications();
                    renderJobs();
                };
                if (on && source.costsMoney()) {
                    new MaterialAlertDialogBuilder(this)
                            .setTitle(R.string.jobs_cloud_title)
                            .setMessage(R.string.jobs_cloud_text)
                            .setNegativeButton(R.string.cancel, (d, w) -> toggle.setChecked(false))
                            .setOnCancelListener(d -> toggle.setChecked(false))
                            .setPositiveButton(R.string.cloud_confirm_ok, (d, w) -> apply.run())
                            .show();
                } else {
                    apply.run();
                }
            });
            row.setOnClickListener(v -> editJob(jobs, job));
            jobsList.addView(row);
        }
    }

    private void askNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notifyPermission.launch(android.Manifest.permission.POST_NOTIFICATIONS);
        }
    }

    private void editJob(List<AiJob> jobs, AiJob job) {
        View form = LayoutInflater.from(this).inflate(R.layout.dialog_job, null);
        MaterialButtonToggleGroup kind = form.findViewById(R.id.job_kind);
        kind.check(job.week ? R.id.job_weekly : R.id.job_daily);
        int[] time = {job.hour, job.minute};
        MaterialButton timeButton = form.findViewById(R.id.job_time);
        Runnable showTime = () -> timeButton.setText(LocalTime.of(time[0], time[1])
                .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale.getDefault())));
        showTime.run();
        timeButton.setOnClickListener(v -> {
            MaterialTimePicker picker = new MaterialTimePicker.Builder()
                    .setTimeFormat(android.text.format.DateFormat.is24HourFormat(this) ? TimeFormat.CLOCK_24H : TimeFormat.CLOCK_12H)
                    .setHour(time[0]).setMinute(time[1]).setTitleText(R.string.jobs_time).build();
            picker.addOnPositiveButtonClickListener(p -> {
                time[0] = picker.getHour();
                time[1] = picker.getMinute();
                showTime.run();
            });
            picker.show(getSupportFragmentManager(), "job-time");
        });
        ChipGroup daysGroup = form.findViewById(R.id.job_days);
        List<Chip> chips = new ArrayList<>();
        for (DayOfWeek d : DayOfWeek.values()) {
            Chip chip = new Chip(this, null, com.google.android.material.R.attr.chipStyle);
            chip.setCheckable(true);
            chip.setText(d.getDisplayName(TextStyle.SHORT, Locale.getDefault()));
            chip.setChecked(job.runsOn(d));
            chips.add(chip);
            daysGroup.addView(chip);
        }
        RadioGroup condition = form.findViewById(R.id.job_condition);
        condition.check(job.condition == AiJob.Condition.CHARGING ? R.id.condition_charging
                : job.condition == AiJob.Condition.ANY ? R.id.condition_any : R.id.condition_full);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.jobs_edit)
                .setView(form)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save_settings, (d, w) -> {
                    job.week = kind.getCheckedButtonId() == R.id.job_weekly;
                    job.hour = time[0];
                    job.minute = time[1];
                    int days = 0;
                    for (int i = 0; i < chips.size(); i++) if (chips.get(i).isChecked()) days |= 1 << i;
                    job.days = days == 0 ? AiJob.EVERY_DAY : days;
                    int picked = condition.getCheckedRadioButtonId();
                    job.condition = picked == R.id.condition_charging ? AiJob.Condition.CHARGING
                            : picked == R.id.condition_any ? AiJob.Condition.ANY : AiJob.Condition.CHARGING_OR_FULL;
                    AiJobs.save(this, jobs);
                    AiJobs.reschedule(this, job);
                    renderJobs();
                })
                .show();
    }

    private void showHistory() {
        List<AiHistory.Entry> entries = AiJobs.history(this);
        if (entries.isEmpty()) {
            Snackbar.make(root, R.string.jobs_history_empty, Snackbar.LENGTH_LONG).show();
            return;
        }
        String[] labels = new String[entries.size()];
        for (int i = 0; i < entries.size(); i++) {
            AiHistory.Entry e = entries.get(i);
            int status = e.status == AiHistory.Status.DONE ? R.string.history_done : e.status == AiHistory.Status.SKIPPED
                    ? R.string.history_skipped : e.status == AiHistory.Status.OPEN_APP ? R.string.history_open_app : R.string.history_failed;
            labels[i] = getString(R.string.history_line, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                    .format(new Date(e.at)), getString(status), e.title);
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.jobs_history)
                .setItems(labels, (d, which) -> showEntry(entries.get(which)))
                .setNegativeButton(R.string.close, null)
                .show();
    }

    private void showEntry(AiHistory.Entry entry) {
        resultTitle.setText(entry.model.isEmpty() ? entry.title : getString(R.string.result_heading, entry.title, entry.model,
                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date(entry.at))));
        result.setText(styled(entry.body));
        render();
    }

    // ----- Another AI -----

    /** A prompt that lets ChatGPT, Gemini, Claude or another AI read the sheet; null (and a message) without a sheet. */
    private String otherAiPrompt() {
        String file = SyncWorker.prefs(this).getString("realFile", "");
        if (file.isEmpty()) {
            Snackbar.make(root, R.string.ai_choose_sheet_first, Snackbar.LENGTH_LONG).show();
            return null;
        }
        return SheetPrompt.build(file, AiAnalysis.language(Locale.getDefault()), SyncWorker.zone().getId());
    }

    /** An error from the sheet, Google sign-in or the model, in the phone's language and without the key. */
    static String describe(Text text, Exception e, String secret) {
        Throwable cause = e instanceof java.util.concurrent.ExecutionException && e.getCause() != null ? e.getCause() : e;
        if (cause instanceof AiClient.AiError error) return AiAnalysis.scrub(error.explain(text), secret);
        if (cause instanceof UserMessage message) return AiAnalysis.scrub(UserMessage.text(text, message), secret);
        if (cause instanceof Sheets.HttpError http) return text.get(R.string.err_sheet_http, http.status);
        if (cause instanceof java.util.concurrent.TimeoutException) return text.get(R.string.err_auth_timeout);
        if (cause instanceof java.net.SocketTimeoutException) return text.get(R.string.err_model_timeout);
        if (cause instanceof java.net.UnknownHostException) return text.get(R.string.err_no_host);
        if (cause instanceof javax.net.ssl.SSLException) return text.get(R.string.err_https);
        if (cause instanceof java.net.ConnectException) return text.get(R.string.err_connect);
        if (cause instanceof com.google.android.gms.common.api.ApiException) return text.get(R.string.err_google_auth);
        String message = cause.getMessage();
        return AiAnalysis.scrub(message == null || message.isEmpty() ? cause.getClass().getSimpleName() : message, secret);
    }

    private void setBusy(boolean value) {
        busy = value;
        if (!value) {
            startedAt = 0;
            ui.removeCallbacks(tick);
        }
        working.setVisibility(value && startedAt != 0 ? View.VISIBLE : View.GONE);
        render();
    }
}
