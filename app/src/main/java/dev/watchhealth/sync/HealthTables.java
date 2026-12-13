package dev.watchhealth.sync;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Sheet layout meant for other programs to read. Column names never change meaning; new
 * columns are only ever appended on the right. Every timestamp is Asia/Taipei (+08:00).
 */
final class HealthTables {
    static final String DAILY = "Daily";
    static final String HOURLY = "Hourly";
    static final String EVENTS = "Events";
    static final String SCHEMA = "Schema";
    /**
     * Hourly rows kept before the oldest are deleted: 200,000 rows x 27 columns is about 5.4
     * million of a spreadsheet's 10 million cells, roughly 22 years of hours that have data.
     */
    static final int HOURLY_MAX_ROWS = 200_000;

    /** name, unit, description */
    static final String[][] DAILY_COLUMNS = {
            {"date", "YYYY-MM-DD", "Calendar day in Asia/Taipei (UTC+08:00). Unique key of the row."},
            {"day_complete", "boolean", "FALSE while the day is still running (today), TRUE once the Taipei day has ended."},
            {"updated_at", "ISO 8601 +08:00", "When the app last changed a value in this row."},
            {"steps", "count", "Total steps. Health Connect removes duplicates between apps by its app priority."},
            {"distance_m", "m", "Total distance."},
            {"floors", "count", "Floors climbed."},
            {"elevation_gained_m", "m", "Elevation gained."},
            {"active_kcal", "kcal", "Active energy burned."},
            {"total_kcal", "kcal", "Total energy burned including basal, as computed by Health Connect."},
            {"basal_kcal", "kcal", "Basal metabolic energy."},
            {"hr_avg_bpm", "bpm", "Average heart rate of all samples in the day."},
            {"hr_min_bpm", "bpm", "Lowest heart-rate sample."},
            {"hr_max_bpm", "bpm", "Highest heart-rate sample."},
            {"hr_samples", "count", "Number of heart-rate samples."},
            {"resting_hr_bpm", "bpm", "Average resting heart rate."},
            {"hrv_rmssd_avg_ms", "ms", "Average heart rate variability (RMSSD)."},
            {"spo2_avg_pct", "%", "Average blood oxygen saturation."},
            {"spo2_min_pct", "%", "Lowest blood oxygen saturation reading."},
            {"respiratory_rate_avg_brpm", "breaths/min", "Average respiratory rate."},
            {"sleep_session_min", "min", "Total length of sleep sessions that ENDED on this date (wake date)."},
            {"sleep_asleep_min", "min", "Light + deep + REM + unspecified sleep in those sessions; session length when no stages were recorded."},
            {"sleep_awake_min", "min", "Awake, awake in bed and out of bed time inside those sessions."},
            {"sleep_light_min", "min", "Light sleep stage."},
            {"sleep_deep_min", "min", "Deep sleep stage."},
            {"sleep_rem_min", "min", "REM sleep stage."},
            {"exercise_sessions", "count", "Exercise sessions that started on this date."},
            {"exercise_min", "min", "Total length of those exercise sessions."},
            {"hydration_l", "L", "Water intake."},
            {"nutrition_kcal", "kcal", "Food energy logged."},
            {"protein_g", "g", "Protein logged."},
            {"carbs_g", "g", "Total carbohydrate logged."},
            {"fat_g", "g", "Total fat logged."},
            {"weight_kg", "kg", "Last weight reading of the day."},
            {"body_fat_pct", "%", "Last body fat reading of the day."},
            {"lean_mass_kg", "kg", "Last lean body mass reading of the day."},
            {"bone_mass_kg", "kg", "Last bone mass reading of the day."},
            {"body_water_mass_kg", "kg", "Last body water mass reading of the day."},
            {"height_m", "m", "Last height reading of the day."},
            {"bp_systolic_avg_mmhg", "mmHg", "Average systolic blood pressure."},
            {"bp_diastolic_avg_mmhg", "mmHg", "Average diastolic blood pressure."},
            {"glucose_avg_mmol_l", "mmol/L", "Average blood glucose (mg/dL = mmol/L x 18)."},
            {"body_temp_avg_c", "°C", "Average body temperature."},
            {"basal_body_temp_avg_c", "°C", "Average basal body temperature."},
            {"skin_temp_delta_avg_c", "°C", "Average skin temperature difference from the device baseline."},
            {"vo2max_ml_kg_min", "mL/kg/min", "Last VO2 max reading of the day."},
    };

