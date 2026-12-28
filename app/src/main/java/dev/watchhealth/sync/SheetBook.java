package dev.watchhealth.sync;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Writes several keyed tabs to one owner-only spreadsheet, then reads them back to verify. */
final class SheetBook {
    private static final Pattern INTEGER = Pattern.compile("-?\\d{1,15}");
    private static final Pattern DECIMAL = Pattern.compile("-?\\d+\\.\\d+");

    static final class Tab {
        final String name;
        final List<String> header;
        final List<List<String>> rows;
        final int volatileColumn;
        final int sortColumn;
        /** Most data rows kept; past it the oldest rows (lowest sort key) are deleted. 0 = no limit. */
        final int maxRows;

        Tab(String name, List<String> header, List<List<String>> rows, int volatileColumn, int sortColumn) {
            this(name, header, rows, volatileColumn, sortColumn, 0);
        }

        Tab(String name, List<String> header, List<List<String>> rows, int volatileColumn, int sortColumn, int maxRows) {
            this.name = name;
            this.header = header;
            this.rows = rows;
            this.volatileColumn = volatileColumn;
            this.sortColumn = sortColumn;
            this.maxRows = maxRows;
        }

        String range() { return "'" + name + "'!A:" + column(header.size()); }
        String keys() { return "'" + name + "'!A:A"; }
        String headerRange() { return "'" + name + "'!A1:" + column(header.size()) + "1"; }
        String rows(int first, int last) { return "'" + name + "'!A" + first + ":" + column(header.size()) + last; }
    }

    /** Above this many separate row ranges a tab is read whole instead. */
    static final int MAX_RANGES_PER_TAB = 20;

    /** 1 -> A, 26 -> Z, 27 -> AA. */
    static String column(int number) {
        StringBuilder letters = new StringBuilder();
        while (number > 0) {
            int rest = (number - 1) % 26;
            letters.insert(0, (char) ('A' + rest));
            number = (number - 1) / 26;
        }
        return letters.toString();
    }

    private final String token;
    private final String spreadsheets;
    private final String files;

    SheetBook(String token) {
        this(token, "https://sheets.googleapis.com/v4/spreadsheets", "https://www.googleapis.com/drive/v3/files");
    }

    SheetBook(String token, String spreadsheets, String files) {
        this.token = token;
        this.spreadsheets = spreadsheets;
        this.files = files;
    }

    private JSONObject request(String url, JSONObject body) throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(60000);
            connection.setRequestProperty("Authorization", "Bearer " + token);
            if (body != null) {
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                try (OutputStream stream = connection.getOutputStream()) {
                    stream.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = connection.getResponseCode();
            if (code / 100 != 2) throw new Sheets.HttpError(code);
            try (InputStream input = connection.getInputStream();
                 Scanner scanner = new Scanner(input, "UTF-8").useDelimiter("\\A")) {
                if (!scanner.hasNext()) throw new IOException("Empty response");
                return new JSONObject(scanner.next());
            }
        } finally {
            connection.disconnect();
        }
    }

    /** Receives a short line before each step of a sheet sync, for the app's progress display. */
    interface Progress { void step(String text); }

    void sync(String file, List<Tab> tabs) throws IOException, JSONException { sync(file, tabs, text -> {}); }

