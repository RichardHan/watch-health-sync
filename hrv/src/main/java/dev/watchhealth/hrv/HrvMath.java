package dev.watchhealth.hrv;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * HRV from inter-beat intervals (IBI, ms) of one short reading.
 *
 * <p>Bad beats are dropped in two passes: the watch's own status flag (0 = normal) plus a
 * 300-2000 ms range, then any beat more than 20% away from the median of its neighbours
 * (a missed or extra beat). RMSSD only uses pairs of beats that were next to each other and
 * both kept, so a dropped beat never joins two unrelated intervals. A negative interval is a
 * break the source inserts where beats went missing.
 */
public final class HrvMath {
    public static final int MIN_IBI_MS = 300;
    public static final int MAX_IBI_MS = 2000;
    /** Successive kept pairs needed for a usable RMSSD (about 30-40 seconds of clean beats). */
    public static final int MIN_PAIRS = 30;
    static final double NEIGHBOUR_LIMIT = 0.20;
    static final int NEIGHBOURS = 5;

    public static final class Result {
        public final int total;
        public final int kept;
        public final int pairs;
        public final double rmssd;
        public final double sdnn;
        public final double meanHr;

        Result(int total, int kept, int pairs, double rmssd, double sdnn, double meanHr) {
            this.total = total;
            this.kept = kept;
            this.pairs = pairs;
            this.rmssd = rmssd;
            this.sdnn = sdnn;
            this.meanHr = meanHr;
        }

        public boolean usable() { return pairs >= MIN_PAIRS; }
    }

    /** {@code status} may be null (all normal) or shorter than {@code ibi} (missing = normal). */
    public static Result compute(List<Integer> ibi, List<Integer> status) {
        int n = ibi.size();
        boolean[] keep = new boolean[n];
        int total = 0;
        for (int i = 0; i < n; i++) {
            int value = ibi.get(i);
            if (value < 0) continue; // break marker, not a beat
            total++;
            int flag = status == null || i >= status.size() || status.get(i) == null ? 0 : status.get(i);
            keep[i] = flag == 0 && value >= MIN_IBI_MS && value <= MAX_IBI_MS;
        }
        boolean[] clean = keep.clone();
        for (int i = 0; i < n; i++) {
            if (!keep[i]) continue;
            List<Integer> around = new ArrayList<>();
            for (int j = Math.max(0, i - NEIGHBOURS); j <= Math.min(n - 1, i + NEIGHBOURS); j++)
                if (j != i && keep[j]) around.add(ibi.get(j));
            if (around.size() < 3) continue;
            double median = median(around);
            if (Math.abs(ibi.get(i) - median) > NEIGHBOUR_LIMIT * median) clean[i] = false;
        }
        int kept = 0;
        double sum = 0;
        for (int i = 0; i < n; i++) if (clean[i]) { kept++; sum += ibi.get(i); }
        int pairs = 0;
        double squares = 0;
        for (int i = 1; i < n; i++) {
            if (!clean[i] || !clean[i - 1]) continue;
            double d = ibi.get(i) - ibi.get(i - 1);
            squares += d * d;
            pairs++;
        }
        double mean = kept == 0 ? 0 : sum / kept;
        double variance = 0;
        for (int i = 0; i < n; i++) if (clean[i]) variance += (ibi.get(i) - mean) * (ibi.get(i) - mean);
        double sdnn = kept < 2 ? 0 : Math.sqrt(variance / (kept - 1));
        double rmssd = pairs == 0 ? 0 : Math.sqrt(squares / pairs);
        return new Result(total, kept, pairs, rmssd, sdnn, mean == 0 ? 0 : 60000.0 / mean);
    }

    static double median(List<? extends Number> values) {
        double[] sorted = new double[values.size()];
        for (int i = 0; i < sorted.length; i++) sorted[i] = values.get(i).doubleValue();
        Arrays.sort(sorted);
        int mid = sorted.length / 2;
        return sorted.length % 2 == 1 ? sorted[mid] : (sorted[mid - 1] + sorted[mid]) / 2;
    }

    private HrvMath() {}
}
