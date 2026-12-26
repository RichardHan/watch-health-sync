package dev.watchhealth.sync;

import static org.junit.Assert.*;
import java.util.TreeMap;
import org.junit.Test;

public class SleepHeartTest {
    private static TreeMap<Long, Long> samples(long stepSeconds, long... bpm) {
        TreeMap<Long, Long> map = new TreeMap<>();
        for (int i = 0; i < bpm.length; i++) map.put(1_700_000_000L + i * stepSeconds, bpm[i]);
        return map;
    }

    @Test public void emptyGivesNull() {
        assertNull(SleepHeart.of(new TreeMap<Long, Long>()));
    }

    @Test public void averageAndLowestCoverEverySample() {
        SleepHeart h = SleepHeart.of(samples(600, 60, 54, 57, 63));
        assertEquals(4, h.samples);
        assertEquals(58.5, h.average, 1e-9);
        assertEquals(54, h.lowest, 1e-9);
    }

    @Test public void restingIsLowestThirtyMinuteAverage() {
        // Samples every 10 minutes: windows of 3. The calmest stretch is 52, 50, 51.
        SleepHeart h = SleepHeart.of(samples(600, 64, 60, 52, 50, 51, 58, 66));
        assertEquals(51.0, h.restingEstimate, 1e-9);
        assertEquals(50, h.lowest, 1e-9);
    }

    @Test public void oneLowSpikeIsNotTakenAsResting() {
        // A single 40 bpm reading surrounded by 60s raises the window average above 40.
        SleepHeart h = SleepHeart.of(samples(600, 60, 60, 40, 60, 60, 60));
        assertEquals(40, h.lowest, 1e-9);
        assertTrue(h.restingEstimate > 50);
    }

    @Test public void tooFewSamplesInAnyWindowLeavesRestingBlank() {
        // An hour apart: no 30-minute window holds 3 samples.
        SleepHeart h = SleepHeart.of(samples(3600, 55, 54, 56));
        assertNull(h.restingEstimate);
        assertEquals(55, h.average, 1e-9);
    }

    @Test public void zeroOrNegativeReadingsAreIgnored() {
        SleepHeart h = SleepHeart.of(samples(60, 0, 58, 56, 57));
        assertEquals(3, h.samples);
        assertEquals(56, h.lowest, 1e-9);
        assertEquals(57.0, h.restingEstimate, 1e-9);
    }
}
