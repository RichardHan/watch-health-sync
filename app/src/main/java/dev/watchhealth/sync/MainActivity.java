package dev.watchhealth.sync;

import android.app.AlertDialog;
import androidx.activity.ComponentActivity;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import android.app.usage.UsageStatsManager;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.ApiException;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import java.text.DateFormat;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;

public final class MainActivity extends ComponentActivity {
    private static final int PICK = 101, PICK_REAL = 102;
    private static final int INK = Color.rgb(26, 48, 50);
    private LinearLayout content;
    private TextView status, realStatus, previewStatus, inventoryStatus, backgroundStatus;
    private Button inventoryButton;
    private Button realAllow, realSelect, realRun, realStop, realInterval;
    private ProgressBar realProgress;
    private TextView realStep;
    /** Latest real-sync work list from WorkManager, and when the button was last tapped. */
    private List<WorkInfo> realWork = List.of();
    private long tappedAt;
    private Runnable requestHealth;
    private Button previewButton;
    private Button select, run, delayed;
    private SharedPreferences state;
    private final SharedPreferences.OnSharedPreferenceChangeListener listener = (prefs, key) -> render();
    private TextView bodyStatus;
    private Button bodyAllow, bodyCheck;
    private final ActivityResultLauncher<String> notifyPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                // Once Android stops showing the dialog, the only way left is the app's notification settings.
                if (!granted) openNotificationSettings();
                render();
            });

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
        label(getApplicationInfo().loadLabel(getPackageManager()).toString(), 30);
        button("AI 身體分析（每日／每週摘要）", v -> startActivity(new Intent(this, AnalysisActivity.class)));
        Runnable foreground = WatchHealth.register(this, false, this::previewHealth);
        requestHealth = WatchHealth.register(this, true, () -> {
            SharedPreferences.Editor edit = state.edit()
                    .putString("realStatus", "If permissions were granted, choose your private health spreadsheet next.").remove("realStatusAt");
            // New permissions (for example older history) may reveal more days: rescan from the oldest record.
            SyncWorker.resetBackfill(edit);
            edit.apply();
            if (state.getBoolean("realEnabled", false)) SyncWorker.queueReal(this);
            render();
        });
        label("Real watch data", 21);
        label("讀取 Health Connect 中所有可讀的健康項目（步數、距離、熱量、心率、HRV、血氧、呼吸、睡眠分期、運動、體重體脂、血壓、血糖、體溫、VO2 max 等），從最早一筆寫到今天，每天一列寫進 Daily、每小時一列寫進 Hourly，之後依下面設定的頻率在背景更新（預設每小時）。在允許畫面請按「全部允許」，並允許「讀取過去的資料」才能拿到 30 天以前的紀錄。選好一張獨立的私人試算表前不會同步。只用你自己的 Google OAuth 專案。", 16);
        previewButton = button("Preview real data on this phone", v -> {
            if (WatchHealth.available(this)) foreground.run();
            else previewStatus.setText("Health Connect is not available.");
        });
        previewStatus = label("Preview stays on this phone. No Google sign-in or background access needed.", 15);
        realAllow = button("1. 允許 Health Connect 全部項目", v -> {
            if (WatchHealth.available(this)) requestHealth.run();
            else state.edit().putString("realStatus", "Health Connect is not available on this phone.").remove("realStatusAt").apply();
        });
        realSelect = button("2. Choose private health sheet", v -> confirmReal());
        realRun = button("Sync real data now", v -> syncNow());
        realStop = button("Stop real sync", v -> SyncWorker.stopReal(this));
        realProgress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        realProgress.setVisibility(View.GONE);
        content.addView(realProgress);
        realStep = label("", 16);
        realStep.setTypeface(null, android.graphics.Typeface.BOLD);
        realStep.setVisibility(View.GONE);
        realStatus = label("", 16);
        realInterval = button("", v -> chooseInterval());
        backgroundStatus = label("", 15);
        button("允許背景執行（不受電池最佳化限制）", v -> allowBackground());
        label("三星手機另外要到「設定 › 電池 › 背景使用限制」，確認本 App 不在「睡眠中的應用程式」或「深度睡眠中的應用程式」，並可加入「永不睡眠的應用程式」。", 14);
        label("睡眠和靜止心率提醒", 21);
        label("睡眠或靜止心率連續 3 天偏離你自己前 28 天的平常範圍時，手機會跳通知：睡太少或睡太多、靜止心率偏高。"
                + "只在手機上讀 Health Connect，不讀也不改試算表。靜止心率用睡眠中的心率估計，因為三星沒有把靜止心率寫進 Health Connect。"
                + "前 28 天要有 14 天以上的資料才會開始判斷。這是提醒你留意，不是醫療判斷。", 15);
        bodyAllow = button("開啟提醒通知", v -> allowAlerts());
        bodyCheck = button("現在檢查一次", v -> checkBody());
        bodyStatus = label("", 15);
        inventoryButton = button("盤點手機上的健康資料（只讀，不上傳）", v -> inventory());
        inventoryStatus = label("列出每種資料近 30 天有幾筆、最早一筆是哪天。只顯示在手機上。", 15);
        TextView oauth = label(OAuthClientInfo.setupText(this), 14);
        oauth.setTextIsSelectable(true);
        button("Copy package and SHA-1", v -> copyOAuthInfo());
        label("Synthetic data test", 21);
        label("Choose a private Google Sheet you own. The app writes six sample summaries to the Synthetic summaries tab and checks them daily.", 16);
        select = button("Choose private test sheet", v -> choose(false));
        run = button("Sync now", v -> SyncWorker.queue(this, 0));
        delayed = button("Test sync in 1 minute", v -> SyncWorker.queue(this, 1));
        status = label("", 16);
        label("Sample preview", 22);
        for (List<String> row : Summaries.fixtures(LocalDate.now(SyncWorker.TAIPEI))) {
            boolean sleep = row.get(0).endsWith("/sleep");
            label(row.get(2) + " · " + (sleep ? row.get(7) + " min sleep" :
                    row.get(4) + " steps · " + row.get(5) + " bpm"), 15);
        }
        WorkManager.getInstance(this).getWorkInfosByTagLiveData(SyncWorker.TAG_REAL).observe(this, infos -> {
            realWork = infos == null ? List.of() : infos;
            showRealWork();
        });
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
        if (state.getBoolean("realEnabled", false)) SyncWorker.scheduleReal(this);
        render();
    }
    @Override protected void onResume() {
        super.onResume();
        render();
    }
    @Override protected void onStop() {
        state.unregisterOnSharedPreferenceChangeListener(listener);
        super.onStop();
    }
    private void render() {
        boolean realActive = state.getBoolean("realEnabled", false);
        realStop.setEnabled(realActive);
        long lastReal = state.getLong("realVerified", 0);
        realStatus.setText(lastResult() + "\nLast verified real sync: "
                + (lastReal == 0 ? "Never" : DateFormat.getDateTimeInstance().format(new Date(lastReal))));
        realInterval.setText("背景同步頻率：每 " + SyncInterval.label(SyncWorker.interval(this)) + "（按這裡更改）");
        backgroundStatus.setText(backgroundText());
        showRealWork();
        long bodyChecked = state.getLong("bodyChecked", 0);
        bodyStatus.setText(state.getString("bodyStatus", "還沒檢查過。真實同步補完歷史資料後，每 6 小時自動檢查一次。")
                + "\n上次檢查：" + (bodyChecked == 0 ? "還沒有" : DateFormat.getDateTimeInstance().format(new Date(bodyChecked))));
        bodyAllow.setText(BodyAlerts.allowed(this) ? "提醒通知已開啟" : "開啟提醒通知");
        boolean connected = state.contains("file");
        boolean active = connected && !state.getBoolean("paused", false);
        run.setEnabled(active);
        delayed.setEnabled(active);
        if (connected) select.setEnabled(!active);
        long verified = state.getLong("verified", 0);
        status.setText(state.getString("status", "Waiting for sheet selection") + "\nLast verified sync: "
                + (verified == 0 ? "Never" : DateFormat.getDateTimeInstance().format(new Date(verified))));
    }
    private void previewHealth() {
        if (isDestroyed() || isFinishing()) return;
        previewButton.setEnabled(false);
        previewStatus.setText("Reading the last three complete Taipei days…");
        new Thread(() -> {
            String summary;
            try {
                List<List<String>> rows = WatchHealth.completedDays(
                        getApplicationContext(), LocalDate.now(SyncWorker.TAIPEI));
                StringBuilder view = new StringBuilder("Samsung Health · local preview");
                for (List<String> row : rows) {
                    view.append("\n").append(row.get(2), 0, 10)
                            .append(" · steps ").append(shown(row.get(4)))
                            .append(" · heart rate (median bpm) ").append(shown(row.get(5)))
                            .append(" · sleep (min) ").append(shown(row.get(7)));
                }
                summary = rows.isEmpty()
                        ? "No Samsung Health data for the last three complete Taipei days. Check Samsung Health write permissions in Health Connect."
                        : view.toString();
            } catch (RuntimeException e) {
                summary = "Could not read Samsung Health. Check that steps, heart rate and sleep are allowed in Health Connect.";
            }
            String result = summary;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                previewStatus.setText(result);
                previewButton.setEnabled(true);
            });
        }, "health-local-preview").start();
    }
    private void inventory() {
        if (!WatchHealth.available(this)) {
            inventoryStatus.setText("Health Connect is not available.");
            return;
        }
        inventoryButton.setEnabled(false);
        inventoryStatus.setText("盤點中…");
        new Thread(() -> {
            String text;
            try {
                text = WatchHealth.inventory(getApplicationContext());
            } catch (RuntimeException e) {
                text = "盤點失敗。請先按「1. 允許 Health Connect 全部項目」。";
            }
            String result = text;
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                inventoryStatus.setText(result);
                inventoryButton.setEnabled(true);
            });
        }, "health-inventory").start();
    }

    private void allowAlerts() {
        if (BodyAlerts.allowed(this)) {
            android.widget.Toast.makeText(this, "提醒通知已經開啟。", android.widget.Toast.LENGTH_SHORT).show();
        } else if (android.os.Build.VERSION.SDK_INT >= 33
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
            android.widget.Toast.makeText(this, "請到系統設定開啟本 App 的通知。", android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /** Runs the sleep and resting heart-rate check now; a new run of off days also notifies. */
    private void checkBody() {
        if (!WatchHealth.available(this)) {
            bodyStatus.setText("Health Connect is not available.");
            return;
        }
        bodyCheck.setEnabled(false);
        bodyStatus.setText("檢查中…");
        new Thread(() -> {
            try {
                BodyAlerts.run(getApplicationContext());
            } catch (RuntimeException e) {
                state.edit().putString("bodyStatus", "讀不到 Health Connect。請先按「1. 允許 Health Connect 全部項目」。").apply();
            }
            runOnUiThread(() -> {
                if (isDestroyed() || isFinishing()) return;
                bodyCheck.setEnabled(true);
                render();
            });
        }, "body-alert-check").start();
    }

    /** The last real-sync result with when it ended, for example "11:07:12 完成：…". */
    private String lastResult() {
        String text = state.getString("realStatus", "Real sync is off");
        long at = state.getLong("realStatusAt", 0);
        if (at == 0 || !state.getBoolean("realEnabled", false)) return text;
        String outcome = state.getString("realOutcome", "done");
        String word = "failed".equals(outcome) ? "失敗" : "retry".equals(outcome) ? "暫時失敗，會自動重試"
                : "partial".equals(outcome) ? "寫完一段" : "完成";
        return "上次結果（" + DateFormat.getTimeInstance(DateFormat.MEDIUM).format(new Date(at)) + " " + word + "）：" + text;
    }

    private void syncNow() {
        tappedAt = System.currentTimeMillis();
        SyncWorker.queueReal(this);
        showRealWork();
    }

    /**
     * Shows what the real sync is doing right now, from WorkManager: the step the worker published
     * (with a bar while it reads days), "queued" while it waits for the network or the scheduler,
     * and nothing once it has ended (the result line below then has the outcome and time).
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
        String text;
        int done = 0, total = 0;
        if (running != null) {
            String step = running.getProgress().getString(SyncWorker.STEP);
            done = running.getProgress().getInt(SyncWorker.DONE, 0);
            total = running.getProgress().getInt(SyncWorker.TOTAL, 0);
            text = (running.getTags().contains(SyncWorker.TAG_MANUAL) ? "同步中：" : "背景同步中：")
                    + (step == null ? "準備開始…" : step);
            if (total > 0) text += "（" + Math.min(100, done * 100 / total) + "%）";
        } else if (queued != null) {
            text = queued.getTags().contains(SyncWorker.TAG_MANUAL)
                    ? "已排隊：等網路連上或 Android 排程後就開始…"
                    : "接著補下一段歷史資料，排隊中…";
        } else if (justTapped) {
            text = "已送出，準備開始…";
        } else {
            text = null;
        }
        boolean busy = text != null;
        realStep.setVisibility(busy ? View.VISIBLE : View.GONE);
        realProgress.setVisibility(busy ? View.VISIBLE : View.GONE);
        if (busy) {
            realStep.setText(text);
            realProgress.setIndeterminate(total <= 0);
            if (total > 0) {
                realProgress.setMax(total);
                realProgress.setProgress(Math.min(done, total));
            }
        }
        boolean realActive = state.getBoolean("realEnabled", false);
        realRun.setEnabled(realActive && !manualActive && !justTapped);
        realRun.setText(manualActive || justTapped ? "同步中…" : "Sync real data now");
    }

    private void chooseInterval() {
        String[] labels = new String[SyncInterval.MINUTES.length];
        for (int i = 0; i < labels.length; i++) {
            int minutes = SyncInterval.MINUTES[i];
            labels[i] = "每 " + SyncInterval.label(minutes)
                    + (minutes == SyncInterval.DEFAULT ? "（預設）" : minutes == 15 ? "（最常更新，最耗電）" : "");
        }
        new AlertDialog.Builder(this)
                .setTitle("背景同步頻率")
                .setSingleChoiceItems(labels, SyncInterval.indexOf(SyncWorker.interval(this)), (dialog, which) -> {
                    SyncWorker.setInterval(this, SyncInterval.MINUTES[which]);
                    dialog.dismiss();
                    render();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private String backgroundText() {
        long now = System.currentTimeMillis();
        String text = BackgroundCheck.summary(state.getString("realRuns", ""), state.getLong("realLastRun", 0), now,
                SyncWorker.interval(this));
        PowerManager power = getSystemService(PowerManager.class);
        boolean exempt = power != null && power.isIgnoringBatteryOptimizations(getPackageName());
        text += "\n電池最佳化：" + (exempt ? "已關閉，背景可正常執行" : "開啟中，Android 可能延後背景同步");
        UsageStatsManager usage = getSystemService(UsageStatsManager.class);
        if (usage != null) text += "\nAndroid 待機分組：" + BackgroundCheck.bucket(usage.getAppStandbyBucket());
        return text;
    }

    /** Opens the system dialog that lets this app run in the background without battery limits. */
    private void allowBackground() {
        PowerManager power = getSystemService(PowerManager.class);
        if (power != null && power.isIgnoringBatteryOptimizations(getPackageName())) {
            android.widget.Toast.makeText(this, "已經不受電池最佳化限制。", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (ActivityNotFoundException ignored) {
                android.widget.Toast.makeText(this, "這支手機沒有電池最佳化設定頁。", android.widget.Toast.LENGTH_LONG).show();
            }
        }
    }

    private static String shown(String value) { return value.isEmpty() ? "—" : value; }

    private void confirmReal() {
        new AlertDialog.Builder(this)
                .setTitle("Use a personal Google project")
                .setMessage("Continue only if the Google consent screen belongs to a project you personally control. Cancel if it shows a company or an unfamiliar app. Choose an owner-only blank sheet, not the synthetic test sheet.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("I control this project", (dialog, which) -> choose(true))
                .show();
    }

    private void choose(boolean real) {
        if (!real) select.setEnabled(false);
        Identity.getAuthorizationClient(this).authorize(SyncWorker.request(true))
                .addOnSuccessListener(this, auth -> {
                    if (!auth.hasResolution()) { selected(auth, real); return; }
                    try {
                        startIntentSenderForResult(auth.getPendingIntent().getIntentSender(), real ? PICK_REAL : PICK,
                                null, 0, 0, 0);
                    } catch (IntentSender.SendIntentException e) { message("Could not open Google Picker.", real); }
                }).addOnFailureListener(this, e -> authError(e, real));
    }
    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != PICK && code != PICK_REAL) return;
        boolean real = code == PICK_REAL;
        if (data == null) {
            message("Google 選表流程已結束，未提供原因（Android result " + result + "）。尚未連結試算表。", real);
            return;
        }
        try {
            AuthorizationResult auth = Identity.getAuthorizationClient(this).getAuthorizationResultFromIntent(data);
            if (result == RESULT_OK) selected(auth, real);
            else message("Google 選表流程未完成（Android result " + result + "）。", real);
        }
        catch (ApiException e) { authError(e, real); }
    }
    private void selected(AuthorizationResult result, boolean real) {
        Bundle params = result.getTokenResponseParams();
        String file = params == null ? null : params.getString("picked_file_ids");
        if (file == null || !file.matches("[A-Za-z0-9_-]+")) {
            message("Select one Google spreadsheet to continue.", real);
            return;
        }
        if (file.equals(state.getString(real ? "file" : "realFile", ""))) {
            message("Choose a different spreadsheet for real and test data.", real);
            return;
        }
        if (real) {
            SharedPreferences.Editor edit = state.edit().putString("realFile", file).putBoolean("realEnabled", true)
                    .remove("realVerified").putString("realStatus", "Private health sheet selected.").remove("realStatusAt");
            SyncWorker.resetBackfill(edit);
            edit.apply();
            SyncWorker.scheduleReal(this);
            SyncWorker.queueReal(this);
            return;
        }
        SharedPreferences.Editor edit = state.edit();
        if (!file.equals(state.getString("file", ""))) edit.remove("verified");
        edit.putString("file", file).putBoolean("paused", false).apply();
        select.setEnabled(true);
        SyncWorker.schedule(this);
        SyncWorker.queue(this, 0);
    }
    private void authError(Exception e, boolean real) {
        if (e instanceof ApiException api) {
            int code = api.getStatusCode();
            String reason = com.google.android.gms.common.api.CommonStatusCodes.getStatusCodeString(code);
            String text = "Google 授權未完成（" + code + " · " + reason + "）。";
            if (code == com.google.android.gms.common.api.CommonStatusCodes.INTERNAL_ERROR
                    || code == com.google.android.gms.common.api.CommonStatusCodes.DEVELOPER_ERROR) {
                text += "請在你的 Google Cloud 專案確認：有一個 Android OAuth client，套件名稱是 "
                        + getPackageName() + "，SHA-1 與下方顯示的完全相同；Drive、Sheets 和 Picker API 已啟用；"
                        + "同意畫面若在測試狀態，你的帳號已加入測試使用者。";
            }
            message(text, real);
        } else {
            message("Google 授權未完成，沒有收到錯誤碼。", real);
        }
    }
    private void copyOAuthInfo() {
        android.content.ClipboardManager clipboard = getSystemService(android.content.ClipboardManager.class);
        if (clipboard == null) return;
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("OAuth client",
                getPackageName() + "\n" + OAuthClientInfo.sha1(this)));
        android.widget.Toast.makeText(this, "Copied package name and SHA-1.", android.widget.Toast.LENGTH_SHORT).show();
    }
    private void message(String message, boolean real) {
        if (!real) select.setEnabled(true);
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_LONG).show();
        SharedPreferences.Editor edit = state.edit().putString(real ? "realStatus" : "status", message);
        if (real) edit.remove("realStatusAt");
        edit.apply();
    }
}
