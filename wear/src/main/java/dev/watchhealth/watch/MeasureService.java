package dev.watchhealth.watch;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import com.google.android.gms.tasks.Tasks;
import com.google.android.gms.wearable.PutDataMapRequest;
import com.google.android.gms.wearable.PutDataRequest;
import com.google.android.gms.wearable.Wearable;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import dev.watchhealth.hrv.BeatCollector;
import dev.watchhealth.hrv.HrvMath;

/**
 * One reading: about 90 seconds of inter-beat intervals in a short foreground service, then HRV
 * and a Data Layer item for the phone. Failed readings are sent too, with the reason and whether
 * the screen was on, because finding out what works with the screen off is the point of the test.
 */
public final class MeasureService extends Service {
    static final String TRIGGER = "trigger";
    static final long DURATION_MS = 90_000;
    static final String DATA_PATH = "/hrv/r/";
    private static final long FLUSH_WAIT_MS = 5_000;
    private static final int NOTIFICATION = 1;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private PowerManager.WakeLock wake;
    private IbiSource source;
    private BeatCollector beats;
    private String trigger;
    private long started;
    private boolean screenAtStart;
    private volatile String failure;
    private boolean running;
    private boolean finished;

    /** From an alarm, the phone or the watch screen. A blocked start is recorded as a failed reading. */
    static void start(Context context, String trigger) {
        try {
            context.startForegroundService(new Intent(context, MeasureService.class).putExtra(TRIGGER, trigger));
        } catch (RuntimeException blocked) {
            long now = System.currentTimeMillis();
            JSONObject reading = reading(context, trigger, now, now, screenOn(context), screenOn(context),
                    "none", "start_blocked", null);
            WatchStore.add(context, reading);
            Context app = context.getApplicationContext();
            new Thread(() -> send(app, reading)).start();
            Schedule.next(context);
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (running) return START_NOT_STICKY;
        running = true;
        trigger = intent == null || intent.getStringExtra(TRIGGER) == null ? "auto" : intent.getStringExtra(TRIGGER);
        started = System.currentTimeMillis();
        screenAtStart = screenOn(this);
        try {
            foreground();
        } catch (RuntimeException blocked) {
            failure = "start_blocked";
            finish();
            return START_NOT_STICKY;
        }
        wake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "watchhrv:reading");
        wake.acquire(DURATION_MS + 60_000);
        WatchStore.setMeasuring(this, true);

        beats = new BeatCollector();
        if (!Permissions.heartRate(this)) {
            failure = "no_permission";
            finish();
            return START_NOT_STICKY;
        }
        if (SamsungSource.included()) source = new SamsungSource(this);
        else if (HeartBeatSource.present(this)) source = new HeartBeatSource(this);
        if (source == null) {
            failure = "no_sensor";
            finish();
            return START_NOT_STICKY;
        }
        source.start(new IbiSource.Sink() {
            @Override public void beats(long timeMs, List<Integer> intervals, List<Integer> flags, int heartRateStatus) {
                beats.add(timeMs, intervals, flags, heartRateStatus);
            }

            @Override public void failed(String code) {
                if (failure == null) failure = code;
                main.post(MeasureService.this::finish);
            }
        });
        main.postDelayed(this::end, DURATION_MS);
        return START_NOT_STICKY;
    }

    /** Asks the sensor for batched data (held back while the screen is off) before computing. */
    private void end() {
        if (finished) return;
        main.postDelayed(this::finish, FLUSH_WAIT_MS);
        source.flush(() -> main.post(this::finish));
    }

    private void finish() {
        if (finished) return;
        finished = true;
        main.removeCallbacksAndMessages(null);
        if (source != null) source.stop();
        long ended = System.currentTimeMillis();
        JSONObject reading = reading(this, trigger, started, ended, screenAtStart, screenOn(this),
                source == null ? "none" : source.name(), failure, beats);
        WatchStore.add(this, reading);
        worker.execute(() -> {
            send(this, reading);
            main.post(() -> {
                WatchStore.setMeasuring(this, false);
                Schedule.next(this);
                if (wake != null && wake.isHeld()) wake.release();
                stopForeground(STOP_FOREGROUND_REMOVE);
                stopSelf();
            });
        });
    }

    /** Builds the reading the phone stores; field names match the phone's HrvReading. */
    static JSONObject reading(Context context, String trigger, long start, long end, boolean screenStart,
                              boolean screenEnd, String sourceName, String failure, BeatCollector beats) {
        JSONObject json = new JSONObject();
        try {
            json.put("id", start).put("start", start).put("end", end).put("trigger", trigger)
                    .put("screenStart", screenStart ? "on" : "off").put("screenEnd", screenEnd ? "on" : "off")
                    .put("source", sourceName).put("watchApi", Build.VERSION.SDK_INT)
                    .put("samsungSdk", SamsungSource.included());
            String result = failure;
            if (beats != null) {
                HrvMath.Result hrv = HrvMath.compute(beats.intervals(), beats.flags());
                json.put("points", beats.points()).put("pointsWithIbi", beats.pointsWithIbi())
                        .put("total", hrv.total).put("kept", hrv.kept).put("pairs", hrv.pairs);
                if (hrv.kept > 0) json.put("sdnn", round(hrv.sdnn)).put("meanHr", round(hrv.meanHr));
                if (hrv.pairs > 0) json.put("rmssd", round(hrv.rmssd));
                if (hrv.usable()) result = "ok";
                else if (result == null) {
                    if (beats.points() == 0) result = "no_data";
                    else if (beats.mostlyDetached()) result = "not_worn";
                    else if (hrv.total == 0) result = "no_ibi";
                    else result = "too_few_beats";
                }
            }
            json.put("result", result == null ? "no_data" : result);
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        return json;
    }

    private static double round(double value) { return Math.round(value * 10) / 10.0; }

    /** One Data Layer item per reading. It waits on the watch until the phone is reachable; the phone deletes it once stored. */
    static void send(Context context, JSONObject reading) {
        try {
            PutDataMapRequest request = PutDataMapRequest.create(DATA_PATH + reading.getLong("id"));
            request.getDataMap().putString("json", reading.toString());
            PutDataRequest put = request.asPutDataRequest().setUrgent();
            Tasks.await(Wearable.getDataClient(context).putDataItem(put), 15, TimeUnit.SECONDS);
        } catch (Exception notSent) {
            // The item may still be queued locally; the phone also pulls waiting items when it opens.
        }
    }

    static boolean screenOn(Context context) { return context.getSystemService(PowerManager.class).isInteractive(); }

    private void foreground() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.createNotificationChannel(new NotificationChannel("reading",
                getString(R.string.notification_channel), NotificationManager.IMPORTANCE_LOW));
        Notification notification = new Notification.Builder(this, "reading")
                .setSmallIcon(R.drawable.ic_heart)
                .setContentTitle(getString(R.string.measuring))
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH);
        else startForeground(NOTIFICATION, notification);
    }

    @Override public void onDestroy() {
        worker.shutdown();
        if (wake != null && wake.isHeld()) wake.release();
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
