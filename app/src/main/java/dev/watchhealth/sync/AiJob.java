package dev.watchhealth.sync;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * A scheduled AI summary: daily (the day before) or weekly (the 7 days up to the day before), at a
 * time of day on chosen weekdays, run only while the phone is charging or nearly full by default
 * so it does not drain the battery. Pure Java so it can be tested.
 */
final class AiJob {
    /** When a job may start. The default keeps long model runs off a draining battery. */
    enum Condition {
        CHARGING_OR_FULL("charging_or_90"), CHARGING("charging"), ANY("any");

        final String key;

        Condition(String key) { this.key = key; }

        static Condition of(String key) {
            for (Condition c : values()) if (c.key.equals(key)) return c;
            return CHARGING_OR_FULL;
        }

        boolean met(boolean charging, int percent) {
            switch (this) {
                case CHARGING: return charging;
                case ANY: return true;
                default: return charging || percent >= FULL_PERCENT;
            }
        }
    }

    /** Battery level that counts as nearly full for {@link Condition#CHARGING_OR_FULL}. */
    static final int FULL_PERCENT = 90;
    /** How long after the set time a job may still wait for the condition before it is skipped. */
    static final int WINDOW_MINUTES = 180;
    /** How often a waiting job looks again. */
    static final int RETRY_MINUTES = 15;
    static final int EVERY_DAY = 0b1111111;

    final String id;
    boolean week;
    int hour, minute;
    /** Weekdays it runs on: bit 0 Monday ... bit 6 Sunday. */
    int days;
    boolean enabled;
    Condition condition;

    AiJob(String id, boolean week, int hour, int minute, int days, boolean enabled, Condition condition) {
        this.id = id;
        this.week = week;
        this.hour = hour;
        this.minute = minute;
        this.days = days == 0 ? EVERY_DAY : days;
        this.enabled = enabled;
        this.condition = condition;
    }

    /** Overnight daily summary and a Monday-morning weekly summary, both off until turned on. */
    static List<AiJob> defaults() {
        List<AiJob> jobs = new ArrayList<>();
        jobs.add(new AiJob("night", false, 3, 0, EVERY_DAY, false, Condition.CHARGING_OR_FULL));
        jobs.add(new AiJob("morning", true, 8, 0, bit(DayOfWeek.MONDAY), false, Condition.CHARGING_OR_FULL));
        return jobs;
    }

    static int bit(DayOfWeek day) { return 1 << (day.getValue() - 1); }

    boolean runsOn(DayOfWeek day) { return (days & bit(day)) != 0; }

    /** The next set time strictly after {@code now}, on a chosen weekday. */
    ZonedDateTime next(ZonedDateTime now) {
        ZonedDateTime at = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0);
        if (!at.isAfter(now)) at = at.plusDays(1);
        for (int i = 0; i < 8 && !runsOn(at.getDayOfWeek()); i++) at = at.plusDays(1);
        return at;
    }

    /** The last day the summary covers: the day before the run, so the day's numbers are complete. */
    static LocalDate target(LocalDate runDay) { return runDay.minusDays(1); }

    JSONObject toJson() throws JSONException {
        return new JSONObject().put("id", id).put("week", week).put("hour", hour).put("minute", minute)
                .put("days", days).put("enabled", enabled).put("condition", condition.key);
    }

    static AiJob fromJson(JSONObject json) {
        return new AiJob(json.optString("id"), json.optBoolean("week"), clamp(json.optInt("hour", 3), 23),
                clamp(json.optInt("minute"), 59), json.optInt("days", EVERY_DAY) & EVERY_DAY, json.optBoolean("enabled"),
                Condition.of(json.optString("condition")));
    }

    private static int clamp(int value, int max) { return Math.max(0, Math.min(max, value)); }

    static String serialize(List<AiJob> jobs) {
        JSONArray array = new JSONArray();
        try {
            for (AiJob job : jobs) array.put(job.toJson());
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return array.toString();
    }

    /** Saved jobs, or the defaults when nothing (or something unreadable) is saved. */
    static List<AiJob> parse(String text) {
        List<AiJob> jobs = new ArrayList<>();
        if (text == null || text.isEmpty()) return defaults();
        try {
            JSONArray array = new JSONArray(text);
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.optJSONObject(i);
                if (json != null && !json.optString("id").isEmpty()) jobs.add(fromJson(json));
            }
        } catch (JSONException e) {
            return defaults();
        }
        return jobs;
    }
}