    /** name, unit, description */
    static final String[][] HOURLY_COLUMNS = {
            {"hour", "ISO 8601 +08:00", "Start of the clock hour in Asia/Taipei, for example 2026-12-13T05:00:00+08:00. Unique key of the row; the hour runs to the next full hour."},
            {"hour_complete", "boolean", "FALSE while the hour is still running, TRUE once it has ended."},
            {"updated_at", "ISO 8601 +08:00", "When the app last changed a value in this row."},
            {"steps", "count", "Steps in this hour. Health Connect removes duplicates between apps by its app priority."},
            {"distance_m", "m", "Distance in this hour."},
            {"floors", "count", "Floors climbed in this hour."},
            {"elevation_gained_m", "m", "Elevation gained in this hour."},
            {"active_kcal", "kcal", "Active energy burned in this hour."},
            {"total_kcal", "kcal", "Total energy burned in this hour including basal, as computed by Health Connect."},
            {"basal_kcal", "kcal", "Basal metabolic energy in this hour."},
            {"hr_avg_bpm", "bpm", "Average heart rate of the samples in this hour."},
            {"hr_min_bpm", "bpm", "Lowest heart-rate sample in this hour."},
            {"hr_max_bpm", "bpm", "Highest heart-rate sample in this hour."},
            {"hr_samples", "count", "Number of heart-rate samples in this hour. Low counts mean the watch measured rarely."},
            {"hrv_rmssd_avg_ms", "ms", "Average heart rate variability (RMSSD) readings in this hour."},
            {"spo2_avg_pct", "%", "Average blood oxygen saturation readings in this hour."},
            {"spo2_min_pct", "%", "Lowest blood oxygen saturation reading in this hour."},
            {"respiratory_rate_avg_brpm", "breaths/min", "Average respiratory rate readings in this hour."},
            {"skin_temp_delta_avg_c", "°C", "Average skin temperature difference from the device baseline in this hour."},
            {"sleep_asleep_min", "min", "Minutes of this hour spent asleep (light + deep + REM + unspecified), by clock time, not by wake date."},
            {"sleep_awake_min", "min", "Minutes of this hour awake inside a sleep session."},
            {"sleep_light_min", "min", "Minutes of this hour in light sleep."},
            {"sleep_deep_min", "min", "Minutes of this hour in deep sleep."},
            {"sleep_rem_min", "min", "Minutes of this hour in REM sleep."},
            {"exercise_min", "min", "Minutes of this hour inside an exercise session."},
            {"hydration_l", "L", "Water intake logged in this hour."},
            {"nutrition_kcal", "kcal", "Food energy logged in this hour."},
    };

    static final String[][] EVENT_COLUMNS = {
            {"event_id", "text", "Health Connect record id. Unique key; stays the same when the record is revised."},
            {"type", "text", "exercise, sleep, weight, body_fat, blood_pressure, blood_glucose, body_temperature or vo2max."},
            {"start", "ISO 8601 +08:00", "Start time (or measurement time) in Asia/Taipei."},
            {"end", "ISO 8601 +08:00", "End time for sessions; same as start for single readings."},
            {"duration_min", "min", "Session length for exercise and sleep."},
            {"value", "see unit", "Main value: asleep minutes for sleep, the reading for measurements."},
            {"unit", "text", "Unit of value."},
            {"value2", "see unit2", "Second value: diastolic pressure for blood_pressure."},
            {"unit2", "text", "Unit of value2."},
            {"detail", "text", "Exercise type and title, or sleep stage minutes as name=minutes pairs."},
            {"source_app", "text", "Android package of the app that wrote the record."},
    };

    static final List<String> SCHEMA_HEADER = List.of("key", "tab", "column", "unit", "description");

