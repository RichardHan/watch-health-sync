package dev.watchhealth.sync;

import android.content.Context;
import android.net.Uri;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.CapabilityClient;
import com.google.android.gms.wearable.DataClient;
import com.google.android.gms.wearable.DataItem;
import com.google.android.gms.wearable.DataItemBuffer;
import com.google.android.gms.wearable.DataMapItem;
import com.google.android.gms.wearable.Node;
import com.google.android.gms.wearable.Wearable;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/** Preview builds: the phone side of the watch HRV experiment, over the Wearable Data Layer. */
final class WatchLinkImpl implements WatchLink {
    static final String PATH = "/hrv/r/";
    static final String MEASURE = "/hrv/measure";
    /** Declared by the watch app (wear/src/main/res/values/wear.xml). */
    static final String CAPABILITY = "watch_hrv";

    @Override public void measureNow(Context context, Done done) {
        Context app = context.getApplicationContext();
        new Thread(() -> done.done(measure(app))).start();
    }

    private static int measure(Context app) {
        List<Node> connected;
        try {
            connected = Tasks.await(Wearable.getNodeClient(app).getConnectedNodes(), 15, TimeUnit.SECONDS);
        } catch (Exception noWearOs) {
            return NO_WATCH; // Wear OS / Galaxy Wearable missing or not paired
        }
        if (connected.isEmpty()) return NO_WATCH;
        Set<Node> withApp;
        try {
            withApp = Tasks.await(Wearable.getCapabilityClient(app)
                    .getCapability(CAPABILITY, CapabilityClient.FILTER_REACHABLE), 15, TimeUnit.SECONDS).getNodes();
        } catch (Exception unknown) {
            return FAILED;
        }
        if (withApp.isEmpty()) return NO_APP;
        int sent = 0;
        for (Node node : withApp) {
            try {
                Tasks.await(Wearable.getMessageClient(app).sendMessage(node.getId(), MEASURE, new byte[0]),
                        15, TimeUnit.SECONDS);
                sent++;
            } catch (Exception notReached) {
                // Try the next watch.
            }
        }
        return sent > 0 ? SENT : FAILED;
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
