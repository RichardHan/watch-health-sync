package dev.watchhealth.watch;

import com.google.android.gms.wearable.MessageEvent;
import com.google.android.gms.wearable.WearableListenerService;

/** The phone app's "measure now" button. */
public final class PhoneListener extends WearableListenerService {
    static final String MEASURE = "/hrv/measure";

    @Override public void onMessageReceived(MessageEvent event) {
        if (MEASURE.equals(event.getPath())) Schedule.now(this, "phone");
    }
}
