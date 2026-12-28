package dev.watchhealth.sync;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.BatteryManager;
import android.os.Build;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Scheduled AI summaries. Each enabled job is one WorkManager request timed for its next run.
 * At that time it starts only if the phone is charging or nearly full (or as the job says); if
 * not, it looks again every 15 minutes for up to 3 hours and is then skipped and noted in the
 * history. The result is a notification and a history entry.
 */
public final class AiJobs {
    static final String CHANNEL = "ai-summaries";
    static final String EXTRA_ENTRY = "historyAt";
    static final String EXTRA_RUN_JOB = "runJob";

    private AiJobs() {}

    static List<AiJob> load(Context context) {
        return AiJob.parse(SecretStore.prefs(context).getString("jobs", ""));
    }

    static void save(Context context, List<AiJob> jobs) {
        SecretStore.prefs(context).edit().putString("jobs", AiJob.serialize(jobs)).apply();
        schedule(context);
    }

    static List<AiHistory.Entry> history(Context context) {
        return AiHistory.parse(SecretStore.prefs(context).getString("history", ""));
    }

    /** Times every enabled job for its next run and cancels the others. Safe to call often. */
    static void schedule(Context context) {
        WorkManager work = WorkManager.getInstance(context);
        ZonedDateTime now = ZonedDateTime.now(SyncWorker.TAIPEI);
        for (AiJob job : load(context)) {
            if (!job.enabled) {
                work.cancelUniqueWork(name(job));
                continue;
            }
            ZonedDateTime due = job.next(now);
            enqueue(context, job, due.toInstant().toEpochMilli(), Duration.between(now, due).toMillis(), ExistingWorkPolicy.KEEP);
        }
    }

    /** Re-times one job after it was changed, replacing a request timed for the old settings. */
    static void reschedule(Context context, AiJob job) { reschedule(context, job, ExistingWorkPolicy.REPLACE); }

    /** From inside a run, APPEND_OR_REPLACE queues the next run after this one instead of cancelling it. */
    private static void reschedule(Context context, AiJob job, ExistingWorkPolicy policy) {
        if (!job.enabled) {
            WorkManager.getInstance(context).cancelUniqueWork(name(job));
            return;
        }
        ZonedDateTime now = ZonedDateTime.now(SyncWorker.TAIPEI);
        ZonedDateTime due = job.next(now);
        enqueue(context, job, due.toInstant().toEpochMilli(), Duration.between(now, due).toMillis(), policy);
    }

    private static String name(AiJob job) { return "ai-job-" + job.id; }

    private static void enqueue(Context context, AiJob job, long due, long delayMs, ExistingWorkPolicy policy) {
        Constraints.Builder constraints = new Constraints.Builder();
        if (AnalysisRunner.source(context).usesNetwork()) constraints.setRequiredNetworkType(NetworkType.CONNECTED);
        WorkManager.getInstance(context).enqueueUniqueWork(name(job), policy,
                new OneTimeWorkRequest.Builder(Run.class)
                        .setInitialDelay(Math.max(0, delayMs), TimeUnit.MILLISECONDS)
                        .setInputData(new Data.Builder().putString("job", job.id).putLong("due", due).build())
                        .setConstraints(constraints.build())
                        .addTag("ai-job").build());
    }

    static boolean charging(Context context) {
        BatteryManager battery = context.getSystemService(BatteryManager.class);
        return battery != null && battery.isCharging();
    }

    static int batteryPercent(Context context) {
        BatteryManager battery = context.getSystemService(BatteryManager.class);
        return battery == null ? 0 : battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
    }

    static void record(Context context, AiHistory.Entry entry) {
        SharedPreferences ai = SecretStore.prefs(context);
        ai.edit().putString("history", AiHistory.add(ai.getString("history", ""), entry)).apply();
    }

    /** Title of a job's summary for the day it covers, as the screen shows it. */
    static String title(Context context, AiJob job, LocalDate target) {
        return job.week ? context.getString(R.string.title_weekly, AnalysisActivity.longDate(target.minusDays(6)),
                AnalysisActivity.longDate(target)) : context.getString(R.string.title_daily, AnalysisActivity.longDate(target));
    }

