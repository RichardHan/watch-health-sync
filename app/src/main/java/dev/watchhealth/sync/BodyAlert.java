package dev.watchhealth.sync;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeMap;

/**
 * Finds runs of nights where sleep or resting heart rate stays outside this person's own usual
 * range. Pure Java so the rules are unit tested; reading Health Connect and posting the
 * notification happen in {@link BodyAlerts}.
 *
 * <p>Both values are keyed on the wake date, like the Daily tab, so last night's sleep and last
 * night's resting estimate count for today as soon as the watch has synced in the morning.
 *
 * <p>Rules, kept deliberately simple so they can be explained in one sentence each:
 * <ul>
 * <li>Usual range: the median of the {@value #BASELINE_DAYS} days before the run, with a spread of
 *     1.4826 x the median absolute deviation (a robust standard deviation). At least
 *     {@value #MIN_BASELINE_VALUES} of those days need a value, so the first weeks never alert.</li>
 * <li>A night is off when it is further than max(2 x spread, floor) from the median. The floor
 *     ({@value #SLEEP_FLOOR_MIN} minutes of sleep, {@value #RHR_FLOOR_BPM} bpm) stops a very steady
 *     person from being alerted over tiny changes.</li>
 * <li>Alert when the last {@value #RUN_DAYS} calendar days in a row are all off in the same
 *     direction. A day without a value breaks the run. The run has to end today or yesterday.</li>
 * <li>Sleep alerts in both directions (much shorter or much longer); resting heart rate only when
 *     higher, since a lower resting heart rate is not a warning sign on its own.</li>
 * </ul>
 */
final class BodyAlert {
    static final int RUN_DAYS = 3;
    static final int BASELINE_DAYS = 28;
    static final int MIN_BASELINE_VALUES = 14;
    static final double SLEEP_FLOOR_MIN = 60;
    static final double RHR_FLOOR_BPM = 4;
    static final double SPREAD_FACTOR = 2;
    /** Days of Daily rows the check needs: the run plus its baseline, plus slack for a late watch sync. */
    static final int DAYS_NEEDED = RUN_DAYS + BASELINE_DAYS + 3;

    enum Metric {
        SLEEP("sleep", SLEEP_FLOOR_MIN, true, true),
        RESTING_HR("rhr", RHR_FLOOR_BPM, false, true);

        final String key;
        final double floor;
        final boolean alertLow;
        final boolean alertHigh;

        Metric(String key, double floor, boolean alertLow, boolean alertHigh) {
            this.key = key;
            this.floor = floor;
            this.alertLow = alertLow;
            this.alertHigh = alertHigh;
        }
    }

    static final class Finding {
        final Metric metric;
        final boolean high;
        /** First day of the whole run of off days (stays the same while the run goes on). */
        final LocalDate runStart;
        final LocalDate runEnd;
        /** Values of the last {@value #RUN_DAYS} days, oldest first. */
        final double[] recent;
        final double median;

        Finding(Metric metric, boolean high, LocalDate runStart, LocalDate runEnd, double[] recent, double median) {
            this.metric = metric;
            this.high = high;
            this.runStart = runStart;
            this.runEnd = runEnd;
            this.recent = recent;
            this.median = median;
        }

        /** Identifies one run, so a run is notified once however many syncs see it. */
        String id() { return metric.key + (high ? "_high:" : "_low:") + runStart; }

        int days() { return (int) (runEnd.toEpochDay() - runStart.toEpochDay()) + 1; }

        String title(Text text) {
            if (metric == Metric.SLEEP)
                return text.plural(high ? R.plurals.alert_sleep_long_title : R.plurals.alert_sleep_short_title, days(), days());
            return text.plural(R.plurals.alert_rhr_high_title, days(), days());
        }

