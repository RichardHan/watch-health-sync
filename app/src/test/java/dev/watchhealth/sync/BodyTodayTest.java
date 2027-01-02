package dev.watchhealth.sync;

import static org.junit.Assert.*;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class BodyTodayTest {
    private static final long MIN = 60_000L;

    private static BodyToday body(long[] steps, int asleep, Integer usual, Double resting, List<BodyToday.Stage> stages) {
        return new BodyToday(LocalDate.of(2027, 1, 2), 0L, steps, new int[24], new int[24], 0, 0L,
                new ArrayList<>(), 0L, 0L, stages, asleep, resting, usual);
    }

    @Test public void stageTypesMapToLanes() {
        assertEquals(BodyToday.AWAKE, BodyToday.level(1));
        assertEquals(BodyToday.LIGHT, BodyToday.level(2));
        assertEquals(BodyToday.AWAKE, BodyToday.level(3));
        assertEquals(BodyToday.LIGHT, BodyToday.level(4));
        assertEquals(BodyToday.DEEP, BodyToday.level(5));
        assertEquals(BodyToday.REM, BodyToday.level(6));
        assertEquals(BodyToday.AWAKE, BodyToday.level(7));
        assertEquals(-1, BodyToday.level(0));
    }

    @Test public void asleepLeavesOutAwakeStages() {
        List<BodyToday.Stage> stages = Arrays.asList(
                new BodyToday.Stage(0, 60 * MIN, BodyToday.LIGHT),
                new BodyToday.Stage(60 * MIN, 70 * MIN, BodyToday.AWAKE),
                new BodyToday.Stage(70 * MIN, 100 * MIN, BodyToday.DEEP),
                new BodyToday.Stage(100 * MIN, 120 * MIN, BodyToday.REM));
        assertEquals(110, BodyToday.asleepMinutes(stages, 0, 120 * MIN));
        int[] m = BodyToday.stageMinutes(stages);
        assertEquals(10, m[BodyToday.AWAKE]);
        assertEquals(20, m[BodyToday.REM]);
        assertEquals(60, m[BodyToday.LIGHT]);
        assertEquals(30, m[BodyToday.DEEP]);
    }

    @Test public void noStagesCountsTheWholeSession() {
        assertEquals(420, BodyToday.asleepMinutes(new ArrayList<>(), 0, 420 * MIN));
    }

    @Test public void usualNeedsFiveNightsAndIsTheMedian() {
        assertNull(BodyToday.usual(Arrays.asList(400, 410, null, 420, 430)));
        assertEquals(Integer.valueOf(420), BodyToday.usual(Arrays.asList(400, 410, null, 420, 430, 500)));
        assertEquals(Integer.valueOf(415), BodyToday.usual(Arrays.asList(400, 410, 420, 430, 390, 440)));
    }

    @Test public void compareUsesAFortyFiveMinuteMargin() {
        assertNull(BodyToday.compare(400, null));
        assertEquals(Integer.valueOf(-1), BodyToday.compare(375, 420));
        assertEquals(Integer.valueOf(0), BodyToday.compare(376, 420));
        assertEquals(Integer.valueOf(0), BodyToday.compare(464, 420));
        assertEquals(Integer.valueOf(1), BodyToday.compare(465, 420));
    }

    @Test public void durationDropsEmptyParts() {
        FakeText t = new FakeText();
        assertEquals(FakeText.str(R.string.body_h_min, 6, 40), BodyToday.duration(t, 400));
        assertEquals(FakeText.str(R.string.body_h, 7), BodyToday.duration(t, 420));
        assertEquals(FakeText.str(R.string.body_min, 35), BodyToday.duration(t, 35));
    }

    @Test public void summaryComparesSleepAndAddsSteps() {
        FakeText t = new FakeText();
        long[] steps = {1000, -1, 3000, 4000, 5000, 6000, 2725};
        String s = BodyToday.summary(t, body(steps, 360, 420, 51.6, new ArrayList<>()));
        assertEquals(FakeText.str(R.string.body_sum_sleep_less, FakeText.str(R.string.body_h, 6),
                        FakeText.str(R.string.body_h, 1))
                + FakeText.str(R.string.body_sum_gap) + FakeText.str(R.string.body_sum_resting, 52)
                + FakeText.str(R.string.body_sum_gap) + FakeText.str(R.string.body_sum_steps, String.format("%,d", 2725L)), s);
    }

    @Test public void summaryWithoutUsualOnlySaysHowLong() {
        FakeText t = new FakeText();
        long[] none = {-1, -1, -1, -1, -1, -1, -1};
        assertEquals(FakeText.str(R.string.body_sum_sleep, FakeText.str(R.string.body_h, 7)),
                BodyToday.summary(t, body(none, 420, null, null, new ArrayList<>())));
        assertNull(BodyToday.summary(t, body(none, -1, null, null, new ArrayList<>())));
    }

    @Test public void usualStepsAveragesEarlierDaysWithData() {
        long[] steps = {1000, -1, 3000, 4000, 5000, 6000, 2725};
        BodyToday b = body(steps, -1, null, null, new ArrayList<>());
        assertEquals(3800, b.usualSteps());
        assertEquals(2725, b.todaySteps());
        assertTrue(b.hasSteps());
        assertFalse(b.hasSleep());
        assertFalse(b.hasHeart());
    }
}
