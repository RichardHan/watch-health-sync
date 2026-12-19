package dev.watchhealth.sync;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Remembers, per sheet column, the first and last Taipei date the app wrote a non-blank value.
 * The Schema tab uses it to tell a reader which columns this phone really fills. Keys are
 * "Daily.steps", "Hourly.hr_avg_bpm", "Events.*" (any event) and "Events.type:sleep".
 * Stored as "key=first,last;key=first,last" in SharedPreferences.
 */
final class Coverage {
    /** A column counts as provided now when it has a value in this many most recent days. */
    static final int RECENT_DAYS = 7;

    private final TreeMap<String, String[]> spans = new TreeMap<>();

    static Coverage parse(String stored) {
        Coverage coverage = new Coverage();
        if (stored == null || stored.isEmpty()) return coverage;
        for (String entry : stored.split(";")) {
            int eq = entry.indexOf('=');
            if (eq <= 0) continue;
            String[] dates = entry.substring(eq + 1).split(",");
            if (dates.length != 2 || !valid(dates[0]) || !valid(dates[1])) continue;
            coverage.spans.put(entry.substring(0, eq), dates);
        }
        return coverage;
    }

    private static boolean valid(String date) {
        try {
            LocalDate.parse(date);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    String serialize() {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String[]> e : spans.entrySet()) {
            if (out.length() > 0) out.append(';');
            out.append(e.getKey()).append('=').append(e.getValue()[0]).append(',').append(e.getValue()[1]);
        }
        return out.toString();
    }

    Coverage copy() { return parse(serialize()); }

    void see(String key, String date) {
        String[] span = spans.get(key);
        if (span == null) {
            spans.put(key, new String[]{date, date});
            return;
        }
        if (date.compareTo(span[0]) < 0) span[0] = date;
        if (date.compareTo(span[1]) > 0) span[1] = date;
    }

    /** Records every non-blank cell after the three key columns (key, complete flag, updated_at). */
    void addRows(String tab, List<String> header, List<List<String>> rows) {
        for (List<String> row : rows) {
            if (row.isEmpty() || row.get(0).length() < 10) continue;
            String date = row.get(0).substring(0, 10);
            if (!valid(date)) continue;
            for (int i = 3; i < row.size() && i < header.size(); i++) {
                if (!row.get(i).isEmpty()) see(tab + "." + header.get(i), date);
            }
        }
    }

    /** Events rows: type in column 1, start time in column 2. */
    void addEvents(List<List<String>> rows) {
        for (List<String> row : rows) {
            if (row.size() < 3 || row.get(2).length() < 10) continue;
            String date = row.get(2).substring(0, 10);
            if (!valid(date)) continue;
            see(HealthTables.EVENTS + ".*", date);
            see(HealthTables.EVENTS + ".type:" + row.get(1), date);
        }
    }

    String first(String key) { String[] s = spans.get(key); return s == null ? "" : s[0]; }
    String last(String key) { String[] s = spans.get(key); return s == null ? "" : s[1]; }
    boolean has(String key) { return spans.containsKey(key); }

    /** yes = a value within the last {@link #RECENT_DAYS} days, stopped = only older values, never = no value yet. */
    String state(String key, LocalDate today) {
        String[] span = spans.get(key);
        if (span == null) return "never";
        return LocalDate.parse(span[1]).isBefore(today.minusDays(RECENT_DAYS - 1)) ? "stopped" : "yes";
    }

    /** Event types seen, with their states, for example "sleep=yes, weight=stopped". */
    String eventTypes(LocalDate today) {
        StringBuilder out = new StringBuilder();
        String prefix = HealthTables.EVENTS + ".type:";
        for (String key : spans.keySet()) {
            if (!key.startsWith(prefix)) continue;
            if (out.length() > 0) out.append(", ");
            out.append(key.substring(prefix.length())).append('=').append(state(key, today));
        }
        return out.toString();
    }
}
