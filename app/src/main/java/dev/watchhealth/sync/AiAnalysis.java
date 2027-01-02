package dev.watchhealth.sync;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Turns the Daily tab into a short prompt for an OpenAI-compatible chat model and reads the
 * answer back. Pure Java so it can be unit tested; the network call is in {@link AiClient}.
 */
final class AiAnalysis {
    private AiAnalysis() {}

    /** Days before the analysed day used as the person's usual values in a daily summary. */
    static final int DAILY_BASELINE_DAYS = 7;
    /** Days before the analysed week used as the usual values in a weekly summary. */
    static final int WEEKLY_BASELINE_DAYS = 28;
    /** Daily rows read from the sheet: enough for a week plus its 4-week baseline. */
    static final int DAYS_READ = 7 + WEEKLY_BASELINE_DAYS;

    /**
     * Instructions for the model. {@code language} is the answer language in English words, for
     * example "Japanese"; {@code zone} the time zone the dates are in.
     */
    static String system(String language, String zone) {
        return "You are a personal body-status assistant. The user gives you daily numbers from their own smartwatch "
                + "(watch app -> Health Connect -> their private Google Sheet). Dates are local dates in the " + zone + " time zone. "
                + "Answer in " + language + ". Rules: a blank value or \"no record\" means the watch recorded nothing that day "
                + "(not worn, charging or not synced); it is not zero, so never count it as zero. "
                + "missing_data lists the kinds of data missing that day. Sleep minutes count on the wake date "
                + "(a day's sleep is the sleep that started the night before and ended that morning). "
                + "When you mention a date or a weekday, use exactly the dates and weekdays written in the request; "
                + "never work out a weekday yourself and never call the analysed day the day before. "
                + "resting_hr_est_bpm is the app's resting heart-rate estimate from heart rate during sleep. "
                + "Compare with the user's own usual values and point out clear changes and trends. "
                + "Use only the numbers given and never invent values. This is not a medical diagnosis; "
                + "when a number is clearly abnormal, suggest seeing a doctor. "
                + "Output format: the first line is a one-sentence summary; then short sections Sleep, Heart rate, "
                + "Activity and energy, Other (only when there is data), Worth noting and Small things to try, "
                + "each with 1 to 3 bullet points, with the section titles written in " + language + ". "
                + "Keep it short and easy to read on a phone, use no tables and do not repeat the raw numbers table.";
    }

    /** The answer language for the model, in English words, from the phone's language. */
    static String language(Locale locale) {
        String code = locale.getLanguage();
        if (code.equals("zh")) {
            String country = locale.getCountry();
            boolean traditional = "Hant".equals(locale.getScript()) || country.equals("TW") || country.equals("HK") || country.equals("MO");
            return traditional ? (country.equals("TW") || country.isEmpty() ? "Traditional Chinese as used in Taiwan" : "Traditional Chinese")
                    : "Simplified Chinese";
        }
        String name = locale.getDisplayLanguage(Locale.ENGLISH);
        return name.isEmpty() ? "English" : name;
    }

    /** Columns that hold measurements (not keys or bookkeeping), in sheet order, with their units. */
    static Map<String, String> measures() { return measures(false); }

    /**
     * The main columns only, for the phone's built-in model, which reads a much shorter prompt
     * than a cloud model.
     */
    static final java.util.Set<String> CORE = java.util.Set.of("steps", "active_kcal", "exercise_min", "hr_avg_bpm",
            "resting_hr_bpm", "resting_hr_est_bpm", "hrv_rmssd_avg_ms", "spo2_avg_pct", "sleep_asleep_min",
            "sleep_deep_min", "sleep_rem_min", "sleep_awake_min", "weight_kg", SamsungHealth.ENERGY);

    static Map<String, String> measures(boolean compact) {
        Map<String, String> units = new LinkedHashMap<>();
        for (String[] column : HealthTables.DAILY_COLUMNS) {
            String name = column[0];
            if (name.equals("date") || name.equals("day_complete") || name.equals("updated_at")
                    || name.equals(HealthTables.MISSING)) continue;
            if (compact && !CORE.contains(name)) continue;
            units.put(name, column[1]);
        }
        return units;
    }

