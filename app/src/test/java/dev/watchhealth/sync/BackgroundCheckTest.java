package dev.watchhealth.sync;

import org.junit.Test;
import static org.junit.Assert.*;

public class BackgroundCheckTest {
    private static final long NOW = 1_766_000_000_000L;
    private static final long MIN = 60_000L;

    @Test public void keepsOnlyTheLastDay() {
        String log = BackgroundCheck.add("", NOW - BackgroundCheck.DAY_MS - MIN);
        log = BackgroundCheck.add(log, NOW - 30 * MIN);
        log = BackgroundCheck.add(log, NOW);
        assertEquals(2, BackgroundCheck.count(log, NOW));
        assertEquals((NOW - 30 * MIN) + "," + NOW, log);
    }

    @Test public void damagedEntriesAreIgnored() {
        assertEquals(1, BackgroundCheck.count("abc,," + (NOW - MIN), NOW));
        assertEquals(0, BackgroundCheck.count(null, NOW));
        assertEquals(String.valueOf(NOW), BackgroundCheck.add("x", NOW));
    }

    @Test public void logIsCapped() {
        String log = "";
        for (int i = 300; i >= 0; i--) log = BackgroundCheck.add(log, NOW - i * MIN);
        assertEquals(200, BackgroundCheck.count(log, NOW));
        assertTrue(log.endsWith(String.valueOf(NOW)));
    }

    @Test public void summaryReadsPlainly() {
        Text t = new FakeText();
        String hourly = FakeText.plural(R.plurals.every_hours, 1, 1);
        assertEquals(FakeText.of(R.string.background_never, hourly), BackgroundCheck.summary(t, "", 0, NOW, 60));
        String log = BackgroundCheck.add(BackgroundCheck.add("", NOW - 95 * MIN), NOW - 20 * MIN);
        assertEquals(FakeText.of(R.string.background_summary, FakeText.plural(R.plurals.every_minutes, 15, 15),
                        FakeText.plural(R.plurals.ago_minutes, 20, 20), FakeText.plural(R.plurals.background_runs, 2, 2), 96),
                BackgroundCheck.summary(t, log, NOW - 20 * MIN, NOW, 15));
        assertEquals(FakeText.of(R.string.background_summary, FakeText.plural(R.plurals.every_hours, 3, 3),
                        FakeText.plural(R.plurals.ago_minutes, 20, 20), FakeText.plural(R.plurals.background_runs, 2, 2), 8),
                BackgroundCheck.summary(t, log, NOW - 20 * MIN, NOW, 180));
        assertEquals(FakeText.of(R.string.ago_now), BackgroundCheck.ago(t, NOW, NOW));
        assertEquals(FakeText.of(R.string.ago_hours_minutes, 1, 35), BackgroundCheck.ago(t, NOW - 95 * MIN, NOW));
        assertEquals(FakeText.plural(R.plurals.ago_hours, 2, 2), BackgroundCheck.ago(t, NOW - 120 * MIN, NOW));
    }

    @Test public void bucketsHavePlainNames() {
        assertEquals(FakeText.of(R.string.bucket_rare), BackgroundCheck.bucket(new FakeText(), 40));
        assertEquals(FakeText.of(R.string.bucket_unknown, 99), BackgroundCheck.bucket(new FakeText(), 99));
    }
}
