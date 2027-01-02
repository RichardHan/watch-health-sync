package dev.watchhealth.sync;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Sheet layout meant for other programs to read. Column names never change meaning; new
 * columns are only ever appended on the right. Every date and hour is in the phone's time zone and every timestamp carries its UTC offset.
 */
final class HealthTables {
    static final String DAILY = "Daily";
    static final String HOURLY = "Hourly";
    static final String EVENTS = "Events";
    static final String SCHEMA = "Schema";
    /** Daily column naming the kinds of watch data missing that day. */
    static final String MISSING = "missing_data";
    /**
     * Hourly rows kept before the oldest are deleted: 200,000 rows x 27 columns is about 5.4
     * million of a spreadsheet's 10 million cells, roughly 22 years of hours that have data.
     */
    static final int HOURLY_MAX_ROWS = 200_000;

    /** name, unit, description, source (Health Connect record type and how it is combined) */
    static final String[][] DAILY_COLUMNS = {
            {"date", "YYYY-MM-DD", "Calendar day in the phone's time zone (see the about row). Unique key of the row.", "app (row key)"},
            {"day_complete", "boolean", "FALSE while the day is still running (today), TRUE once the local day has ended.", "app (computed by Watch Health Sync)"},
            {"updated_at", "ISO 8601 with offset", "When the app last changed a value in this row.", "app (computed by Watch Health Sync)"},
            {"steps", "count", "Total steps. Health Connect removes duplicates between apps by its app priority.", "StepsRecord (Health Connect daily aggregate COUNT_TOTAL)"},
            {"distance_m", "m", "Total distance.", "DistanceRecord (daily aggregate DISTANCE_TOTAL)"},
            {"floors", "count", "Floors climbed.", "FloorsClimbedRecord (daily aggregate FLOORS_CLIMBED_TOTAL)"},
            {"elevation_gained_m", "m", "Elevation gained.", "ElevationGainedRecord (daily aggregate ELEVATION_GAINED_TOTAL)"},
            {"active_kcal", "kcal", "Active energy burned.", "ActiveCaloriesBurnedRecord (daily aggregate ACTIVE_CALORIES_TOTAL)"},
            {"total_kcal", "kcal", "Total energy burned including basal, as computed by Health Connect.", "TotalCaloriesBurnedRecord (daily aggregate ENERGY_TOTAL)"},
            {"basal_kcal", "kcal", "Basal metabolic energy.", "BasalMetabolicRateRecord (daily aggregate BASAL_CALORIES_TOTAL)"},
            {"hr_avg_bpm", "bpm", "Average heart rate of all samples in the day.", "HeartRateRecord (daily aggregate BPM_AVG)"},
            {"hr_min_bpm", "bpm", "Lowest heart-rate sample.", "HeartRateRecord (daily aggregate BPM_MIN)"},
            {"hr_max_bpm", "bpm", "Highest heart-rate sample.", "HeartRateRecord (daily aggregate BPM_MAX)"},
            {"hr_samples", "count", "Number of heart-rate samples.", "HeartRateRecord (daily aggregate MEASUREMENTS_COUNT)"},
            {"resting_hr_bpm", "bpm", "Average resting heart rate, only from apps that write it to Health Connect. Samsung Health (Galaxy Watch) does not write this to Health Connect, so with Samsung alone it stays blank; use resting_hr_est_bpm instead.", "RestingHeartRateRecord (daily aggregate BPM_AVG)"},
            {"hrv_rmssd_avg_ms", "ms", "Average heart rate variability (RMSSD), only from apps that write it to Health Connect. Samsung Health (Galaxy Watch) does not write this to Health Connect, so with Samsung alone it stays blank. It cannot be worked out from heart-rate samples.", "HeartRateVariabilityRmssdRecord (mean of readings)"},
            {"spo2_avg_pct", "%", "Average blood oxygen saturation.", "OxygenSaturationRecord (mean of readings)"},
            {"spo2_min_pct", "%", "Lowest blood oxygen saturation reading.", "OxygenSaturationRecord (lowest reading)"},
            {"respiratory_rate_avg_brpm", "breaths/min", "Average respiratory rate, only from apps that write it to Health Connect. Samsung Health (Galaxy Watch) does not write this to Health Connect, so with Samsung alone it stays blank.", "RespiratoryRateRecord (mean of readings)"},
            {"sleep_session_min", "min", "Total length of sleep sessions that ENDED on this date (wake date).", "SleepSessionRecord (session start to end)"},
            {"sleep_asleep_min", "min", "Light + deep + REM + unspecified sleep in those sessions; session length when no stages were recorded.", "SleepSessionRecord (stages LIGHT, DEEP, REM, SLEEPING)"},
            {"sleep_awake_min", "min", "Awake, awake in bed and out of bed time inside those sessions.", "SleepSessionRecord (stages AWAKE, AWAKE_IN_BED, OUT_OF_BED)"},
            {"sleep_light_min", "min", "Light sleep stage.", "SleepSessionRecord (stage LIGHT)"},
            {"sleep_deep_min", "min", "Deep sleep stage.", "SleepSessionRecord (stage DEEP)"},
            {"sleep_rem_min", "min", "REM sleep stage.", "SleepSessionRecord (stage REM)"},
            {"exercise_sessions", "count", "Exercise sessions that started on this date.", "ExerciseSessionRecord (count)"},
            {"exercise_min", "min", "Total length of those exercise sessions.", "ExerciseSessionRecord (start to end)"},
            {"hydration_l", "L", "Water intake.", "HydrationRecord (daily aggregate VOLUME_TOTAL)"},
            {"nutrition_kcal", "kcal", "Food energy logged.", "NutritionRecord (daily aggregate ENERGY_TOTAL)"},
            {"protein_g", "g", "Protein logged.", "NutritionRecord (daily aggregate PROTEIN_TOTAL)"},
            {"carbs_g", "g", "Total carbohydrate logged.", "NutritionRecord (daily aggregate TOTAL_CARBOHYDRATE_TOTAL)"},
            {"fat_g", "g", "Total fat logged.", "NutritionRecord (daily aggregate TOTAL_FAT_TOTAL)"},
            {"weight_kg", "kg", "Last weight reading of the day.", "WeightRecord (last reading)"},
            {"body_fat_pct", "%", "Last body fat reading of the day.", "BodyFatRecord (last reading)"},
            {"lean_mass_kg", "kg", "Last lean body mass reading of the day.", "LeanBodyMassRecord (last reading)"},
            {"bone_mass_kg", "kg", "Last bone mass reading of the day.", "BoneMassRecord (last reading)"},
            {"body_water_mass_kg", "kg", "Last body water mass reading of the day.", "BodyWaterMassRecord (last reading)"},
            {"height_m", "m", "Last height reading of the day.", "HeightRecord (last reading)"},
            {"bp_systolic_avg_mmhg", "mmHg", "Average systolic blood pressure.", "BloodPressureRecord (mean systolic)"},
            {"bp_diastolic_avg_mmhg", "mmHg", "Average diastolic blood pressure.", "BloodPressureRecord (mean diastolic)"},
            {"glucose_avg_mmol_l", "mmol/L", "Average blood glucose (mg/dL = mmol/L x 18).", "BloodGlucoseRecord (mean of readings)"},
            {"body_temp_avg_c", "°C", "Average body temperature.", "BodyTemperatureRecord (mean of readings)"},
            {"basal_body_temp_avg_c", "°C", "Average basal body temperature.", "BasalBodyTemperatureRecord (mean of readings)"},
            {"skin_temp_delta_avg_c", "°C", "Average skin temperature difference from the device baseline.", "SkinTemperatureRecord (mean of deltas; only on phones with the skin temperature feature)"},
            {"vo2max_ml_kg_min", "mL/kg/min", "Last VO2 max reading of the day.", "Vo2MaxRecord (last reading)"},
            {MISSING, "text", "Kinds of daily watch data with NO record in Health Connect on this day, separated by ';' "
                    + "(for example sleep;spo2), or none when nothing is missing. A blank value in another column of a day listed here means "
                    + "the watch recorded nothing (not worn, charging, or not synced), never zero. Kinds checked: " + Gaps.kindNames()
                    + "; a kind is only checked from the first day this phone ever provided it. The app reads a day listed here from "
                    + "Health Connect again every 6 hours for " + Gaps.RETRY_DAYS + " days, so a late watch sync fills it in and the value changes. "
                    + "Provisional while day_complete is FALSE.",
                    "app (computed by Watch Health Sync)"},
            {"sleep_hr_avg_bpm", "bpm", "Average heart rate during sleep sessions that ENDED on this date (wake date).", "HeartRateRecord (samples inside SleepSessionRecord sessions, mean)"},
            {"sleep_hr_min_bpm", "bpm", "Lowest heart-rate sample during those sleep sessions.", "HeartRateRecord (samples inside SleepSessionRecord sessions, lowest)"},
            {"resting_hr_est_bpm", "bpm", "Estimated resting heart rate computed by this app: the lowest average over any 30 minutes of those sleep sessions with at least 3 samples. Blank when the watch measured too rarely during sleep. Use this for resting heart rate trends; it is usually close to, not equal to, the resting heart rate Samsung Health shows.", "HeartRateRecord (samples inside SleepSessionRecord sessions, lowest 30-minute mean)"},
            {SamsungHealth.ENERGY, "score 0-100", "Samsung Health's energy score for this day (how ready your body is, from sleep, heart rate and activity). "
                    + "Samsung Health does not write it to Health Connect; the app reads it straight from Samsung Health, only in preview builds with Samsung's developer mode on. Blank otherwise.",
                    SamsungHealth.SOURCE + " EnergyScoreType (daily score)"},
            {SamsungHealth.SKIN_AVG, "°C", "Average measured skin temperature (absolute, not a difference) of Samsung Health readings that ENDED on this date; the watch measures it while you sleep. "
                    + "Read straight from Samsung Health like energy_score. Compare with skin_temp_delta_avg_c, which comes from Health Connect.",
                    SamsungHealth.SOURCE + " SkinTemperatureType (mean of SKIN_TEMPERATURE)"},
            {SamsungHealth.SKIN_MIN, "°C", "Lowest skin temperature in those readings.", SamsungHealth.SOURCE + " SkinTemperatureType (lowest MIN_SKIN_TEMPERATURE)"},
            {SamsungHealth.SKIN_MAX, "°C", "Highest skin temperature in those readings.", SamsungHealth.SOURCE + " SkinTemperatureType (highest MAX_SKIN_TEMPERATURE)"},
    };