    static List<String> header(String[][] columns) {
        List<String> names = new ArrayList<>();
        for (String[] column : columns) names.add(column[0]);
        return names;
    }

    static List<String> dailyHeader() { return header(DAILY_COLUMNS); }
    static List<String> eventsHeader() { return header(EVENT_COLUMNS); }
    static List<String> hourlyHeader() { return header(HOURLY_COLUMNS); }

    /** Builds a Daily row; unknown keys are rejected so a typo cannot silently drop data. */
    static List<String> dailyRow(String date, boolean complete, String updatedAt, Map<String, String> values) {
        return row(dailyHeader(), "daily", date, complete, updatedAt, values);
    }

    /** Builds an Hourly row keyed by the hour's start; unknown keys are rejected. */
    static List<String> hourlyRow(String hour, boolean complete, String updatedAt, Map<String, String> values) {
        return row(hourlyHeader(), "hourly", hour, complete, updatedAt, values);
    }

    private static List<String> row(List<String> names, String kind, String key, boolean complete, String updatedAt,
                                    Map<String, String> values) {
        Set<String> known = new HashSet<>(names);
        for (String name : values.keySet()) {
            if (!known.contains(name)) throw new IllegalArgumentException("Unknown " + kind + " column " + name);
        }
        List<String> row = new ArrayList<>();
        row.add(key);
        row.add(complete ? "TRUE" : "FALSE");
        row.add(updatedAt);
        for (int i = 3; i < names.size(); i++) {
            String value = values.get(names.get(i));
            row.add(value == null ? "" : value);
        }
        return row;
    }

    static List<List<String>> schemaRows() {
        List<List<String>> rows = new ArrayList<>();
        rows.add(List.of("about", "*", "*", "", "Written by Watch Health Sync from Android Health Connect. All dates and times are Asia/Taipei (UTC+08:00). Blank means no data, never zero. Rows are keyed by the first column and updated in place; columns may be added on the right, never renamed."));
        rows.add(List.of("tab.Daily", DAILY, "*", "", "One row per Taipei calendar day, from the oldest day Health Connect can read until today. Today's row keeps changing until day_complete is TRUE."));
        rows.add(List.of("tab.Hourly", HOURLY, "*", "", "One row per Taipei clock hour that has any reading, from the oldest day Health Connect can read until now. Hours with no data have no row. How often a value appears depends on how often the watch measured. Every hour is kept; only past " + HOURLY_MAX_ROWS + " rows (about 22 years, near the spreadsheet's cell limit) are the oldest rows deleted."));
        rows.add(List.of("tab.Events", EVENTS, "*", "", "One row per exercise session, sleep session and spot measurement, sorted by start."));
        rows.add(List.of("tab.Watch summaries", "Watch summaries", "*", "", "Older 3-day prototype tab. No longer updated; use Daily."));
        for (String[] column : DAILY_COLUMNS) rows.add(List.of(DAILY + "." + column[0], DAILY, column[0], column[1], column[2]));
        for (String[] column : HOURLY_COLUMNS) rows.add(List.of(HOURLY + "." + column[0], HOURLY, column[0], column[1], column[2]));
        for (String[] column : EVENT_COLUMNS) rows.add(List.of(EVENTS + "." + column[0], EVENTS, column[0], column[1], column[2]));
        return rows;
    }

    static List<SheetBook.Tab> tabs(List<List<String>> daily, List<List<String>> events) {
        return tabs(daily, List.of(), events);
    }

    static List<SheetBook.Tab> tabs(List<List<String>> daily, List<List<String>> hourly, List<List<String>> events) {
        return List.of(
                new SheetBook.Tab(DAILY, dailyHeader(), daily, 2, 0),
                new SheetBook.Tab(HOURLY, hourlyHeader(), hourly, 2, 0, HOURLY_MAX_ROWS),
                new SheetBook.Tab(EVENTS, eventsHeader(), events, -1, 2),
                new SheetBook.Tab(SCHEMA, SCHEMA_HEADER, schemaRows(), -1, -1));
    }

    private HealthTables() {}
}
