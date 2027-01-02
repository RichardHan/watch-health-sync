package dev.watchhealth.sync;

import static org.junit.Assert.*;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class HealthTablesTest {
    @Test public void columnNamesAreUniqueAndMachineFriendly() {
        for (String[][] columns : List.of(HealthTables.DAILY_COLUMNS, HealthTables.HOURLY_COLUMNS, HealthTables.EVENT_COLUMNS)) {
            var names = HealthTables.header(columns);
            assertEquals(names.size(), new HashSet<>(names).size());
            for (String name : names) assertTrue(name, name.matches("[a-z0-9_]+"));
            for (String[] column : columns) assertEquals(4, column.length);
        }
        assertEquals("date", HealthTables.dailyHeader().get(0));
        assertEquals("event_id", HealthTables.eventsHeader().get(0));
        assertEquals("hour", HealthTables.hourlyHeader().get(0));
    }

    @Test public void hourlyRowFollowsHeaderAndRejectsDailyOnlyColumns() {
        var row = HealthTables.hourlyRow("2026-12-13T05:00:00+08:00", false, "2026-12-13T05:20:00+08:00",
                Map.of("steps", "321", "sleep_deep_min", "12", "hr_samples", "7"));
        var header = HealthTables.hourlyHeader();
        assertEquals(header.size(), row.size());
        assertEquals("2026-12-13T05:00:00+08:00", row.get(0));
        assertEquals("FALSE", row.get(1));
        assertEquals("321", row.get(header.indexOf("steps")));
        assertEquals("12", row.get(header.indexOf("sleep_deep_min")));
        assertEquals("", row.get(header.indexOf("spo2_avg_pct")));
        assertThrows(IllegalArgumentException.class,
                () -> HealthTables.hourlyRow("2026-12-13T05:00:00+08:00", true, "", Map.of("weight_kg", "70")));
    }

    @Test public void tabsKeepHourlyWithItsLimit() {
        var tabs = HealthTables.tabs(List.of(), List.of(), List.of());
        assertEquals(List.of("Daily", "Hourly", "Events", "Schema"), tabs.stream().map(t -> t.name).toList());
        assertEquals(HealthTables.HOURLY_MAX_ROWS, tabs.get(1).maxRows);
        assertEquals(0, tabs.get(0).maxRows);
        assertTrue((long) HealthTables.HOURLY_MAX_ROWS * HealthTables.HOURLY_COLUMNS.length < 6_000_000L);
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
        for (String name : HealthTables.hourlyHeader()) assertTrue(keys.contains("Hourly." + name));
    }

    @Test public void sleepHeartColumnsAreAppendedOnTheRight() {
        var header = HealthTables.dailyHeader();
        int n = header.indexOf("resting_hr_est_bpm") + 1;
        assertEquals(List.of("sleep_hr_avg_bpm", "sleep_hr_min_bpm", "resting_hr_est_bpm"), header.subList(n - 3, n));
        assertEquals("missing_data", header.get(n - 4));
        assertEquals("HeartRateRecord", HealthTables.recordType(HealthTables.DAILY_COLUMNS[n - 1][3]));
    }

    @Test public void samsungColumnsAreAppendedOnTheRight() {
        var header = HealthTables.dailyHeader();
        int n = header.size();
        assertEquals(List.of("resting_hr_est_bpm", "energy_score", "skin_temp_avg_c", "skin_temp_min_c", "skin_temp_max_c"),
                header.subList(n - 5, n));
        assertNull(HealthTables.recordType(HealthTables.DAILY_COLUMNS[n - 1][3]));
    }

    @Test public void samsungColumnsReportWhetherThePhoneFillsThem() {
        var header = HealthTables.dailyHeader();
        var values = new java.util.HashMap<String, String>();
        values.put("energy_score", "81");
        var row = HealthTables.dailyRow("2027-01-01", true, "2027-01-02T08:00:00+08:00", values);
        Coverage coverage = Coverage.parse("");
        coverage.addRows(HealthTables.DAILY, header, List.of(row));
        var phone = new HealthTables.PhoneInfo(coverage, java.util.Set.of(), java.time.LocalDate.of(2027, 1, 2));
        String energy = null, skin = null;
        for (var r : HealthTables.schemaRows(phone)) {
            if (r.get(0).equals("Daily.energy_score")) energy = r.get(6);
            if (r.get(0).equals("Daily.skin_temp_avg_c")) skin = r.get(6);
        }
        assertEquals("yes", energy);
        assertEquals("never", skin);
    }

    @Test public void columnLetters() {
        assertEquals("A", SheetBook.column(1));
        assertEquals("Z", SheetBook.column(26));
        assertEquals("AA", SheetBook.column(27));
        assertEquals("AS", SheetBook.column(45));
    }
}
