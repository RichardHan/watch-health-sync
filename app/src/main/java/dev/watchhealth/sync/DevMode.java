package dev.watchhealth.sync;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Developer mode shows the setup check card (data inventory, Google sign-in package and SHA-1, sample-data test).
 * It is off in every build; tapping the version line on the privacy screen {@link #TAPS} times turns it on or off.
 */
final class DevMode {
    static final int TAPS = 7;
    private static final String PREFS = "dev_mode";
    private static final String KEY = "on";

    private DevMode() {}

    static boolean on(Context context) {
        return prefs(context).getBoolean(KEY, false);
    }

    /** Flips developer mode and returns the new state. */
    static boolean toggle(Context context) {
        boolean next = !on(context);
        prefs(context).edit().putBoolean(KEY, next).apply();
        return next;
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
