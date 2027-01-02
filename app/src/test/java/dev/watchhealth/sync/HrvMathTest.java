package dev.watchhealth.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

import dev.watchhealth.hrv.BeatCollector;
import dev.watchhealth.hrv.HrvMath;
import dev.watchhealth.hrv.Stress;

public class HrvMathTest {
    private static List<Integer> alternating(int count, int a, int b) {
        List<Integer> out = new ArrayList<>();
        for (int i = 0; i < count; i++) out.add(i % 2 == 0 ? a : b);
        return out;
    }

    @Test public void rmssdAndSdnnOfAlternatingBeats() {
        HrvMath.Result r = HrvMath.compute(alternating(41, 800, 840), null);
        assertEquals(41, r.total);
        assertEquals(41, r.kept);
        assertEquals(40, r.pairs);
        assertEquals(40.0, r.rmssd, 1e-9);
        assertEquals(20.25, r.sdnn, 0.1);
        assertEquals(60000.0 / (820 - 20.0 / 41), r.meanHr, 0.01);
        assertTrue(r.usable());
    }

    @Test public void flaggedAndOutOfRangeBeatsAreDropped() {
        List<Integer> ibi = alternating(40, 800, 840);
        List<Integer> status = new ArrayList<>(java.util.Collections.nCopies(40, 0));
        ibi.set(10, 250);          // too short
        ibi.set(20, 2500);         // too long
        status.set(30, -1);        // watch says error
        HrvMath.Result r = HrvMath.compute(ibi, status);
        assertEquals(37, r.kept);
        // Each dropped beat removes the two pairs that touched it.
        assertEquals(39 - 6, r.pairs);
        assertEquals(40.0, r.rmssd, 1e-9);
    }

    @Test public void missedBeatFarFromNeighboursIsDropped() {
        List<Integer> ibi = alternating(40, 800, 840);
        ibi.set(15, 1640); // two beats merged into one interval
        HrvMath.Result r = HrvMath.compute(ibi, null);
        assertEquals(39, r.kept);
        assertEquals(40.0, r.rmssd, 1e-9);
    }

    @Test public void breakMarkerIsNotABeatAndSplitsPairs() {
        List<Integer> ibi = new ArrayList<>(alternating(10, 800, 840));
        ibi.add(-1);
        ibi.addAll(alternating(10, 900, 940));
        HrvMath.Result r = HrvMath.compute(ibi, null);
        assertEquals(20, r.total);
        assertEquals(18, r.pairs);
        assertFalse(r.usable());
    }

    @Test public void emptyReading() {
        HrvMath.Result r = HrvMath.compute(List.of(), null);
        assertEquals(0, r.kept);
        assertEquals(0.0, r.rmssd, 0);
        assertFalse(r.usable());
    }

    @Test public void collectorInsertsBreakWhenBeatsGoMissing() {
        BeatCollector c = new BeatCollector();
        c.add(1000, List.of(800), List.of(0), 1);
        c.add(1800, List.of(800), List.of(0), 1);
        c.add(2800, List.of(), List.of(), 1);          // no beat this second: fine
        c.add(3400, List.of(800, 800), List.of(0, 0), 1);
        c.add(9000, List.of(800), List.of(0), 1);      // 5.6 s later but one beat: beats were lost
        assertEquals(Arrays.asList(800, 800, 800, 800, -1, 800), c.intervals());
        assertEquals(5, c.points());
        assertEquals(4, c.pointsWithIbi());
        assertFalse(c.mostlyDetached());
    }

    @Test public void collectorSeesDetachedWatch() {
        BeatCollector c = new BeatCollector();
        c.add(1000, List.of(), List.of(), -3);
        c.add(2000, List.of(), List.of(), -3);
        c.add(3000, List.of(900), List.of(0), 1);
        assertTrue(c.mostlyDetached());
    }

    @Test public void stressNeedsTenEarlierReadings() {
        Stress s = Stress.estimate(40, Arrays.asList(40.0, 42.0, 38.0));
        assertEquals(Stress.Level.LEARNING, s.level);
        assertEquals(-1, s.score);
        assertEquals(3, s.baselineCount);
    }

    @Test public void stressAgainstOwnBaseline() {
        List<Double> earlier = Arrays.asList(40.0, 42.0, 38.0, 45.0, 35.0, 41.0, 39.0, 44.0, 36.0, 40.0);
        Stress usual = Stress.estimate(40, earlier);
        assertEquals(Stress.Level.LOW, usual.level);
        assertEquals(30, usual.score);
        assertEquals(40.0, usual.baselineRmssd, 0.01);
        Stress low = Stress.estimate(25, earlier);
        assertEquals(Stress.Level.HIGH, low.level);
        assertTrue(low.score >= 70);
        Stress high = Stress.estimate(80, earlier);
        assertEquals(0, high.score);
    }

    @Test public void readingRoundTripAndScreen() throws Exception {
        org.json.JSONObject json = new org.json.JSONObject()
                .put("id", 5L).put("start", 5L).put("end", 95005L).put("trigger", "auto")
                .put("screenStart", "on").put("screenEnd", "off").put("result", "ok").put("rmssd", 41.5)
                .put("total", 100).put("kept", 95).put("pairs", 90).put("source", "samsung_sdk");
        HrvReading r = HrvReading.fromJson(json);
        assertTrue(r.ok());
        assertEquals("turned_off", r.screen());
        HrvReading again = HrvReading.fromJson(r.toJson());
        assertEquals(41.5, again.rmssd, 0);
        assertEquals(95005L, again.end);
        assertEquals(-1, again.stressScore);
    }
}
