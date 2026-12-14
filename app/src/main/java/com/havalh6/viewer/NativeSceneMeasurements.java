package com.havalh6.viewer;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;

final class NativeSceneMeasurements {
    private static final int CAPACITY = 2048;
    private static final double NANOS_PER_MS = 1_000_000.0;
    private final long[] intervals = new long[CAPACITY];
    private final long[] submits = new long[CAPACITY];
    private volatile boolean recording;
    private long started;
    private long previousFrame;
    private int frameCount;
    private int intervalCount;
    private int skipped;
    private int deferred;
    private int totalDeferrals;

    synchronized void begin(long now) {
        started = now;
        previousFrame = 0;
        frameCount = 0;
        intervalCount = 0;
        skipped = 0;
        deferred = 0;
        recording = true;
    }

    void recordFrame(long timestamp, long submit) {
        if (!recording) return;
        synchronized (this) {
            if (!recording || timestamp < started) return;
            submits[frameCount % CAPACITY] = submit;
            frameCount++;
            if (previousFrame != 0 && timestamp > previousFrame) {
                intervals[intervalCount % CAPACITY] = timestamp - previousFrame;
                intervalCount++;
            }
            previousFrame = timestamp;
        }
    }

    void skipFrame() {
        if (!recording) return;
        synchronized (this) {
            if (recording) skipped++;
        }
    }

    synchronized void deferFrame() {
        totalDeferrals++;
        if (recording) deferred++;
    }

    JSONObject end(long now) {
        long[] intervalCopy;
        long[] submitCopy;
        long elapsed;
        int frames;
        int missed;
        int waits;
        int before;
        synchronized (this) {
            if (!recording) return new JSONObject();
            recording = false;
            elapsed = Math.max(0, now - started);
            frames = frameCount;
            missed = skipped;
            waits = deferred;
            before = totalDeferrals - deferred;
            intervalCopy = Arrays.copyOf(intervals, Math.min(CAPACITY, intervalCount));
            submitCopy = Arrays.copyOf(submits, Math.min(CAPACITY, frameCount));
        }
        JSONObject result = new JSONObject();
        try {
            result.put("frames", frames);
            result.put("skippedFrames", missed);
            result.put("deferredFrames", waits);
            result.put("deferredBefore", before);
            result.put("elapsedMs", elapsed / NANOS_PER_MS);
            result.put("fps", elapsed == 0 ? 0 : 1e9 * frames / elapsed);
            result.put("intervalMs", distribution(intervalCopy));
            result.put("submitMs", distribution(submitCopy));
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
        return result;
    }

    private static JSONObject distribution(long[] nanos) throws JSONException {
        JSONObject result = new JSONObject().put("samples", nanos.length);
        if (nanos.length == 0) return result;
        Arrays.sort(nanos);
        double sum = 0;
        for (long value : nanos) sum += value;
        return result.put("min", nanos[0] / NANOS_PER_MS)
                .put("p50", percentile(nanos, 0.50))
                .put("p90", percentile(nanos, 0.90))
                .put("p99", percentile(nanos, 0.99))
                .put("max", nanos[nanos.length - 1] / NANOS_PER_MS)
                .put("mean", sum / nanos.length / NANOS_PER_MS);
    }

    private static double percentile(long[] sorted, double ratio) {
        double position = ratio * (sorted.length - 1);
        int from = (int) position;
        int to = Math.min(from + 1, sorted.length - 1);
        long difference = sorted[to] - sorted[from];
        return (sorted[from] + (position - from) * difference) / NANOS_PER_MS;
    }
}
