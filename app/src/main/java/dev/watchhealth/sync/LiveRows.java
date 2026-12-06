package dev.watchhealth.sync;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

final class LiveRows {
    static List<String> daily(LocalDate day, Long steps, List<Long> readings, Long sleepMinutes) {
        if (steps == null && readings.isEmpty() && sleepMinutes == null) return null;
        List<Long> sorted = new ArrayList<>(readings);
        Collections.sort(sorted);
        int n = sorted.size();
        String median = n == 0 ? "" : Long.toString(n % 2 == 1 ? sorted.get(n / 2)
                : Math.round((sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0));
        return List.of(day + "/samsung-daily", "Samsung Health via Health Connect",
                day + " 00:00", day.plusDays(1) + " 00:00",
                steps == null ? "" : steps.toString(), median, n == 0 ? "" : Integer.toString(n),
                sleepMinutes == null ? "" : sleepMinutes.toString());
    }
}
