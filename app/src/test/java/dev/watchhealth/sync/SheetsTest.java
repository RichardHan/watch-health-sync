package dev.watchhealth.sync;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import java.io.IOException;
import java.time.LocalDate;
import java.util.List;
import static org.junit.Assert.*;

public class SheetsTest {
    private final MockWebServer server = new MockWebServer();
    private final List<List<String>> fixtures = Summaries.fixtures(LocalDate.of(2026, 11, 29));
    private Sheets sheets;

    @Before public void start() throws IOException {
        server.start();
        sheets = new Sheets("fixture-token", server.url("/sheets").toString(), server.url("/files").toString());
    }
    @After public void stop() throws IOException { server.shutdown(); }

    private void reply(String json) { server.enqueue(new MockResponse().setBody(json)); }
    private void privateBook() {
        reply("{\"ownedByMe\":true,\"shared\":false,\"trashed\":false}");
        reply("{\"sheets\":[{\"properties\":{\"title\":\"Synthetic summaries\",\"sheetId\":3,\"gridProperties\":{\"rowCount\":1000}}}]}");
    }

    @Test public void acceptedWriteIsVerifiedOnRetryWithoutSecondWrite() throws Exception {
        privateBook();
        reply("{}");
        server.enqueue(new MockResponse().setResponseCode(503));
        assertThrows(Sheets.HttpError.class, () -> sheets.sync("demo", fixtures));
        assertEquals("/files/demo", server.takeRequest().getRequestUrl().encodedPath());
        server.takeRequest();
        assertEquals("/sheets/demo/values/'Synthetic summaries'!A:H",
                "/" + String.join("/", server.takeRequest().getRequestUrl().pathSegments()));
        var write = server.takeRequest();
        assertEquals("/sheets/demo/values:batchUpdate", write.getPath());
        JSONArray data = new JSONObject(write.getBody().readUtf8()).getJSONArray("data");
        assertEquals(7, data.length());
        JSONArray rows = new JSONArray();
        for (int i = 0; i < data.length(); i++) {
            JSONObject patch = data.getJSONObject(i);
            int row = i + 1;
            assertEquals("'Synthetic summaries'!A" + row + ":H" + row, patch.getString("range"));
            rows.put(patch.getJSONArray("values").getJSONArray(0));
        }
        assertTrue(rows.getJSONArray(1).get(4) instanceof Number);
        privateBook();
        reply(new JSONObject().put("values", rows).toString());
        sheets.sync("demo", fixtures);
        assertEquals(7, server.getRequestCount());
    }

    @Test public void realSyncUsesItsOwnTabAndNeverWritesToASharedFile() throws Exception {
        var row = LiveRows.daily(LocalDate.of(2026, 12, 5), 100L, List.of(72L), 60L);
        reply("{\"ownedByMe\":true,\"shared\":true}");
        assertThrows(IllegalStateException.class, () -> sheets.syncWatch("real-demo", List.of(row)));
        assertEquals(1, server.getRequestCount());
        server.takeRequest();

        reply("{\"ownedByMe\":true,\"shared\":false,\"trashed\":false}");
        reply("{\"sheets\":[{\"properties\":{\"title\":\"Watch summaries\",\"sheetId\":4,\"gridProperties\":{\"rowCount\":1000}}}]}");
        reply("{}");
        reply("{}");
        reply(new JSONObject().put("values", new JSONArray(List.of(Summaries.HEADER, row))).toString());
        sheets.syncWatch("real-demo", List.of(row));
        assertEquals(6, server.getRequestCount());
        server.takeRequest();
        server.takeRequest();
        var read = server.takeRequest();
        assertTrue(String.join("/", read.getRequestUrl().pathSegments()).contains("'Watch summaries'!A:H"));
        var write = server.takeRequest();
        var data = new JSONObject(write.getBody().readUtf8()).getJSONArray("data");
        assertEquals("'Watch summaries'!A2:H2", data.getJSONObject(1).getString("range"));
        assertFalse(data.toString().contains("Synthetic summaries"));
    }

    @Test public void sharedFileAndUnverifiedWriteCannotSucceed() {
        reply("{\"ownedByMe\":true,\"shared\":true}");
        assertThrows(IllegalStateException.class, () -> sheets.sync("demo", fixtures));
        assertEquals(1, server.getRequestCount());
        privateBook();
        reply("{}");
        reply("{}");
        reply("{}");
        assertThrows(IOException.class, () -> sheets.sync("demo", fixtures));
        assertEquals(6, server.getRequestCount());
    }
}
