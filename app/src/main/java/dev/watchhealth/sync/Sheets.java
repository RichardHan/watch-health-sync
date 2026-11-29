package dev.watchhealth.sync;

import android.net.Uri;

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
import java.util.List;
import java.util.Map;
import java.util.Scanner;

final class Sheets {
    private static final String BASE = "https://sheets.googleapis.com/v4/spreadsheets";
    private static final String TAB = "Synthetic summaries";
    private final String token;

    Sheets(String token) { this.token = token; }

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
                return new JSONObject(scanner.next());
            }
        } finally { connection.disconnect(); }
    }

    void sync(String file, List<List<String>> desired) throws IOException, JSONException {
        String id = Uri.encode(file);
        JSONObject info = request("https://www.googleapis.com/drive/v3/files/" + id
                + "?fields=ownedByMe,shared,trashed", null);
        if (!info.optBoolean("ownedByMe") || info.optBoolean("shared", true) || info.optBoolean("trashed"))
            throw new IllegalStateException("Choose an owner-only private test sheet");
        String book = BASE + "/" + id;
        JSONObject metadata = request(book + "?fields=sheets(properties(title,gridProperties(rowCount)))", null);
        JSONArray tabs = metadata.getJSONArray("sheets");
        int capacity = 0;
        for (int i = 0; i < tabs.length(); i++) {
            JSONObject properties = tabs.getJSONObject(i).getJSONObject("properties");
            if (TAB.equals(properties.getString("title"))) {
                capacity = properties.getJSONObject("gridProperties").getInt("rowCount");
                break;
            }
        }
        if (capacity == 0) {
            JSONObject tab = new JSONObject().put("properties", new JSONObject().put("title", TAB));
            request(book + ":batchUpdate", new JSONObject().put("requests",
                    new JSONArray().put(new JSONObject().put("addSheet", tab))));
        }
        String url = book + "/values";
        Map<Integer, List<String>> updates = Summaries.changes(read(url), desired);
        if (updates.isEmpty()) return;
        JSONArray data = new JSONArray();
        for (Map.Entry<Integer, List<String>> update : updates.entrySet()) {
            int row = update.getKey();
            data.put(new JSONObject().put("range", "'" + TAB + "'!A" + row + ":H" + row)
                    .put("values", new JSONArray().put(new JSONArray(update.getValue()))));
        }
        request(url + ":batchUpdate", new JSONObject().put("valueInputOption", "RAW").put("data", data));
        if (!Summaries.changes(read(url), desired).isEmpty()) throw new IOException("Readback mismatch");
    }

    private List<List<String>> read(String url) throws IOException, JSONException {
        JSONArray values = request(url + "/" + Uri.encode("'" + TAB + "'!A:H"), null).optJSONArray("values");
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; values != null && i < values.length(); i++) {
            JSONArray cells = values.getJSONArray(i);
            List<String> row = new ArrayList<>();
            for (int j = 0; j < cells.length(); j++) row.add(cells.getString(j));
            rows.add(row);
        }
        return rows;
    }
}
