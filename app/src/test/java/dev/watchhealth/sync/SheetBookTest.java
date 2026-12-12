package dev.watchhealth.sync;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import static org.junit.Assert.*;

public class SheetBookTest {
    private final MockWebServer server = new MockWebServer();
    private SheetBook book;

    @Before public void start() throws IOException {
        server.start();
        book = new SheetBook("fixture-token", server.url("/sheets").toString(), server.url("/files").toString());
    }
    @After public void stop() throws IOException { server.shutdown(); }

    private void reply(String json) { server.enqueue(new MockResponse().setBody(json)); }

    private static List<List<String>> days(int count) {
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String date = java.time.LocalDate.of(2024, 1, 1).plusDays(i).toString();
            rows.add(HealthTables.dailyRow(date, true, "2026-12-12T10:00:00+08:00", Map.of("steps", Integer.toString(1000 + i))));
        }
        return rows;
    }

    private static JSONArray table(List<String> header, List<List<String>> rows) throws Exception {
        JSONArray values = new JSONArray();
        values.put(new JSONArray(header));
        for (List<String> row : rows) values.put(SheetBook.cells(row, false));
        return values;
    }

    @Test public void sharedSheetIsNeverWritten() {
        reply("{\"ownedByMe\":true,\"shared\":true}");
        assertThrows(IllegalStateException.class, () -> book.sync("real", HealthTables.tabs(days(1), List.of())));
        assertEquals(1, server.getRequestCount());
    }

    @Test public void backfillCreatesTabsGrowsRowsWritesOneRangeVerifiesAndSorts() throws Exception {
        List<List<String>> daily = days(1200);
        var tabs = HealthTables.tabs(daily, List.of());
        reply("{\"ownedByMe\":true,\"shared\":false,\"trashed\":false}");
        reply("{\"sheets\":[{\"properties\":{\"title\":\"Watch summaries\",\"sheetId\":4,\"gridProperties\":{\"rowCount\":1000,\"columnCount\":26}}}]}");
        reply("{\"replies\":[{\"addSheet\":{\"properties\":{\"sheetId\":11}}},{\"addSheet\":{\"properties\":{\"sheetId\":12}}},{\"addSheet\":{\"properties\":{\"sheetId\":13}}}]}");
        reply("{\"valueRanges\":[{},{},{}]}");
        reply("{}");
        reply("{}");
        reply(new JSONObject().put("valueRanges", new JSONArray()
                .put(new JSONObject().put("values", table(HealthTables.dailyHeader(), daily)))
                .put(new JSONObject().put("values", table(HealthTables.eventsHeader(), List.of())))
                .put(new JSONObject().put("values", table(HealthTables.SCHEMA_HEADER, HealthTables.schemaRows())))).toString());
        reply("{}");
        book.sync("real", tabs);
        assertEquals(8, server.getRequestCount());

        server.takeRequest();
        server.takeRequest();
        JSONObject add = new JSONObject(server.takeRequest().getBody().readUtf8());
        assertEquals(3, add.getJSONArray("requests").length());
        RecordedRequest read = server.takeRequest();
        assertTrue(read.getPath().startsWith("/sheets/real/values:batchGet"));
        assertTrue(read.getRequestUrl().queryParameterValues("ranges").contains("'Daily'!A:AS"));
        JSONArray grow = new JSONObject(server.takeRequest().getBody().readUtf8()).getJSONArray("requests");
        JSONObject rows = grow.getJSONObject(0).getJSONObject("appendDimension");
        assertEquals(11, rows.getInt("sheetId"));
        assertEquals(201, rows.getInt("length"));
        JSONArray data = new JSONObject(server.takeRequest().getBody().readUtf8()).getJSONArray("data");
        JSONObject dailyRange = data.getJSONObject(0);
        assertEquals("'Daily'!A1:AS1201", dailyRange.getString("range"));
        JSONArray secondRow = dailyRange.getJSONArray("values").getJSONArray(1);
        assertEquals("2024-01-01", secondRow.get(0));
        assertEquals(Boolean.TRUE, secondRow.get(1));
        assertTrue(secondRow.get(3) instanceof Number);
        server.takeRequest();
        JSONArray sort = new JSONObject(server.takeRequest().getBody().readUtf8()).getJSONArray("requests");
        assertEquals(1, sort.length());
        assertEquals(11, sort.getJSONObject(0).getJSONObject("sortRange").getJSONObject("range").getInt("sheetId"));
    }

    @Test public void unchangedDataMeansNoWrite() throws Exception {
        List<List<String>> daily = days(2);
        reply("{\"ownedByMe\":true,\"shared\":false,\"trashed\":false}");
        reply("{\"sheets\":[{\"properties\":{\"title\":\"Daily\",\"sheetId\":1,\"gridProperties\":{\"rowCount\":1000,\"columnCount\":45}}},"
                + "{\"properties\":{\"title\":\"Events\",\"sheetId\":2,\"gridProperties\":{\"rowCount\":1000,\"columnCount\":26}}},"
                + "{\"properties\":{\"title\":\"Schema\",\"sheetId\":3,\"gridProperties\":{\"rowCount\":1000,\"columnCount\":26}}}]}");
        List<List<String>> later = new ArrayList<>();
        for (List<String> row : daily) {
            List<String> copy = new ArrayList<>(row);
            copy.set(2, "2026-12-12T10:15:00+08:00");
            later.add(copy);
        }
        reply(new JSONObject().put("valueRanges", new JSONArray()
                .put(new JSONObject().put("values", table(HealthTables.dailyHeader(), daily)))
                .put(new JSONObject().put("values", table(HealthTables.eventsHeader(), List.of())))
                .put(new JSONObject().put("values", table(HealthTables.SCHEMA_HEADER, HealthTables.schemaRows())))).toString());
        book.sync("real", HealthTables.tabs(later, List.of()));
        assertEquals(3, server.getRequestCount());
    }

    @Test public void unverifiedWriteFails() {
        reply("{\"ownedByMe\":true,\"shared\":false,\"trashed\":false}");
        reply("{\"sheets\":[{\"properties\":{\"title\":\"Daily\",\"sheetId\":1,\"gridProperties\":{\"rowCount\":1000,\"columnCount\":45}}},"
                + "{\"properties\":{\"title\":\"Events\",\"sheetId\":2,\"gridProperties\":{\"rowCount\":1000,\"columnCount\":26}}},"
                + "{\"properties\":{\"title\":\"Schema\",\"sheetId\":3,\"gridProperties\":{\"rowCount\":1000,\"columnCount\":26}}}]}");
        reply("{\"valueRanges\":[{},{},{}]}");
        reply("{}");
        reply("{\"valueRanges\":[{},{},{}]}");
        assertThrows(IOException.class, () -> book.sync("real", HealthTables.tabs(days(1), List.of())));
    }
}