    static void notify(Context context, String title, String text, Intent open, int id) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, context.getString(R.string.jobs_channel),
                NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent pending = PendingIntent.getActivity(context, id, open,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        manager.notify(CHANNEL, id, new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(pending)
                .setAutoCancel(true)
                .build());
    }

    /** The scheduled run of one job. */
    public static final class Run extends Worker {
        public Run(@NonNull Context context, @NonNull WorkerParameters params) { super(context, params); }

        @NonNull @Override public Result doWork() {
            Context context = getApplicationContext();
            String id = getInputData().getString("job");
            long due = getInputData().getLong("due", System.currentTimeMillis());
            AiJob job = null;
            for (AiJob candidate : load(context)) if (candidate.id.equals(id)) job = candidate;
            if (job == null || !job.enabled) return Result.success();
            long late = System.currentTimeMillis() - due;
            boolean inWindow = late < AiJob.WINDOW_MINUTES * 60_000L;
            LocalDate target = AiJob.target(Instant.ofEpochMilli(due).atZone(SyncWorker.TAIPEI).toLocalDate());
            String title = title(context, job, target);
            Text text = Text.of(context);

            if (!job.condition.met(charging(context), batteryPercent(context))) {
                if (inWindow) {
                    enqueue(context, job, due, AiJob.RETRY_MINUTES * 60_000L, ExistingWorkPolicy.APPEND_OR_REPLACE);
                } else {
                    record(context, new AiHistory.Entry(System.currentTimeMillis(), job.id, title, "",
                            text.get(R.string.jobs_skipped_battery), AiHistory.Status.SKIPPED));
                    reschedule(context, job, ExistingWorkPolicy.APPEND_OR_REPLACE);
                }
                return Result.success();
            }

            AnalysisRunner.Model model;
            try {
                model = AnalysisRunner.model(context);
            } catch (RuntimeException e) {
                finish(context, job, title, "", AnalysisActivity.describe(text, e, ""), AiHistory.Status.FAILED);
                return Result.success();
            }
            try {
                String body = AnalysisRunner.run(context, model, target, job.week, null);
                long at = System.currentTimeMillis();
                record(context, new AiHistory.Entry(at, job.id, title, model.label(text), body, AiHistory.Status.DONE));
                String first = Markdown.firstLine(body);
                notify(context, title, first, new Intent(context, AnalysisActivity.class).putExtra(EXTRA_ENTRY, at), job.id.hashCode());
                reschedule(context, job, ExistingWorkPolicy.APPEND_OR_REPLACE);
            } catch (Exception e) {
                if (model.source == ModelSource.ON_DEVICE) {
                    // Android may only let the built-in model run while the app is on screen.
                    finish(context, job, title, model.label(text), text.get(R.string.jobs_open_app), AiHistory.Status.OPEN_APP);
                    notify(context, title, text.get(R.string.jobs_open_app), new Intent(context, AnalysisActivity.class)
                            .putExtra(EXTRA_RUN_JOB, job.id).putExtra("target", target.toString()), job.id.hashCode());
                } else if (inWindow && (e instanceof java.io.IOException) && !(e instanceof AiClient.AiError)) {
                    enqueue(context, job, due, AiJob.RETRY_MINUTES * 60_000L, ExistingWorkPolicy.APPEND_OR_REPLACE);
                } else {
                    finish(context, job, title, model.label(text), AnalysisActivity.describe(text, e, model.key), AiHistory.Status.FAILED);
                }
            }
            return Result.success();
        }

        private static void finish(Context context, AiJob job, String title, String model, String body, AiHistory.Status status) {
            record(context, new AiHistory.Entry(System.currentTimeMillis(), job.id, title, model, body, status));
            reschedule(context, job, ExistingWorkPolicy.APPEND_OR_REPLACE);
        }
    }
}
