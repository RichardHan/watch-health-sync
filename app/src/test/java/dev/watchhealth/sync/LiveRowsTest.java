package dev.watchhealth.sync;

import java.time.LocalDate;
import java.util.List;
import org.junit.Test;
import static org.junit.Assert.*;

public class LiveRowsTest {
    private static final LocalDate DAY = LocalDate.of(2026, 12, 5);

    @Test public void missingIsNotZeroAndAnEmptyDayIsNotExported() {
        assertNull(LiveRows.daily(DAY, null, List.of(), null));
        var row = LiveRows.daily(DAY, 0L, List.of(), null);
        assertEquals("0", row.get(4));
        assertEquals("", row.get(5));
        assertEquals("", row.get(7));
    }

    @Test public void sameDayHasStableKeyAndOnlyDailyMetrics() {
        var row = LiveRows.daily(DAY, 3456L, List.of(70L, 64L, 78L, 71L), 430L);
        assertEquals(List.of("2026-12-05/samsung-daily", "Samsung Health via Health Connect",
                "2026-12-05 00:00", "2026-12-06 00:00", "3456", "71", "4", "430"), row);
        var updated = LiveRows.daily(DAY, 3500L, List.of(72L), null);
        assertEquals(row.get(0), updated.get(0));
        assertTrue(Summaries.changes(List.of(Summaries.HEADER, row), List.of(updated)).containsKey(2));
        assertTrue(Summaries.changes(List.of(Summaries.HEADER, updated), List.of(updated)).isEmpty());
    }
}
