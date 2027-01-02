package dev.watchhealth.sync;

import android.content.Context;

/**
 * The phone side of the watch HRV experiment. Only preview (debug) builds include it, with the
 * Wearable Data Layer library; the Google Play build has none and never shows the watch screen.
 */
interface WatchLink {
    interface Done { void done(int watches); }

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