    void sync(String file, List<Tab> tabs, Progress progress) throws IOException, JSONException {
        progress.step("試算表：確認是你自己的私人表單…");
        String id = URLEncoder.encode(file, "UTF-8");
        JSONObject info = request(files + "/" + id + "?fields=ownedByMe,shared,trashed", null);
        if (!info.optBoolean("ownedByMe") || info.optBoolean("shared", true) || info.optBoolean("trashed"))
            throw new IllegalStateException("Choose an owner-only private sheet");
        String book = spreadsheets + "/" + id;

        // sheetId, rowCount, columnCount per tab title
        Map<String, int[]> grid = new HashMap<>();
        JSONArray sheets = request(book + "?fields=sheets(properties(sheetId,title,gridProperties(rowCount,columnCount)))", null)
                .optJSONArray("sheets");
        for (int i = 0; sheets != null && i < sheets.length(); i++) {
            JSONObject p = sheets.getJSONObject(i).getJSONObject("properties");
            JSONObject g = p.optJSONObject("gridProperties");
            grid.put(p.getString("title"), new int[]{p.getInt("sheetId"),
                    g == null ? 0 : g.optInt("rowCount"), g == null ? 0 : g.optInt("columnCount")});
        }
        JSONArray add = new JSONArray();
        List<String> added = new ArrayList<>();
        for (Tab tab : tabs) {
            if (grid.containsKey(tab.name)) continue;
            add.put(new JSONObject().put("addSheet", new JSONObject().put("properties", new JSONObject()
                    .put("title", tab.name).put("gridProperties", new JSONObject()
                            .put("rowCount", 1000).put("columnCount", Math.max(26, tab.header.size()))))));
            added.add(tab.name);
        }
        if (add.length() > 0) {
            JSONArray replies = request(book + ":batchUpdate", new JSONObject().put("requests", add)).optJSONArray("replies");
            for (int i = 0; i < added.size(); i++) {
                JSONObject p = replies == null ? null : replies.getJSONObject(i).getJSONObject("addSheet").getJSONObject("properties");
                if (p == null) throw new IOException("Could not create tab " + added.get(i));
                grid.put(added.get(i), new int[]{p.getInt("sheetId"), 1000, Math.max(26, tabs.get(indexOf(tabs, added.get(i))).header.size())});
            }
        }

        progress.step("試算表：讀取現有的 Daily、Hourly 資料…");
        List<List<List<String>>> current = read(book, tabs);
        List<Map<Integer, List<String>>> changes = new ArrayList<>();
        JSONArray grow = new JSONArray();
        JSONArray data = new JSONArray();
        List<Integer> appended = new ArrayList<>();
        for (int t = 0; t < tabs.size(); t++) {
            Tab tab = tabs.get(t);
            Map<Integer, List<String>> diff = new TreeMap<>(KeyedTable.changes(current.get(t), tab.header, tab.rows, tab.volatileColumn));
            changes.add(diff);
            if (diff.isEmpty()) continue;
            int[] g = grid.get(tab.name);
            int lastRow = ((TreeMap<Integer, List<String>>) diff).lastKey();
            if (lastRow > g[1]) grow.put(new JSONObject().put("appendDimension", new JSONObject()
                    .put("sheetId", g[0]).put("dimension", "ROWS").put("length", lastRow - g[1])));
            if (tab.header.size() > g[2]) grow.put(new JSONObject().put("appendDimension", new JSONObject()
                    .put("sheetId", g[0]).put("dimension", "COLUMNS").put("length", tab.header.size() - g[2])));
            if (lastRow > Math.max(current.get(t).size(), 1)) appended.add(t);
            coalesce(tab, diff, data);
        }
        if (data.length() == 0) return;
        progress.step("試算表：寫入有變動的列…");
        if (grow.length() > 0) request(book + ":batchUpdate", new JSONObject().put("requests", grow));
        request(book + "/values:batchUpdate", new JSONObject().put("valueInputOption", "RAW").put("data", data));

        progress.step("試算表：讀回來確認寫對了…");
        List<List<List<String>>> after = read(book, tabs);
        for (int t = 0; t < tabs.size(); t++) {
            Tab tab = tabs.get(t);
            if (!KeyedTable.changes(after.get(t), tab.header, tab.rows, tab.volatileColumn).isEmpty())
                throw new IOException("Readback mismatch in " + tab.name);
        }

        JSONArray sort = new JSONArray();
        for (int t : appended) {
            Tab tab = tabs.get(t);
            if (tab.sortColumn < 0) continue;
            int sheetId = grid.get(tab.name)[0];
            sort.put(new JSONObject().put("sortRange", new JSONObject()
                    .put("range", new JSONObject().put("sheetId", sheetId).put("startRowIndex", 1))
                    .put("sortSpecs", new JSONArray().put(new JSONObject()
                            .put("dimensionIndex", tab.sortColumn).put("sortOrder", "ASCENDING")))));
            // Oldest first after the sort, so the rows past the limit are the oldest ones.
            int extra = dataRows(after.get(t)) - tab.maxRows;
            if (tab.maxRows > 0 && extra > 0) sort.put(new JSONObject().put("deleteDimension", new JSONObject()
                    .put("range", new JSONObject().put("sheetId", sheetId).put("dimension", "ROWS")
                            .put("startIndex", 1).put("endIndex", 1 + extra))));
        }
        if (sort.length() > 0) request(book + ":batchUpdate", new JSONObject().put("requests", sort));
    }

