package dev.watchhealth.sync;

import android.content.Context;
import android.net.Uri;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.DataClient;
import com.google.android.gms.wearable.DataItem;
import com.google.android.gms.wearable.DataItemBuffer;
import com.google.android.gms.wearable.DataMapItem;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.Wearable;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Preview builds: the phone side of the watch HRV experiment, over the Wearable Data Layer. */
final class WatchLinkImpl implements WatchLink {
    static final String PATH = "/hrv/r/";
    static final String MEASURE = "/hrv/measure";

    @Override public void measureNow(Context context, Done done) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            int sent = 0;
            try {
                List<Node> nodes = Tasks.await(Wearable.getNodeClient(app).getConnectedNodes(), 15, TimeUnit.SECONDS);
                for (Node node : nodes) {
                    try {
                        Tasks.await(Wearable.getMessageClient(app).sendMessage(node.getId(), MEASURE, new byte[0]),
                                15, TimeUnit.SECONDS);
                        sent++;
                    } catch (Exception notReached) {
                        // Another watch or one without the watch app.
                    }
                }
            } catch (Exception noWatches) {
                // Wear OS app missing or no watch paired.
            }
            done.done(sent);
        }).start();
    }

    @Override public void pull(Context context, Runnable done) {
        Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                DataItemBuffer buffer = Tasks.await(Wearable.getDataClient(app)
                        .getDataItems(Uri.parse("wear://*" + PATH), DataClient.FILTER_PREFIX), 15, TimeUnit.SECONDS);
                List<DataItem> items = new ArrayList<>();
                for (DataItem item : buffer) items.add(item.freeze());
                buffer.release();
                for (DataItem item : items) store(app, item);
            } catch (Exception unavailable) {
                // No Data Layer on this phone or no watch: nothing to pull.
            }
            done.run();
        }).start();
    }

    /** Saves one reading, then deletes its Data Layer item so the watch stops keeping it. */
    static void store(Context context, DataItem item) {
        try {
            String json = DataMapItem.fromDataItem(item).getDataMap().getString("json");
            if (json != null) HrvStore.add(context, HrvReading.fromJson(new JSONObject(json)));
            Wearable.getDataClient(context).deleteDataItems(item.getUri());
        } catch (Exception unreadable) {
            // Keep the item; the next pull tries again.
        }
    }
}
