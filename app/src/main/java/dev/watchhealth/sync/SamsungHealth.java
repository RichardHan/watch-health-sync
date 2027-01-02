package dev.watchhealth.sync;

import android.app.Activity;
import android.content.Context;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Samsung Health's own data that it does not write to Health Connect (energy score, skin temperature),
 * read through the Samsung Health Data SDK. The SDK is only in preview builds that were built with
 * Samsung's .aar in app/libs (see app/build.gradle); everywhere else {@link #reader()} is null and
 * nothing here does anything. Samsung only answers apps it has not registered while its developer mode
 * ("Developer Mode for Data Read") is on. Every read here fails quietly: Health Connect stays the main path.
 */
public final class SamsungHealth {
    public static final String ENERGY = "energy_score";
    public static final String SKIN_AVG = "skin_temp_avg_c";
    public static final String SKIN_MIN = "skin_temp_min_c";
    public static final String SKIN_MAX = "skin_temp_max_c";
    /** Start of the source text of every Daily column filled from Samsung (see {@link HealthTables}). */
    static final String SOURCE = "Samsung Health Data SDK";

    /** The SDK side, in src/samsung (compiled only when the .aar is present). */
    public interface Reader {
        /** True when Samsung Health lets this app read the energy score. */
        boolean granted(Context context) throws Exception;

        /** Shows Samsung Health's permission screen and waits for the answer. Call off the main thread. */
        void request(Activity activity) throws Exception;

        /** Daily values keyed by local date, using the column names above; days without data are absent. */
        Map<LocalDate, Map<String, String>> daily(Context context, LocalDate from, LocalDate to, ZoneId zone) throws Exception;
    }

    private static Reader reader;
    private static boolean looked;

    /** The SDK reader, or null when this build has no Samsung SDK. */
    static synchronized Reader reader() {
        if (!looked) {
            looked = true;
            try {
                reader = (Reader) Class.forName("dev.watchhealth.sync.SamsungSdkReader").getDeclaredConstructor().newInstance();
            } catch (Throwable absent) {
                reader = null;
            }
        }
        return reader;
    }

    /**
     * Adds Samsung's values to Daily rows built by {@link WatchHealth#collect}. Returns the rows
     * unchanged when the SDK is missing, not allowed, or fails.
     */
    static List<List<String>> fill(Context context, List<List<String>> daily) {
        Reader r = reader();
        if (r == null || daily.isEmpty()) return daily;
        try {
            if (!r.granted(context)) return daily;
            LocalDate from = null, to = null;
            for (List<String> row : daily) {
                LocalDate d = LocalDate.parse(row.get(0));
                if (from == null || d.isBefore(from)) from = d;
                if (to == null || d.isAfter(to)) to = d;
            }
            return merge(daily, r.daily(context, from, to, SyncWorker.zone()));
        } catch (Throwable error) {
            return daily;
        }
    }

    /** Puts values into the matching Daily columns of the rows with the same date. */
    static List<List<String>> merge(List<List<String>> daily, Map<LocalDate, Map<String, String>> values) {
        if (values == null || values.isEmpty()) return daily;
        List<String> header = HealthTables.dailyHeader();
        List<List<String>> out = new ArrayList<>(daily.size());
        for (List<String> row : daily) {
            Map<String, String> day = values.get(LocalDate.parse(row.get(0)));
            if (day == null) {
                out.add(row);
                continue;
            }
            List<String> copy = new ArrayList<>(row);
            for (Map.Entry<String, String> e : day.entrySet()) {
                int i = header.indexOf(e.getKey());
                if (i >= 3 && i < copy.size() && e.getValue() != null) copy.set(i, e.getValue());
            }
            out.add(copy);
        }
        return out;
    }

    /** What the home screen's energy card shows. */
    static final class Today {
        static final int HIDDEN = 0, ASK = 1, FAILED = 2, READY = 3;
        final int state;
        /** Latest energy score in the last week and its date, or null. */
        final Integer score;
        final LocalDate scoreDate;
        /** Average energy score of the days in the last week that have one, or -1. */
        final int average;
        final int days;
        final String error;

        Today(int state, Integer score, LocalDate scoreDate, int average, int days, String error) {
            this.state = state;
            this.score = score;
            this.scoreDate = scoreDate;
            this.average = average;
            this.days = days;
            this.error = error;
        }
    }

    /** Reads the last 7 days for the home card. Call off the main thread. */
    static Today today(Context context, LocalDate today) {
        Reader r = reader();
        if (r == null) return new Today(Today.HIDDEN, null, null, -1, 0, null);
        try {
            if (!r.granted(context)) return new Today(Today.ASK, null, null, -1, 0, null);
            return summarize(r.daily(context, today.minusDays(6), today, SyncWorker.zone()));
        } catch (Throwable error) {
            String detail = error.getClass().getSimpleName() + (error.getMessage() == null ? "" : ": " + error.getMessage());
            return new Today(Today.FAILED, null, null, -1, 0, detail);
        }
    }

    /** Latest score and the week's average from daily values. */
    static Today summarize(Map<LocalDate, Map<String, String>> values) {
        TreeMap<LocalDate, Integer> scores = new TreeMap<>();
        if (values != null) {
            for (Map.Entry<LocalDate, Map<String, String>> e : values.entrySet()) {
                String v = e.getValue().get(ENERGY);
                if (v == null || v.isEmpty()) continue;
                try {
                    scores.put(e.getKey(), (int) Math.round(Double.parseDouble(v)));
                } catch (NumberFormatException ignored) {
                    // not a number: skip
                }
            }
        }
        if (scores.isEmpty()) return new Today(Today.READY, null, null, -1, 0, null);
        long sum = 0;
        for (int s : scores.values()) sum += s;
        Map.Entry<LocalDate, Integer> last = scores.lastEntry();
        return new Today(Today.READY, last.getValue(), last.getKey(),
                (int) Math.round((double) sum / scores.size()), scores.size(), null);
    }

    private SamsungHealth() {}
}
