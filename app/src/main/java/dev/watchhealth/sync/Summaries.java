package dev.watchhealth.sync;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Columns A:H belong to the prototype. Users may keep notes from column I onwards. */
final class Summaries {
    static final List<String> HEADER = List.of("Key", "Source", "Start (Taipei)", "End (Taipei)",
            "Steps", "Median HR (bpm)", "HR samples", "Sleep (min)");

    static List<List<String>> fixtures(LocalDate today) {
        List<List<String>> rows = new ArrayList<>();
        // Completed days only. On the following run a late step reading revises yesterday's bucket.
        for (int age = 3; age >= 1; age--) {
            LocalDate day = today.minusDays(age);
            rows.add(List.of(day + "/09:00", "Synthetic watch A", day + " 09:00", day + " 09:30",
                    age == 1 ? "240" : "252", "72", "5", ""));
            rows.add(List.of(day + "/sleep", "Synthetic watch B", day.minusDays(1) + " 23:00",
                    day + " 07:00", "", "", "", "480"));
        }
        return rows;
    }

    static Map<Integer, List<String>> changes(List<List<String>> existing, List<List<String>> desired) {
        Map<Integer, List<String>> updates = new LinkedHashMap<>();
        if (existing.isEmpty()) updates.put(1, HEADER);
        else if (!HEADER.equals(existing.get(0))) throw new IllegalStateException("Unexpected sheet header");
        Map<String, Integer> byKey = new HashMap<>();
        for (int i = 1; i < existing.size(); i++) {
            List<String> row = existing.get(i);
            if (row.isEmpty()) continue;
            if (byKey.put(row.get(0), i) != null) throw new IllegalStateException("Duplicate sheet keys");
        }
        int nextRow = Math.max(existing.size(), 1) + 1;
        for (List<String> row : desired) {
            Integer index = byKey.get(row.get(0));
            if (index == null) updates.put(nextRow++, row);
            else if (!equivalent(existing.get(index), row)) updates.put(index + 1, row);
        }
        return updates;
    }

    // Sheets omits trailing empty cells when returning a range.
    private static boolean equivalent(List<String> actual, List<String> desired) {
        if (actual.size() > desired.size()) return false;
        for (int i = 0; i < desired.size(); i++) {
            if (!desired.get(i).equals(i < actual.size() ? actual.get(i) : "")) return false;
        }
        return true;
    }
}