    /** name, unit, description, source (Health Connect record type and how it is combined) */
    static final String[][] HOURLY_COLUMNS = {
            {"hour", "ISO 8601 with offset", "Start of the clock hour in the phone's time zone, for example 2026-12-13T05:00:00+08:00. Unique key of the row; the hour runs to the next full hour.", "app (row key)"},
            {"hour_complete", "boolean", "FALSE while the hour is still running, TRUE once it has ended.", "app (computed by Watch Health Sync)"},
            {"updated_at", "ISO 8601 with offset", "When the app last changed a value in this row.", "app (computed by Watch Health Sync)"},
            {"steps", "count", "Steps in this hour. Health Connect removes duplicates between apps by its app priority.", "StepsRecord (hourly aggregate COUNT_TOTAL)"},
            {"distance_m", "m", "Distance in this hour.", "DistanceRecord (hourly aggregate DISTANCE_TOTAL)"},
            {"floors", "count", "Floors climbed in this hour.", "FloorsClimbedRecord (hourly aggregate FLOORS_CLIMBED_TOTAL)"},
            {"elevation_gained_m", "m", "Elevation gained in this hour.", "ElevationGainedRecord (hourly aggregate ELEVATION_GAINED_TOTAL)"},
            {"active_kcal", "kcal", "Active energy burned in this hour.", "ActiveCaloriesBurnedRecord (hourly aggregate ACTIVE_CALORIES_TOTAL)"},
            {"total_kcal", "kcal", "Total energy burned in this hour including basal, as computed by Health Connect.", "TotalCaloriesBurnedRecord (hourly aggregate ENERGY_TOTAL)"},
            {"basal_kcal", "kcal", "Basal metabolic energy in this hour.", "BasalMetabolicRateRecord (hourly aggregate BASAL_CALORIES_TOTAL)"},
            {"hr_avg_bpm", "bpm", "Average heart rate of the samples in this hour.", "HeartRateRecord (hourly aggregate BPM_AVG)"},
            {"hr_min_bpm", "bpm", "Lowest heart-rate sample in this hour.", "HeartRateRecord (hourly aggregate BPM_MIN)"},
            {"hr_max_bpm", "bpm", "Highest heart-rate sample in this hour.", "HeartRateRecord (hourly aggregate BPM_MAX)"},
            {"hr_samples", "count", "Number of heart-rate samples in this hour. Low counts mean the watch measured rarely.", "HeartRateRecord (hourly aggregate MEASUREMENTS_COUNT)"},
            {"hrv_rmssd_avg_ms", "ms", "Average heart rate variability (RMSSD) readings in this hour. Samsung Health (Galaxy Watch) does not write this to Health Connect, so with Samsung alone it stays blank.", "HeartRateVariabilityRmssdRecord (mean of readings)"},
            {"spo2_avg_pct", "%", "Average blood oxygen saturation readings in this hour.", "OxygenSaturationRecord (mean of readings)"},
            {"spo2_min_pct", "%", "Lowest blood oxygen saturation reading in this hour.", "OxygenSaturationRecord (lowest reading)"},
            {"respiratory_rate_avg_brpm", "breaths/min", "Average respiratory rate readings in this hour. Samsung Health (Galaxy Watch) does not write this to Health Connect, so with Samsung alone it stays blank.", "RespiratoryRateRecord (mean of readings)"},
            {"skin_temp_delta_avg_c", "°C", "Average skin temperature difference from the device baseline in this hour.", "SkinTemperatureRecord (mean of deltas)"},
            {"sleep_asleep_min", "min", "Minutes of this hour spent asleep (light + deep + REM + unspecified), by clock time, not by wake date.", "SleepSessionRecord (stages LIGHT, DEEP, REM, SLEEPING, by clock time)"},
            {"sleep_awake_min", "min", "Minutes of this hour awake inside a sleep session.", "SleepSessionRecord (stages AWAKE, AWAKE_IN_BED, OUT_OF_BED, by clock time)"},
            {"sleep_light_min", "min", "Minutes of this hour in light sleep.", "SleepSessionRecord (stage LIGHT, by clock time)"},
            {"sleep_deep_min", "min", "Minutes of this hour in deep sleep.", "SleepSessionRecord (stage DEEP, by clock time)"},
            {"sleep_rem_min", "min", "Minutes of this hour in REM sleep.", "SleepSessionRecord (stage REM, by clock time)"},
            {"exercise_min", "min", "Minutes of this hour inside an exercise session.", "ExerciseSessionRecord (by clock time)"},
            {"hydration_l", "L", "Water intake logged in this hour.", "HydrationRecord (hourly aggregate VOLUME_TOTAL)"},
            {"nutrition_kcal", "kcal", "Food energy logged in this hour.", "NutritionRecord (hourly aggregate ENERGY_TOTAL)"},
    };