    /**
     * Reads the Daily tab's header and the rows dated from {@code from} to {@code to}, header first.
     * Only the key column and the matching rows are fetched, so a long history stays cheap.
     */
    List<List<String>> readDaily(String file, java.time.LocalDate from, java.time.LocalDate to)
            throws IOException, JSONException {
        String book = spreadsheets + "/" + URLEncoder.encode(file, "UTF-8");
        String name = HealthTables.DAILY;
        // Wide enough for columns a newer app version may have added on the right.
        String last = column(Math.max(HealthTables.dailyHeader().size() + 20, 70));
        List<List<List<String>>> parts = batchGet(book, List.of("'" + name + "'!A1:" + last + "1", "'" + name + "'!A:A"));
        List<List<String>> result = new ArrayList<>();
        if (parts.get(0).isEmpty()) throw new IllegalStateException("試算表裡沒有 Daily 分頁，請先同步一次");
        result.add(parts.get(0).get(0));
        List<List<String>> keys = parts.get(1);
        String start = from.toString(), end = to.toString();
        int first = -1, lastRow = -1;
        for (int i = 1; i < keys.size(); i++) {
            if (keys.get(i).isEmpty()) continue;
            String key = keys.get(i).get(0);
            if (key.compareTo(start) < 0 || key.compareTo(end) > 0) continue;
            if (first < 0) first = i;
            lastRow = i;
        }
        if (first < 0) return result;
        List<List<String>> rows = batchGet(book, List.of("'" + name + "'!A" + (first + 1) + ":" + last + (lastRow + 1))).get(0);
        for (List<String> row : rows) {
            if (row.isEmpty()) continue;
            String key = row.get(0);
            if (key.compareTo(start) >= 0 && key.compareTo(end) <= 0) result.add(row);
        }
        return result;
    }

    /** Rows under the header that hold a key. */
    static int dataRows(List<List<String>> table) {
        int count = 0;
        for (int i = 1; i < table.size(); i++) if (!table.get(i).isEmpty() && !table.get(i).get(0).isEmpty()) count++;
        return count;
    }

    private static int indexOf(List<Tab> tabs, String name) {
        for (int i = 0; i < tabs.size(); i++) if (tabs.get(i).name.equals(name)) return i;
        return -1;
    }

    /** Consecutive rows go out as one range so a long backfill is one small request. */
    private static void coalesce(Tab tab, Map<Integer, List<String>> diff, JSONArray data) throws JSONException {
        String last = column(tab.header.size());
        int first = -1, previous = -1;
        JSONArray values = null;
        for (Map.Entry<Integer, List<String>> entry : diff.entrySet()) {
            int row = entry.getKey();
            if (values == null || row != previous + 1) {
                if (values != null) data.put(range(tab, first, previous, last, values));
                values = new JSONArray();
                first = row;
            }
            values.put(cells(entry.getValue(), row == 1));
            previous = row;
        }
        if (values != null) data.put(range(tab, first, previous, last, values));
    }

    private static JSONObject range(Tab tab, int first, int lastRow, String lastColumn, JSONArray values) throws JSONException {
        return new JSONObject().put("range", "'" + tab.name + "'!A" + first + ":" + lastColumn + lastRow).put("values", values);
    }

