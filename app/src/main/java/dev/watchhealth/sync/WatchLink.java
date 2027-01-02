package dev.watchhealth.sync;

import android.content.Context;

/**
 * The phone side of the watch HRV experiment. Only preview (debug) builds include it, with the
 * Wearable Data Layer library; the Google Play build has none and never shows the watch screen.
 */
interface WatchLink {
    int SENT = 0;
    int NO_WATCH = 1;
    int NO_APP = 2;
    int FAILED = 3;

    /** One of SENT, NO_WATCH (none connected), NO_APP (watch without the watch app) or FAILED. */
    interface Done { void done(int result); }

    /** Asks every connected watch running the watch app to take a reading now. */
    void measureNow(Context context, Done done);

    /** Stores readings still waiting on the Data Layer (for example sent while this app was closed). */
    void pull(Context context, Runnable done);

    /** The preview build's link, or null in the Google Play build. */
    static WatchLink get() {
        try {
            return (WatchLink) Class.forName("dev.watchhealth.sync.WatchLinkImpl").getDeclaredConstructor().newInstance();
        } catch (ReflectiveOperationException | ClassCastException absent) {
            return null;
        }
    }
}