    static final String[][] EVENT_COLUMNS = {
            {"event_id", "text", "Health Connect record id. Unique key; stays the same when the record is revised.", "app (row key)"},
            {"type", "text", "exercise, sleep, weight, body_fat, blood_pressure, blood_glucose, body_temperature or vo2max.", "app, from the record type named in type"},
            {"start", "ISO 8601 with offset", "Start time (or measurement time) in the phone's time zone.", "app, from the record type named in type"},
            {"end", "ISO 8601 with offset", "End time for sessions; same as start for single readings.", "app, from the record type named in type"},
            {"duration_min", "min", "Session length for exercise and sleep.", "app, from the record type named in type"},
            {"value", "see unit", "Main value: asleep minutes for sleep, the reading for measurements.", "app, from the record type named in type"},
            {"unit", "text", "Unit of value.", "app, from the record type named in type"},
            {"value2", "see unit2", "Second value: diastolic pressure for blood_pressure.", "app, from the record type named in type"},
            {"unit2", "text", "Unit of value2.", "app, from the record type named in type"},
            {"detail", "text", "Exercise type and title, or sleep stage minutes as name=minutes pairs.", "app, from the record type named in type"},
            {"source_app", "text", "Android package of the app that wrote the record.", "Record metadata dataOrigin"},
    };

