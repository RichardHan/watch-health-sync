package dev.watchhealth.watch;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

/**
 * Exact alarms start each reading: an exact alarm may start a foreground service while the app is
 * in the background and the screen is off, which a plain background start may not.
 */
final class Schedule {
    private static final int AUTO = 1;
    private static final int NOW = 2;

    /** The next timed reading, or none when timed readings are off. */
    static void next(Context context) {
        int minutes = WatchStore.autoMinutes(context);
        PendingIntent intent = pending(context, AUTO, "auto");
        AlarmManager alarms = context.getSystemService(AlarmManager.class);
        alarms.cancel(intent);
        if (minutes > 0) set(alarms, System.currentTimeMillis() + minutes * 60_000L, intent);
    }

    /** A reading as soon as possible, for example when the phone asks for one. */
    static void now(Context context, String trigger) {
        set(context.getSystemService(AlarmManager.class), System.currentTimeMillis() + 500, pending(context, NOW, trigger));
    }

    private static void set(AlarmManager alarms, long at, PendingIntent intent) {
        try {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent);
        } catch (SecurityException noExact) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, intent);
        }
    }

    private static PendingIntent pending(Context context, int code, String trigger) {
        Intent intent = new Intent(context, AlarmReceiver.class).putExtra(MeasureService.TRIGGER, trigger);
        return PendingIntent.getBroadcast(context, code, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Schedule() {}
}
