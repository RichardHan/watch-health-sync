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
        assertEquals("每 1 小時背景排程：還沒跑過", BackgroundCheck.summary("", 0, NOW, 60));
        String log = BackgroundCheck.add(BackgroundCheck.add("", NOW - 95 * MIN), NOW - 20 * MIN);
        assertEquals("每 15 分鐘背景排程：最近一次 20 分鐘前，過去 24 小時跑了 2 次（每 15 分鐘一次約 96 次）",
                BackgroundCheck.summary(log, NOW - 20 * MIN, NOW, 15));
        assertEquals("每 3 小時背景排程：最近一次 20 分鐘前，過去 24 小時跑了 2 次（每 3 小時一次約 8 次）",
                BackgroundCheck.summary(log, NOW - 20 * MIN, NOW, 180));
        assertEquals("剛剛", BackgroundCheck.ago(NOW, NOW));
        assertEquals("1 小時 35 分鐘前", BackgroundCheck.ago(NOW - 95 * MIN, NOW));
        assertEquals("2 小時前", BackgroundCheck.ago(NOW - 120 * MIN, NOW));
    }

    @Test public void bucketsHavePlainNames() {
        assertEquals("很少使用，排程可能一天只跑一次", BackgroundCheck.bucket(40));
        assertEquals("未知（99）", BackgroundCheck.bucket(99));
    }
}
