package dev.watchhealth.sync;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.tasks.Tasks;
import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.button.MaterialButtonToggleGroup;
import com.google.android.material.progressindicator.LinearProgressIndicator;
import com.google.android.material.snackbar.Snackbar;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.text.DateFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/**
 * Reads the Daily tab of the private health sheet and asks the model the person set up
 * (endpoint, key, model) for a daily or weekly summary. Only that period's numbers and the
 * baseline averages are sent; the key stays encrypted on this phone.
 */
public final class AnalysisActivity extends AppCompatActivity {
    private Text text;
    private View root;
    private TextInputEditText endpoint, model, key;
    private TextInputLayout keyLayout;
    private TextView settingsStatus, dateLabel, periodHint, resultTitle, result;
    private MaterialButton save, test, clear, previous, next, analyse, copy, share;
    private MaterialButtonToggleGroup period;
    private SharedPreferences ai;
    private LocalDate day;
    private boolean busy;
    private LinearProgressIndicator working;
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
        LocalDate today = LocalDate.now(SyncWorker.TAIPEI);
        day = saved != null && saved.containsKey("day") ? LocalDate.parse(saved.getString("day")) : today.minusDays(1);

        endpoint = findViewById(R.id.endpoint);
        model = findViewById(R.id.model);
        key = findViewById(R.id.key);
        keyLayout = findViewById(R.id.key_layout);
        endpoint.setText(ai.getString("endpoint", ""));
        model.setText(ai.getString("model", ""));
        settingsStatus = findViewById(R.id.settings_status);
        save = findViewById(R.id.save);
        test = findViewById(R.id.test);
        clear = findViewById(R.id.clear);
        save.setOnClickListener(v -> saveSettings(true));
        test.setOnClickListener(v -> testConnection());
        clear.setOnClickListener(v -> {
            SecretStore.clearKey(this);
            key.setText("");
            showSettings(getString(R.string.key_cleared));
        });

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
        analyse.setOnClickListener(v -> analyse(period.getCheckedButtonId() == R.id.period_week));

