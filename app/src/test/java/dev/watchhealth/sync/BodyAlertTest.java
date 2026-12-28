package dev.watchhealth.sync;

import static org.junit.Assert.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.Test;

public class BodyAlertTest {
    private final LocalDate today = LocalDate.of(2026, 12, 25);

    /** Rows for the last {@code count} days ending today; sleep and resting estimate given per day (null = blank). */
    private static List<List<String>> rows(LocalDate today, Double[] sleep, Double[] rhr) {
        List<List<String>> rows = new ArrayList<>();
        int n = sleep.length;
        for (int i = 0; i < n; i++) {
            LocalDate day = today.minusDays(n - 1 - i);
            Map<String, String> v = new HashMap<>();
            if (sleep[i] != null) v.put("sleep_asleep_min", String.valueOf(sleep[i]));
            if (rhr[i] != null) v.put("resting_hr_est_bpm", String.valueOf(rhr[i]));
            rows.add(HealthTables.dailyRow(day.toString(), day.isBefore(today), "", v));
        }
        return rows;
    }

    /** 28 normal days (sleep around 420 min, resting around 55 bpm) followed by {@code tail}. */
    private TreeMap<LocalDate, BodyAlert.Day> history(double[] sleepTail, double[] rhrTail) {
        int n = 28 + sleepTail.length;
        Double[] sleep = new Double[n];
        Double[] rhr = new Double[n];
        for (int i = 0; i < 28; i++) {
            sleep[i] = 420.0 + (i % 5) * 6 - 12;   // 408..432
            rhr[i] = 55.0 + (i % 3) - 1;           // 54..56
        }
        for (int i = 0; i < sleepTail.length; i++) {
            sleep[28 + i] = Double.isNaN(sleepTail[i]) ? null : sleepTail[i];
            rhr[28 + i] = Double.isNaN(rhrTail[i]) ? null : rhrTail[i];
        }
        return BodyAlert.days(HealthTables.dailyHeader(), rows(today, sleep, rhr));
    }

    @Test public void normalNightsGiveNoAlert() {
        var days = history(new double[]{415, 425, 430}, new double[]{55, 56, 54});
        assertTrue(BodyAlert.check(days, today).isEmpty());
    }

    @Test public void threeShortNightsAlertOnce() {
        var days = history(new double[]{300, 290, 310}, new double[]{55, 55, 55});
        List<BodyAlert.Finding> found = BodyAlert.check(days, today);
        assertEquals(1, found.size());
        BodyAlert.Finding f = found.get(0);
        assertEquals(BodyAlert.Metric.SLEEP, f.metric);
        assertFalse(f.high);
        assertEquals(today.minusDays(2), f.runStart);
        assertEquals(420.0, f.median, 0.01);
        Text text = new FakeText();
        assertEquals(FakeText.pl(R.plurals.alert_sleep_short_title, 3, 3), f.title(text));
        String sep = FakeText.str(R.string.list_separator);
        assertTrue(f.text(text), f.text(text).contains("5.0" + sep + "4.8" + sep + "5.2"));

        String sent = BodyAlert.remember(found);
        assertTrue(BodyAlert.fresh(found, sent).isEmpty());
    }

    @Test public void runKeepsItsIdAsItContinues() {
        var days = history(new double[]{300, 290, 310, 295}, new double[]{55, 55, 55, 55});
        var yesterday = BodyAlert.check(days, today.minusDays(1));
        var now = BodyAlert.check(days, today);
        assertEquals(1, yesterday.size());
        assertEquals(1, now.size());
        assertEquals(4, now.get(0).days());
        assertEquals(today.minusDays(3), now.get(0).runStart);
        assertEquals(yesterday.get(0).id(), now.get(0).id());
        assertTrue(BodyAlert.fresh(now, BodyAlert.remember(yesterday)).isEmpty());
    }

    @Test public void twoOffNightsAreNotEnough() {
        var days = history(new double[]{420, 300, 290}, new double[]{55, 62, 63});
        assertTrue(BodyAlert.check(days, today).isEmpty());
    }

