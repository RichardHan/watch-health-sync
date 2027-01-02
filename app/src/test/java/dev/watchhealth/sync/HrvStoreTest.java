package dev.watchhealth.sync;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

public class HrvStoreTest {
    private static final long DAY = 24L * 60 * 60 * 1000;

    private static HrvReading reading(long start, String result, double rmssd) {
        HrvReading r = new HrvReading();
        r.id = start;
        r.start = start;
        r.end = start + 90_000;
        r.result = result;
        r.rmssd = rmssd;
        r.trigger = "auto";
        r.screenStart = "off";
        r.screenEnd = "off";
        r.source = "samsung_sdk";
        return r;
    }

    @Test public void mergeKeepsOrderIgnoresRepeatsAndEstimatesStress() {
        List<HrvReading> list = new ArrayList<>();
        long base = 1_800_000_000_000L;
        for (int i = 0; i < 12; i++) assertTrue(HrvStore.merge(list, reading(base + i * 3_600_000L, "ok", 40 + (i % 3))));
        assertTrue(HrvStore.merge(list, reading(base - DAY, "no_data", 0)));
        assertFalse(HrvStore.merge(list, reading(base, "ok", 99)));
        assertEquals(13, list.size());
        assertEquals("no_data", list.get(0).result);
        assertEquals("learning", list.get(1).stressLevel);

        HrvReading low = reading(base + 20 * 3_600_000L, "ok", 20);
        HrvStore.merge(list, low);
        assertEquals("high", low.stressLevel);
        assertEquals(12, low.baselineCount);
    }

    @Test public void baselineOnlyUsesTheLastFourteenDays() {
        List<HrvReading> list = new ArrayList<>();
        long base = 1_800_000_000_000L;
        for (int i = 0; i < 12; i++) HrvStore.merge(list, reading(base + i * 1000L, "ok", 40));
        HrvReading later = reading(base + 15 * DAY, "ok", 40);
        HrvStore.merge(list, later);
        assertEquals("learning", later.stressLevel);
        assertEquals(0, later.baselineCount);
    }

    @Test public void sheetRows() {
        HrvReading ok = reading(0, "ok", 42);
        ok.total = 110;
        ok.kept = 104;
        ok.sdnn = 51.26;
        ok.meanHr = 63.0;
        ok.stressScore = 35;
        ok.stressLevel = "low";
        ok.baselineRmssd = 44.0;
        ok.baselineCount = 20;
        HrvReading failed = reading(3_600_000L, "no_data", 0);
        failed.screenEnd = "on";
        List<List<String>> rows = HrvRows.rows(List.of(ok, failed), ZoneId.of("Asia/Taipei"));
        assertEquals(HrvRows.header().size(), rows.get(0).size());
        assertEquals(List.of("1970-01-01 08:00:00", "1970-01-01", "90", "auto", "off", "ok", "110", "104",
                "42.0", "51.3", "63.0", "35", "low", "44.0", "20", "samsung_sdk"), rows.get(0));
        assertEquals(List.of("1970-01-01 09:00:00", "1970-01-01", "90", "auto", "turned_on", "no_data", "0", "0",
                "", "", "", "", "", "", "", "samsung_sdk"), rows.get(1));
    }
}