    /**
     * The first five columns are the original Schema layout; the rest were appended on the right so
     * existing readers keep working.
     */
    static final List<String> SCHEMA_HEADER = List.of("key", "tab", "column", "unit", "description",
            "source", "provided_now", "first_date", "last_date");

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

    /** What the app knows about this phone when it writes the Schema tab. */
    static final class PhoneInfo {
        final Coverage coverage;
        /** Health Connect record type simple names the app may read, for example "StepsRecord". */
        final Set<String> granted;
        final LocalDate today;

        PhoneInfo(Coverage coverage, Set<String> granted, LocalDate today) {
            this.coverage = coverage;
            this.granted = granted;
            this.today = today;
        }
    }

    static String readme(String zone) {
        return "README. This spreadsheet is written by Watch Health Sync (an Android app) from Android Health Connect, "
            + "which gets its data from Samsung Health and the Galaxy Watch. It belongs to one person and is meant for any AI or program to read and analyze. "
            + "Tabs: Daily = one row per day; Hourly = one row per clock hour that has data; Events = one row per sleep session, exercise session or spot measurement; "
            + "Schema = this tab, one row per column of the other tabs. "
            + "Time zone: dates and hours follow the phone's time zone, " + zone + ", when they were written; every timestamp carries its UTC offset. "
            + "A blank cell means no data, never zero. Rows are keyed by their first column and updated in place, so a day or hour appears once. "
            + "Columns are never renamed or removed; new columns are only added on the right. "
            + "Schema columns: unit and description explain the value; source names the Health Connect record type and how values are combined; "
            + "provided_now is yes (this phone wrote a value in the last " + Coverage.RECENT_DAYS + " days), stopped (only older values), "
            + "never (no value written yet), not_permitted (the record type is not allowed in Health Connect), or always (row keys and app columns); "
            + "first_date and last_date are the first and last local dates with a value. "
            + "Columns marked never or not_permitted stay in the sheet because other readers find columns by name; skip them in analysis. "
            + "Daily.missing_data lists the kinds of daily watch data (steps, heart rate, sleep, SpO2 and so on) with no record that day, or none; "
            + "a day the watch recorded nothing still has a row, with missing_data listing every kind. "
            + "Sleep in Daily counts on the date you woke up; sleep in Hourly is by clock time. Heart-rate samples are summarized, never copied raw. "
            + "Samsung Health does not write resting heart rate, heart rate variability (HRV) or respiratory rate to Health Connect, so with a Galaxy Watch "
            + "resting_hr_bpm, hrv_rmssd_avg_ms and respiratory_rate_avg_brpm stay blank; resting_hr_est_bpm is this app's resting heart-rate estimate from heart rate during sleep. HRV is not available. "
            + "energy_score and skin_temp_avg_c/min/max come straight from Samsung Health (its Data SDK), not from Health Connect, and are only filled by preview builds with Samsung Health's developer mode on.";
    }

