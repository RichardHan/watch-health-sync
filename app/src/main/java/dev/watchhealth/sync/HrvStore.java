package dev.watchhealth.sync;

import android.content.Context;
import android.content.Intent;

import org.json.JSONArray;
import org.json.JSONException;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import dev.watchhealth.hrv.Stress;

/** Watch HRV readings kept on the phone (a JSON file in app storage), oldest first. */
final class HrvStore {
    static final String UPDATED = "dev.watchhealth.sync.HRV_UPDATED";
    static final long BASELINE_DAYS_MS = 14L * 24 * 60 * 60 * 1000;
    static final int KEEP = 5000;
    private static final String FILE = "hrv_readings.json";

    static synchronized List<HrvReading> all(Context context) {
        File file = new File(context.getFilesDir(), FILE);
        List<HrvReading> out = new ArrayList<>();
        if (!file.exists()) return out;
        try {
            JSONArray array = new JSONArray(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
            for (int i = 0; i < array.length(); i++) out.add(HrvReading.fromJson(array.getJSONObject(i)));
        } catch (IOException | JSONException broken) {
            // Unreadable file: start over rather than crash; the watch keeps its own last readings.
        }
        return out;
    }

    static boolean any(Context context) { return new File(context.getFilesDir(), FILE).exists(); }

    /** Adds a reading from the watch (a repeat of a known one is ignored) and tells open screens. */
    static synchronized void add(Context context, HrvReading reading) throws IOException {
        List<HrvReading> list = all(context);
        if (!merge(list, reading)) return;
        JSONArray array = new JSONArray();
        for (HrvReading item : list) array.put(item.toJson());
        File file = new File(context.getFilesDir(), FILE);
        File temp = new File(context.getFilesDir(), FILE + ".tmp");
        try (FileOutputStream out = new FileOutputStream(temp)) {
            out.write(array.toString().getBytes(StandardCharsets.UTF_8));
        }
        if (!temp.renameTo(file)) throw new IOException("Could not save HRV readings");
        context.sendBroadcast(new Intent(UPDATED).setPackage(context.getPackageName()));
    }

    /**
     * Puts {@code reading} in time order with its stress estimate against the usable readings of the
     * 14 days before it. False when the list already has it.
     */
    static boolean merge(List<HrvReading> list, HrvReading reading) {
        for (HrvReading item : list) if (item.id == reading.id) return false;
        if (reading.ok()) {
            List<Double> earlier = new ArrayList<>();
            for (HrvReading item : list)
                if (item.ok() && item.start < reading.start && item.start >= reading.start - BASELINE_DAYS_MS)
                    earlier.add(item.rmssd);
            Stress stress = Stress.estimate(reading.rmssd, earlier);
            reading.stressScore = stress.score;
            reading.stressLevel = stress.level.name().toLowerCase(java.util.Locale.ROOT);
            reading.baselineRmssd = Math.round(stress.baselineRmssd * 10) / 10.0;
            reading.baselineCount = stress.baselineCount;
        }
        list.add(reading);
        list.sort(Comparator.comparingLong(item -> item.start));
        while (list.size() > KEEP) list.remove(0);
        return true;
    }

    private HrvStore() {}
}
