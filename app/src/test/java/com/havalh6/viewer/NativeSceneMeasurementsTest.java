package com.havalh6.viewer;

import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class NativeSceneMeasurementsTest {
    private static final long MS = 1_000_000L;

    @Test public void reportsSuccessfulFramesAndExcludesTheGapBeforeFirstFrame() throws Exception {
        NativeSceneMeasurements measurements = new NativeSceneMeasurements();
        measurements.deferFrame();
        measurements.begin(100L * MS);
        measurements.recordFrame(99L * MS, 2 * MS);
        measurements.recordFrame(140L * MS, 2 * MS);
        measurements.skipFrame();
        measurements.deferFrame();
        measurements.deferFrame();
        measurements.recordFrame(160L * MS, 4 * MS);
        measurements.recordFrame(200L * MS, 6 * MS);
        JSONObject stats = measurements.end(250L * MS);

        assertEquals(3, stats.getInt("frames"));
        assertEquals(1, stats.getInt("skippedFrames"));
        assertEquals(2, stats.getInt("deferredFrames"));
        assertEquals(1, stats.getInt("deferredBefore"));
        assertEquals(20, stats.getDouble("fps"), 0.0001);
        JSONObject interval = stats.getJSONObject("intervalMs");
        assertEquals(2, interval.getInt("samples"));
        assertEquals(30, interval.getDouble("p50"), 0.0001);
        assertEquals(40, interval.getDouble("max"), 0.0001);
        assertEquals(4, stats.getJSONObject("submitMs").getDouble("p50"), 0.0001);
        assertEquals(0, measurements.end(260L * MS).length());
        measurements.begin(260 * MS);
        JSONObject next = measurements.end(270 * MS);
        assertEquals(0, next.getInt("deferredFrames"));
        assertEquals(3, next.getInt("deferredBefore"));
    }

    @Test public void longRunsRetainFrameCountAndBoundTheSampleBuffer() throws Exception {
        NativeSceneMeasurements measurements = new NativeSceneMeasurements();
        measurements.begin(MS);
        for (int i = 0; i < 4096; i++) {
            measurements.recordFrame((i + 2) * 16 * MS, 2 * MS);
        }
        JSONObject stats = measurements.end(70_000L * MS);
        assertEquals(4096, stats.getInt("frames"));
        assertEquals(2048, stats.getJSONObject("submitMs").getInt("samples"));
        assertEquals(16, stats.getJSONObject("intervalMs").getDouble("p99"), 0.0001);
    }
}
