package dev.watchhealth.sync;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * One reading from the watch app (wear module): about 90 seconds of inter-beat intervals and the
 * HRV computed from them, or the reason it failed. The phone adds the stress estimate.
 */
final class HrvReading {
    long id;
    long start;
    long end;
    String trigger = "";
    String screenStart = "";
    String screenEnd = "";
    String source = "";
    String result = "";
    int points;
    int pointsWithIbi;
    int total;
    int kept;
    int pairs;
    double rmssd;
    double sdnn;
    double meanHr;
    int stressScore = -1;
    String stressLevel = "";
    double baselineRmssd;
    int baselineCount;

    boolean ok() { return "ok".equals(result) && rmssd > 0; }

    /** on, off, or turned_off / turned_on when the screen changed during the reading. */
    String screen() {
        if (screenStart.equals(screenEnd)) return screenStart;
        return "turned_" + screenEnd;
    }

    static HrvReading fromJson(JSONObject json) {
        HrvReading r = new HrvReading();
        r.start = json.optLong("start");
        r.id = json.optLong("id", r.start);
        r.end = json.optLong("end", r.start);
        r.trigger = json.optString("trigger");
        r.screenStart = json.optString("screenStart");
        r.screenEnd = json.optString("screenEnd", r.screenStart);
        r.source = json.optString("source");
        r.result = json.optString("result");
        r.points = json.optInt("points");
        r.pointsWithIbi = json.optInt("pointsWithIbi");
        r.total = json.optInt("total");
        r.kept = json.optInt("kept");
        r.pairs = json.optInt("pairs");
        r.rmssd = json.optDouble("rmssd", 0);
        r.sdnn = json.optDouble("sdnn", 0);
        r.meanHr = json.optDouble("meanHr", 0);
        r.stressScore = json.optInt("stressScore", -1);
        r.stressLevel = json.optString("stressLevel");
        r.baselineRmssd = json.optDouble("baselineRmssd", 0);
        r.baselineCount = json.optInt("baselineCount");
        return r;
    }

    JSONObject toJson() {
        try {
            JSONObject json = new JSONObject().put("id", id).put("start", start).put("end", end)
                    .put("trigger", trigger).put("screenStart", screenStart).put("screenEnd", screenEnd)
                    .put("source", source).put("result", result).put("points", points)
                    .put("pointsWithIbi", pointsWithIbi).put("total", total).put("kept", kept).put("pairs", pairs)
                    .put("stressScore", stressScore).put("stressLevel", stressLevel).put("baselineCount", baselineCount);
            if (rmssd > 0) json.put("rmssd", rmssd);
            if (sdnn > 0) json.put("sdnn", sdnn);
            if (meanHr > 0) json.put("meanHr", meanHr);
            if (baselineRmssd > 0) json.put("baselineRmssd", baselineRmssd);
            return json;
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
