package dev.watchhealth.sync;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * What the home screen's body cards show: last night's sleep with its stages, today's heart rate
 * by hour with the sleep period marked, and steps for the last 7 days. Read on the phone only.
 * The sentence and the labels compare with the person's own usual values, never with a norm.
 */
public final class BodyToday {
    /** Sleep levels from top to bottom of the stage chart. */
    static final int AWAKE = 0, REM = 1, LIGHT = 2, DEEP = 3;
    /** Nights needed before "usual" sleep means anything. */
    static final int MIN_USUAL_NIGHTS = 5;
    /** Minutes from the usual sleep before a night counts as shorter or longer. */
    static final int SLEEP_MARGIN_MIN = 45;

    /** One stretch of one sleep level, in epoch milliseconds. */
    public static final class Stage {
        final long start, end;
        final int level;

        Stage(long start, long end, int level) {
            this.start = start;
            this.end = end;
            this.level = level;
        }
    }

    final LocalDate today;
    /** Epoch ms of today's local midnight; the heart-rate chart runs 24 hours from here. */
    final long dayStart;
    /** Steps per day, oldest first, today last; -1 = no record. */
    final long[] steps;
    /** Today's lowest and highest heart rate per local hour; 0 = no reading. */
    final int[] hourMin, hourMax;
    /** Latest heart rate today, or 0, and when it was taken (epoch ms). */
    final int latestHr;
    final long latestHrAt;
    /** Sleep sessions that touch today, as {start, end} epoch ms, for shading the heart-rate chart. */
    final List<long[]> sleepSpans;
    /** Sleep that ended today (wake date): its start and end, stages, asleep minutes (-1 = none). */
    final long sleepStart, sleepEnd;
    final List<Stage> stages;
    final int asleepMin;
    /** Minutes per level, indexed by AWAKE..DEEP; all zero when the watch wrote no stages. */
    final int[] stageMin;
    /** Lowest 30-minute heart rate while asleep last night, or null. */
    final Double restingEstimate;
    /** Median sleep of earlier nights, or null with fewer than MIN_USUAL_NIGHTS. */
    final Integer usualSleep;

    BodyToday(LocalDate today, long dayStart, long[] steps, int[] hourMin, int[] hourMax, int latestHr, long latestHrAt,
              List<long[]> sleepSpans, long sleepStart, long sleepEnd, List<Stage> stages, int asleepMin,
              Double restingEstimate, Integer usualSleep) {
        this.today = today;
        this.dayStart = dayStart;
        this.steps = steps;
        this.hourMin = hourMin;
        this.hourMax = hourMax;
        this.latestHr = latestHr;
        this.latestHrAt = latestHrAt;
        this.sleepSpans = sleepSpans;
        this.sleepStart = sleepStart;
        this.sleepEnd = sleepEnd;
        this.stages = stages;
        this.asleepMin = asleepMin;
        this.stageMin = stageMinutes(stages);
        this.restingEstimate = restingEstimate;
        this.usualSleep = usualSleep;
    }

    boolean hasSleep() { return asleepMin > 0; }

    boolean hasHeart() {
        for (int v : hourMax) if (v > 0) return true;
        return false;
    }

    boolean hasSteps() {
        for (long v : steps) if (v >= 0) return true;
        return false;
    }

    boolean hasStages() {
        return stageMin[REM] + stageMin[LIGHT] + stageMin[DEEP] > 0;
    }

    long todaySteps() { return Math.max(0, steps[steps.length - 1]); }

    /** Average of the 6 days before today that have steps, or -1. */
    long usualSteps() {
        long sum = 0;
        int n = 0;
        for (int i = 0; i < steps.length - 1; i++) {
            if (steps[i] >= 0) {
                sum += steps[i];
                n++;
            }
        }
        return n == 0 ? -1 : Math.round((double) sum / n);
    }

