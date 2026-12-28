package dev.watchhealth.sync;

import org.junit.Test;
import static org.junit.Assert.*;

public class SyncIntervalTest {
    @Test public void defaultIsOneHourAndUnknownValuesFallBack() {
        assertEquals(60, SyncInterval.DEFAULT);
        assertEquals(60, SyncInterval.sanitize(0));
        assertEquals(60, SyncInterval.sanitize(45));
        assertEquals(180, SyncInterval.sanitize(180));
        assertEquals(15, SyncInterval.sanitize(15));
    }

    @Test public void labelsAndRunsPerDay() {
        assertEquals("15 分鐘", SyncInterval.label(15));
        assertEquals("30 分鐘", SyncInterval.label(30));
        assertEquals("1 小時", SyncInterval.label(60));
        assertEquals("6 小時", SyncInterval.label(360));
        assertEquals(96, SyncInterval.perDay(15));
        assertEquals(24, SyncInterval.perDay(60));
        assertEquals(4, SyncInterval.perDay(360));
        assertEquals(2, SyncInterval.indexOf(60));
        assertEquals(2, SyncInterval.indexOf(7));
    }
}
