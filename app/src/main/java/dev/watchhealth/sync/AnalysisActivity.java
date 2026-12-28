package dev.watchhealth.sync;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.ComponentActivity;

import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.tasks.Tasks;

import java.text.DateFormat;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;

/**
 * Reads the Daily tab of the private health sheet and asks the model the person set up
 * (endpoint, key, model) for a daily or weekly summary. Only that period's numbers and the
 * baseline averages are sent; the key stays encrypted on this phone.
 */
public final class AnalysisActivity extends ComponentActivity {
    private static final int INK = Color.rgb(26, 48, 50);
    private LinearLayout content;
    private EditText endpoint, model, key;
    private TextView settingsStatus, dateLabel, resultTitle, result;
    private Button save, test, clear, previous, next, daily, weekly, copy;
    private SharedPreferences ai;
    private LocalDate day;
    private boolean busy;
    private ProgressBar working;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
    /** What the running analysis is doing, shown with the seconds since it started. */
    private String stage = "";
    private long startedAt;
    /** Latest streamed answer and whether a screen update for it is already posted. */
    private volatile String streamed;
    private final java.util.concurrent.atomic.AtomicBoolean redrawPosted = new java.util.concurrent.atomic.AtomicBoolean();
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (!busy || startedAt == 0) return;
            long seconds = (android.os.SystemClock.elapsedRealtime() - startedAt) / 1000;
            resultTitle.setText(stage + "（" + seconds + " 秒）");
            ui.postDelayed(this, 1000);
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        ScrollView scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        scroll.setBackgroundColor(Color.rgb(244, 249, 248));
        scroll.setOnApplyWindowInsetsListener((view, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout()
                    | WindowInsets.Type.ime());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        int pad = dp(22);
        content.setPadding(pad, pad, pad, pad);
        scroll.addView(content);
        setContentView(scroll);
        ai = SecretStore.prefs(this);
        LocalDate today = LocalDate.now(SyncWorker.TAIPEI);
        day = saved != null && saved.containsKey("day") ? LocalDate.parse(saved.getString("day")) : today.minusDays(1);

        label("AI 身體分析", 28);
        label("讀取私人健康試算表的 Daily 分頁，把那一天（或那 7 天）的數字和之前的平均值，送到你設定的模型產生摘要。"
                + "支援 OpenAI 相容的 chat/completions（OpenAI、Gemini、OpenRouter、LiteLLM 等）。"
                + "API key 用 Android Keystore 加密只存在這支手機，不會寫進試算表。", 15);

        label("模型設定", 21);
        endpoint = field("Endpoint，例如 https://api.openai.com/v1", InputType.TYPE_TEXT_VARIATION_URI);
        endpoint.setText(ai.getString("endpoint", ""));
        model = field("Model，例如 gpt-4o-mini", InputType.TYPE_CLASS_TEXT);
        model.setText(ai.getString("model", ""));
        key = field("", InputType.TYPE_TEXT_VARIATION_PASSWORD);
        save = button("儲存設定", v -> saveSettings(true));
        test = button("測試連線", v -> testConnection());
        clear = button("清除已存的 API key", v -> {
            SecretStore.clearKey(this);
            key.setText("");
            showSettings("已清除 API key。");
        });
        settingsStatus = label("", 14);

        label("分析", 21);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        content.addView(row);
        previous = new Button(this);
        previous.setText("◀");
        previous.setOnClickListener(v -> moveDay(-1));
        dateLabel = new TextView(this);
        dateLabel.setTextColor(INK);
        dateLabel.setTextSize(18);
        dateLabel.setGravity(android.view.Gravity.CENTER);
        next = new Button(this);
        next.setText("▶");
        next.setOnClickListener(v -> moveDay(1));
        row.addView(previous);
        row.addView(dateLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(next);
        daily = button("每日摘要（這一天）", v -> analyse(false));
        weekly = button("每週摘要（到這一天為止的 7 天）", v -> analyse(true));
        resultTitle = label(ai.getString("resultTitle", "還沒有摘要。預設分析昨天；今天的資料還在累積。"), 15);
        working = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        working.setIndeterminate(true);
        working.setVisibility(View.GONE);
        content.addView(working);
        result = label("", 16);
        result.setText(styled(ai.getString("result", "")));
        result.setTextIsSelectable(true);
        copy = button("複製摘要", v -> {
            ClipboardManager clipboard = getSystemService(ClipboardManager.class);
            if (clipboard == null || result.getText().length() == 0) return;
            clipboard.setPrimaryClip(ClipData.newPlainText("AI 身體摘要", resultTitle.getText() + "\n\n" + result.getText()));
            Toast.makeText(this, "已複製。", Toast.LENGTH_SHORT).show();
        });
        render();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("day", day.toString());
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

    private EditText field(String hint, int variation) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | variation);
        field.setTextColor(INK);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        content.addView(field);
        return field;
    }

