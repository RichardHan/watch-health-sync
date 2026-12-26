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

    /** Last column letter of Daily, so adding a column on the right needs no test edit. */
    private static final String LAST = SheetBook.column(HealthTables.dailyHeader().size());

    private static final String ALL_TABS = "{\"sheets\":["
            + "{\"properties\":{\"title\":\"Daily\",\"sheetId\":1,\"gridProperties\":{\"rowCount\":1000,\"columnCount\":" + HealthTables.dailyHeader().size() + "}}},"
            + "{\"properties\":{\"title\":\"Hourly\",\"sheetId\":4,\"gridProperties\":{\"rowCount\":1000,\"columnCount\":27}}},"
            + "{\"properties\":{\"title\":\"Events\",\"sheetId\":2,\"gridProperties\":{\"rowCount\":1000,\"columnCount\":26}}},"
            + "{\"properties\":{\"title\":\"Schema\",\"sheetId\":3,\"gridProperties\":{\"rowCount\":1000,\"columnCount\":26}}}]}";

    private static List<List<String>> days(int count) {
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String date = java.time.LocalDate.of(2024, 1, 1).plusDays(i).toString();
            rows.add(HealthTables.dailyRow(date, true, "2026-12-12T10:00:00+08:00", Map.of("steps", Integer.toString(1000 + i))));
        }
        return rows;
    }

    private static List<List<String>> hours(int count) {
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            String hour = String.format("2026-12-13T%02d:00:00+08:00", i);
            rows.add(HealthTables.hourlyRow(hour, true, "2026-12-13T10:00:00+08:00", Map.of("steps", Integer.toString(10 + i))));
        }
        return rows;
    }

    private static JSONArray table(List<String> header, List<List<String>> rows) throws Exception {
        JSONArray values = new JSONArray();
        values.put(new JSONArray(header));
        for (List<String> row : rows) values.put(SheetBook.cells(row, false));
        return values;
    }

    private static JSONArray cells(List<List<String>> rows) throws Exception {
        JSONArray values = new JSONArray();
        for (List<String> row : rows) values.put(SheetBook.cells(row, false));
        return values;
    }

    /** The first read: each tab's header row and key column, in tab order. */
    private static String keys(List<List<String>> headers, List<List<List<String>>> tables) throws Exception {
        JSONArray ranges = new JSONArray();
        for (int t = 0; t < headers.size(); t++) {
            List<String> header = headers.get(t);
            List<List<String>> rows = tables.get(t);
            if (header == null) {
                ranges.put(new JSONObject());
                ranges.put(new JSONObject());
                continue;
            }
            JSONArray key = new JSONArray().put(new JSONArray().put(header.get(0)));
            for (List<String> row : rows) key.put(new JSONArray().put(row.get(0)));
            ranges.put(new JSONObject().put("values", new JSONArray().put(new JSONArray(header))));
            ranges.put(new JSONObject().put("values", key));
        }
        return new JSONObject().put("valueRanges", ranges).toString();
    }

    private static String rows(JSONArray... spans) throws Exception {
        JSONArray ranges = new JSONArray();
        for (JSONArray span : spans) ranges.put(new JSONObject().put("values", span));
        return new JSONObject().put("valueRanges", ranges).toString();
    }

    private static List<List<String>> headers() {
        return List.of(HealthTables.dailyHeader(), HealthTables.hourlyHeader(), HealthTables.eventsHeader(), HealthTables.SCHEMA_HEADER);
    }

    @Test public void sharedSheetIsNeverWritten() {
        reply("{\"ownedByMe\":true,\"shared\":true}");
        assertThrows(IllegalStateException.class, () -> book.sync("real", HealthTables.tabs(days(1), List.of())));
        assertEquals(1, server.getRequestCount());
    }

    @Test public void backfillCreatesTabsGrowsRowsWritesOneRangeVerifiesAndSorts() throws Exception {
        List<List<String>> daily = days(1200);
        var tabs = HealthTables.tabs(daily, List.of(), List.of());
        reply("{\"ownedByMe\":true,\"shared\":false,\"trashed\":false}");
        reply("{\"sheets\":[{\"properties\":{\"title\":\"Watch summaries\",\"sheetId\":4,\"gridProperties\":{\"rowCount\":1000,\"columnCount\":26}}}]}");
        reply("{\"replies\":[{\"addSheet\":{\"properties\":{\"sheetId\":11}}},{\"addSheet\":{\"properties\":{\"sheetId\":14}}},"
                + "{\"addSheet\":{\"properties\":{\"sheetId\":12}}},{\"addSheet\":{\"properties\":{\"sheetId\":13}}}]}");
        reply("{\"valueRanges\":[]}");
        reply("{}");
        reply("{}");
        reply(keys(headers(), List.of(daily, List.of(), List.of(), HealthTables.schemaRows())));
        reply(rows(cells(daily), cells(HealthTables.schemaRows())));
        reply("{}");
        book.sync("real", tabs);
        assertEquals(9, server.getRequestCount());

        server.takeRequest();
        server.takeRequest();
        JSONObject add = new JSONObject(server.takeRequest().getBody().readUtf8());
        assertEquals(4, add.getJSONArray("requests").length());
        RecordedRequest read = server.takeRequest();
        assertTrue(read.getPath().startsWith("/sheets/real/values:batchGet"));
        var ranges = read.getRequestUrl().queryParameterValues("ranges");
        assertTrue(ranges.contains("'Daily'!A:A"));
        assertTrue(ranges.contains("'Daily'!A1:" + LAST + "1"));
        assertTrue(ranges.contains("'Hourly'!A1:AA1"));
        JSONArray grow = new JSONObject(server.takeRequest().getBody().readUtf8()).getJSONArray("requests");
        assertEquals(1, grow.length());
        JSONObject growRows = grow.getJSONObject(0).getJSONObject("appendDimension");
        assertEquals(11, growRows.getInt("sheetId"));
        assertEquals(201, growRows.getInt("length"));
        JSONArray data = new JSONObject(server.takeRequest().getBody().readUtf8()).getJSONArray("data");
        JSONObject dailyRange = data.getJSONObject(0);
        assertEquals("'Daily'!A1:" + LAST + "1201", dailyRange.getString("range"));
        assertEquals("'Hourly'!A1:AA1", data.getJSONObject(1).getString("range"));
        JSONArray secondRow = dailyRange.getJSONArray("values").getJSONArray(1);
        assertEquals("2024-01-01", secondRow.get(0));
        assertEquals(Boolean.TRUE, secondRow.get(1));
        assertTrue(secondRow.get(3) instanceof Number);
        server.takeRequest();
        var verify = server.takeRequest().getRequestUrl().queryParameterValues("ranges");
        assertEquals(List.of("'Daily'!A2:" + LAST + "1201", "'Schema'!A2:I" + (HealthTables.schemaRows().size() + 1)), verify);
        JSONArray sort = new JSONObject(server.takeRequest().getBody().readUtf8()).getJSONArray("requests");
        assertEquals(1, sort.length());
        assertEquals(11, sort.getJSONObject(0).getJSONObject("sortRange").getJSONObject("range").getInt("sheetId"));
    }

    @Test public void unchangedDataMeansNoWrite() throws Exception {
        List<List<String>> daily = days(2);
        reply("{\"ownedByMe\":true,\"shared\":false,\"trashed\":false}");
        reply(ALL_TABS);
        List<List<String>> later = new ArrayList<>();
        for (List<String> row : daily) {
            List<String> copy = new ArrayList<>(row);
            copy.set(2, "2026-12-12T10:15:00+08:00");
            later.add(copy);
        }
        reply(keys(headers(), List.of(daily, List.of(), List.of(), HealthTables.schemaRows())));
        reply(rows(cells(daily), cells(HealthTables.schemaRows())));
        book.sync("real", HealthTables.tabs(later, List.of(), List.of()));
        assertEquals(4, server.getRequestCount());
    }

    @Test public void onlyTheRowsBeingWrittenAreRead() throws Exception {
        List<List<String>> daily = days(400);
        List<List<String>> recent = new ArrayList<>();
        for (List<String> row : daily.subList(398, 400)) {
            List<String> copy = new ArrayList<>(row);
            copy.set(3, "99999");
            recent.add(copy);
        }
        List<List<String>> afterDaily = new ArrayList<>(daily.subList(0, 398));
        afterDaily.addAll(recent);
        reply("{\"ownedByMe\":true,\"shared\":false,\"trashed\":false}");
        reply(ALL_TABS);
        reply(keys(headers(), List.of(daily, List.of(), List.of(), HealthTables.schemaRows())));
        reply(rows(cells(daily.subList(398, 400)), cells(HealthTables.schemaRows())));
        reply("{}");
        reply(keys(headers(), List.of(afterDaily, List.of(), List.of(), HealthTables.schemaRows())));
        reply(rows(cells(recent), cells(HealthTables.schemaRows())));
        book.sync("real", HealthTables.tabs(recent, List.of(), List.of()));
        assertEquals(7, server.getRequestCount());

        server.takeRequest();
        server.takeRequest();
        server.takeRequest();
        var fetched = server.takeRequest().getRequestUrl().queryParameterValues("ranges");
        assertEquals("'Daily'!A400:" + LAST + "401", fetched.get(0));
        JSONArray data = new JSONObject(server.takeRequest().getBody().readUtf8()).getJSONArray("data");
        assertEquals(1, data.length());
        assertEquals("'Daily'!A400:" + LAST + "401", data.getJSONObject(0).getString("range"));
    }

    @Test public void tabPastItsLimitDeletesOldestRowsAfterSorting() throws Exception {
        List<List<String>> existing = hours(3);
        List<List<String>> all = hours(4);
        List<List<String>> fresh = all.subList(3, 4);
        var tab = new SheetBook.Tab("Hourly", HealthTables.hourlyHeader(), fresh, 2, 0, 3);
        reply("{\"ownedByMe\":true,\"shared\":false,\"trashed\":false}");
        reply(ALL_TABS);
        reply(keys(List.of(HealthTables.hourlyHeader()), List.of(existing)));
        reply("{}");
        reply(keys(List.of(HealthTables.hourlyHeader()), List.of(all)));
        reply(rows(cells(fresh)));
        reply("{}");
        book.sync("real", List.of(tab));
        assertEquals(7, server.getRequestCount());

        for (int i = 0; i < 3; i++) server.takeRequest();
        JSONArray data = new JSONObject(server.takeRequest().getBody().readUtf8()).getJSONArray("data");
        assertEquals("'Hourly'!A5:AA5", data.getJSONObject(0).getString("range"));
        server.takeRequest();
        server.takeRequest();
        JSONArray requests = new JSONObject(server.takeRequest().getBody().readUtf8()).getJSONArray("requests");
        assertEquals(2, requests.length());
        assertTrue(requests.getJSONObject(0).has("sortRange"));
        JSONObject range = requests.getJSONObject(1).getJSONObject("deleteDimension").getJSONObject("range");
        assertEquals(4, range.getInt("sheetId"));
        assertEquals("ROWS", range.getString("dimension"));
        assertEquals(1, range.getInt("startIndex"));
        assertEquals(2, range.getInt("endIndex"));
    }

    @Test public void unverifiedWriteFails() {
        reply("{\"ownedByMe\":true,\"shared\":false,\"trashed\":false}");
        reply(ALL_TABS);
        reply("{\"valueRanges\":[]}");
        reply("{}");
        reply("{\"valueRanges\":[]}");
        assertThrows(IOException.class, () -> book.sync("real", HealthTables.tabs(days(1), List.of())));
    }

    @Test public void readDailyFetchesOnlyTheRowsInTheRange() throws Exception {
        List<List<String>> rows = days(40); // 2024-01-01 .. 2024-02-09
        JSONArray keys = new JSONArray().put(new JSONArray().put("date"));
        for (List<String> row : rows) keys.put(new JSONArray().put(row.get(0)));
        reply(new JSONObject().put("valueRanges", new JSONArray()
                .put(new JSONObject().put("values", new JSONArray().put(new JSONArray(HealthTables.dailyHeader()))))
                .put(new JSONObject().put("values", keys))).toString());
        JSONArray wanted = new JSONArray();
        for (List<String> row : rows.subList(9, 12)) wanted.put(SheetBook.cells(row, false));
        reply(new JSONObject().put("valueRanges", new JSONArray().put(new JSONObject().put("values", wanted))).toString());

        List<List<String>> table = book.readDaily("demo", java.time.LocalDate.of(2024, 1, 10), java.time.LocalDate.of(2024, 1, 12));
        assertEquals(HealthTables.dailyHeader(), table.get(0));
        assertEquals(4, table.size());
        assertEquals("2024-01-10", table.get(1).get(0));
        assertEquals("1011", table.get(3).get(3));
        server.takeRequest();
        RecordedRequest second = server.takeRequest();
        // Header row is 1, so 2024-01-10 (index 9 in the data) is sheet row 11.
        assertTrue(second.getRequestUrl().queryParameter("ranges"),
                second.getRequestUrl().queryParameter("ranges").startsWith("'Daily'!A11:"));
        assertTrue(second.getRequestUrl().queryParameter("ranges").endsWith("13"));
        assertEquals("Bearer fixture-token", second.getHeader("Authorization"));
    }

    @Test public void readDailyWithNoRowsInRangeReturnsHeaderOnly() throws Exception {
        reply("{\"valueRanges\":[{\"values\":[[\"date\",\"day_complete\"]]},{\"values\":[[\"date\"],[\"2024-01-01\"]]}]}");
        List<List<String>> table = book.readDaily("demo", java.time.LocalDate.of(2025, 1, 1), java.time.LocalDate.of(2025, 1, 7));
        assertEquals(1, table.size());
        assertEquals(1, server.getRequestCount());
    }
}
