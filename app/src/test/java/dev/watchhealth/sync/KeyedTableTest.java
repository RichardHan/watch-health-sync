package dev.watchhealth.sync;

import static org.junit.Assert.*;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class KeyedTableTest {
    private static final List<String> HEADER = List.of("date", "complete", "updated_at", "steps");

    @Test public void newTabGetsHeaderAndRowsInOrder() {
        Map<Integer, List<String>> changes = KeyedTable.changes(List.of(), HEADER,
                List.of(List.of("2026-12-10", "TRUE", "t1", "10"), List.of("2026-12-11", "FALSE", "t1", "")), 2);
        assertEquals(List.of(1, 2, 3), List.copyOf(changes.keySet()));
        assertEquals(HEADER, changes.get(1));
    }

    @Test public void sameDayIsUpdatedInPlaceNotDuplicated() {
        var existing = List.of(HEADER, List.of("2026-12-10", "true", "t1", "10"), List.of("2026-12-11", "false", "t1"));
        var desired = List.of(List.of("2026-12-11", "FALSE", "t2", "20"), List.of("2026-12-12", "FALSE", "t2", "5"));
        Map<Integer, List<String>> changes = KeyedTable.changes(existing, HEADER, desired, 2);
        assertEquals(List.of(3, 4), List.copyOf(changes.keySet()));
        assertEquals("20", changes.get(3).get(3));
    }

    @Test public void onlyTheTimestampChangingIsNotAChange() {
        var existing = List.of(HEADER, List.of("2026-12-10", "true", "t1", "10"));
        assertTrue(KeyedTable.changes(existing, HEADER, List.of(List.of("2026-12-10", "TRUE", "t9", "10")), 2).isEmpty());
        assertFalse(KeyedTable.changes(existing, HEADER, List.of(List.of("2026-12-10", "TRUE", "t9", "10")), -1).isEmpty());
    }

    @Test public void numbersComparedByValue() {
        assertTrue(KeyedTable.same("1.0E7", "10000000"));
        assertTrue(KeyedTable.same("63.5", "63.50"));
        assertFalse(KeyedTable.same("63.5", "63.6"));
        assertFalse(KeyedTable.same("", "0"));
        assertTrue(KeyedTable.same("true", "TRUE"));
        assertFalse(KeyedTable.same("Abc", "abc"));
    }

    @Test public void headerMayGrowOnTheRightOnly() {
        var shorter = List.of(List.of("date", "complete", "updated_at"));
        assertEquals(HEADER, KeyedTable.changes(shorter, HEADER, List.of(), 2).get(1));
        assertThrows(IllegalStateException.class,
                () -> KeyedTable.changes(List.of(List.of("Notes")), HEADER, List.of(), 2));
        var row = List.of("2026-12-10", "TRUE", "t", "1");
        assertThrows(IllegalStateException.class,
                () -> KeyedTable.changes(List.of(HEADER, row, row), HEADER, List.of(), 2));
    }
}