    private Button button(String title, View.OnClickListener click) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setOnClickListener(click);
        content.addView(button);
        return button;
    }

    private void render() {
        LocalDate today = LocalDate.now(SyncWorker.TAIPEI);
        if (day.isAfter(today)) day = today;
        dateLabel.setText(day + "（" + AiAnalysis.weekday(day) + "）" + (day.equals(today) ? " 今天" : ""));
        next.setEnabled(!busy && day.isBefore(today));
        for (Button button : new Button[]{save, test, clear, previous, daily, weekly}) button.setEnabled(!busy);
        clear.setEnabled(!busy && SecretStore.hasKey(this));
        copy.setEnabled(result.getText().length() > 0);
        key.setHint(SecretStore.hasKey(this) ? "API key 已儲存（留空就不變）" : "API key");
        if (settingsStatus.getText().length() == 0) {
            settingsStatus.setText(configured() ? "設定已儲存。" : "填好 endpoint、model 和 API key 後按「儲存設定」。");
        }
    }

    private boolean configured() {
        return !ai.getString("endpoint", "").isEmpty() && !ai.getString("model", "").isEmpty() && SecretStore.hasKey(this);
    }

    private void moveDay(int delta) {
        day = day.plusDays(delta);
        render();
    }

    private void showSettings(String text) {
        settingsStatus.setText(text);
        render();
    }

    /** Saves what is typed. Returns false (and says why) when something is missing or invalid. */
    private boolean saveSettings(boolean announce) {
        String url;
        try {
            url = AiAnalysis.endpoint(endpoint.getText().toString());
        } catch (IllegalArgumentException e) {
            showSettings(e.getMessage());
            return false;
        }
        String name = model.getText().toString().trim();
        if (name.isEmpty()) {
            showSettings("請填 model 名稱。");
            return false;
        }
        String typedKey = key.getText().toString().trim();
        if (!typedKey.isEmpty()) {
            try {
                SecretStore.saveKey(this, typedKey);
            } catch (java.security.GeneralSecurityException e) {
                showSettings("這支手機無法加密儲存 API key（Keystore 錯誤），沒有儲存。");
                return false;
            }
            key.setText("");
        }
        if (!SecretStore.hasKey(this)) {
            showSettings("請填 API key。");
            return false;
        }
        ai.edit().putString("endpoint", endpoint.getText().toString().trim()).putString("model", name).apply();
        if (announce) showSettings("設定已儲存。實際送出的網址：" + url);
        return true;
    }

    private void testConnection() {
        if (!saveSettings(false)) return;
        setBusy(true);
        showSettings("測試連線中…");
        String url = AiAnalysis.endpoint(ai.getString("endpoint", ""));
        String name = ai.getString("model", "");
        new Thread(() -> {
            String text;
            String secret = SecretStore.loadKey(getApplicationContext());
            try {
                String answer = AiClient.chat(url, secret, name, "只回覆「連線成功」四個字。");
                text = "連線成功（" + name + "）：" + AiAnalysis.scrub(answer, secret);
            } catch (Exception e) {
                text = "連線失敗：" + describe(e, secret);
            }
            String shown = text;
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
    private void stage(String text) {
        stage = text;
        resultTitle.setText(text);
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
    private void showStreamed(String soFar, String secret) {
        streamed = AiAnalysis.mask(soFar, secret);
        if (!redrawPosted.compareAndSet(false, true)) return;
        ui.postDelayed(() -> {
            redrawPosted.set(false);
            if (isDestroyed() || isFinishing() || !busy) return;
            if (!stage.endsWith("回覆中…")) stage(stage.replace("分析中…", "回覆中…"));
            result.setText(styled(streamed));
        }, 120);
    }

    private void analyse(boolean week) {
        SharedPreferences state = SyncWorker.prefs(this);
        String file = state.getString("realFile", "");
        if (file.isEmpty()) {
            Toast.makeText(this, "請先在主畫面選好私人健康試算表。", Toast.LENGTH_LONG).show();
            return;
        }
        if (!saveSettings(false)) return;
        LocalDate target = day;
        String title = week ? "每週摘要 " + target.minusDays(6) + " 到 " + target : "每日摘要 " + target + "（" + AiAnalysis.weekday(target) + "）";
        startedAt = android.os.SystemClock.elapsedRealtime();
        setBusy(true);
        stage(title + "：取得 Google 授權…");
        String url = AiAnalysis.endpoint(ai.getString("endpoint", ""));
        String name = ai.getString("model", "");
        new Thread(() -> {
            String secret = SecretStore.loadKey(getApplicationContext());
            String heading, body;
            try {
                AuthorizationResult auth = Tasks.await(Identity.getAuthorizationClient(getApplicationContext())
                        .authorize(SyncWorker.request(false)), 45, TimeUnit.SECONDS);
                if (auth.hasResolution() || auth.getAccessToken() == null)
                    throw new IllegalStateException("需要重新授權 Google。請在主畫面重新選擇私人健康試算表。");
                runOnUiThread(() -> stage(title + "：讀取試算表 Daily 分頁…"));
                LocalDate from = target.minusDays(week ? 6 + AiAnalysis.WEEKLY_BASELINE_DAYS : AiAnalysis.DAILY_BASELINE_DAYS);
                List<List<String>> table = new SheetBook(auth.getAccessToken()).readDaily(file, from, target);
                TreeMap<LocalDate, Map<String, String>> days = AiAnalysis.days(table);
                String prompt = week ? AiAnalysis.weeklyPrompt(days, target) : AiAnalysis.dailyPrompt(days, target);
                runOnUiThread(() -> {
                    stage(title + "：" + name + " 分析中…");
                    result.setText("");
                });
                body = AiAnalysis.mask(AiClient.chat(url, secret, name, prompt, soFar -> showStreamed(soFar, secret)), secret);
                heading = title + " · " + name + " · " + DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(new Date());
                ai.edit().putString("resultTitle", heading).putString("result", body).apply();
            } catch (Exception e) {
                heading = title + "：沒有完成";
                body = describe(e, secret);
            }
            String shownHeading = heading, shownBody = body;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                setBusy(false);
                resultTitle.setText(shownHeading);
                result.setText(styled(shownBody));
            });
        }, "ai-analysis").start();
    }

    private static String describe(Exception e, String secret) {
        Throwable cause = e instanceof java.util.concurrent.ExecutionException && e.getCause() != null ? e.getCause() : e;
        if (cause instanceof AiClient.AiError || cause instanceof IllegalStateException || cause instanceof IllegalArgumentException)
            return AiAnalysis.scrub(cause.getMessage(), secret);
        if (cause instanceof Sheets.HttpError http) return "讀取試算表失敗（Google HTTP " + http.status + "）。請在主畫面確認同步正常。";
        if (cause instanceof java.util.concurrent.TimeoutException) return "Google 授權逾時，請再試一次。";
        if (cause instanceof java.net.SocketTimeoutException) return "連線逾時，模型太久沒有回應，請再試一次或換一個較快的 model。";
        if (cause instanceof java.net.UnknownHostException) return "找不到伺服器，請檢查網路和 endpoint。";
        if (cause instanceof javax.net.ssl.SSLException) return "HTTPS 連線失敗，請檢查 endpoint。";
        if (cause instanceof com.google.android.gms.common.api.ApiException) return "Google 授權失敗，請在主畫面重新選擇私人健康試算表。";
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