    static JSONArray cells(List<String> row, boolean header) throws JSONException {
        JSONArray cells = new JSONArray();
        for (int i = 0; i < row.size(); i++) {
            String value = row.get(i);
            if (header || i == 0) cells.put(value);
            else if (INTEGER.matcher(value).matches()) cells.put(Long.parseLong(value));
            else if (DECIMAL.matcher(value).matches()) cells.put(Double.parseDouble(value));
            else if ("TRUE".equals(value)) cells.put(true);
            else if ("FALSE".equals(value)) cells.put(false);
            else cells.put(value);
        }
        return cells;
    }

    /**
     * Reads each tab's header and key column, then only the rows whose keys are about to be
     * written. Rows not fetched hold just their key, which is all the diff needs for them.
     */
    private List<List<List<String>>> read(String book, List<Tab> tabs) throws IOException, JSONException {
        List<String> first = new ArrayList<>();
        for (Tab tab : tabs) {
            first.add(tab.headerRange());
            first.add(tab.keys());
        }
        List<List<List<String>>> parts = batchGet(book, first);
        List<List<List<String>>> result = new ArrayList<>();
        List<String> wanted = new ArrayList<>();
        List<int[]> owners = new ArrayList<>(); // tab, first row index (0-based), last row index
        for (int t = 0; t < tabs.size(); t++) {
            Tab tab = tabs.get(t);
            List<List<String>> header = parts.get(2 * t);
            List<List<String>> keys = parts.get(2 * t + 1);
            List<List<String>> table = new ArrayList<>();
            for (List<String> key : keys) table.add(key.isEmpty() ? new ArrayList<>() : new ArrayList<>(key.subList(0, 1)));
            if (!table.isEmpty()) table.set(0, header.isEmpty() ? new ArrayList<>() : header.get(0));
            else if (!header.isEmpty()) table.add(header.get(0));
            result.add(table);

            java.util.Set<String> desired = new java.util.HashSet<>();
            for (List<String> row : tab.rows) desired.add(row.get(0));
            List<int[]> spans = new ArrayList<>();
            for (int i = 1; i < table.size(); i++) {
                List<String> row = table.get(i);
                if (row.isEmpty() || !desired.contains(row.get(0))) continue;
                int[] last = spans.isEmpty() ? null : spans.get(spans.size() - 1);
                if (last != null && last[1] == i - 1) last[1] = i;
                else spans.add(new int[]{i, i});
            }
            if (spans.size() > MAX_RANGES_PER_TAB) {
                spans.clear();
                spans.add(new int[]{1, table.size() - 1});
            }
            for (int[] span : spans) {
                wanted.add(tab.rows(span[0] + 1, span[1] + 1));
                owners.add(new int[]{t, span[0], span[1]});
            }
        }
        if (wanted.isEmpty()) return result;
        List<List<List<String>>> rows = batchGet(book, wanted);
        for (int r = 0; r < owners.size(); r++) {
            int[] owner = owners.get(r);
            List<List<String>> table = result.get(owner[0]);
            List<List<String>> values = rows.get(r);
            for (int i = owner[1]; i <= owner[2]; i++) {
                int offset = i - owner[1];
                if (offset < values.size() && !values.get(offset).isEmpty()) table.set(i, values.get(offset));
            }
        }
        return result;
    }

    private List<List<List<String>>> batchGet(String book, List<String> ranges) throws IOException, JSONException {
        StringBuilder url = new StringBuilder(book).append("/values:batchGet?valueRenderOption=UNFORMATTED_VALUE");
        for (String range : ranges) url.append("&ranges=").append(URLEncoder.encode(range, "UTF-8").replace("+", "%20"));
        JSONArray found = request(url.toString(), null).optJSONArray("valueRanges");
        List<List<List<String>>> result = new ArrayList<>();
        for (int t = 0; t < ranges.size(); t++) {
            JSONArray values = found == null || t >= found.length() ? null : found.getJSONObject(t).optJSONArray("values");
            List<List<String>> rows = new ArrayList<>();
            for (int i = 0; values != null && i < values.length(); i++) {
                JSONArray cells = values.getJSONArray(i);
                List<String> row = new ArrayList<>();
                for (int j = 0; j < cells.length(); j++) row.add(cells.get(j).toString());
                rows.add(row);
            }
            result.add(rows);
        }
        return result;
    }
}
