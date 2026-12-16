package com.havalh6.viewer;

import android.content.Context;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.location.Location;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * The car's telemetry beside each camera clip: {@code cam-X.mp4} gets {@code cam-X.tlm}, a
 * {@link TelemetryEncoder} delta log of speed, power, energy, 12 V, lights, doors and windows,
 * ADAS, warning lamps, navigation, GPS and (when the head unit has one) the accelerometer. Enough
 * to plot a drive against its pictures, or to pose the 3D car as it was.
 *
 * <p>Written while the clip is: {@code cam-X.tlm.part} until CameraRecorder closes the segment,
 * then renamed next to the MP4. The sidecar moves, is starred, deleted and pruned with its clip
 * (CameraRecorder.sidecar). Everything runs on one thread here; callers only post to it.
 */
final class ClipTelemetry {
    private static final String TAG = "H6ClipTlm";
    private static final long FLUSH_MS = 2_000;
    private static final long DUE_MS = 250;

    private static ClipTelemetry instance;

    private final Context app;
    private final Handler h;
    private final TelemetryEncoder enc = new TelemetryEncoder();
    private final StringBuilder buf = new StringBuilder(4096);
    private File part;
    private Writer writer;
    private boolean imuOn;

    static synchronized ClipTelemetry get(Context c) {
        if (instance == null) instance = new ClipTelemetry(c.getApplicationContext());
        return instance;
    }

    /** The one instance if it exists yet; signal hooks must not create it from a receiver. */
    static ClipTelemetry peek() {
        return instance;
    }

    private ClipTelemetry(Context app) {
        this.app = app;
        HandlerThread t = new HandlerThread("h6-tlm", Process.THREAD_PRIORITY_BACKGROUND);
        t.start();
        h = new Handler(t.getLooper());
    }

    /** Any thread. A car signal; cheap when the key is not logged. */
    void signal(final String key, final String value) {
        if (TelemetryEncoder.specOf(key) == null || value == null) return;
        final long t = SystemClock.elapsedRealtime();
        h.post(() -> enc.offer(key, value, t));
    }

    /** Any thread. A GPS fix. */
    void fix(Location loc) {
        if (loc == null) return;
        final long t = SystemClock.elapsedRealtime();
        final String lat = String.format(Locale.US, "%.6f", loc.getLatitude());
        final String lon = String.format(Locale.US, "%.6f", loc.getLongitude());
        final String alt = loc.hasAltitude() ? String.valueOf(Math.round(loc.getAltitude())) : null;
        final String hdg = loc.hasBearing() ? String.valueOf(Math.round(loc.getBearing())) : null;
        h.post(() -> {
            enc.offer("gps.lat", lat, t);
            enc.offer("gps.lon", lon, t);
            if (alt != null) enc.offer("gps.alt", alt, t);
            if (hdg != null) enc.offer("gps.bearing", hdg, t);
        });
    }

    /** CameraRecorder, when a segment opens. {@code part} is where this clip's log is written. */
    void open(final File part, final String clipName, final long epochMs) {
        final long t = SystemClock.elapsedRealtime();
        h.post(() -> {
            closeNow(null);
            try {
                writer = new OutputStreamWriter(new FileOutputStream(part, false), StandardCharsets.UTF_8);
            } catch (IOException e) {
                Log.w(TAG, "no telemetry for " + clipName + ": " + e.getMessage());
                writer = null;
                return;
            }
            this.part = part;
            buf.setLength(0);
            enc.open(t, epochMs, clipName, buf);
            setImu(true);
            h.removeCallbacks(due);
            h.postDelayed(due, DUE_MS);
            h.removeCallbacks(flush);
            h.postDelayed(flush, FLUSH_MS);
        });
    }

    /**
     * CameraRecorder, when the segment closes. {@code dest}: where the finished log goes (beside
     * the MP4, in whichever folder it ended up); null when the clip was thrown away.
     */
    void close(final File dest) {
        h.post(() -> closeNow(dest));
    }

    private void closeNow(File dest) {
        h.removeCallbacks(due);
        h.removeCallbacks(flush);
        if (writer == null) {
            enc.close();
            return;
        }
        enc.flushDue(SystemClock.elapsedRealtime());
        write();
        try {
            writer.close();
        } catch (IOException ignored) {}
        writer = null;
        enc.close();
        File f = part;
        part = null;
        if (dest == null) {
            if (f != null) f.delete();
        } else if (f != null && !f.renameTo(dest)) {
            Log.w(TAG, "could not place " + dest.getName());
            f.delete();
        }
        setImu(false);
    }

    private final Runnable due = new Runnable() {
        @Override
        public void run() {
            enc.flushDue(SystemClock.elapsedRealtime());
            if (enc.isOpen()) h.postDelayed(this, DUE_MS);
        }
    };

    private final Runnable flush = new Runnable() {
        @Override
        public void run() {
            write();
            if (enc.isOpen()) h.postDelayed(this, FLUSH_MS);
        }
    };

    private void write() {
        if (writer == null || buf.length() == 0) return;
        try {
            writer.write(buf.toString());
            writer.flush();
        } catch (IOException e) {
            Log.w(TAG, "write failed: " + e.getMessage());
        }
        buf.setLength(0);
    }

    // ── accelerometer, only while a clip is open ───────────────────────────

    private final SensorEventListener imu = new SensorEventListener() {
        @Override
        public void onSensorChanged(SensorEvent e) {
            long t = SystemClock.elapsedRealtime();
            enc.offer("imu.ax", String.format(Locale.US, "%.2f", e.values[0]), t);
            enc.offer("imu.ay", String.format(Locale.US, "%.2f", e.values[1]), t);
            enc.offer("imu.az", String.format(Locale.US, "%.2f", e.values[2]), t);
        }

        @Override
        public void onAccuracyChanged(Sensor sensor, int accuracy) {}
    };

    private void setImu(boolean on) {
        if (on == imuOn) return;
        SensorManager sm = (SensorManager) app.getSystemService(Context.SENSOR_SERVICE);
        if (sm == null) return;
        if (on) {
            Sensor s = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            if (s == null) return; // most head units have none: nothing is logged
            imuOn = sm.registerListener(imu, s, SensorManager.SENSOR_DELAY_UI, h);
        } else {
            sm.unregisterListener(imu);
            imuOn = false;
        }
    }
}