    /**
     * Normalizes what the person typed as the endpoint to a chat-completions URL. Accepts a base
     * URL such as https://api.openai.com/v1 or the full .../chat/completions URL. Only https is
     * allowed, because the API key travels in the request.
     */
    static String endpoint(String typed) { return endpoint(typed, false); }

    /**
     * Like {@link #endpoint(String)}; with {@code localNetwork}, plain http is also allowed for an
     * address on the person's own network (see {@link LocalNetwork}), for a self-hosted server.
     */
    static String endpoint(String typed, boolean localNetwork) {
        String value = typed == null ? "" : typed.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        if (value.isEmpty()) throw new UserMessage(localNetwork ? R.string.local_endpoint_missing : R.string.ai_endpoint_missing);
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            throw new UserMessage(R.string.ai_endpoint_invalid);
        }
        String scheme = uri.getScheme();
        if (uri.getHost() == null || uri.getHost().isEmpty() || scheme == null)
            throw new UserMessage(localNetwork ? R.string.local_endpoint_invalid : R.string.ai_endpoint_https);
        boolean https = scheme.equalsIgnoreCase("https");
        boolean http = scheme.equalsIgnoreCase("http");
        if (!https && !(http && localNetwork && LocalNetwork.privateName(uri.getHost())))
            throw new UserMessage(localNetwork ? R.string.local_endpoint_public_http : R.string.ai_endpoint_https);
        if (uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawUserInfo() != null)
            throw new UserMessage(R.string.ai_endpoint_extras);
        return value.endsWith("/chat/completions") ? value : value + "/chat/completions";
    }

    /** Daily tab rows (header first) keyed by date; each day maps column name to its non-empty value. */
    static TreeMap<LocalDate, Map<String, String>> days(List<List<String>> table) {
        TreeMap<LocalDate, Map<String, String>> days = new TreeMap<>();
        if (table == null || table.isEmpty()) return days;
        List<String> header = table.get(0);
        for (int r = 1; r < table.size(); r++) {
            List<String> row = table.get(r);
            if (row.isEmpty()) continue;
            LocalDate date;
            try {
                date = LocalDate.parse(row.get(0).trim());
            } catch (DateTimeParseException e) {
                continue;
            }
            Map<String, String> values = new HashMap<>();
            for (int c = 1; c < row.size() && c < header.size(); c++) {
                String value = row.get(c).trim();
                if (!value.isEmpty()) values.put(header.get(c), value);
            }
            days.put(date, values);
        }
        return days;
    }

    static boolean hasMeasures(Map<String, String> day) {
        if (day == null) return false;
        for (String name : measures().keySet()) if (number(day.get(name)) != null) return true;
        return false;
    }

    /** The user message for one day, compared with the 7 days before it. */
    static String dailyPrompt(TreeMap<LocalDate, Map<String, String>> days, LocalDate day) {
        return dailyPrompt(days, day, false);
    }

    /** With {@code compact}, only the {@link #CORE} columns, for the phone's built-in model. */
    static String dailyPrompt(TreeMap<LocalDate, Map<String, String>> days, LocalDate day, boolean compact) {
        Map<String, String> values = days.get(day);
        if (!hasMeasures(values)) throw new UserMessage(R.string.ai_no_day_data, day.toString());
        LocalDate from = day.minusDays(DAILY_BASELINE_DAYS);
        StringBuilder text = new StringBuilder("Please analyse my day ").append(dated(day))
                .append(" and compare it with the ").append(DAILY_BASELINE_DAYS).append(" days before.\n");
        text.append("The ").append(DAILY_BASELINE_DAYS).append(" days compared are ").append(dated(from))
                .append(" to ").append(dated(day.minusDays(1))).append(".\n");
        if (!complete(values)) text.append("This day is not over yet; its numbers are only up to now.\n");
        text.append("\nColumn (unit): that day | average of the ").append(DAILY_BASELINE_DAYS)
                .append(" days before (days with data)\n");
        for (Map.Entry<String, String> column : measures(compact).entrySet()) {
            String name = column.getKey();
            Double value = number(values.get(name));
            double[] usual = average(days, from, day.minusDays(1), name);
            if (value == null && usual == null) continue;
            text.append(name).append(" (").append(column.getValue()).append("): ")
                    .append(value == null ? "no record" : format(value)).append(" | ")
                    .append(usual == null ? "-" : format(usual[0]) + " (" + (int) usual[1] + " days)").append('\n');
        }
        text.append("missing_data: ").append(values.getOrDefault(HealthTables.MISSING, "(blank)")).append('\n');
        return text.toString();
    }

    /** The user message for the 7 days ending on {@code end}, compared with the 4 weeks before. */
    static String weeklyPrompt(TreeMap<LocalDate, Map<String, String>> days, LocalDate end) {
        return weeklyPrompt(days, end, false);
    }

    /** With {@code compact}, only the {@link #CORE} columns, for the phone's built-in model. */
    static String weeklyPrompt(TreeMap<LocalDate, Map<String, String>> days, LocalDate end, boolean compact) {
        LocalDate start = end.minusDays(6);
        List<String> used = new ArrayList<>();
        int withData = 0;
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) if (hasMeasures(days.get(d))) withData++;
        if (withData == 0) throw new UserMessage(R.string.ai_no_week_data, start.toString(), end.toString());
        for (String name : measures(compact).keySet()) {
            if (average(days, start, end, name) != null) used.add(name);
        }
        LocalDate baseFrom = start.minusDays(WEEKLY_BASELINE_DAYS);
        StringBuilder text = new StringBuilder("Please analyse my 7 days from ").append(dated(start)).append(" to ")
                .append(dated(end)).append(", find this week's trends and compare them with the 4 weeks before. ")
                .append(withData).append(" of these 7 days have data.\n");
        Map<String, String> last = days.get(end);
        if (last != null && !complete(last)) text.append(end).append(" is not over yet; that day's numbers are only up to now.\n");
        text.append("\nDaily values (CSV, blank = no record):\ndate");
        for (String name : used) text.append(',').append(name);
        text.append(',').append(HealthTables.MISSING).append('\n');
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            Map<String, String> values = days.get(d);
            text.append(d);
            for (String name : used) {
                Double value = values == null ? null : number(values.get(name));
                text.append(',').append(value == null ? "" : format(value));
            }
            text.append(',').append(values == null ? "(no row in the sheet)"
                    : values.getOrDefault(HealthTables.MISSING, "").replace(',', ';')).append('\n');
        }
        Map<String, String> units = measures(compact);
        text.append("\nColumn (unit): this week's average | average of the 4 weeks before (days with data)\n");
        for (String name : used) {
            double[] week = average(days, start, end, name);
            double[] usual = average(days, baseFrom, start.minusDays(1), name);
            text.append(name).append(" (").append(units.get(name)).append("): ").append(format(week[0])).append(" | ")
                    .append(usual == null ? "-" : format(usual[0]) + " (" + (int) usual[1] + " days)").append('\n');
        }
        return text.toString();
    }

    /** "2026-12-25 (Friday)": the date with its weekday written out, so the model never has to work it out. */
    static String dated(LocalDate day) {
        return day + " (" + day.getDayOfWeek().getDisplayName(java.time.format.TextStyle.FULL, Locale.ENGLISH) + ")";
    }

    /** Body of a chat-completions request. No temperature or token limit, which some models refuse. */
    static JSONObject request(String model, String system, String user) throws JSONException {
        return request(model, system, user, false);
    }

    /** With {@code stream}, asks for the answer as server-sent events, piece by piece. */
    static JSONObject request(String model, String system, String user, boolean stream) throws JSONException {
        if (model == null || model.trim().isEmpty()) throw new UserMessage(R.string.ai_model_missing);
        JSONObject body = new JSONObject().put("model", model.trim()).put("messages", new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", system))
                .put(new JSONObject().put("role", "user").put("content", user)));
        if (stream) body.put("stream", true);
        return body;
    }

    /**
     * The text piece in one server-sent-event line of a streamed chat completion: "" for a line
     * without text (keep-alives, comments, role-only or reasoning chunks, [DONE]) and for a line
     * that is not valid JSON. An error the server sends inside the stream is thrown.
     */
    static String delta(String line) {
        if (line == null) return "";
        String trimmed = line.trim();
        if (!trimmed.startsWith("data:")) return "";
        String data = trimmed.substring(5).trim();
        if (data.isEmpty() || data.equals("[DONE]")) return "";
        JSONObject json;
        try {
            json = new JSONObject(data);
        } catch (JSONException e) {
            return "";
        }
        Object error = json.opt("error");
        if (error != null && error != JSONObject.NULL) {
            String message = error instanceof JSONObject object ? object.optString("message", "") : String.valueOf(error);
            throw new UserMessage(R.string.ai_stream_error, message);
        }
        JSONArray choices = json.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return "";
        JSONObject choice = choices.optJSONObject(0);
        if (choice == null) return "";
        JSONObject part = choice.optJSONObject("delta");
        if (part == null) part = choice.optJSONObject("message");
        return part == null ? "" : text(part.opt("content"));
    }

    /** True for the line that ends a streamed answer. */
    static boolean streamDone(String line) {
        return line != null && line.trim().replace(" ", "").equals("data:[DONE]");
    }

    private static String text(Object content) {
        if (content instanceof JSONArray parts) {
            // Some gateways return content as a list of {type:text, text:...} parts.
            StringBuilder joined = new StringBuilder();
            for (int i = 0; i < parts.length(); i++) {
                JSONObject part = parts.optJSONObject(i);
                if (part != null) joined.append(part.optString("text"));
            }
            return joined.toString();
        }
        return content instanceof String value ? value : "";
    }

    /** The answer text from a chat-completions response. */
    static String content(JSONObject response) throws JSONException {
        JSONArray choices = response.optJSONArray("choices");
        if (choices == null || choices.length() == 0) throw new JSONException("no choices in the response");
        JSONObject message = choices.getJSONObject(0).optJSONObject("message");
        String text = text(message == null ? null : message.opt("content")).trim();
        if (text.isEmpty()) throw new UserMessage(R.string.ai_empty_answer);
        return text;
    }

    /** Removes the key from text shown on screen, in case a server echoes it back. */
    static String mask(String text, String key) {
        if (text == null) return "";
        return key != null && key.length() >= 4 ? text.replace(key, "••••") : text;
    }

    /** {@link #mask} and cut to 300 characters, for error messages. */
    static String scrub(String text, String key) {
        String result = mask(text, key);
        return result.length() > 300 ? result.substring(0, 300) + "…" : result;
    }

    private static boolean complete(Map<String, String> values) {
        String value = values.get("day_complete");
        return value == null || !value.equalsIgnoreCase("false");
    }

    /** Mean and count of the days in [from, to] that have a number in the column, or null. */
    static double[] average(TreeMap<LocalDate, Map<String, String>> days, LocalDate from, LocalDate to, String name) {
        if (from.isAfter(to)) return null;
        double sum = 0;
        int count = 0;
        for (Map<String, String> values : days.subMap(from, true, to, true).values()) {
            Double value = number(values.get(name));
            if (value == null) continue;
            sum += value;
            count++;
        }
        return count == 0 ? null : new double[]{sum / count, count};
    }

    static Double number(String value) {
        if (value == null || value.isEmpty()) return null;
        try {
            double parsed = Double.parseDouble(value);
            return Double.isFinite(parsed) ? parsed : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static String format(double value) {
        if (Math.abs(value - Math.rint(value)) < 1e-9 && Math.abs(value) < 1e15) return Long.toString(Math.round(value));
        // Two decimals for small values such as litres or metres, one for the rest.
        String text = String.format(Locale.ROOT, Math.abs(value) < 10 ? "%.2f" : "%.1f", value);
        while (text.endsWith("0")) text = text.substring(0, text.length() - 1);
        return text.endsWith(".") ? text.substring(0, text.length() - 1) : text;
    }

    /** Short weekday in the phone's language, for the screen. */
    static String weekday(LocalDate day, Locale locale) {
        return day.getDayOfWeek().getDisplayName(java.time.format.TextStyle.SHORT, locale);
    }
}
