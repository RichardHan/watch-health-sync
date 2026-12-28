package dev.watchhealth.sync;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Finds days where a kind of watch data this phone normally provides is missing, marks them in
 * the Daily tab's missing_data column, and remembers recent ones so the sync reads them from
 * Health Connect again (Samsung Health sometimes writes a night's sleep days late).
 */
final class Gaps {
    /** Days older than this are no longer read again; their missing_data stays as last written. */
    static final int RETRY_DAYS = 30;
    /** missing_data value when every expected kind of data is there. */
    static final String NONE = "none";

    /**
     * Kinds of data a watch records every day it is worn, each with the Daily column that shows it.
     * Occasional readings (weight, blood pressure, exercise, food) are left out: a day without them
     * is normal, not a gap.
     */
    static final String[][] KINDS = {
            {"steps", "steps"},
            {"heart_rate", "hr_samples"},
            {"sleep", "sleep_session_min"},
            {"spo2", "spo2_avg_pct"},
            {"resting_hr", "resting_hr_bpm"},
            {"hrv", "hrv_rmssd_avg_ms"},
            {"respiratory_rate", "respiratory_rate_avg_brpm"},
            {"skin_temp", "skin_temp_delta_avg_c"},
    };

    static String kindNames() {
        StringBuilder out = new StringBuilder();
        for (String[] kind : KINDS) {
            if (out.length() > 0) out.append(", ");
            out.append(kind[0]);
        }
        return out.toString();
    }

    /**
     * Kinds missing on this row's date, separated by ";", or {@link #NONE}. A kind counts only from
     * the first date this phone ever provided it, so data the phone never records is not a gap.
     */
    static String missing(List<String> header, List<String> row, Coverage coverage) {
        String date = row.get(0);
        StringBuilder out = new StringBuilder();
        for (String[] kind : KINDS) {
            String key = HealthTables.DAILY + "." + kind[1];
            String first = coverage.first(key);
            if (first.isEmpty() || date.compareTo(first) < 0) continue;
            int column = header.indexOf(kind[1]);
            String value = column < 0 || column >= row.size() ? "" : row.get(column);
            if (!value.isEmpty()) continue;
            if (out.length() > 0) out.append(';');
            out.append(kind[0]);
        }
        return out.length() == 0 ? NONE : out.toString();
    }

    /** Copies of the Daily rows with missing_data filled in from the coverage seen so far. */
    static List<List<String>> mark(List<List<String>> daily, Coverage coverage) {
        List<String> header = HealthTables.dailyHeader();
        int column = header.indexOf(HealthTables.MISSING);
        List<List<String>> out = new ArrayList<>(daily.size());
        for (List<String> row : daily) {
            List<String> copy = new ArrayList<>(row);
            while (copy.size() <= column) copy.add("");
            copy.set(column, missing(header, copy, coverage));
            out.add(copy);
        }
        return out;
    }

    /** Stored as "2026-12-09=sleep;spo2,2026-12-10=sleep". */
    static TreeMap<LocalDate, String> parse(String stored) {
        TreeMap<LocalDate, String> gaps = new TreeMap<>();
        if (stored == null || stored.isEmpty()) return gaps;
        for (String part : stored.split(",")) {
            int eq = part.indexOf('=');
            if (eq <= 0 || eq == part.length() - 1) continue;
            try {
                gaps.put(LocalDate.parse(part.substring(0, eq)), part.substring(eq + 1));
            } catch (RuntimeException ignored) {
                // A damaged entry is dropped; the next sync of that day adds it again if needed.
            }
        }
        return gaps;
    }

    static String serialize(TreeMap<LocalDate, String> gaps) {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<LocalDate, String> e : gaps.entrySet()) {
            if (out.length() > 0) out.append(',');
            out.append(e.getKey()).append('=').append(e.getValue());
        }
        return out.toString();
    }

    /**
     * Updates the remembered gaps from Daily rows just written (already marked): a finished day
     * with something missing within {@link #RETRY_DAYS} is kept, anything else is removed.
     */
    static void update(TreeMap<LocalDate, String> gaps, List<List<String>> markedDaily, LocalDate today) {
        int column = HealthTables.dailyHeader().indexOf(HealthTables.MISSING);
        for (List<String> row : markedDaily) {
            LocalDate date;
            try {
                date = LocalDate.parse(row.get(0));
            } catch (RuntimeException e) {
                continue;
            }
            String missing = column < row.size() ? row.get(column) : "";
            if (date.isBefore(today) && !missing.isEmpty() && !NONE.equals(missing)) gaps.put(date, missing);
            else gaps.remove(date);
        }
        prune(gaps, today);
    }

    /** Keeps finished days within {@link #RETRY_DAYS} days before today. */
    static void prune(TreeMap<LocalDate, String> gaps, LocalDate today) {
        gaps.headMap(today.minusDays(RETRY_DAYS)).clear();
        gaps.tailMap(today).clear();
    }

    /** Gap days to read again in this run: those older than the normal refresh window. */
    static List<LocalDate> due(TreeMap<LocalDate, String> gaps, LocalDate refreshFrom, LocalDate today) {
        TreeMap<LocalDate, String> copy = new TreeMap<>(gaps);
        prune(copy, today);
        return new ArrayList<>(copy.headMap(refreshFrom).keySet());
    }

    /** Groups dates into consecutive runs [from, to], so neighbouring gap days share one read. */
    static List<LocalDate[]> runs(List<LocalDate> dates) {
        List<LocalDate[]> out = new ArrayList<>();
        LocalDate[] current = null;
        for (LocalDate d : new TreeSet<>(dates)) {
            if (current != null && current[1].plusDays(1).equals(d)) current[1] = d;
            else {
                current = new LocalDate[]{d, d};
                out.add(current);
            }
        }
        return out;
    }

    /**
     * Short phone status, for example "Missing in the last 30 days: sleep 3 days (12-09, 12-10, 12-12).
     * Read again every 6 hours". Empty when nothing is missing.
     */
    static String summary(Text text, TreeMap<LocalDate, String> gaps) {
        TreeMap<String, List<String>> byKind = new TreeMap<>();
        for (Map.Entry<LocalDate, String> e : gaps.entrySet()) {
            for (String kind : e.getValue().split(";")) {
                if (!kind.isEmpty()) byKind.computeIfAbsent(kind, k -> new ArrayList<>()).add(e.getKey().toString().substring(5));
            }
        }
        if (byKind.isEmpty()) return "";
        String separator = text.get(R.string.list_separator);
        List<String> parts = new ArrayList<>();
        for (Map.Entry<String, List<String>> e : byKind.entrySet()) {
            List<String> days = e.getValue();
            String shown = String.join(separator, days.size() > 5 ? days.subList(days.size() - 5, days.size()) : days);
            if (days.size() > 5) shown = text.get(R.string.gaps_more, shown);
            parts.add(text.plural(R.plurals.gaps_kind_days, days.size(), kindName(text, e.getKey()), days.size(), shown));
        }
        return text.get(R.string.gaps_summary, RETRY_DAYS, String.join(text.get(R.string.group_separator), parts));
    }

    /** The kind of watch data named in missing_data, in the phone's language. */
    static String kindName(Text text, String kind) {
        switch (kind) {
            case "steps": return text.get(R.string.kind_steps);
            case "heart_rate": return text.get(R.string.kind_heart_rate);
            case "sleep": return text.get(R.string.kind_sleep);
            case "spo2": return text.get(R.string.kind_spo2);
            case "resting_hr": return text.get(R.string.kind_resting_hr);
            case "hrv": return text.get(R.string.kind_hrv);
            case "respiratory_rate": return text.get(R.string.kind_respiratory_rate);
            case "skin_temp": return text.get(R.string.kind_skin_temp);
            default: return kind;
        }
    }

    private Gaps() {}
}
