package dev.watchhealth.sync;

import android.content.Context;
import android.content.res.Resources;

/**
 * Looks up the words shown to the person, in the phone's language. Code that builds sentences
 * takes a Text instead of a Context, so unit tests can check which string and values it used.
 */
interface Text {
    String get(int id, Object... args);

    String plural(int id, int count, Object... args);

    static Text of(Context context) {
        Resources resources = context.getResources();
        return new Text() {
            @Override public String get(int id, Object... args) {
                return args.length == 0 ? resources.getString(id) : resources.getString(id, args);
            }

            @Override public String plural(int id, int count, Object... args) {
                return resources.getQuantityString(id, count, args);
            }
        };
    }
}
