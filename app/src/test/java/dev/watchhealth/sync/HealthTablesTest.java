package dev.watchhealth.sync;

import static org.junit.Assert.*;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class HealthTablesTest {
    @Test public void columnNamesAreUniqueAndMachineFriendly() {
        for (String[][] columns : List.of(HealthTables.DAILY_COLUMNS, HealthTables.EVENT_COLUMNS)) {
            var names = HealthTables.header(columns);
            assertEquals(names.size(), new HashSet<>(names).size());
            for (String name : names) assertTrue(name, name.matches("[a-z0-9_]+"));
            for (String[] column : columns) assertEquals(3, column.length);
        }
        assertEquals("date", HealthTables.dailyHeader().get(0));
        assertEquals("event_id", HealthTables.eventsHeader().get(0));
    }

    @Test public void dailyRowFollowsHeaderAndLeavesMissingBlank() {
        var row = HealthTables.dailyRow("2026-12-11", true, "2026-12-12T09:00:00+08:00",
                Map.of("steps", "1234", "sleep_deep_min", "61"));
        var header = HealthTables.dailyHeader();
        assertEquals(header.size(), row.size());
        assertEquals("TRUE", row.get(1));
        assertEquals("1234", row.get(header.indexOf("steps")));
        assertEquals("61", row.get(header.indexOf("sleep_deep_min")));
        assertEquals("", row.get(header.indexOf("weight_kg")));
        assertThrows(IllegalArgumentException.class,
                () -> HealthTables.dailyRow("2026-12-11", true, "", Map.of("stepz", "1")));
    }

    @Test public void schemaDescribesEveryColumnOnce() {
        var rows = HealthTables.schemaRows();
        var keys = new HashSet<String>();
        for (var row : rows) {
            assertEquals(HealthTables.SCHEMA_HEADER.size(), row.size());
            assertTrue(keys.add(row.get(0)));
        }
        for (String name : HealthTables.dailyHeader()) assertTrue(keys.contains("Daily." + name));
        for (String name : HealthTables.eventsHeader()) assertTrue(keys.contains("Events." + name));
    }

    @Test public void columnLetters() {
        assertEquals("A", SheetBook.column(1));
        assertEquals("Z", SheetBook.column(26));
        assertEquals("AA", SheetBook.column(27));
        assertEquals("AS", SheetBook.column(45));
    }
}
