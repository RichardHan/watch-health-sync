package dev.watchhealth.sync;

import org.junit.Test;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import static org.junit.Assert.*;

public class ModelSourceAndJobsTest {
    private static final ZoneId TAIPEI = ZoneId.of("Asia/Taipei");

    @Test public void localNetworkAllowsHttpOnlyForPrivateAddresses() {
        assertTrue(LocalNetwork.privateName("192.168.1.20"));
        assertTrue(LocalNetwork.privateName("10.0.0.5"));
        assertTrue(LocalNetwork.privateName("172.20.1.1"));
        assertTrue(LocalNetwork.privateName("100.101.102.103"));
        assertTrue(LocalNetwork.privateName("127.0.0.1"));
        assertTrue(LocalNetwork.privateName("localhost"));
        assertTrue(LocalNetwork.privateName("studio.local"));
        assertTrue(LocalNetwork.privateName("[fd00::1]"));
        assertFalse(LocalNetwork.privateName("172.32.0.1"));
        assertFalse(LocalNetwork.privateName("8.8.8.8"));
        assertFalse(LocalNetwork.privateName("api.openai.com"));
        assertFalse(LocalNetwork.privateName("192.168.1.300"));

        assertEquals("http://192.168.1.20:11434/v1/chat/completions", AiAnalysis.endpoint("http://192.168.1.20:11434/v1", true));
        assertEquals("https://llm.example.com/v1/chat/completions", AiAnalysis.endpoint("https://llm.example.com/v1", true));
        assertEquals(R.string.local_endpoint_public_http,
                assertThrows(UserMessage.class, () -> AiAnalysis.endpoint("http://llm.example.com/v1", true)).id);
        assertEquals(R.string.ai_endpoint_https,
                assertThrows(UserMessage.class, () -> AiAnalysis.endpoint("http://192.168.1.20/v1", false)).id);
    }

    @Test public void onlyTheCloudCostsMoney() {
        assertTrue(ModelSource.CLOUD.costsMoney());
        assertFalse(ModelSource.LOCAL.costsMoney());
        assertFalse(ModelSource.ON_DEVICE.costsMoney());
        assertFalse(ModelSource.ON_DEVICE.usesNetwork());
        assertEquals(ModelSource.LOCAL, ModelSource.of("local"));
        assertNull(ModelSource.of("other"));
    }

    @Test public void defaultsAreANightAndAMorningJobThatStartOff() {
        List<AiJob> jobs = AiJob.defaults();
        assertEquals(2, jobs.size());
        assertFalse(jobs.get(0).week);
        assertEquals(3, jobs.get(0).hour);
        assertTrue(jobs.get(1).week);
        assertEquals(8, jobs.get(1).hour);
        assertTrue(jobs.get(1).runsOn(DayOfWeek.MONDAY));
        assertFalse(jobs.get(1).runsOn(DayOfWeek.TUESDAY));
        for (AiJob job : jobs) {
            assertFalse(job.enabled);
            assertEquals(AiJob.Condition.CHARGING_OR_FULL, job.condition);
        }
        List<AiJob> back = AiJob.parse(AiJob.serialize(jobs));
        assertEquals(2, back.size());
        assertEquals(jobs.get(1).days, back.get(1).days);
        assertEquals(2, AiJob.parse("not json").size());
    }

    @Test public void nextRunIsTheNextSetTimeOnAChosenDay() {
        AiJob night = AiJob.defaults().get(0);
        ZonedDateTime sunday = ZonedDateTime.of(2026, 12, 27, 23, 0, 0, 0, TAIPEI);
        assertEquals(ZonedDateTime.of(2026, 12, 28, 3, 0, 0, 0, TAIPEI), night.next(sunday));
        assertEquals(ZonedDateTime.of(2026, 12, 29, 3, 0, 0, 0, TAIPEI),
                night.next(ZonedDateTime.of(2026, 12, 28, 3, 0, 0, 0, TAIPEI)));
        AiJob monday = AiJob.defaults().get(1);
        assertEquals(ZonedDateTime.of(2027, 1, 4, 8, 0, 0, 0, TAIPEI),
                monday.next(ZonedDateTime.of(2026, 12, 28, 9, 0, 0, 0, TAIPEI)));
        assertEquals(LocalDate.of(2026, 12, 27), AiJob.target(LocalDate.of(2026, 12, 28)));
    }

    @Test public void conditionsKeepRunsOffADrainingBattery() {
        assertTrue(AiJob.Condition.CHARGING_OR_FULL.met(true, 20));
        assertTrue(AiJob.Condition.CHARGING_OR_FULL.met(false, 90));
        assertFalse(AiJob.Condition.CHARGING_OR_FULL.met(false, 89));
        assertFalse(AiJob.Condition.CHARGING.met(false, 100));
        assertTrue(AiJob.Condition.ANY.met(false, 5));
    }

    @Test public void historyKeepsTheNewestTwenty() {
        String saved = "";
        for (int i = 0; i < 25; i++) {
            saved = AiHistory.add(saved, new AiHistory.Entry(i, "night", "t" + i, "m", "b", AiHistory.Status.DONE));
        }
        List<AiHistory.Entry> entries = AiHistory.parse(saved);
        assertEquals(AiHistory.MAX, entries.size());
        assertEquals(24, entries.get(0).at);
        assertEquals("t24", entries.get(0).title);
    }

    @Test public void promptForAnotherAiHasTheSheetAndTheRules() {
        String prompt = SheetPrompt.build("abc_123", "Japanese", "Asia/Taipei");
        assertTrue(prompt, prompt.contains("https://docs.google.com/spreadsheets/d/abc_123"));
        assertTrue(prompt, prompt.contains("resting_hr_est_bpm"));
        assertTrue(prompt, prompt.contains("never count it as zero"));
        assertTrue(prompt, prompt.contains("Answer in Japanese"));
    }

    @Test public void compactPromptOnlyHasTheMainColumns() {
        java.util.TreeMap<LocalDate, java.util.Map<String, String>> days = new java.util.TreeMap<>();
        days.put(LocalDate.of(2026, 12, 27), java.util.Map.of("steps", "8000", "floors", "12", "day_complete", "true"));
        String full = AiAnalysis.dailyPrompt(days, LocalDate.of(2026, 12, 27), false);
        String compact = AiAnalysis.dailyPrompt(days, LocalDate.of(2026, 12, 27), true);
        assertTrue(full.contains("floors"));
        assertFalse(compact.contains("floors"));
        assertTrue(compact.contains("steps"));
    }
}
