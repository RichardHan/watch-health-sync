package dev.watchhealth.watch;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener2;
import android.hardware.SensorManager;

import java.util.List;

/**
 * Android's generic heart-beat sensor (one event per beat). Used only when the build has no
 * Samsung SDK; many watches, Galaxy Watch included, may not offer it.
 */
final class HeartBeatSource implements IbiSource, SensorEventListener2 {
    private final SensorManager sensors;
    private Sink sink;
    private long lastBeatNs;
    private volatile Runnable flushed;

    HeartBeatSource(Context context) { sensors = context.getSystemService(SensorManager.class); }

    static boolean present(Context context) {
        SensorManager manager = context.getSystemService(SensorManager.class);
        return manager != null && manager.getDefaultSensor(Sensor.TYPE_HEART_BEAT) != null;
    }

    @Override public String name() { return "heart_beat_sensor"; }

    @Override public void start(Sink sink) {
        this.sink = sink;
        Sensor sensor = sensors.getDefaultSensor(Sensor.TYPE_HEART_BEAT);
        try {
            if (sensor == null || !sensors.registerListener(this, sensor, SensorManager.SENSOR_DELAY_FASTEST, 0))
                sink.failed("no_sensor");
        } catch (SecurityException denied) {
            sink.failed("no_permission");
        }
    }

    @Override public void onSensorChanged(SensorEvent event) {
        long now = event.timestamp;
        float confidence = event.values.length > 0 ? event.values[0] : 1f;
        if (lastBeatNs > 0) {
            int ibi = (int) Math.round((now - lastBeatNs) / 1e6);
            long wallMs = System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtimeNanos() - now) / 1_000_000L;
            sink.beats(wallMs, List.of(ibi), List.of(confidence >= 0.5f ? 0 : -1), 1);
        }
        lastBeatNs = now;
    }

    @Override public void onAccuracyChanged(Sensor sensor, int accuracy) { }

    @Override public void onFlushCompleted(Sensor sensor) {
        Runnable done = flushed;
        flushed = null;
        if (done != null) done.run();
    }

    @Override public void flush(Runnable done) {
        flushed = done;
        if (!sensors.flush(this)) {
            flushed = null;
            done.run();
        }
    }

    @Override public void stop() { sensors.unregisterListener(this); }
}
