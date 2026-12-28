package dev.watchhealth.sync;

import java.util.ArrayList;
import java.util.List;

/**
 * Shows whether the periodic real sync (every 15 minutes to 6 hours, see {@link SyncInterval}) actually runs. Android and One UI can defer periodic
 * work to once a day for apps in the rare or restricted standby bucket, and the sheet only
 * changes when a value changes, so the sheet alone cannot tell an idle worker from no new data.
 */
final class BackgroundCheck {
    static final long DAY_MS = 24 * 60 * 60_000L;
    private static final int MAX = 200;

    private BackgroundCheck() {}

    /** Comma list of epoch millis, keeps the last 24 hours plus {@code now}. */
    static String add(String log, long now) {
        List<Long> kept = recent(log, now);
        kept.add(now);
        while (kept.size() > MAX) kept.remove(0);
        StringBuilder out = new StringBuilder();
        for (long time : kept) {
            if (out.length() > 0) out.append(',');
            out.append(time);
        }
        return out.toString();
    }

    static int count(String log, long now) { return recent(log, now).size(); }

    private static List<Long> recent(String log, long now) {
        List<Long> kept = new ArrayList<>();
        if (log == null || log.isEmpty()) return kept;
        for (String part : log.split(",")) {
            try {
                long time = Long.parseLong(part.trim());
                if (time <= now && now - time < DAY_MS) kept.add(time);
            } catch (NumberFormatException ignored) {
                // A damaged entry is dropped, never fatal.
            }
        }
        return kept;
    }

    static String ago(Text text, long then, long now) {
        long minutes = Math.max(0, (now - then) / 60_000L);
        if (minutes < 1) return text.get(R.string.ago_now);
        if (minutes < 60) return text.plural(R.plurals.ago_minutes, (int) minutes, (int) minutes);
        int hours = (int) (minutes / 60);
        int rest = (int) (minutes % 60);
        return rest == 0 ? text.plural(R.plurals.ago_hours, hours, hours)
                : text.get(R.string.ago_hours_minutes, hours, rest);
    }

    /** One line for the app: when the scheduled sync last ran and how often in 24 hours. */
    static String summary(Text text, String log, long last, long now, int minutes) {
        String every = SyncInterval.label(text, minutes);
        if (last <= 0) return text.get(R.string.background_never, every);
        int runs = count(log, now);
        return text.get(R.string.background_summary, every, ago(text, last, now),
                text.plural(R.plurals.background_runs, runs, runs), SyncInterval.perDay(minutes));
    }

    /** Android standby bucket values from UsageStatsManager, in plain words. */
    static String bucket(Text text, int value) {
        switch (value) {
            case 5: return text.get(R.string.bucket_exempted);
            case 10: return text.get(R.string.bucket_active);
            case 20: return text.get(R.string.bucket_working_set);
            case 30: return text.get(R.string.bucket_frequent);
            case 40: return text.get(R.string.bucket_rare);
            case 45: return text.get(R.string.bucket_restricted);
            default: return text.get(R.string.bucket_unknown, value);
        }
    }
}