        resultTitle = findViewById(R.id.result_title);
        resultTitle.setText(ai.getString("resultTitle", getString(R.string.result_none)));
        working = findViewById(R.id.working);
        result = findViewById(R.id.result);
        result.setText(styled(ai.getString("result", "")));
        copy = findViewById(R.id.copy);
        share = findViewById(R.id.share);
        copy.setOnClickListener(v -> {
            ClipboardManager clipboard = getSystemService(ClipboardManager.class);
            if (clipboard == null || result.getText().length() == 0) return;
            clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.ai_title), shareText()));
            Snackbar.make(root, R.string.copied, Snackbar.LENGTH_SHORT).show();
        });
        share.setOnClickListener(v -> {
            if (result.getText().length() == 0) return;
            startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, shareText()), getString(R.string.share)));
        });
        render();
    }

    private String shareText() { return resultTitle.getText() + "\n\n" + result.getText(); }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("day", day.toString());
        out.putBoolean("week", period.getCheckedButtonId() == R.id.period_week);
    }

    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    /** "Sun, Dec 27, 2026" in the phone's language. */
    static String longDate(LocalDate day) {
        return day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(Locale.getDefault()))
                + " " + AiAnalysis.weekday(day, Locale.getDefault());
    }

    private void render() {
        LocalDate today = LocalDate.now(SyncWorker.TAIPEI);
        if (day.isAfter(today)) day = today;
        String date = longDate(day);
        dateLabel.setText(day.equals(today) ? getString(R.string.date_today, date)
                : day.equals(today.minusDays(1)) ? getString(R.string.date_yesterday, date) : date);
        boolean week = period.getCheckedButtonId() == R.id.period_week;
        periodHint.setText(week ? getString(R.string.period_week_hint, longDate(day.minusDays(6)), longDate(day))
                : getString(R.string.period_day_hint));
        next.setEnabled(!busy && day.isBefore(today));
        for (View view : new View[]{save, test, previous, analyse, period}) view.setEnabled(!busy);
        clear.setEnabled(!busy && SecretStore.hasKey(this));
        copy.setEnabled(result.getText().length() > 0);
        share.setEnabled(result.getText().length() > 0);
        keyLayout.setHint(SecretStore.hasKey(this) ? R.string.key_saved_hint : R.string.key_hint);
        if (settingsStatus.getText().length() == 0) {
            settingsStatus.setText(configured() ? R.string.settings_saved : R.string.settings_fill);
        }
    }

    private boolean configured() {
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

    /** Saves what is typed. Returns false (and says why) when something is missing or invalid. */
    private boolean saveSettings(boolean announce) {
        String url;
        try {
            url = AiAnalysis.endpoint(typed(endpoint));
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
                SecretStore.saveKey(this, typedKey);
            } catch (java.security.GeneralSecurityException e) {
                showSettings(getString(R.string.key_store_failed));
                return false;
            }
            key.setText("");
        }
        if (!SecretStore.hasKey(this)) {
            showSettings(getString(R.string.ai_key_missing));
            return false;
        }
        ai.edit().putString("endpoint", typed(endpoint)).putString("model", name).apply();
        if (announce) showSettings(getString(R.string.settings_saved_url, url));
        return true;
    }

    /** Instructions for the model, asking for an answer in the phone's language. */
    private static String system() {
        return AiAnalysis.system(AiAnalysis.language(Locale.getDefault()), SyncWorker.TAIPEI.getId());
    }

    private void testConnection() {
        if (!saveSettings(false)) return;
        setBusy(true);
        showSettings(getString(R.string.testing));
        String url = AiAnalysis.endpoint(ai.getString("endpoint", ""));
        String name = ai.getString("model", "");
        new Thread(() -> {
            String line;
            String secret = SecretStore.loadKey(getApplicationContext());
            try {
                String answer = AiClient.chat(url, secret, name, "Reply with the single word OK.", "Connection test.");
                line = getString(R.string.test_ok, name, AiAnalysis.scrub(answer, secret));
            } catch (Exception e) {
                line = getString(R.string.test_failed, describe(text, e, secret));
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
    private void showStreamed(String soFar, String secret, String title, String name) {
        streamed = AiAnalysis.mask(soFar, secret);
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

    private void analyse(boolean week) {
        SharedPreferences state = SyncWorker.prefs(this);
        String file = state.getString("realFile", "");
        if (file.isEmpty()) {
            Snackbar.make(root, R.string.ai_choose_sheet_first, Snackbar.LENGTH_LONG).show();
            return;
        }
        if (!saveSettings(false)) return;
        LocalDate target = day;
        String title = week ? getString(R.string.title_weekly, longDate(target.minusDays(6)), longDate(target))
                : getString(R.string.title_daily, longDate(target));
        startedAt = android.os.SystemClock.elapsedRealtime();
        answering = false;
        setBusy(true);
        stage(getString(R.string.stage_auth, title));
        String url = AiAnalysis.endpoint(ai.getString("endpoint", ""));
        String name = ai.getString("model", "");
        String system = system();
        new Thread(() -> {
            String secret = SecretStore.loadKey(getApplicationContext());
            String heading, body;
            try {
                AuthorizationResult auth = Tasks.await(Identity.getAuthorizationClient(getApplicationContext())
                        .authorize(SyncWorker.request(false)), 45, TimeUnit.SECONDS);
                if (auth.hasResolution() || auth.getAccessToken() == null)
                    throw new UserMessage(R.string.ai_reauthorize);
                runOnUiThread(() -> stage(getString(R.string.stage_reading, title)));
                LocalDate from = target.minusDays(week ? 6 + AiAnalysis.WEEKLY_BASELINE_DAYS : AiAnalysis.DAILY_BASELINE_DAYS);
                List<List<String>> table = new SheetBook(auth.getAccessToken()).readDaily(file, from, target);
                TreeMap<LocalDate, Map<String, String>> days = AiAnalysis.days(table);
                String prompt = week ? AiAnalysis.weeklyPrompt(days, target) : AiAnalysis.dailyPrompt(days, target);
                runOnUiThread(() -> {
                    stage(getString(R.string.stage_thinking, title, name));
                    result.setText("");
                });
                body = AiAnalysis.mask(AiClient.chat(url, secret, name, system, prompt,
                        soFar -> showStreamed(soFar, secret, title, name)), secret);
                heading = getString(R.string.result_heading, title, name,
                        DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date()));
                ai.edit().putString("resultTitle", heading).putString("result", body).apply();
            } catch (Exception e) {
                heading = getString(R.string.result_failed, title);
                body = describe(text, e, secret);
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
