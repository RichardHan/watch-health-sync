package dev.watchhealth.sync;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Row-level diff for a sheet tab whose first column is a unique key. */
final class KeyedTable {
    /**
     * Returns 1-based sheet row numbers to write. Existing keys are updated in place, new keys are
     * appended. A header that is a prefix of the wanted header is extended (new columns on the right).
     * The volatile column (for example updated_at) is ignored when deciding whether a row changed.
     */
    static Map<Integer, List<String>> changes(List<List<String>> existing, List<String> header,
                                              List<List<String>> desired, int volatileColumn) {
        Map<Integer, List<String>> updates = new LinkedHashMap<>();
        if (existing.isEmpty() || existing.get(0).isEmpty()) {
            updates.put(1, header);
        } else {
            List<String> current = existing.get(0);
            if (!current.equals(header)) {
                if (current.size() < header.size() && header.subList(0, current.size()).equals(current)) {
                    updates.put(1, header);
                } else {
                    throw new IllegalStateException("Unexpected sheet header");
                }
            }
        }
        Map<String, Integer> byKey = new HashMap<>();
        for (int i = 1; i < existing.size(); i++) {
            List<String> row = existing.get(i);
            if (row.isEmpty() || row.get(0).isEmpty()) continue;
            if (byKey.put(row.get(0), i) != null) throw new IllegalStateException("Duplicate sheet keys");
        }
        Map<String, List<String>> wanted = new LinkedHashMap<>();
        for (List<String> row : desired) wanted.put(row.get(0), row);
        int nextRow = Math.max(existing.size(), 1) + 1;
        for (List<String> row : wanted.values()) {
            Integer index = byKey.get(row.get(0));
            if (index == null) updates.put(nextRow++, row);
            else if (!equivalent(existing.get(index), row, volatileColumn)) updates.put(index + 1, row);
        }
        return updates;
    }

    // Sheets omits trailing empty cells and returns numbers and booleans in its own format.
    static boolean equivalent(List<String> actual, List<String> desired, int skip) {
        if (actual.size() > desired.size()) return false;
        for (int i = 0; i < desired.size(); i++) {
            if (i == skip) continue;
            if (!same(i < actual.size() ? actual.get(i) : "", desired.get(i))) return false;
        }
        return true;
    }

    static boolean same(String actual, String desired) {
        if (actual.equals(desired)) return true;
        if (actual.isEmpty() || desired.isEmpty()) return false;
        if (actual.equalsIgnoreCase(desired)) return "true".equalsIgnoreCase(desired) || "false".equalsIgnoreCase(desired);
        try {
            return new BigDecimal(actual).compareTo(new BigDecimal(desired)) == 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private KeyedTable() {}
}
