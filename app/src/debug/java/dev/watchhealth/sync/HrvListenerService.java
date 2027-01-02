package dev.watchhealth.sync;

import com.google.android.gms.wearable.DataEvent;
import com.google.android.gms.wearable.DataEventBuffer;
import com.google.android.gms.wearable.DataItem;
import com.google.android.gms.wearable.WearableListenerService;

/** A reading arrived from the watch app: store it, then remove it from the Data Layer. */
public final class HrvListenerService extends WearableListenerService {
    @Override public void onDataChanged(DataEventBuffer events) {
        for (DataEvent event : events) {
            if (event.getType() != DataEvent.TYPE_CHANGED) continue;
            DataItem item = event.getDataItem();
            if (item.getUri().getPath() == null || !item.getUri().getPath().startsWith(WatchLinkImpl.PATH)) continue;
            WatchLinkImpl.store(this, item.freeze());
        }
    }
}