    @Test public void missingNightBreaksTheRun() {
        var days = history(new double[]{300, Double.NaN, 300}, new double[]{63, Double.NaN, 63});
        assertTrue(BodyAlert.check(days, today).isEmpty());
    }

    @Test public void highRestingHeartRateAlertsButLowDoesNot() {
        var high = BodyAlert.check(history(new double[]{420, 420, 420}, new double[]{61, 62, 63}), today);
        assertEquals(1, high.size());
        assertEquals(BodyAlert.Metric.RESTING_HR, high.get(0).metric);
        assertTrue(high.get(0).high);
        String sep = FakeText.str(R.string.list_separator);
        String shown = high.get(0).text(new FakeText());
        assertTrue(shown, shown.contains("61" + sep + "62" + sep + "63"));

        var low = BodyAlert.check(history(new double[]{420, 420, 420}, new double[]{47, 46, 47}), today);
        assertTrue(low.isEmpty());
    }

    @Test public void smallChangesStayUnderTheFloor() {
        // A very steady person: 3 bpm higher or 50 minutes less sleep is still inside the range.
        var days = history(new double[]{370, 370, 370}, new double[]{58, 58, 58});
        assertTrue(BodyAlert.check(days, today).isEmpty());
    }

    @Test public void runMayEndYesterdayWhenTodayHasNoDataYet() {
        var days = history(new double[]{300, 290, 310, Double.NaN}, new double[]{55, 55, 55, Double.NaN});
        var found = BodyAlert.check(days, today);
        assertEquals(1, found.size());
        assertEquals(today.minusDays(1), found.get(0).runEnd);
    }

    @Test public void tooLittleHistoryNeverAlerts() {
        Double[] sleep = {420.0, 420.0, 420.0, 420.0, 420.0, 300.0, 290.0, 310.0};
        Double[] rhr = new Double[sleep.length];
        var days = BodyAlert.days(HealthTables.dailyHeader(), rows(today, sleep, rhr));
        assertTrue(BodyAlert.check(days, today).isEmpty());
        String summary = BodyAlert.summary(new FakeText(), days, today, List.of());
        String building = FakeText.str(R.string.alert_building, BodyAlert.BASELINE_DAYS, BodyAlert.MIN_BASELINE_VALUES);
        assertEquals(FakeText.str(R.string.alert_summary_line, FakeText.str(R.string.alert_sleep), building) + "\n"
                + FakeText.str(R.string.alert_summary_line, FakeText.str(R.string.alert_rhr), building), summary);
    }

    @Test public void zeroSleepIsTreatedAsNoRecord() {
        var days = history(new double[]{0, 0, 0}, new double[]{55, 55, 55});
        assertTrue(BodyAlert.check(days, today).isEmpty());
    }

    @Test public void otherAppsRestingHeartRateIsUsedWhenNoEstimate() {
        List<String> header = HealthTables.dailyHeader();
        List<List<String>> rows = new ArrayList<>();
        for (int i = 30; i >= 0; i--) {
            LocalDate day = today.minusDays(i);
            rows.add(HealthTables.dailyRow(day.toString(), true, "",
                    Map.of("resting_hr_bpm", i < 3 ? "64" : String.valueOf(54 + i % 3))));
        }
        var found = BodyAlert.check(BodyAlert.days(header, rows), today);
        assertEquals(1, found.size());
        assertEquals(BodyAlert.Metric.RESTING_HR, found.get(0).metric);
    }

    @Test public void freshSkipsOnlyRunsAlreadySent() {
        var found = BodyAlert.check(history(new double[]{300, 290, 310}, new double[]{62, 63, 64}), today);
        assertEquals(2, found.size());
        String sentSleep = BodyAlert.remember(found.subList(0, 1));
        var fresh = BodyAlert.fresh(found, sentSleep);
        assertEquals(1, fresh.size());
        assertEquals(BodyAlert.Metric.RESTING_HR, fresh.get(0).metric);
        assertEquals(2, BodyAlert.fresh(found, "").size());
    }
}
