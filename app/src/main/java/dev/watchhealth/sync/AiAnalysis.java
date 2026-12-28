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

    static final String SYSTEM = "你是個人身體狀態分析助理。使用者會給你自己 Galaxy Watch 的每日數據"
            + "（Samsung Health → Health Connect → Google 試算表），時間都是台北時間。"
            + "請用繁體中文、台灣用語回答。規則：空白或「無紀錄」代表手錶當天沒有記錄（沒戴、充電或沒同步），不是 0，不要當成 0 計算；"
            + "missing_data 列出當天缺少的資料種類；睡眠分鐘數算在醒來那天（某天的睡眠是前一晚開始、那天早上醒來的那段睡眠）；"
            + "提到日期或星期幾時，只能照題目寫的日期和星期，不要自己推算星期，也不要把分析的那天說成前一天；resting_hr_est_bpm 是 app 從睡眠心率估算的靜止心率；"
            + "和使用者自己的平常值比較，指出明顯的變化和趨勢；只根據給你的數字，不要編造沒有給的數值。"
            + "這不是醫療診斷，數字明顯異常時建議諮詢醫師。"
            + "輸出格式：第一行一句話總結；接著分段寫 睡眠、心率、活動與熱量、其他（有資料才寫）、值得注意、可以試試的小調整，每段 1 到 3 點。"
            + "精簡、手機好讀，不要用表格，不要重複貼出原始數字表。";

    /** Columns that hold measurements (not keys or bookkeeping), in sheet order, with their units. */
    static Map<String, String> measures() {
        Map<String, String> units = new LinkedHashMap<>();
        for (String[] column : HealthTables.DAILY_COLUMNS) {
            String name = column[0];
            if (name.equals("date") || name.equals("day_complete") || name.equals("updated_at")
                    || name.equals(HealthTables.MISSING)) continue;
            units.put(name, column[1]);
        }
        return units;
    }

    /**
     * Normalizes what the person typed as the endpoint to a chat-completions URL. Accepts a base
     * URL such as https://api.openai.com/v1 or the full .../chat/completions URL. Only https is
     * allowed, because the API key travels in the request.
     */
    static String endpoint(String typed) {
        String value = typed == null ? "" : typed.trim();
        while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
        if (value.isEmpty()) throw new IllegalArgumentException("請填 endpoint，例如 https://api.openai.com/v1");
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("endpoint 不是正確的網址");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getHost().isEmpty())
            throw new IllegalArgumentException("endpoint 必須是 https:// 開頭的網址（API key 會跟著送出）");
        if (uri.getRawQuery() != null || uri.getRawFragment() != null || uri.getRawUserInfo() != null)
            throw new IllegalArgumentException("endpoint 請不要帶 ? 參數、# 或帳號密碼");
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
        Map<String, String> values = days.get(day);
        if (!hasMeasures(values))
            throw new IllegalStateException("試算表 Daily 分頁沒有 " + day + " 的數據，換一天試試，或先同步。");
        LocalDate from = day.minusDays(DAILY_BASELINE_DAYS);
        StringBuilder text = new StringBuilder("請分析我 ").append(day).append("（").append(weekday(day))
                .append("）這一天的身體狀態，並和前 ").append(DAILY_BASELINE_DAYS).append(" 天比較。\n");
        text.append("比較的前 ").append(DAILY_BASELINE_DAYS).append(" 天是 ").append(from).append("（").append(weekday(from))
                .append("）到 ").append(day.minusDays(1)).append("（").append(weekday(day.minusDays(1))).append("）。\n");
        if (!complete(values)) text.append("這一天還沒結束，數字只到目前為止。\n");
        text.append("\n欄位（單位）：當天｜前 ").append(DAILY_BASELINE_DAYS).append(" 天平均（有資料天數）\n");
        for (Map.Entry<String, String> column : measures().entrySet()) {
            String name = column.getKey();
            Double value = number(values.get(name));
            double[] usual = average(days, from, day.minusDays(1), name);
            if (value == null && usual == null) continue;
            text.append(name).append("（").append(column.getValue()).append("）：")
                    .append(value == null ? "無紀錄" : format(value)).append("｜")
                    .append(usual == null ? "—" : format(usual[0]) + "（" + (int) usual[1] + " 天）").append('\n');
        }
        text.append("missing_data：").append(values.getOrDefault(HealthTables.MISSING, "（空白）")).append('\n');
        return text.toString();
    }

    /** The user message for the 7 days ending on {@code end}, compared with the 4 weeks before. */
    static String weeklyPrompt(TreeMap<LocalDate, Map<String, String>> days, LocalDate end) {
        LocalDate start = end.minusDays(6);
        List<String> used = new ArrayList<>();
        int withData = 0;
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) if (hasMeasures(days.get(d))) withData++;
        if (withData == 0)
            throw new IllegalStateException("試算表 Daily 分頁在 " + start + " 到 " + end + " 沒有數據，換一週試試，或先同步。");
        for (String name : measures().keySet()) {
            if (average(days, start, end, name) != null) used.add(name);
        }
        LocalDate baseFrom = start.minusDays(WEEKLY_BASELINE_DAYS);
        StringBuilder text = new StringBuilder("請分析我 ").append(start).append("（").append(weekday(start))
                .append("）到 ").append(end).append("（").append(weekday(end)).append("）這 7 天的身體狀態，")
                .append("找出這週的趨勢，並和前 4 週比較。這 7 天有 ").append(withData).append(" 天有數據。\n");
        Map<String, String> last = days.get(end);
        if (last != null && !complete(last)) text.append(end).append(" 還沒結束，那天的數字只到目前為止。\n");
        text.append("\n每日數據（CSV，空白＝沒有紀錄）：\ndate");
        for (String name : used) text.append(',').append(name);
        text.append(',').append(HealthTables.MISSING).append('\n');
        for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) {
            Map<String, String> values = days.get(d);
            text.append(d);
            for (String name : used) {
                Double value = values == null ? null : number(values.get(name));
                text.append(',').append(value == null ? "" : format(value));
            }
            text.append(',').append(values == null ? "（試算表沒有這天）"
                    : values.getOrDefault(HealthTables.MISSING, "").replace(',', ';')).append('\n');
        }
        Map<String, String> units = measures();
        text.append("\n欄位（單位）：本週平均｜前 4 週平均（有資料天數）\n");
        for (String name : used) {
            double[] week = average(days, start, end, name);
            double[] usual = average(days, baseFrom, start.minusDays(1), name);
            text.append(name).append("（").append(units.get(name)).append("）：").append(format(week[0])).append("｜")
                    .append(usual == null ? "—" : format(usual[0]) + "（" + (int) usual[1] + " 天）").append('\n');
        }
        return text.toString();
    }

    /** Body of a chat-completions request. No temperature or token limit, which some models refuse. */
    static JSONObject request(String model, String user) throws JSONException { return request(model, user, false); }

    /** With {@code stream}, asks for the answer as server-sent events, piece by piece. */
    static JSONObject request(String model, String user, boolean stream) throws JSONException {
        if (model == null || model.trim().isEmpty()) throw new IllegalArgumentException("請填 model 名稱");
        JSONObject body = new JSONObject().put("model", model.trim()).put("messages", new JSONArray()
                .put(new JSONObject().put("role", "system").put("content", SYSTEM))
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
            throw new IllegalStateException("模型伺服器在回覆途中回報錯誤" + (message.isEmpty() ? "" : "：" + message));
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
        if (choices == null || choices.length() == 0) throw new JSONException("回應裡沒有 choices");
        JSONObject message = choices.getJSONObject(0).optJSONObject("message");
        String text = text(message == null ? null : message.opt("content")).trim();
        if (text.isEmpty()) throw new JSONException("模型沒有回傳文字");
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

    static String weekday(LocalDate day) {
        return "週" + "一二三四五六日".charAt(day.getDayOfWeek().getValue() - 1);
    }
}
