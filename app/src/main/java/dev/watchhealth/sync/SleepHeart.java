package dev.watchhealth.sync;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;

/**
 * Heart rate while asleep, from the ordinary heart-rate samples the watch writes. Samsung Health
 * does not write RestingHeartRateRecord or HeartRateVariabilityRmssdRecord to Health Connect, so
 * the lowest sustained heart rate during sleep stands in for resting heart rate. HRV cannot be
 * worked out from these samples: it needs beat-to-beat intervals, which Health Connect never has here.
 */
final class SleepHeart {
    /** Length of the window whose lowest average is the resting estimate. */
    static final long WINDOW_SECONDS = 30 * 60;
    /** Samples a window needs before its average counts, so one low reading is not taken as resting. */
    static final int MIN_WINDOW_SAMPLES = 3;

    final double average;
    final double lowest;
    /** Lowest 30-minute average, or null when no window had enough samples. */
    final Double restingEstimate;
    final int samples;

    private SleepHeart(double average, double lowest, Double restingEstimate, int samples) {
        this.average = average;
        this.lowest = lowest;
        this.restingEstimate = restingEstimate;
        this.samples = samples;
    }

    /**
     * Summarizes samples keyed by epoch second (bpm values). Returns null when there are none.
     * Callers drop timestamps where two records disagree before calling.
     */
    static SleepHeart of(SortedMap<Long, ? extends Number> bySecond) {
        if (bySecond.isEmpty()) return null;
        List<long[]> list = new ArrayList<>(bySecond.size());
        double sum = 0;
        double low = Double.MAX_VALUE;
        for (Map.Entry<Long, ? extends Number> e : bySecond.entrySet()) {
            double bpm = e.getValue().doubleValue();
            if (!(bpm > 0) || !Double.isFinite(bpm)) continue;
            list.add(new long[]{e.getKey(), Double.doubleToRawLongBits(bpm)});
            sum += bpm;
            if (bpm < low) low = bpm;
        }
        if (list.isEmpty()) return null;

        // Each window starts at a sample and runs WINDOW_SECONDS; keep the lowest qualifying average.
        Double best = null;
        int end = 0;
        double windowSum = 0;
        for (int start = 0; start < list.size(); start++) {
            long until = list.get(start)[0] + WINDOW_SECONDS;
            while (end < list.size() && list.get(end)[0] < until) {
                windowSum += Double.longBitsToDouble(list.get(end)[1]);
                end++;
            }
            int count = end - start;
            if (count >= MIN_WINDOW_SAMPLES) {
                double avg = windowSum / count;
                if (best == null || avg < best) best = avg;
            }
            windowSum -= Double.longBitsToDouble(list.get(start)[1]);
        }
        return new SleepHeart(sum / list.size(), low, best, list.size());
    }
}
