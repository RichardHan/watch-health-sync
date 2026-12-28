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
import android.os.Build;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;

/**
 * Reads the last few weeks of Daily values on the phone and posts a notification when sleep or
 * resting heart rate has been off this person's usual range for several days in a row (rules in
 * {@link BodyAlert}). Nothing leaves the phone; the sheet is not read.
 */
final class BodyAlerts {
    static final String CHANNEL = "body-alerts";
    /** Checked after a real sync at most this often, unless the sync was started by hand. */
    static final long EVERY_MS = 6 * 60 * 60_000L;

    private BodyAlerts() {}

    /** Called after every real sync. Cheap when not due; never throws. */
    static void afterSync(Context context, boolean manual) {
        SharedPreferences state = SyncWorker.prefs(context);
        if (!state.getBoolean("realEnabled", false)) return;
        LocalDate today = LocalDate.now(SyncWorker.zone());
        // Wait until the history backfill has caught up, so the check reads settled data.
        String next = state.getString("bfNext", "");
        if (next.isEmpty() || !LocalDate.parse(next).isAfter(today)) return;
        if (!manual && System.currentTimeMillis() - state.getLong("bodyChecked", 0) < EVERY_MS) return;
        try {
            run(context);
        } catch (Exception e) {
            state.edit().putLong("bodyChecked", System.currentTimeMillis())
                    .putString("bodyStatus", context.getString(R.string.alert_status_unreadable)).apply();
        }
    }

    /** Reads Health Connect, notifies about new runs and returns the line shown in the app. */
    static String run(Context context) {
        SharedPreferences state = SyncWorker.prefs(context);
        LocalDate today = LocalDate.now(SyncWorker.zone());
        HealthBatch batch = WatchHealth.collect(context, today.minusDays(BodyAlert.DAYS_NEEDED - 1), today, today);
        TreeMap<LocalDate, BodyAlert.Day> days = BodyAlert.days(HealthTables.dailyHeader(), batch.daily);
        List<BodyAlert.Finding> found = BodyAlert.check(days, today);
        String sent = state.getString("bodySent", "");
        Set<String> notified = new HashSet<>(Arrays.asList(sent.split(";")));
        boolean allowed = allowed(context);
        if (allowed) {
            for (BodyAlert.Finding f : BodyAlert.fresh(found, sent)) {
                post(context, f);
                notified.add(f.id());
            }
        }
        // Only runs that were really notified are remembered, so turning notifications on later still tells you.
        List<BodyAlert.Finding> keep = new ArrayList<>();
        for (BodyAlert.Finding f : found) if (notified.contains(f.id())) keep.add(f);
        Text text = Text.of(context);
        String status = BodyAlert.summary(text, days, today, found)
                + (allowed ? "" : "\n" + text.get(R.string.alert_status_notifications_off));
        state.edit().putLong("bodyChecked", System.currentTimeMillis()).putString("bodyStatus", status)
                .putString("bodySent", BodyAlert.remember(keep)).apply();
        return status;
    }

    static boolean allowed(Context context) {
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            return false;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        return manager != null && manager.areNotificationsEnabled();
    }

    private static void post(Context context, BodyAlert.Finding finding) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            return;
        manager.createNotificationChannel(new NotificationChannel(CHANNEL, context.getString(R.string.alert_channel),
                NotificationManager.IMPORTANCE_DEFAULT));
        PendingIntent open = PendingIntent.getActivity(context, 0,
                new Intent(context, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification notification = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(finding.title(Text.of(context)))
                .setContentText(finding.text(Text.of(context)))
                .setStyle(new Notification.BigTextStyle().bigText(finding.text(Text.of(context))))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build();
        // One notification per metric: a newer run replaces an older one instead of piling up.
        manager.notify(CHANNEL, finding.metric.ordinal(), notification);
    }
}
