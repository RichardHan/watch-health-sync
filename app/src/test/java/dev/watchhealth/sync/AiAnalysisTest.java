package dev.watchhealth.sync;

import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.Assert.*;

public class AiAnalysisTest {
    private static List<List<String>> sheet(LocalDate first, int count) {
        List<List<String>> table = new ArrayList<>();
        table.add(HealthTables.dailyHeader());
        for (int i = 0; i < count; i++) {
            LocalDate d = first.plusDays(i);
            table.add(HealthTables.dailyRow(d.toString(), true, "2026-12-26T10:00:00+08:00", Map.of(
                    "steps", Integer.toString(5000 + 100 * i),
                    "sleep_asleep_min", i == count - 1 ? "" : "420",
                    "resting_hr_est_bpm", "58.5",
                    HealthTables.MISSING, i == count - 1 ? "sleep" : "none")));
        }
        return table;
    }

    @Test public void endpointAcceptsBaseOrFullUrlAndOnlyHttps() {
        assertEquals("https://api.openai.com/v1/chat/completions", AiAnalysis.endpoint(" https://api.openai.com/v1/ "));
        assertEquals("https://x.example/v1/chat/completions", AiAnalysis.endpoint("https://x.example/v1/chat/completions"));
        assertEquals("https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
                AiAnalysis.endpoint("https://generativelanguage.googleapis.com/v1beta/openai"));
        assertEquals(R.string.ai_endpoint_https,
                assertThrows(UserMessage.class, () -> AiAnalysis.endpoint("http://api.example.com/v1")).id);
        assertEquals(R.string.ai_endpoint_missing, assertThrows(UserMessage.class, () -> AiAnalysis.endpoint("")).id);
        assertEquals(R.string.ai_endpoint_extras,
                assertThrows(UserMessage.class, () -> AiAnalysis.endpoint("https://x.example/v1?key=abc")).id);
        assertThrows(UserMessage.class, () -> AiAnalysis.endpoint("api.openai.com/v1"));
    }

    @Test public void dailyPromptComparesWithTheSevenDaysBeforeAndKeepsBlanksAsNoRecord() {
        TreeMap<LocalDate, Map<String, String>> days = AiAnalysis.days(sheet(LocalDate.of(2026, 12, 10), 16));
        String prompt = AiAnalysis.dailyPrompt(days, LocalDate.of(2026, 12, 25));
        assertTrue(prompt, prompt.contains("2026-12-25 (Friday)"));
        // Steps that day 6500; the 7 days before were 5800..6400, mean 6100.
        assertTrue(prompt, prompt.contains("steps (count): 6500 | 6100 (7 days)"));
        assertTrue(prompt, prompt.contains("sleep_asleep_min (min): no record | 420 (7 days)"));
        assertTrue(prompt, prompt.contains("resting_hr_est_bpm (bpm): 58.5 | 58.5 (7 days)"));
        assertTrue(prompt, prompt.contains("missing_data: sleep"));
        assertFalse("columns with no data anywhere are left out", prompt.contains("weight_kg"));
        assertFalse(prompt.contains("not over yet"));
    }

    @Test public void dailyPromptSaysWhenTheDayIsStillRunning() {
        List<List<String>> table = sheet(LocalDate.of(2026, 12, 20), 7);
        table.set(7, HealthTables.dailyRow("2026-12-26", false, "x", Map.of("steps", "1200")));
        String prompt = AiAnalysis.dailyPrompt(AiAnalysis.days(table), LocalDate.of(2026, 12, 26));
        assertTrue(prompt, prompt.contains("not over yet"));
    }

    @Test public void dayWithoutDataIsRefused() {
        TreeMap<LocalDate, Map<String, String>> days = AiAnalysis.days(sheet(LocalDate.of(2026, 12, 10), 3));
        assertThrows(IllegalStateException.class, () -> AiAnalysis.dailyPrompt(days, LocalDate.of(2026, 12, 20)));
        assertThrows(IllegalStateException.class, () -> AiAnalysis.weeklyPrompt(days, LocalDate.of(2026, 12, 25)));
    }

