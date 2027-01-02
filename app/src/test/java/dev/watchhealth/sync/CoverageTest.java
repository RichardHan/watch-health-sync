package dev.watchhealth.sync;

import static org.junit.Assert.*;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Test;

public class CoverageTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 19);

    @Test public void tracksFirstAndLastDatePerColumnAndRoundTrips() {
        Coverage c = new Coverage();
        c.addRows(HealthTables.DAILY, HealthTables.dailyHeader(), List.of(
                HealthTables.dailyRow("2026-10-27", true, "2026-12-19T10:00:00+08:00", Map.of("steps", "100")),
                HealthTables.dailyRow("2026-12-19", false, "2026-12-19T10:00:00+08:00", Map.of("steps", "5", "hr_avg_bpm", "70")),
                HealthTables.dailyRow("2026-11-01", true, "2026-12-19T10:00:00+08:00", Map.of("weight_kg", "70.1"))));
        c.addRows(HealthTables.HOURLY, HealthTables.hourlyHeader(), List.of(
                HealthTables.hourlyRow("2026-12-18T23:00:00+08:00", true, "x", Map.of("sleep_deep_min", "20"))));
        c.addEvents(List.of(List.of("id1", "sleep", "2026-12-18T23:10:00+08:00", "", "", "", "", "", "", "", "app")));
        assertEquals("2026-10-27", c.first("Daily.steps"));
        assertEquals("2026-12-19", c.last("Daily.steps"));
        assertFalse(c.has("Daily.day_complete"));
        assertFalse(c.has("Daily.updated_at"));
        assertEquals("yes", c.state("Daily.steps", TODAY));
        assertEquals("stopped", c.state("Daily.weight_kg", TODAY));
        assertEquals("never", c.state("Daily.floors", TODAY));
        assertEquals("2026-12-18", c.last("Hourly.sleep_deep_min"));
        assertEquals("sleep=yes", c.eventTypes(TODAY));

        Coverage back = Coverage.parse(c.serialize());
        assertEquals(c.serialize(), back.serialize());
        assertEquals("2026-10-27", back.first("Daily.steps"));
        assertEquals("", Coverage.parse("bad;Daily.x=nope,2026-01-01;=1,2").serialize());
    }

    @Test public void recentWindowIsSevenDaysIncludingToday() {
        Coverage c = new Coverage();
        c.see("Daily.a", "2026-12-13");
        c.see("Daily.b", "2026-12-12");
        assertEquals("yes", c.state("Daily.a", TODAY));
        assertEquals("stopped", c.state("Daily.b", TODAY));
    }

    @Test public void schemaMarksWhatThisPhoneProvides() {
        Coverage c = new Coverage();
        c.see("Daily.steps", "2026-10-27");
        c.see("Daily.steps", "2026-12-19");
        c.see("Daily.weight_kg", "2026-11-02");
        c.see("Events.*", "2026-12-18");
        c.see("Events.type:sleep", "2026-12-18");
        var phone = new HealthTables.PhoneInfo(c, Set.of("StepsRecord", "WeightRecord", "FloorsClimbedRecord"), TODAY);
        var rows = HealthTables.schemaRows(phone);
        assertEquals("about", rows.get(0).get(0));
        assertTrue(rows.get(0).get(4).contains("phone's time zone"));
        int state = HealthTables.SCHEMA_HEADER.indexOf("provided_now");
        int first = HealthTables.SCHEMA_HEADER.indexOf("first_date");
        int source = HealthTables.SCHEMA_HEADER.indexOf("source");
        assertEquals(List.of("yes", "2026-10-27", "2026-12-19"), List.of(row(rows, "Daily.steps").get(state),
                row(rows, "Daily.steps").get(first), row(rows, "Daily.steps").get(first + 1)));
        assertTrue(row(rows, "Daily.steps").get(source).startsWith("StepsRecord"));
        assertEquals("stopped", row(rows, "Daily.weight_kg").get(state));
        assertEquals("never", row(rows, "Daily.floors").get(state));
        assertEquals("not_permitted", row(rows, "Daily.glucose_avg_mmol_l").get(state));
        assertEquals("always", row(rows, "Daily.date").get(state));
        assertEquals("always", row(rows, "Hourly.updated_at").get(state));
        assertEquals("always", row(rows, "Events.event_id").get(state));
        assertEquals("yes", row(rows, "Events.value").get(state));
        assertTrue(row(rows, "Events.type").get(4).contains("sleep=yes"));
        assertTrue(rows.stream().anyMatch(r -> r.get(0).equals("tab.Synthetic summaries") && r.get(4).startsWith("Legacy")));
        assertTrue(rows.stream().anyMatch(r -> r.get(0).equals("tab.Watch summaries") && r.get(4).startsWith("Legacy")));
        for (var r : rows) assertEquals(HealthTables.SCHEMA_HEADER.size(), r.size());
    }

    @Test public void everyMeasuredColumnNamesAHealthConnectRecordOrSamsung() {
        for (String[][] columns : List.of(HealthTables.DAILY_COLUMNS, HealthTables.HOURLY_COLUMNS)) {
            for (String[] column : columns) {
                boolean app = column[3].startsWith("app");
                boolean samsung = column[3].startsWith(SamsungHealth.SOURCE);
                assertEquals(column[0], app || samsung, HealthTables.recordType(column[3]) == null);
            }
        }
    }

    @Test public void oldFiveColumnSchemaHeaderIsExtendedInPlace() {
        var old = List.of("key", "tab", "column", "unit", "description");
        List<List<String>> existing = List.of(old, List.of("about", "*", "*", "", "old text"));
        var changes = KeyedTable.changes(existing, HealthTables.SCHEMA_HEADER, HealthTables.schemaRows(), -1);
        assertEquals(HealthTables.SCHEMA_HEADER, changes.get(1));
        assertEquals("about", changes.get(2).get(0));
    }

    private static List<String> row(List<List<String>> rows, String key) {
        return rows.stream().filter(r -> r.get(0).equals(key)).findFirst().orElseThrow();
    }
}