    static List<List<String>> schemaRows() { return schemaRows(null); }

    static List<List<String>> schemaRows(PhoneInfo phone) {
        List<List<String>> rows = new ArrayList<>();
        rows.add(note("about", "*", readme(java.time.ZoneId.systemDefault().getId())));
        rows.add(note("tab.Daily", DAILY, "One row per local calendar day, from the oldest day Health Connect can read until today. Today's row keeps changing until day_complete is TRUE."));
        rows.add(note("tab.Events", EVENTS, "One row per exercise session, sleep session and spot measurement (weight, body fat, blood pressure, glucose, temperature, VO2 max), sorted by start."));
        rows.add(note("tab.Watch summaries", "Watch summaries", "Legacy. Older 3-day prototype tab with real data; no longer updated. Use Daily."));
        rows.add(note("tab.Hourly", HOURLY, "One row per local clock hour that has any reading, from the oldest day Health Connect can read until now. Hours with no data have no row. How often a value appears depends on how often the watch measured. Every hour is kept; only past " + HOURLY_MAX_ROWS + " rows (about 22 years, near the spreadsheet's cell limit) are the oldest rows deleted."));
        rows.add(note("tab.Synthetic summaries", "Synthetic summaries", "Legacy test tab with made-up sample numbers from an early app build, not real health data. No longer updated; ignore it in analysis."));
        rows.add(note("tab.Schema", SCHEMA, "This tab. The about row is the README; provided_now, first_date and last_date are refreshed on every sync."));
        addColumns(rows, DAILY, DAILY_COLUMNS, phone);
        addColumns(rows, HOURLY, HOURLY_COLUMNS, phone);
        addColumns(rows, EVENTS, EVENT_COLUMNS, phone);
        return rows;
    }

