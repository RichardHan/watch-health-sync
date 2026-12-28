package dev.watchhealth.sync;

import java.util.ArrayList;
import java.util.List;

/**
 * Shows whether the periodic real sync (every 15 minutes to 6 hours, see {@link SyncInterval}) actually runs. Android and One UI can defer periodic
 * work to once a day for apps in the rare or restricted standby bucket, and the sheet only
 * changes when a value changes, so the sheet alone cannot tell an idle worker from no new data.
 */
final class BackgroundCheck {
    static final long DAY_MS = 24 * 60 * 60_000L;
    private static final int MAX = 200;

    private BackgroundCheck() {}

    /** Comma list of epoch millis, keeps the last 24 hours plus {@code now}. */
    static String add(String log, long now) {
        List<Long> kept = recent(log, now);
        kept.add(now);
        while (kept.size() > MAX) kept.remove(0);
        StringBuilder out = new StringBuilder();
        for (long time : kept) {
            if (out.length() > 0) out.append(',');
            out.append(time);
        }
        return out.toString();
    }

    static int count(String log, long now) { return recent(log, now).size(); }

    private static List<Long> recent(String log, long now) {
        List<Long> kept = new ArrayList<>();
        if (log == null || log.isEmpty()) return kept;
        for (String part : log.split(",")) {
            try {
                long time = Long.parseLong(part.trim());
                if (time <= now && now - time < DAY_MS) kept.add(time);
            } catch (NumberFormatException ignored) {
                // A damaged entry is dropped, never fatal.
            }
        }
        return kept;
    }

    static String ago(long then, long now) {
        long minutes = Math.max(0, (now - then) / 60_000L);
        if (minutes < 1) return "剛剛";
        if (minutes < 60) return minutes + " 分鐘前";
        long hours = minutes / 60;
        long rest = minutes % 60;
        return rest == 0 ? hours + " 小時前" : hours + " 小時 " + rest + " 分鐘前";
    }

    /** One line for the app: when the scheduled check last ran and how often in 24 hours. */
    static String summary(String log, long last, long now, int minutes) {
        String every = "每 " + SyncInterval.label(minutes);
        if (last <= 0) return every + "背景排程：還沒跑過";
        return every + "背景排程：最近一次 " + ago(last, now) + "，過去 24 小時跑了 "
                + count(log, now) + " 次（" + every + "一次約 " + SyncInterval.perDay(minutes) + " 次）";
    }

    /** Android standby bucket values from UsageStatsManager, in plain words. */
    static String bucket(int value) {
        switch (value) {
            case 5: return "不受限制";
            case 10: return "使用中";
            case 20: return "常用";
            case 30: return "偶爾使用，排程可能延後幾小時";
            case 40: return "很少使用，排程可能一天只跑一次";
            case 45: return "受限，排程一天最多一次";
            default: return "未知（" + value + "）";
        }
    }
}
