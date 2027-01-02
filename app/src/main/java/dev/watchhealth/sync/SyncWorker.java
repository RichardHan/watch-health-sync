package dev.watchhealth.sync;

import android.content.Context;
import android.content.SharedPreferences;
import androidx.annotation.NonNull;
import androidx.work.*;
import com.google.android.gms.auth.api.identity.AuthorizationRequest;
import com.google.android.gms.auth.api.identity.AuthorizationResult;
import com.google.android.gms.auth.api.identity.Identity;
import com.google.android.gms.common.api.ApiException;
import com.google.android.gms.common.api.Scope;
import com.google.android.gms.tasks.Tasks;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public final class SyncWorker extends Worker {
    private static final java.util.concurrent.locks.ReentrantLock LOCK = new java.util.concurrent.locks.ReentrantLock();
    /** Every real sync request carries this tag, so the app can show the progress of whichever one runs. */
    static final String TAG_REAL = "watch-real";
    /** One-time real syncs (the button and history follow-ups), which the app shows as queued. */
    static final String TAG_ONCE = "watch-real-once";
    static final String TAG_MANUAL = "watch-real-manual";
    static final String PERIODIC = "watch-real-periodic";
    /** Progress keys the worker publishes and the app reads. */
    static final String STEP = "step", DONE = "done", TOTAL = "total";
    /** The phone's time zone. Days and hours in the sheet follow it, and every timestamp carries its offset. */
    static ZoneId zone() { return ZoneId.systemDefault(); }
    static final String SCOPE = "https://www.googleapis.com/auth/drive.file";
    static SharedPreferences prefs(Context c) { return c.getSharedPreferences("sync", Context.MODE_PRIVATE); }

    static AuthorizationRequest request(boolean pick) {
        AuthorizationRequest.Builder builder = AuthorizationRequest.builder()
                .setRequestedScopes(List.of(new Scope(SCOPE))).setOptOutIncludingGrantedScopes(true);
        if (pick) builder.setPrompt(AuthorizationRequest.Prompt.CONSENT)
                .addResourceParameter(AuthorizationRequest.ResourceParameter.PICKER_OAUTH_TRIGGER, "true")
                .addResourceParameter(AuthorizationRequest.ResourceParameter.PICKER_MIMETYPES,
                        "application/vnd.google-apps.spreadsheet");
        return builder.build();
    }

    private static Constraints network() {
        return new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
    }
    static void schedule(Context context) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("daily", ExistingPeriodicWorkPolicy.KEEP,
                new PeriodicWorkRequest.Builder(SyncWorker.class, 24, TimeUnit.HOURS)
                        .setInitialDelay(24, TimeUnit.HOURS).setConstraints(network()).build());
    }
    /** The background interval the person chose, one hour by default. */
    static int interval(Context context) {
        return SyncInterval.sanitize(prefs(context).getInt("realInterval", SyncInterval.DEFAULT));
    }

    /** Saves a new background interval and, if real sync is on, reschedules right away. */
    static void setInterval(Context context, int minutes) {
        prefs(context).edit().putInt("realInterval", SyncInterval.sanitize(minutes)).apply();
        if (prefs(context).getBoolean("realEnabled", false)) scheduleReal(context);
    }

    /**
     * Periodic real sync at the chosen interval. The schedule is only replaced when the interval
     * changes, so opening the app does not push the next run back.
     */
    static void scheduleReal(Context context) {
        WorkManager work = WorkManager.getInstance(context);
        work.cancelUniqueWork("watch-real-daily");
        // Older installs ran a fixed 15-minute schedule under this name.
        work.cancelUniqueWork("watch-real-15m");
        SharedPreferences state = prefs(context);
        int minutes = interval(context);
        boolean changed = state.getInt("realScheduled", 0) != minutes;
        work.enqueueUniquePeriodicWork(PERIODIC,
                changed ? ExistingPeriodicWorkPolicy.UPDATE : ExistingPeriodicWorkPolicy.KEEP,
                new PeriodicWorkRequest.Builder(SyncWorker.class, minutes, TimeUnit.MINUTES)
                        .setInputData(new Data.Builder().putBoolean("real", true).build())
                        .addTag(TAG_REAL).setConstraints(network()).build());
        if (changed) state.edit().putInt("realScheduled", minutes).apply();
    }

    /** Next slice of a long history backfill, right after this one. */
    static void continueReal(Context context) {
        WorkManager.getInstance(context).enqueueUniqueWork("watch-real-continue", ExistingWorkPolicy.APPEND_OR_REPLACE,
                new OneTimeWorkRequest.Builder(SyncWorker.class)
                        .setInputData(new Data.Builder().putBoolean("real", true).putString("source", "continue").build())
                        .addTag(TAG_REAL).addTag(TAG_ONCE).setConstraints(network()).build());
    }

    /** Forget backfill progress so the next real sync starts again from the oldest readable day. */
    static void resetBackfill(SharedPreferences.Editor edit) {
        edit.remove("bfStart").remove("bfNext").remove("bfHistory").remove("bfWeekly").remove("bfLayout").remove("coverage").remove("gaps");
    }

    /** Runs a real sync now. The app shows its progress; the last result stays visible until it ends. */
    static void queueReal(Context context) {
        WorkManager.getInstance(context).enqueueUniqueWork("watch-real-now", ExistingWorkPolicy.KEEP,
                new OneTimeWorkRequest.Builder(SyncWorker.class)
                        .setInputData(new Data.Builder().putBoolean("real", true).putString("source", "manual").build())
                        .addTag(TAG_REAL).addTag(TAG_ONCE).addTag(TAG_MANUAL).setConstraints(network()).build());
    }

    static void stopReal(Context context) {
        SharedPreferences.Editor edit = prefs(context).edit().putBoolean("realEnabled", false).remove("realFile")
                .remove("realVerified").remove("realLastRun").remove("realRuns").remove("realScheduled")
                .remove("realStatusAt").remove("realOutcome").putString("realStatus", context.getString(R.string.real_off));
        resetBackfill(edit);
        edit.apply();
        WorkManager work = WorkManager.getInstance(context);
        work.cancelUniqueWork("watch-real-now");
        work.cancelUniqueWork("watch-real-daily");
        work.cancelUniqueWork("watch-real-15m");
        work.cancelUniqueWork(PERIODIC);
        work.cancelUniqueWork("watch-real-continue");
    }

    static void queue(Context context, int delayMinutes) {
        prefs(context).edit().putString("status", context.getString(delayMinutes == 0
                ? R.string.test_queued : R.string.test_queued_delayed)).apply();
        WorkManager.getInstance(context).enqueueUniqueWork("manual-" + delayMinutes, ExistingWorkPolicy.KEEP,
                new OneTimeWorkRequest.Builder(SyncWorker.class).setInitialDelay(delayMinutes, TimeUnit.MINUTES)
                        .setConstraints(network()).build());
    }
    public SyncWorker(@NonNull Context context, @NonNull WorkerParameters params) { super(context, params); }

    @NonNull @Override public Result doWork() {
        boolean real = getInputData().getBoolean("real", false);
        if (!LOCK.tryLock()) {
            if (real) step(s(R.string.step_wait_previous));
            LOCK.lock();
        }
        try {
            if (!real) return sync();
            Result result = syncReal();
            // Sleep and resting heart-rate alerts read Health Connect on the phone; they never change the sheet.
            if (!isStopped()) {
                step(s(R.string.step_check_alerts));
                BodyAlerts.afterSync(getApplicationContext(), "manual".equals(getInputData().getString("source")));
            }
            return result;
        } finally {
            LOCK.unlock();
        }
    }

    /** Publishes the current step for the app's progress line; {@code total} 0 means no count. */
    private void step(String text, int done, int total) {
        setProgressAsync(new Data.Builder().putString(STEP, text).putInt(DONE, done).putInt(TOTAL, total).build());
    }

    private void step(String text) { step(text, 0, 0); }

    private void step(int id) { step(s(id)); }

    /** A sentence in the phone's language. */
    private String s(int id, Object... args) { return Text.of(getApplicationContext()).get(id, args); }
    private Result sync() {
        Context context = getApplicationContext();
        SharedPreferences state = prefs(context);
        String file = state.getString("file", "");
        if (file.isEmpty() || state.getBoolean("paused", false)) return Result.success();
        try {
            AuthorizationResult auth = Tasks.await(Identity.getAuthorizationClient(context)
                    .authorize(request(false)), 45, TimeUnit.SECONDS);
            if (auth.hasResolution() || auth.getAccessToken() == null)
                return pause(state, s(R.string.test_auth_required));
            LocalDate today = LocalDate.now(zone());
            new Sheets(auth.getAccessToken()).sync(file, Summaries.fixtures(today));
            state.edit().putLong("verified", System.currentTimeMillis())
                    .putString("status", s(R.string.test_verified, today.minusDays(1).toString())).apply();
            return Result.success();
        } catch (Sheets.HttpError e) {
            if (e.status != 408 && e.status != 429 && e.status < 500)
                return pause(state, s(R.string.test_http, e.status));
        } catch (ExecutionException e) {
            if (!(e.getCause() instanceof ApiException api) || api.getStatusCode() != 7)
                return pause(state, s(R.string.test_auth_failed));
        } catch (IllegalStateException e) {
            return pause(state, s(R.string.test_sheet_problem, UserMessage.text(Text.of(context), e)));
        } catch (org.json.JSONException e) {
            return pause(state, s(R.string.test_unexpected));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.retry();
        } catch (TimeoutException | IOException e) {
            // Always read before the next write, including after a lost HTTP response.
        }
        state.edit().putString("status", s(R.string.test_retry)).apply();
        return Result.retry();
    }
    private static final long BUDGET_MS = 6 * 60_000L;
    private static final long WEEKLY_REFRESH_MS = 6 * 60 * 60_000L;
    /**
     * Sheet layout version; raising it rewrites history once so new tabs fill in. 2 added Hourly,
     * 3 added the Schema columns that say which columns this phone fills (built from every row written),
     * 4 added Daily.missing_data and a row for every day, including days with no data at all,
     * 5 added the sleep heart-rate columns and the resting heart-rate estimate to Daily.
     * The Samsung Health columns did not raise it: they stay blank until Samsung Health is allowed,
     * and allowing it on the home screen walks the history once (see MainActivity.askSamsung).
     */
    private static final int LAYOUT = 5;

    private boolean stillSelected(SharedPreferences state, String file) {
        return !isStopped() && state.getBoolean("realEnabled", false) && file.equals(state.getString("realFile", ""));
    }

    /**
     * Writes every readable day from the oldest record to today, a month at a time, saving progress
     * after each verified write. Once caught up, each run rewrites today and yesterday (and the last
     * week every six hours, for late watch syncs). Rows are keyed by date, so a day is updated in
     * place and never duplicated.
     */
    private Result syncReal() {
        Context context = getApplicationContext();
        SharedPreferences state = prefs(context);
        String file = state.getString("realFile", "");
        if (file.isEmpty() || !state.getBoolean("realEnabled", false)) return Result.success();
        // Only the periodic request has no source (already-enqueued periodic work keeps its
        // old input data), so this counts how often Android really runs the background schedule.
        if (getInputData().getString("source") == null) {
            long now = System.currentTimeMillis();
            state.edit().putLong("realLastRun", now)
                    .putString("realRuns", BackgroundCheck.add(state.getString("realRuns", ""), now)).apply();
        }
        if (file.equals(state.getString("file", ""))) {
            return realMessage(state, s(R.string.real_separate_sheet), Result.failure());
        }
        long started = android.os.SystemClock.elapsedRealtime();
        try {
            step(R.string.step_permissions);
            WatchHealth.checkPermission(context);
            step(R.string.step_google_auth);
            AuthorizationResult auth = Tasks.await(Identity.getAuthorizationClient(context)
                    .authorize(request(false)), 45, TimeUnit.SECONDS);
            if (auth.hasResolution() || auth.getAccessToken() == null)
                return realMessage(state, s(R.string.real_auth_required), Result.failure());
            SheetBook book = new SheetBook(auth.getAccessToken());
            LocalDate today = LocalDate.now(zone());

            boolean history = WatchHealth.historyGranted(context);
            // A newer layout (Hourly tab, Schema coverage) makes an existing install walk its history once more.
            if (!state.contains("bfNext") || state.getInt("bfLayout", 1) < LAYOUT
                    || (history && !state.getBoolean("bfHistory", false))) {
                step(R.string.step_find_oldest);
                LocalDate earliest = WatchHealth.earliestDay(context);
                if (earliest == null) return realMessage(state,
                        s(R.string.real_no_data), Result.success());
                state.edit().putString("bfStart", earliest.toString()).putString("bfNext", earliest.toString())
                        .putBoolean("bfHistory", history).putInt("bfLayout", LAYOUT).apply();
            }
            LocalDate first = LocalDate.parse(state.getString("bfStart", today.toString()));
            LocalDate next = LocalDate.parse(state.getString("bfNext", today.toString()));
            boolean weekly = System.currentTimeMillis() - state.getLong("bfWeekly", 0) > WEEKLY_REFRESH_MS;
            LocalDate refresh = today.minusDays(weekly ? 6 : 1);
            LocalDate cursor = next.isBefore(refresh) ? next : refresh;
            if (cursor.isBefore(first)) cursor = first;
            boolean backfilling = next.isBefore(refresh);

            Coverage coverage = Coverage.parse(state.getString("coverage", ""));
            java.util.TreeMap<LocalDate, String> gaps = Gaps.parse(state.getString("gaps", ""));
            java.util.Set<String> granted = WatchHealth.grantedTypes(context);
            List<List<String>> daily = new ArrayList<>();
            List<List<String>> hourly = new ArrayList<>();
            List<List<String>> events = new ArrayList<>();
            int pending = 0;
            LocalDate readFrom = cursor;
            int readTotal = (int) (today.toEpochDay() - readFrom.toEpochDay()) + 1;
            while (!cursor.isAfter(today)) {
                if (!stillSelected(state, file)) return Result.success();
                LocalDate to = cursor.plusDays(30);
                if (to.isAfter(today)) to = today;
                step(s(R.string.step_read_health, range(cursor, to)),
                        (int) (cursor.toEpochDay() - readFrom.toEpochDay()), readTotal);
                HealthBatch batch = WatchHealth.collect(context, cursor, to, today);
                daily.addAll(SamsungHealth.fill(context, batch.daily));
                hourly.addAll(batch.hourly);
                events.addAll(batch.events);
                pending += (int) (to.toEpochDay() - cursor.toEpochDay()) + 1;
                cursor = to.plusDays(1);
                boolean timeUp = android.os.SystemClock.elapsedRealtime() - started > BUDGET_MS;
                if (pending >= 366 || cursor.isAfter(today) || timeUp) {
                    if (!stillSelected(state, file)) return Result.success();
                    coverage = write(book, file, coverage, gaps, granted, today, daily, hourly, events, this::step);
                    SharedPreferences.Editor edit = state.edit().putString("bfNext", cursor.toString())
                            .putString("coverage", coverage.serialize()).putString("gaps", Gaps.serialize(gaps));
                    if (cursor.isAfter(today)) {
                        edit.putLong("realVerified", System.currentTimeMillis());
                        if (weekly) edit.putLong("bfWeekly", System.currentTimeMillis());
                    } else {
                        edit.putString("realStatus", s(R.string.real_backfill_partial, cursor.minusDays(1).toString()))
                                .putLong("realStatusAt", System.currentTimeMillis()).putString("realOutcome", "partial");
                    }
                    edit.apply();
                    daily.clear();
                    hourly.clear();
                    events.clear();
                    pending = 0;
                    if (timeUp) break;
                }
            }
            if (!cursor.isAfter(today)) {
                continueReal(context);
                return Result.success();
            }

            // Days within the last month that miss data are read again every six hours (and on a
            // manual sync), so a night Samsung Health writes to Health Connect late still reaches the sheet.
            boolean manual = "manual".equals(getInputData().getString("source"));
            List<LocalDate> due = weekly || manual ? Gaps.due(gaps, refresh, today) : List.of();
            for (LocalDate[] run : Gaps.runs(due)) {
                if (!stillSelected(state, file)) return Result.success();
                if (android.os.SystemClock.elapsedRealtime() - started > BUDGET_MS) break;
                step(s(R.string.step_reread_gaps, range(run[0], run[1])));
                HealthBatch batch = WatchHealth.collect(context, run[0], run[1], today);
                daily.addAll(SamsungHealth.fill(context, batch.daily));
                hourly.addAll(batch.hourly);
                events.addAll(batch.events);
            }
            if (!daily.isEmpty()) {
                if (!stillSelected(state, file)) return Result.success();
                coverage = write(book, file, coverage, gaps, granted, today, daily, hourly, events, this::step);
                state.edit().putString("coverage", coverage.serialize()).putString("gaps", Gaps.serialize(gaps)).apply();
            }
            writeHrv(book, file);
            Gaps.prune(gaps, today);
            String missing = Gaps.summary(Text.of(context), gaps);
            String done = s(R.string.real_done, first.toString(), today.toString());
            if (backfilling) done = s(R.string.real_backfill_done) + " " + done;
            if (!history) done += " " + s(R.string.real_no_history);
            return realMessage(state, done + (missing.isEmpty() ? "" : "\n" + missing), Result.success());
        } catch (Sheets.HttpError error) {
            if (error.status != 408 && error.status != 429 && error.status < 500)
                return realMessage(state, s(R.string.real_http, error.status), Result.failure());
        } catch (IllegalStateException | SecurityException error) {
            String detail = UserMessage.text(Text.of(context), error);
            return realMessage(state, s(R.string.real_review_permissions)
                    + (detail == null ? "" : " (" + detail + ")"), Result.failure());
        } catch (ExecutionException error) {
            if (!(error.getCause() instanceof ApiException api) || api.getStatusCode() != 7)
                return realMessage(state, s(R.string.real_auth_failed), Result.failure());
        } catch (org.json.JSONException error) {
            return realMessage(state, s(R.string.real_verify_failed), Result.failure());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            return Result.retry();
        } catch (TimeoutException | IOException error) {
            // A retry reads existing Sheet keys before attempting another write.
        } catch (Exception error) {
            // Health Connect read limits or a temporary service error: progress is kept, try again later.
            return realMessage(state, s(R.string.real_health_busy), Result.retry());
        }
        return realMessage(state, s(R.string.real_retry), Result.retry());
    }

    /**
     * Marks Daily.missing_data, writes one batch of rows and returns the coverage including them.
     * Remembered gaps are updated only after the write is verified.
     */
    private static Coverage write(SheetBook book, String file, Coverage coverage, java.util.TreeMap<LocalDate, String> gaps,
                                  java.util.Set<String> granted, LocalDate today, List<List<String>> daily,
                                  List<List<String>> hourly, List<List<String>> events, SheetBook.Progress progress)
            throws IOException, org.json.JSONException {
        Coverage seen = coverage.copy();
        seen.addRows(HealthTables.DAILY, HealthTables.dailyHeader(), daily);
        seen.addRows(HealthTables.HOURLY, HealthTables.hourlyHeader(), hourly);
        seen.addEvents(events);
        List<List<String>> marked = Gaps.mark(daily, seen);
        book.sync(file, HealthTables.tabs(marked, hourly, events, new HealthTables.PhoneInfo(seen, granted, today)), progress);
        Gaps.update(gaps, marked, today);
        return seen;
    }

    /** Watch HRV readings (preview builds with the watch app) go to their own tab; a failure here waits for the next run. */
    private void writeHrv(SheetBook book, String file) {
        java.util.List<HrvReading> readings = HrvStore.all(getApplicationContext());
        if (readings.isEmpty()) return;
        try {
            book.sync(file, java.util.List.of(HrvRows.tab(readings, zone())));
        } catch (Exception later) {
            // Kept on the phone; written on a later sync.
        }
    }

    private static String range(LocalDate from, LocalDate to) { return from.equals(to) ? from.toString() : from + " – " + to; }

    /** Saves the run's result line with its time and outcome (done, retry or failed) for the app. */
    private Result realMessage(SharedPreferences state, String message, Result result) {
        if (state.getBoolean("realEnabled", false)) {
            String outcome = Result.success().equals(result) ? "done" : Result.retry().equals(result) ? "retry" : "failed";
            state.edit().putString("realStatus", message).putLong("realStatusAt", System.currentTimeMillis())
                    .putString("realOutcome", outcome).apply();
        }
        return result;
    }

    private Result pause(SharedPreferences state, String reason) {
        state.edit().putBoolean("paused", true).putString("status", reason).apply();
        return Result.failure();
    }
}
