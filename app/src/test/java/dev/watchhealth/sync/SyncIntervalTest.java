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
        Text t = new FakeText();
        assertEquals(FakeText.plural(R.plurals.every_minutes, 15, 15), SyncInterval.label(t, 15));
        assertEquals(FakeText.plural(R.plurals.every_minutes, 30, 30), SyncInterval.label(t, 30));
        assertEquals(FakeText.plural(R.plurals.every_hours, 1, 1), SyncInterval.label(t, 60));
        assertEquals(FakeText.plural(R.plurals.every_hours, 6, 6), SyncInterval.label(t, 360));
        assertEquals(96, SyncInterval.perDay(15));
        assertEquals(24, SyncInterval.perDay(60));
        assertEquals(4, SyncInterval.perDay(360));
        assertEquals(2, SyncInterval.indexOf(60));
        assertEquals(2, SyncInterval.indexOf(7));
    }
}
