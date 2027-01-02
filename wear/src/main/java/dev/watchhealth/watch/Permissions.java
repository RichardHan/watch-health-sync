package dev.watchhealth.watch;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

import java.util.ArrayList;
import java.util.List;

/** Runtime permissions the readings need (the app targets Android 15, so heart rate is BODY_SENSORS). */
final class Permissions {
    static String[] foreground() {
        List<String> names = new ArrayList<>();
        names.add(Manifest.permission.BODY_SENSORS);
        names.add(Manifest.permission.ACTIVITY_RECOGNITION);
        if (Build.VERSION.SDK_INT >= 33) names.add(Manifest.permission.POST_NOTIFICATIONS);
        return names.toArray(new String[0]);
    }

    /** Reading with the screen off; null below Android 13, where the foreground service covers it. */
    static String background() {
        return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.BODY_SENSORS_BACKGROUND : null;
    }

    static boolean heartRate(Context context) { return granted(context, Manifest.permission.BODY_SENSORS); }

    static boolean backgroundGranted(Context context) {
        String name = background();
        return name == null || granted(context, name);
    }

    static String[] missing(Context context, String[] names) {
        List<String> out = new ArrayList<>();
        for (String name : names) if (!granted(context, name)) out.add(name);
        return out.toArray(new String[0]);
    }

    static boolean granted(Context context, String name) {
        return context.checkSelfPermission(name) == PackageManager.PERMISSION_GRANTED;
    }

    private Permissions() {}
}
