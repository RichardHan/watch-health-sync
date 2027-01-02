package dev.watchhealth.hrv;

import java.util.ArrayList;
import java.util.List;

/**
 * Joins the intervals of one reading as they arrive in batches (the Samsung tracker sends 0-4 per
 * second). When the time between two batches is clearly longer than the beats they report, beats
 * went missing, so a break (-1) is inserted and no HRV pair spans the gap.
 */
public final class BeatCollector {
    static final long GAP_TOLERANCE_MS = 2000;

    private final List<Integer> ibi = new ArrayList<>();
    private final List<Integer> status = new ArrayList<>();
    private long lastTime = -1;
    private int points;
    private int pointsWithIbi;
    private int detached;

    /** {@code timeMs} is when the batch was measured; {@code heartRateStatus} -3 means the watch is off the wrist. */
    public synchronized void add(long timeMs, List<Integer> intervals, List<Integer> flags, int heartRateStatus) {
        points++;
        if (heartRateStatus == -3) detached++;
        if (intervals == null || intervals.isEmpty()) return;
        int sum = 0;
        for (Integer value : intervals) sum += value == null ? 0 : Math.max(0, value);
        if (lastTime >= 0 && timeMs > 0) {
            long elapsed = timeMs - lastTime;
            if (elapsed - sum > GAP_TOLERANCE_MS) {
                ibi.add(-1);
                status.add(-1);
            }
        }
        for (int i = 0; i < intervals.size(); i++) {
            Integer value = intervals.get(i);
            ibi.add(value == null ? -1 : value);
            Integer flag = flags == null || i >= flags.size() ? Integer.valueOf(0) : flags.get(i);
            status.add(flag == null ? 0 : flag);
        }
        pointsWithIbi++;
        if (timeMs > 0) lastTime = timeMs;
    }

    public synchronized List<Integer> intervals() { return new ArrayList<>(ibi); }
    public synchronized List<Integer> flags() { return new ArrayList<>(status); }
    public synchronized int points() { return points; }
    public synchronized int pointsWithIbi() { return pointsWithIbi; }
    /** True when most batches said the watch was off the wrist. */
    public synchronized boolean mostlyDetached() { return points > 0 && detached * 2 > points; }
}