        String text(Text text) {
            List<String> values = new ArrayList<>();
            for (double v : recent) values.add(metric == Metric.SLEEP ? hours(v) : String.format(Locale.ROOT, "%.0f", v));
            String shown = String.join(text.get(R.string.list_separator), values);
            LocalDate from = runEnd.minusDays(RUN_DAYS - 1);
            String range = from.getMonthValue() + "/" + from.getDayOfMonth() + "–" + runEnd.getMonthValue() + "/" + runEnd.getDayOfMonth();
            if (metric == Metric.SLEEP)
                return text.get(R.string.alert_sleep_text, range, shown, hours(median), BASELINE_DAYS);
            return text.get(R.string.alert_rhr_text, range, shown, String.format(Locale.ROOT, "%.0f", median), BASELINE_DAYS);
        }

        private static String hours(double minutes) { return String.format(Locale.ROOT, "%.1f", minutes / 60.0); }
    }

    /** Per wake date: asleep minutes and resting heart rate, each null when missing. */
    static final class Day {
        final Double sleepMin;
        final Double restingHr;

        Day(Double sleepMin, Double restingHr) {
            this.sleepMin = sleepMin;
            this.restingHr = restingHr;
        }

        Double get(Metric metric) { return metric == Metric.SLEEP ? sleepMin : restingHr; }
    }

    /**
     * Reads Daily rows by column name. Resting heart rate is this app's sleep estimate
     * (resting_hr_est_bpm) when present, otherwise a resting heart rate another app wrote.
     * Today's row counts: both values come from sleep that ended this morning.
     */
    static TreeMap<LocalDate, Day> days(List<String> header, List<List<String>> rows) {
        int date = header.indexOf("date");
        int sleep = header.indexOf("sleep_asleep_min");
        int estimate = header.indexOf("resting_hr_est_bpm");
        int resting = header.indexOf("resting_hr_bpm");
        TreeMap<LocalDate, Day> days = new TreeMap<>();
        if (date < 0) return days;
        for (List<String> row : rows) {
            LocalDate day;
            try {
                day = LocalDate.parse(cell(row, date));
            } catch (RuntimeException e) {
                continue;
            }
            Double rhr = number(cell(row, estimate));
            if (rhr == null) rhr = number(cell(row, resting));
            Double asleep = number(cell(row, sleep));
            // Zero minutes means no sleep was recorded (watch off), not a night without sleep.
            if (asleep != null && asleep <= 0) asleep = null;
            if (asleep != null || rhr != null) days.put(day, new Day(asleep, rhr));
            else days.remove(day);
        }
        return days;
    }

    /** Runs that are going on now (ending today or yesterday), at most one per metric. */
    static List<Finding> check(TreeMap<LocalDate, Day> days, LocalDate today) {
        List<Finding> found = new ArrayList<>();
        for (Metric metric : Metric.values()) {
            Finding f = check(days, today, metric);
            if (f != null) found.add(f);
        }
        return found;
    }

    static Finding check(TreeMap<LocalDate, Day> days, LocalDate today, Metric metric) {
        LocalDate end = today;
        if (value(days, end, metric) == null) end = today.minusDays(1);
        if (value(days, end, metric) == null) return null;

        LocalDate runFrom = end.minusDays(RUN_DAYS - 1);
        Range usual = usual(days, runFrom, metric);
        if (usual == null) return null;
        Boolean direction = null;
        double[] recent = new double[RUN_DAYS];
        for (int i = 0; i < RUN_DAYS; i++) {
            LocalDate day = runFrom.plusDays(i);
            Double v = value(days, day, metric);
            Boolean off = v == null ? null : usual.off(v, metric);
            if (off == null || (direction != null && !direction.equals(off))) return null;
            direction = off;
            recent[i] = v;
        }

        // Walk back to where the run began, so the same run keeps one id while it continues.
        LocalDate start = runFrom;
        for (int guard = 0; guard < 366; guard++) {
            LocalDate before = start.minusDays(1);
            Double v = value(days, before, metric);
            Range earlier = usual(days, before, metric);
            if (v == null || earlier == null || !direction.equals(earlier.off(v, metric))) break;
            start = before;
        }
        return new Finding(metric, direction, start, end, recent, usual.median);
    }

