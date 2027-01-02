package dev.watchhealth.sync;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** The HRV tab: one row per watch reading, failed ones included (they show what the watch could measure). */
final class HrvRows {
    static final String TAB = "HRV";
    static final int MAX_ROWS = 5000;
    private static final DateTimeFormatter KEY = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.ROOT);

    static List<String> header() {
        return List.of("reading_start_local", "date", "duration_s", "trigger", "screen", "result",
                "beats_total", "beats_kept", "hrv_rmssd_ms", "hrv_sdnn_ms", "mean_hr_bpm",
                "stress_estimate_0_100", "stress_level", "baseline_rmssd_ms", "baseline_readings", "source");
    }

    static List<List<String>> rows(List<HrvReading> readings, ZoneId zone) {
        List<List<String>> rows = new ArrayList<>();
        for (HrvReading r : readings) {
            String key = KEY.format(Instant.ofEpochMilli(r.start).atZone(zone));
            rows.add(List.of(key, key.substring(0, 10),
                    String.valueOf(Math.max(0, Math.round((r.end - r.start) / 1000.0))),
                    r.trigger, r.screen(), r.result,
                    String.valueOf(r.total), String.valueOf(r.kept),
                    decimal(r.rmssd), decimal(r.sdnn), decimal(r.meanHr),
                    r.stressScore < 0 ? "" : String.valueOf(r.stressScore), r.stressLevel,
                    decimal(r.baselineRmssd), r.baselineCount == 0 ? "" : String.valueOf(r.baselineCount),
                    r.source));
        }
        return rows;
    }

    static SheetBook.Tab tab(List<HrvReading> readings, ZoneId zone) {
        return new SheetBook.Tab(TAB, header(), rows(readings, zone), -1, 0, MAX_ROWS);
    }

    /** One decimal, or empty for "none"; whole numbers keep ".0" so the sheet reads them as numbers. */
    static String decimal(double value) {
        return value <= 0 ? "" : String.format(Locale.ROOT, "%.1f", value);
    }

    private HrvRows() {}
}