    @Test public void weeklyPromptListsSevenDaysAndTheFourWeekBaseline() {
        TreeMap<LocalDate, Map<String, String>> days = AiAnalysis.days(sheet(LocalDate.of(2026, 11, 21), 35));
        days.remove(LocalDate.of(2026, 12, 22));
        String prompt = AiAnalysis.weeklyPrompt(days, LocalDate.of(2026, 12, 25));
        assertTrue(prompt, prompt.contains("2026-12-19 (Saturday) to 2026-12-25 (Friday)"));
        assertTrue(prompt, prompt.contains("6 of these 7 days have data"));
        assertTrue(prompt, prompt.contains("date,steps,sleep_asleep_min,resting_hr_est_bpm,missing_data\n"));
        assertTrue(prompt, prompt.contains("2026-12-22,,,,(no row in the sheet)"));
        assertTrue(prompt, prompt.contains("2026-12-25,8400,,58.5,sleep"));
        // Week: 7800,7900,8000,(gap),8200,8300,8400 -> mean 8100; 28 days before: 5000..7700 -> 6350.
        assertTrue(prompt, prompt.contains("steps (count): 8100 | 6350 (28 days)"));
    }

    @Test public void formatKeepsSmallValuesPrecise() {
        assertEquals("1.72", AiAnalysis.format(1.7234));
        assertEquals("96.4", AiAnalysis.format(96.43));
        assertEquals("8123", AiAnalysis.format(8123.0));
        assertEquals("0.5", AiAnalysis.format(0.5));
    }

    @Test public void contentReadsStringOrParts() throws Exception {
        assertEquals("ok", AiAnalysis.content(new JSONObject(
                "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\" ok \"}}]}")));
        assertEquals("ab", AiAnalysis.content(new JSONObject(
                "{\"choices\":[{\"message\":{\"content\":[{\"type\":\"text\",\"text\":\"a\"},{\"type\":\"text\",\"text\":\"b\"}]}}]}")));
        assertThrows(org.json.JSONException.class, () -> AiAnalysis.content(new JSONObject("{\"choices\":[]}")));
        assertThrows(UserMessage.class, () -> AiAnalysis.content(new JSONObject("{\"choices\":[{\"message\":{\"content\":\" \"}}]}")));
    }

    @Test public void clientSendsModelAndPromptWithBearerKey() throws Exception {
        MockWebServer server = new MockWebServer();
        server.start();
        try {
            server.enqueue(new MockResponse().setBody("{\"choices\":[{\"message\":{\"content\":\"睡得不錯\"}}]}"));
            String answer = AiClient.chat(server.url("/v1/chat/completions").toString(), " sk-test-1234 ", "my-model", "sys", "hello");
            assertEquals("睡得不錯", answer);
            RecordedRequest request = server.takeRequest();
            assertEquals("POST", request.getMethod());
            assertEquals("/v1/chat/completions", request.getPath());
            assertEquals("Bearer sk-test-1234", request.getHeader("Authorization"));
            JSONObject body = new JSONObject(request.getBody().readUtf8());
            assertEquals("my-model", body.getString("model"));
            JSONArray messages = body.getJSONArray("messages");
            assertEquals("system", messages.getJSONObject(0).getString("role"));
            assertEquals("sys", messages.getJSONObject(0).getString("content"));
            assertEquals("hello", messages.getJSONObject(1).getString("content"));
            assertFalse(body.has("temperature"));
        } finally {
            server.shutdown();
        }
    }

