package dev.watchhealth.sync;

import java.net.URLEncoder;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Scanner;

final class Sheets {
    private static final String BASE = "https://sheets.googleapis.com/v4/spreadsheets";
    private static final String TAB = "Synthetic summaries";
    private final String token;

    private final String spreadsheets;
    private final String files;

    Sheets(String token) { this(token, BASE, "https://www.googleapis.com/drive/v3/files"); }

    Sheets(String token, String spreadsheets, String files) {
        this.token = token;
        this.spreadsheets = spreadsheets;
        this.files = files;
    }

    static final class HttpError extends IOException {
        final int status;
        HttpError(int status) { super("Google API HTTP " + status); this.status = status; }
    }

    private JSONObject request(String url, JSONObject body) throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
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
            if (code / 100 != 2) throw new HttpError(code);
            try (InputStream input = connection.getInputStream();
                 Scanner scanner = new Scanner(input, "UTF-8").useDelimiter("\\A")) {
                if (!scanner.hasNext()) throw new IOException("Empty response");
                return new JSONObject(scanner.next());
            }
        } finally { connection.disconnect(); }
    }

    void sync(String file, List<List<String>> desired) throws IOException, JSONException {
        sync(file, desired, TAB);
    }

    void syncWatch(String file, List<List<String>> desired) throws IOException, JSONException {
        sync(file, desired, "Watch summaries");
    }

    private void sync(String file, List<List<String>> desired, String tabName) throws IOException, JSONException {
        String id = URLEncoder.encode(file, "UTF-8");
        JSONObject info = request(files + "/" + id
                + "?fields=ownedByMe,shared,trashed", null);
        if (!info.optBoolean("ownedByMe") || info.optBoolean("shared", true) || info.optBoolean("trashed"))
            throw new IllegalStateException("Choose an owner-only private sheet");
        String book = spreadsheets + "/" + id;
        JSONObject metadata = request(book + "?fields=sheets(properties(sheetId,title,gridProperties(rowCount)))", null);
        JSONArray tabs = metadata.getJSONArray("sheets");
        int capacity = 0;
        int sheetId = -1;
        for (int i = 0; i < tabs.length(); i++) {
            JSONObject properties = tabs.getJSONObject(i).getJSONObject("properties");
            if (tabName.equals(properties.getString("title"))) {
                sheetId = properties.getInt("sheetId");
                capacity = properties.getJSONObject("gridProperties").getInt("rowCount");
                break;
            }
        }
        if (capacity == 0) {
            JSONObject tab = new JSONObject().put("properties", new JSONObject().put("title", tabName));
            request(book + ":batchUpdate", new JSONObject().put("requests",
                    new JSONArray().put(new JSONObject().put("addSheet", tab))));
        }
        String url = book + "/values";
        Map<Integer, List<String>> updates = Summaries.changes(read(url, tabName), desired);
        if (updates.isEmpty()) return;
        int lastRow = Collections.max(updates.keySet());
        if (sheetId >= 0 && lastRow > capacity) {
            JSONObject grow = new JSONObject().put("sheetId", sheetId)
                    .put("dimension", "ROWS").put("length", lastRow - capacity);
            request(book + ":batchUpdate", new JSONObject().put("requests",
                    new JSONArray().put(new JSONObject().put("appendDimension", grow))));
        }
        JSONArray data = new JSONArray();
        for (Map.Entry<Integer, List<String>> update : updates.entrySet()) {
            int row = update.getKey();
            JSONArray cells = new JSONArray(update.getValue());
            if (row > 1) {
                for (int i = 4; i < cells.length(); i++) {
                    String metric = cells.getString(i);
                    if (!metric.isEmpty()) cells.put(i, Long.parseLong(metric));
                }
            }
            data.put(new JSONObject().put("range", "'" + tabName + "'!A" + row + ":H" + row)
                    .put("values", new JSONArray().put(cells)));
        }
        request(url + ":batchUpdate", new JSONObject().put("valueInputOption", "RAW").put("data", data));
        if (!Summaries.changes(read(url, tabName), desired).isEmpty()) throw new IOException("Readback mismatch");
    }

    private List<List<String>> read(String url, String tabName) throws IOException, JSONException {
        String range = URLEncoder.encode("'" + tabName + "'!A:H", "UTF-8").replace("+", "%20");
        JSONArray values = request(url + "/" + range + "?valueRenderOption=UNFORMATTED_VALUE", null)
                .optJSONArray("values");
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; values != null && i < values.length(); i++) {
            JSONArray cells = values.getJSONArray(i);
            List<String> row = new ArrayList<>();
            for (int j = 0; j < cells.length(); j++) row.add(cells.get(j).toString());
            rows.add(row);
        }
        return rows;
    }
}
