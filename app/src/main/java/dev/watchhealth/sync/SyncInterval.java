package dev.watchhealth.sync;

/** How often the background real sync runs. The person picks one in the app; one hour by default. */
final class SyncInterval {
    /** Choices in minutes. 15 is the shortest interval Android's WorkManager allows. */
    static final int[] MINUTES = {15, 30, 60, 180, 360};
    static final int DEFAULT = 60;

    private SyncInterval() {}

    /** A saved value that is not one of the choices (or missing) falls back to the default. */
    static int sanitize(int minutes) {
        for (int choice : MINUTES) if (choice == minutes) return minutes;
        return DEFAULT;
    }

    /** "15 分鐘", "1 小時", "6 小時". */
    static String label(int minutes) {
        return minutes < 60 ? minutes + " 分鐘" : (minutes / 60) + " 小時";
    }

    /** How many runs a day the schedule aims for, ignoring Android's deferrals. */
    static int perDay(int minutes) { return 24 * 60 / Math.max(1, minutes); }

    static int indexOf(int minutes) {
        for (int i = 0; i < MINUTES.length; i++) if (MINUTES[i] == minutes) return i;
        return indexOf(DEFAULT);
    }
}