    @Test public void clientErrorShowsServerMessageWithoutTheKey() throws Exception {
        MockWebServer server = new MockWebServer();
        server.start();
        try {
            server.enqueue(new MockResponse().setResponseCode(401)
                    .setBody("{\"error\":{\"message\":\"Incorrect API key provided: sk-secret-9999\"}}"));
            AiClient.AiError error = assertThrows(AiClient.AiError.class, () ->
                    AiClient.chat(server.url("/chat/completions").toString(), "sk-secret-9999", "m", "s", "hi"));
            assertEquals(401, error.status);
            assertTrue(error.getMessage(), error.getMessage().contains("HTTP 401"));
            assertTrue(error.detail, error.detail.contains("Incorrect API key"));
            assertFalse(error.getMessage(), error.getMessage().contains("sk-secret-9999"));
            String shown = error.explain(new FakeText());
            assertTrue(shown, shown.contains(FakeText.str(R.string.ai_hint_key)));
            assertFalse(shown, shown.contains("sk-secret-9999"));
        } finally {
            server.shutdown();
        }
    }

    @Test public void streamedLinesGiveTheirTextPieces() throws Exception {
        assertEquals("睡眠", AiAnalysis.delta("data: {\"choices\":[{\"delta\":{\"content\":\"睡眠\"}}]}"));
        assertEquals("", AiAnalysis.delta("data: {\"choices\":[{\"delta\":{\"role\":\"assistant\"}}]}"));
        assertEquals("", AiAnalysis.delta(": OPENROUTER PROCESSING"));
        assertEquals("", AiAnalysis.delta("data: [DONE]"));
        assertEquals("", AiAnalysis.delta("data: {broken"));
        assertTrue(AiAnalysis.streamDone("data: [DONE]"));
        assertFalse(AiAnalysis.streamDone("data: {}"));
        assertThrows(IllegalStateException.class,
                () -> AiAnalysis.delta("data: {\"error\":{\"message\":\"quota\"}}"));
        assertTrue(AiAnalysis.request("m", "s", "hi", true).optBoolean("stream"));
        assertFalse(AiAnalysis.request("m", "s", "hi").has("stream"));
    }

    @Test public void streamIsReadToTheEndAndReportedAsItGrows() throws Exception {
        List<String> seen = new ArrayList<>();
        String answer = AiClient.events(new java.io.BufferedReader(new java.io.StringReader(
                "data: {\"choices\":[{\"delta\":{\"content\":\"週日\"}}]}\n\n"
                        + "data: {\"choices\":[{\"delta\":{\"content\":\"步數多\"}}]}\n\n"
                        + "data: [DONE]\n")), seen::add);
        assertEquals("週日步數多", answer);
        assertEquals(List.of("週日", "週日步數多"), seen);
    }

    @Test public void dailyPromptNamesTheBaselineDaysWithWeekdays() {
        TreeMap<LocalDate, Map<String, String>> days = AiAnalysis.days(sheet(LocalDate.of(2026, 12, 10), 16));
        String prompt = AiAnalysis.dailyPrompt(days, LocalDate.of(2026, 12, 25));
        assertTrue(prompt, prompt.contains("The 7 days compared are 2026-12-18 (Friday) to 2026-12-24 (Thursday)"));
        String system = AiAnalysis.system("Japanese", "Asia/Tokyo");
        assertTrue(system, system.contains("never work out a weekday yourself"));
        assertTrue(system, system.contains("Answer in Japanese"));
        assertTrue(system, system.contains("Asia/Tokyo"));
    }

    @Test public void answerLanguageFollowsThePhone() {
        assertEquals("Traditional Chinese as used in Taiwan", AiAnalysis.language(java.util.Locale.TAIWAN));
        assertEquals("Traditional Chinese", AiAnalysis.language(java.util.Locale.forLanguageTag("zh-HK")));
        assertEquals("Simplified Chinese", AiAnalysis.language(java.util.Locale.SIMPLIFIED_CHINESE));
        assertEquals("Japanese", AiAnalysis.language(java.util.Locale.JAPAN));
        assertEquals("English", AiAnalysis.language(java.util.Locale.US));
        assertEquals("Mon", AiAnalysis.weekday(LocalDate.of(2026, 12, 28), java.util.Locale.US));
    }
}
