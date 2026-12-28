package dev.watchhealth.sync;

import static org.junit.Assert.*;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.Test;

public class GapsTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 23);
    private static final String AT = "2026-12-23T10:00:00+08:00";

    private static List<String> day(String date, boolean complete, Map<String, String> values) {
        return HealthTables.dailyRow(date, complete, AT, values);
    }

    private static String missing(List<String> row) {
        return row.get(HealthTables.dailyHeader().indexOf(HealthTables.MISSING));
    }

    @Test public void missingDataComesRightAfterVo2Max() {
        // Appended after vo2max_ml_kg_min; later columns may follow it on the right.
        List<String> header = HealthTables.dailyHeader();
        assertEquals(HealthTables.MISSING, header.get(header.indexOf("vo2max_ml_kg_min") + 1));
        assertEquals("always", HealthTables.schemaRows(new HealthTables.PhoneInfo(new Coverage(), java.util.Set.of(), TODAY)).stream()
                .filter(r -> r.get(0).equals("Daily." + HealthTables.MISSING)).findFirst().orElseThrow()
                .get(HealthTables.SCHEMA_HEADER.indexOf("provided_now")));
    }

    @Test public void marksOnlyKindsThisPhoneHasProvidedSinceTheirFirstDay() {
        List<List<String>> daily = List.of(
                day("2026-11-20", true, Map.of("steps", "3000")),
                day("2026-12-08", true, Map.of("steps", "11315", "hr_samples", "1425", "spo2_avg_pct", "95", "sleep_session_min", "289")),
                day("2026-12-09", true, Map.of("steps", "6691", "hr_samples", "625")),
                day("2026-12-24", false, Map.of()));
        Coverage coverage = new Coverage();
        coverage.addRows(HealthTables.DAILY, HealthTables.dailyHeader(), daily);
        coverage.see("Daily.sleep_session_min", "2026-11-30");
        List<List<String>> marked = Gaps.mark(daily, coverage);

        // Sleep, SpO2 and heart rate started after 11-20, so that day only checks steps.
        assertEquals(Gaps.NONE, missing(marked.get(0)));
        assertEquals(Gaps.NONE, missing(marked.get(1)));
        assertEquals("sleep;spo2", missing(marked.get(2)));
        // A day with no data at all lists every kind the phone provides; resting HR and HRV never came, so they are left out.
        assertEquals("steps;heart_rate;sleep;spo2", missing(marked.get(3)));
        // The input rows are not changed.
        assertEquals("", missing(daily.get(2)));
        assertEquals(HealthTables.dailyHeader().size(), marked.get(2).size());
    }

    @Test public void remembersFinishedGapsWithinThirtyDaysAndForgetsFilledOnes() {
        TreeMap<LocalDate, String> gaps = new TreeMap<>();
        Coverage coverage = new Coverage();
        coverage.see("Daily.sleep_session_min", "2026-11-01");
        List<List<String>> first = Gaps.mark(List.of(
                day("2026-11-10", true, Map.of()),
                day("2026-12-09", true, Map.of()),
                day("2026-12-10", true, Map.of()),
                day("2026-12-12", true, Map.of()),
                day("2026-12-13", true, Map.of("sleep_session_min", "352")),
                day("2026-12-23", false, Map.of())), coverage);
        Gaps.update(gaps, first, TODAY);
        assertEquals("2026-12-09=sleep,2026-12-10=sleep,2026-12-12=sleep", Gaps.serialize(gaps));

        // A late Samsung Health sync fills 12-10.
        Gaps.update(gaps, Gaps.mark(List.of(day("2026-12-10", true, Map.of("sleep_session_min", "300"))), coverage), TODAY);
        assertEquals("2026-12-09=sleep,2026-12-12=sleep", Gaps.serialize(gaps));
        assertEquals(gaps, Gaps.parse(Gaps.serialize(gaps)));
        Text text = new FakeText();
        String sep = FakeText.of(R.string.list_separator);
        String sleep = FakeText.of(R.string.kind_sleep);
        assertEquals(FakeText.of(R.string.gaps_summary, 30,
                FakeText.plural(R.plurals.gaps_kind_days, 2, sleep, 2, "12-09" + sep + "12-12")), Gaps.summary(text, gaps));

        // Thirty days later the old gaps are no longer retried.
        Gaps.prune(gaps, LocalDate.of(2027, 1, 11));
        assertEquals("2026-12-12=sleep", Gaps.serialize(gaps));
        Gaps.prune(gaps, LocalDate.of(2027, 1, 12));
        assertTrue(gaps.isEmpty());
        assertEquals("", Gaps.summary(text, gaps));
    }

    @Test public void dueSkipsTheNormalRefreshWindowAndGroupsNeighbours() {
        TreeMap<LocalDate, String> gaps = Gaps.parse("2026-12-09=sleep,2026-12-10=sleep;spo2,2026-12-12=sleep,2026-12-21=hrv,bad,=x,2026-13-01=sleep");
        assertEquals(4, gaps.size());
        List<LocalDate> due = Gaps.due(gaps, TODAY.minusDays(6), TODAY);
        assertEquals(List.of(LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 12)), due);
        List<LocalDate[]> runs = Gaps.runs(due);
        assertEquals(2, runs.size());
        assertArrayEquals(new LocalDate[]{LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 10)}, runs.get(0));
        assertArrayEquals(new LocalDate[]{LocalDate.of(2026, 12, 12), LocalDate.of(2026, 12, 12)}, runs.get(1));
    }

    @Test public void summaryShowsTheLastFiveDaysPerKind() {
        TreeMap<LocalDate, String> gaps = new TreeMap<>();
        for (int i = 1; i <= 7; i++) gaps.put(LocalDate.of(2026, 12, i), "sleep");
        gaps.put(LocalDate.of(2026, 12, 3), "sleep;spo2");
        String sep = FakeText.of(R.string.list_separator);
        String sleep = FakeText.plural(R.plurals.gaps_kind_days, 7, FakeText.of(R.string.kind_sleep), 7,
                FakeText.of(R.string.gaps_more, String.join(sep, "12-03", "12-04", "12-05", "12-06", "12-07")));
        String spo2 = FakeText.plural(R.plurals.gaps_kind_days, 1, FakeText.of(R.string.kind_spo2), 1, "12-03");
        assertEquals(FakeText.of(R.string.gaps_summary, 30, sleep + FakeText.of(R.string.group_separator) + spo2),
                Gaps.summary(new FakeText(), gaps));
    }
}
