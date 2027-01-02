package dev.watchhealth.hrv;

import java.util.ArrayList;
import java.util.List;

/**
 * A rough stress estimate: today's RMSSD against the person's own recent RMSSD, not a medical value.
 *
 * <p>HRV is compared on a log scale (it is skewed). The baseline is the median of the log RMSSD of
 * earlier usable readings (the caller passes about 14 days of them), and its spread is the median
 * absolute deviation scaled to a standard deviation, never below 0.15. The score is
 * {@code 30 - 30 * z}, kept between 0 and 100: a reading at the usual level scores 30, one spread
 * below scores 60, two spreads below 90. Lower HRV than usual reads as more stress.
 */
public final class Stress {
    /** Earlier usable readings needed before any estimate is shown. */
    public static final int MIN_BASELINE = 10;
    static final double MIN_SPREAD = 0.15;

    public enum Level { LOW, MEDIUM, HIGH, LEARNING }

    public final int score;
    public final Level level;
    public final double baselineRmssd;
    public final int baselineCount;

    Stress(int score, Level level, double baselineRmssd, int baselineCount) {
        this.score = score;
        this.level = level;
        this.baselineRmssd = baselineRmssd;
        this.baselineCount = baselineCount;
    }

    public static Stress estimate(double rmssd, List<Double> earlier) {
        List<Double> logs = new ArrayList<>();
        for (Double value : earlier) if (value != null && value > 0) logs.add(Math.log(value));
        if (logs.size() < MIN_BASELINE || rmssd <= 0) {
            double base = logs.isEmpty() ? 0 : Math.exp(HrvMath.median(logs));
            return new Stress(-1, Level.LEARNING, base, logs.size());
        }
        double center = HrvMath.median(logs);
        List<Double> deviations = new ArrayList<>();
        for (double value : logs) deviations.add(Math.abs(value - center));
        double spread = Math.max(MIN_SPREAD, 1.4826 * HrvMath.median(deviations));
        double z = (Math.log(rmssd) - center) / spread;
        int score = (int) Math.round(Math.max(0, Math.min(100, 30 - 30 * z)));
        Level level = score >= 70 ? Level.HIGH : score >= 40 ? Level.MEDIUM : Level.LOW;
        return new Stress(score, level, Math.exp(center), logs.size());
    }
}