    /** Ids of the findings not notified before. */
    static List<Finding> fresh(List<Finding> findings, String sent) {
        Set<String> seen = new HashSet<>(Arrays.asList(sent.split(";")));
        List<Finding> out = new ArrayList<>();
        for (Finding f : findings) if (!seen.contains(f.id())) out.add(f);
        return out;
    }

    /** Remembers what was notified; keeps only runs still going, so the list stays short. */
    static String remember(List<Finding> current) {
        StringBuilder out = new StringBuilder();
        for (Finding f : current) {
            if (out.length() > 0) out.append(';');
            out.append(f.id());
        }
        return out.toString();
    }

    /** One line for the app screen. */
    static String summary(Text text, TreeMap<LocalDate, Day> days, LocalDate today, List<Finding> findings) {
        List<String> lines = new ArrayList<>();
        if (!findings.isEmpty()) {
            for (Finding f : findings) lines.add(text.get(R.string.alert_summary_finding, f.title(text), f.text(text)));
            return String.join("\n", lines);
        }
        for (Metric metric : Metric.values()) {
            String name = text.get(metric == Metric.SLEEP ? R.string.alert_sleep : R.string.alert_rhr);
            Range usual = usual(days, today.minusDays(RUN_DAYS - 1), metric);
            String state;
            if (usual == null) {
                state = text.get(R.string.alert_building, BASELINE_DAYS, MIN_BASELINE_VALUES);
            } else if (metric == Metric.SLEEP) {
                state = text.get(R.string.alert_usual_sleep, String.format(Locale.ROOT, "%.1f", usual.median / 60.0));
            } else {
                state = text.get(R.string.alert_usual_rhr, String.format(Locale.ROOT, "%.0f", usual.median));
            }
            lines.add(text.get(R.string.alert_summary_line, name, state));
        }
        return String.join("\n", lines);
    }

    static final class Range {
        final double median;
        final double threshold;

        Range(double median, double threshold) {
            this.median = median;
            this.threshold = threshold;
        }

        /** TRUE high, FALSE low, null inside the usual range or in a direction that does not alert. */
        Boolean off(double v, Metric metric) {
            if (metric.alertHigh && v > median + threshold) return Boolean.TRUE;
            if (metric.alertLow && v < median - threshold) return Boolean.FALSE;
            return null;
        }
    }

    /** Usual range from the {@value #BASELINE_DAYS} days before {@code runFrom}. */
    static Range usual(TreeMap<LocalDate, Day> days, LocalDate runFrom, Metric metric) {
        List<Double> values = new ArrayList<>();
        for (int i = 1; i <= BASELINE_DAYS; i++) {
            Double v = value(days, runFrom.minusDays(i), metric);
            if (v != null) values.add(v);
        }
        if (values.size() < MIN_BASELINE_VALUES) return null;
        double median = median(values);
        List<Double> deviations = new ArrayList<>(values.size());
        for (double v : values) deviations.add(Math.abs(v - median));
        double spread = 1.4826 * median(deviations);
        return new Range(median, Math.max(SPREAD_FACTOR * spread, metric.floor));
    }

    static double median(List<Double> values) {
        List<Double> sorted = new ArrayList<>(values);
        sorted.sort(null);
        int n = sorted.size();
        return n % 2 == 1 ? sorted.get(n / 2) : (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2;
    }

    private static Double value(TreeMap<LocalDate, Day> days, LocalDate day, Metric metric) {
        Day d = days.get(day);
        return d == null ? null : d.get(metric);
    }

    private static String cell(List<String> row, int index) {
        return index < 0 || index >= row.size() ? "" : row.get(index);
    }

    private static Double number(String text) {
        if (text == null || text.isBlank()) return null;
        try {
            double v = Double.parseDouble(text.trim());
            return Double.isFinite(v) ? v : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
