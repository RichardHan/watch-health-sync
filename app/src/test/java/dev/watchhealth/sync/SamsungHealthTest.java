package dev.watchhealth.sync;

import static org.junit.Assert.*;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.Test;

public class SamsungHealthTest {
    private static List<String> row(String date) {
        return HealthTables.dailyRow(date, true, "2027-01-02T08:00:00+08:00", Map.of("steps", "5000"));
    }

    @Test public void mergePutsValuesIntoTheMatchingDay() {
        var values = new HashMap<LocalDate, Map<String, String>>();
        values.put(LocalDate.of(2027, 1, 2), Map.of(SamsungHealth.ENERGY, "81", SamsungHealth.SKIN_AVG, "33.4"));
        List<List<String>> out = SamsungHealth.merge(List.of(row("2027-01-01"), row("2027-01-02")), values);
        var header = HealthTables.dailyHeader();
        int energy = header.indexOf(SamsungHealth.ENERGY), skin = header.indexOf(SamsungHealth.SKIN_AVG);
        assertEquals("", out.get(0).get(energy));
        assertEquals("81", out.get(1).get(energy));
        assertEquals("33.4", out.get(1).get(skin));
        assertEquals("5000", out.get(1).get(header.indexOf("steps")));
        assertEquals(header.size(), out.get(1).size());
    }

    @Test public void mergeIgnoresUnknownColumnsAndRowKeys() {
        var values = new HashMap<LocalDate, Map<String, String>>();
        values.put(LocalDate.of(2027, 1, 1), Map.of("nope", "1", "date", "2020-01-01"));
        List<List<String>> out = SamsungHealth.merge(List.of(row("2027-01-01")), values);
        assertEquals(row("2027-01-01"), out.get(0));
    }

    @Test public void todayShowsLatestScoreAndWeekAverage() {
        var values = new HashMap<LocalDate, Map<String, String>>();
        values.put(LocalDate.of(2026, 12, 30), Map.of(SamsungHealth.ENERGY, "70"));
        values.put(LocalDate.of(2026, 12, 31), Map.of(SamsungHealth.ENERGY, "75"));
        values.put(LocalDate.of(2027, 1, 1), Map.of(SamsungHealth.ENERGY, "86"));
        values.put(LocalDate.of(2027, 1, 2), Map.of(SamsungHealth.SKIN_AVG, "33.1"));
        SamsungHealth.Today t = SamsungHealth.summarize(values);
        assertEquals(SamsungHealth.Today.READY, t.state);
        assertEquals(Integer.valueOf(86), t.score);
        assertEquals(LocalDate.of(2027, 1, 1), t.scoreDate);
        assertEquals(77, t.average);
        assertEquals(3, t.days);
    }

    @Test public void todayWithoutScores() {
        SamsungHealth.Today t = SamsungHealth.summarize(Map.of());
        assertEquals(SamsungHealth.Today.READY, t.state);
        assertNull(t.score);
    }

    @Test public void buildsWithoutTheSdkHaveNoReader() {
        assertNull(SamsungHealth.reader());
    }
}
