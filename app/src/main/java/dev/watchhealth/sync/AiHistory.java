package dev.watchhealth.sync;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** The last scheduled summaries and what happened to each, newest first. Pure Java so it can be tested. */
final class AiHistory {
    static final int MAX = 20;

    enum Status { DONE, SKIPPED, FAILED, OPEN_APP }

    static final class Entry {
        final long at;
        final String jobId, title, model, body;
        final Status status;

        Entry(long at, String jobId, String title, String model, String body, Status status) {
            this.at = at;
            this.jobId = jobId;
            this.title = title;
            this.model = model;
            this.body = body;
            this.status = status;
        }
    }

    private AiHistory() {}

    static List<Entry> parse(String text) {
        List<Entry> entries = new ArrayList<>();
        if (text == null || text.isEmpty()) return entries;
        try {
            JSONArray array = new JSONArray(text);
            for (int i = 0; i < array.length(); i++) {
                JSONObject json = array.optJSONObject(i);
                if (json == null) continue;
                Status status;
                try {
                    status = Status.valueOf(json.optString("status"));
                } catch (IllegalArgumentException e) {
                    continue;
                }
                entries.add(new Entry(json.optLong("at"), json.optString("job"), json.optString("title"),
                        json.optString("model"), json.optString("body"), status));
            }
        } catch (JSONException e) {
            return new ArrayList<>();
        }
        return entries;
    }

    /** Adds an entry in front and keeps the newest {@link #MAX}. */
    static String add(String text, Entry entry) {
        List<Entry> entries = parse(text);
        entries.add(0, entry);
        while (entries.size() > MAX) entries.remove(entries.size() - 1);
        JSONArray array = new JSONArray();
        try {
            for (Entry e : entries) {
                array.put(new JSONObject().put("at", e.at).put("job", e.jobId).put("title", e.title)
                        .put("model", e.model).put("body", e.body).put("status", e.status.name()));
            }
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
        return array.toString();
    }
}
