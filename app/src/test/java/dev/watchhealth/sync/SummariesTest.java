package dev.watchhealth.sync;

import static org.junit.Assert.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class SummariesTest {
    private final LocalDate day = LocalDate.of(2026, 11, 29);

    @Test public void retryAfterLostResponseReadsSameSixRows() {
        var fixtures = Summaries.fixtures(day);
        var first = Summaries.changes(List.of(), fixtures);
        assertEquals(7, first.size());
        List<List<String>> readback = new ArrayList<>(first.values());
        readback.set(1, readback.get(1).subList(0, 7));
        assertTrue(Summaries.changes(readback, fixtures).isEmpty());
    }

    @Test public void nextDayUpdatesLateBucketAndAddsTwoRows() {
        var rows = new ArrayList<>(Summaries.changes(List.of(), Summaries.fixtures(day)).values());
        Map<Integer, List<String>> changes = Summaries.changes(rows, Summaries.fixtures(day.plusDays(1)));
        assertEquals(3, changes.size());
        assertEquals("252", changes.get(6).get(4));
        assertEquals("2026-11-29/09:00", changes.get(8).get(0));
        assertEquals("2026-11-28 23:00", changes.get(9).get(2));
    }

    @Test public void protectsUnrecognizedHeadersAndDuplicateKeys() {
        assertThrows(IllegalStateException.class, () -> Summaries.changes(List.of(List.of("Notes")), List.of()));
        var row = Summaries.fixtures(day).get(0);
        assertThrows(IllegalStateException.class,
                () -> Summaries.changes(List.of(Summaries.HEADER, row, row), List.of()));
    }
}
