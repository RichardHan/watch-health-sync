package dev.watchhealth.watch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class AlarmReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        String trigger = intent.getStringExtra(MeasureService.TRIGGER);
        MeasureService.start(context, trigger == null ? "auto" : trigger);
    }
}
