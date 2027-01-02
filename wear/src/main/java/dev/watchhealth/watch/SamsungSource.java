package dev.watchhealth.watch;

import android.content.Context;

import com.samsung.android.service.health.tracking.ConnectionListener;
import com.samsung.android.service.health.tracking.HealthTracker;
import com.samsung.android.service.health.tracking.HealthTrackerException;
import com.samsung.android.service.health.tracking.HealthTrackingService;
import com.samsung.android.service.health.tracking.data.DataPoint;
import com.samsung.android.service.health.tracking.data.HealthTrackerType;
import com.samsung.android.service.health.tracking.data.ValueKey;

import java.util.List;
import java.util.Locale;

/** Samsung Health Sensor SDK, HEART_RATE_CONTINUOUS tracker (heart rate plus inter-beat intervals). */
final class SamsungSource implements IbiSource {
    private final Context context;
    private HealthTrackingService service;
    private HealthTracker tracker;
    private volatile Runnable flushed;

    SamsungSource(Context context) { this.context = context.getApplicationContext(); }

    /** True when this build includes Samsung's SDK (wear/libs/samsung-health-sensor-api.aar). */
    static boolean included() {
        if (!BuildConfig.SAMSUNG_SDK) return false;
        try {
            Class.forName("com.samsung.android.service.health.tracking.HealthTrackingService");
            return true;
        } catch (Throwable missing) {
            return false;
        }
    }

    @Override public String name() { return "samsung_sdk"; }

    @Override public void start(Sink sink) {
        try {
            service = new HealthTrackingService(new ConnectionListener() {
                @Override public void onConnectionSuccess() { track(sink); }
                @Override public void onConnectionEnded() { }
                @Override public void onConnectionFailed(HealthTrackerException error) {
                    int code;
                    try { code = error.getErrorCode(); } catch (RuntimeException unknown) { code = 0; }
                    sink.failed("connect_failed_" + code);
                }
            }, context);
            service.connectService();
        } catch (RuntimeException error) {
            sink.failed("connect_failed");
        }
    }

    private void track(Sink sink) {
        try {
            List<HealthTrackerType> types = service.getTrackingCapability().getSupportHealthTrackerTypes();
            if (types == null || !types.contains(HealthTrackerType.HEART_RATE_CONTINUOUS)) {
                sink.failed("no_hr_tracker");
                return;
            }
            tracker = service.getHealthTracker(HealthTrackerType.HEART_RATE_CONTINUOUS);
            tracker.setEventListener(new HealthTracker.TrackerEventListener() {
                @Override public void onDataReceived(List<DataPoint> points) {
                    for (DataPoint point : points) {
                        Integer status = point.getValue(ValueKey.HeartRateSet.HEART_RATE_STATUS);
                        sink.beats(point.getTimestamp(), point.getValue(ValueKey.HeartRateSet.IBI_LIST),
                                point.getValue(ValueKey.HeartRateSet.IBI_STATUS_LIST), status == null ? 0 : status);
                    }
                }

                @Override public void onFlushCompleted() {
                    Runnable done = flushed;
                    flushed = null;
                    if (done != null) done.run();
                }

                @Override public void onError(HealthTracker.TrackerError error) {
                    sink.failed("tracker_" + error.name().toLowerCase(Locale.ROOT));
                }
            });
        } catch (RuntimeException error) {
            sink.failed("tracker_start_failed");
        }
    }

    @Override public void flush(Runnable done) {
        if (tracker == null) { done.run(); return; }
        flushed = done;
        try {
            tracker.flush();
        } catch (RuntimeException error) {
            flushed = null;
            done.run();
        }
    }

    @Override public void stop() {
        try { if (tracker != null) tracker.unsetEventListener(); } catch (RuntimeException ignored) { }
        try { if (service != null) service.disconnectService(); } catch (RuntimeException ignored) { }
        tracker = null;
        service = null;
    }
}