    /**
     * Health Connect stage type to a chart level, or -1 for a stage that is neither asleep nor awake
     * (unknown). "Sleeping" without a stage counts as light sleep in the chart.
     */
    static int level(int stageType) {
        switch (stageType) {
            case 1: // AWAKE
            case 3: // OUT_OF_BED
            case 7: // AWAKE_IN_BED
                return AWAKE;
            case 2: // SLEEPING
            case 4: // LIGHT
                return LIGHT;
            case 5: // DEEP
                return DEEP;
            case 6: // REM
                return REM;
            default:
                return -1;
        }
    }

    static int[] stageMinutes(List<Stage> stages) {
        int[] ms = new int[4];
        long[] total = new long[4];
        for (Stage s : stages) if (s.level >= 0 && s.end > s.start) total[s.level] += s.end - s.start;
        for (int i = 0; i < 4; i++) ms[i] = (int) Math.round(total[i] / 60000.0);
        return ms;
    }

    /** Asleep minutes of one session: the stages that are not awake, or the whole session without stages. */
    static int asleepMinutes(List<Stage> stages, long start, long end) {
        if (stages.isEmpty()) return (int) Math.round(Math.max(0, end - start) / 60000.0);
        long ms = 0;
        for (Stage s : stages) if (s.level > AWAKE && s.end > s.start) ms += s.end - s.start;
        return (int) Math.round(ms / 60000.0);
    }

    /** Median of the nights that have sleep, or null with fewer than MIN_USUAL_NIGHTS of them. */
    static Integer usual(List<Integer> nights) {
        List<Integer> v = new ArrayList<>();
        for (Integer n : nights) if (n != null && n > 0) v.add(n);
        if (v.size() < MIN_USUAL_NIGHTS) return null;
        Collections.sort(v);
        int mid = v.size() / 2;
        return v.size() % 2 == 1 ? v.get(mid) : (int) Math.round((v.get(mid - 1) + v.get(mid)) / 2.0);
    }

    /** -1 shorter than usual, 0 about usual, 1 longer, or null when there is no usual yet. */
    static Integer compare(int minutes, Integer usual) {
        if (usual == null || minutes <= 0) return null;
        if (minutes <= usual - SLEEP_MARGIN_MIN) return -1;
        if (minutes >= usual + SLEEP_MARGIN_MIN) return 1;
        return 0;
    }

    /** "6 h 40 min" in the phone's language. */
    static String duration(Text text, int minutes) {
        int h = minutes / 60, m = minutes % 60;
        if (h == 0) return text.get(R.string.body_min, m);
        if (m == 0) return text.get(R.string.body_h, h);
        return text.get(R.string.body_h_min, h, m);
    }

    /** Short plain word under last night's sleep, or null. */
    static String sleepLabel(Text text, BodyToday b) {
        Integer c = compare(b.asleepMin, b.usualSleep);
        if (c == null) return null;
        return text.get(c < 0 ? R.string.body_label_less : c > 0 ? R.string.body_label_more : R.string.body_label_usual);
    }

    /** One or two plain sentences about last night and today so far, or null with nothing to say. */
    static String summary(Text text, BodyToday b) {
        StringBuilder s = new StringBuilder();
        if (b.hasSleep()) {
            Integer c = compare(b.asleepMin, b.usualSleep);
            String slept = duration(text, b.asleepMin);
            if (c == null) s.append(text.get(R.string.body_sum_sleep, slept));
            else if (c == 0) s.append(text.get(R.string.body_sum_sleep_usual, slept));
            else s.append(text.get(c < 0 ? R.string.body_sum_sleep_less : R.string.body_sum_sleep_more, slept,
                    duration(text, Math.abs(b.asleepMin - b.usualSleep))));
            if (b.restingEstimate != null) {
                s.append(text.get(R.string.body_sum_gap));
                s.append(text.get(R.string.body_sum_resting, (int) Math.round(b.restingEstimate)));
            }
        }
        if (b.hasSteps()) {
            if (s.length() > 0) s.append(text.get(R.string.body_sum_gap));
            s.append(text.get(R.string.body_sum_steps, String.format(Locale.getDefault(), "%,d", b.todaySteps())));
        }
        return s.length() == 0 ? null : s.toString();
    }
}