    private static List<String> note(String key, String tab, String text) {
        return List.of(key, tab, "*", "", text, "", "", "", "");
    }

    private static void addColumns(List<List<String>> rows, String tab, String[][] columns, PhoneInfo phone) {
        for (String[] column : columns) {
            String key = tab + "." + column[0];
            String state = "", first = "", last = "", description = column[2];
            if (phone != null) {
                String coverageKey = EVENTS.equals(tab) ? EVENTS + ".*" : key;
                String record = recordType(column[3]);
                boolean samsung = column[3].startsWith(SamsungHealth.SOURCE);
                if ((record == null && !samsung) || EVENTS.equals(tab)) {
                    state = EVENTS.equals(tab) && !"event_id".equals(column[0]) ? phone.coverage.state(coverageKey, phone.today) : "always";
                } else if (record != null && !phone.granted.contains(record) && !phone.coverage.has(coverageKey)) {
                    state = "not_permitted";
                } else {
                    state = phone.coverage.state(coverageKey, phone.today);
                }
                if (!"always".equals(state)) {
                    first = phone.coverage.first(coverageKey);
                    last = phone.coverage.last(coverageKey);
                }
                if (EVENTS.equals(tab) && "type".equals(column[0])) {
                    String types = phone.coverage.eventTypes(phone.today);
                    description = description + " Types on this phone: " + (types.isEmpty() ? "none yet" : types) + ".";
                }
            }
            rows.add(List.of(key, tab, column[0], column[1], description, column[3], state, first, last));
        }
    }

    /** "StepsRecord (daily aggregate ...)" -> "StepsRecord"; app columns -> null. */
    static String recordType(String source) {
        int space = source.indexOf(' ');
        String first = space < 0 ? source : source.substring(0, space);
        return first.endsWith("Record") && !first.equals("Record") ? first : null;
    }

    static List<SheetBook.Tab> tabs(List<List<String>> daily, List<List<String>> events) {
        return tabs(daily, List.of(), events, null);
    }

    static List<SheetBook.Tab> tabs(List<List<String>> daily, List<List<String>> hourly, List<List<String>> events) {
        return tabs(daily, hourly, events, null);
    }

    static List<SheetBook.Tab> tabs(List<List<String>> daily, List<List<String>> hourly, List<List<String>> events, PhoneInfo phone) {
        return List.of(
                new SheetBook.Tab(DAILY, dailyHeader(), daily, 2, 0),
                new SheetBook.Tab(HOURLY, hourlyHeader(), hourly, 2, 0, HOURLY_MAX_ROWS),
                new SheetBook.Tab(EVENTS, eventsHeader(), events, -1, 2),
                new SheetBook.Tab(SCHEMA, SCHEMA_HEADER, schemaRows(phone), -1, -1));
    }

    private HealthTables() {}
}
