package com.havalh6.viewer;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class MediaAudioVisualizerTest {
    @Test public void nonSuccessFromEnableReleasesTheHandleAndWaitsBeforeRetry() {
        FakeCapture failed = new FakeCapture(-3), healthy = new FakeCapture(0);
        List<String> events = new ArrayList<>();
        List<FakeCapture> attempts = new ArrayList<>();
        MediaAudioVisualizer probe = new MediaAudioVisualizer(() -> {
            FakeCapture next = attempts.isEmpty() ? failed : healthy;
            attempts.add(next);
            return next;
        }, events::add);

        probe.setWanted(true, 1000);
        assertEquals(1, failed.enabled);
        assertEquals(1, failed.released);
        assertFalse(probe.hasLiveAudio());
        assertTrue(events.get(0).contains("enable code=-3"));
        probe.setWanted(true, 1000 + MediaAudioVisualizer.RETRY_MS - 1);
        assertEquals(1, attempts.size());
        probe.setWanted(true, 1000 + MediaAudioVisualizer.RETRY_MS);
        assertEquals(2, attempts.size());
        assertEquals(1, healthy.enabled);
        probe.setWanted(true, 30_000);
        assertEquals(2, attempts.size());
        probe.setWanted(false, 30_001);
        probe.setWanted(false, 30_002);
        probe.release();
        assertEquals(1, healthy.released);
    }

    @Test public void partialConfigurationFailureReleasesAndAVisibilityCycleAllowsImmediateRecovery() {
        FakeCapture failed = new FakeCapture(0), healthy = new FakeCapture(0);
        failed.configurationFailed = true;
        MediaAudioVisualizer probe = new MediaAudioVisualizer(() -> failed.released == 0 ? failed : healthy, ignored -> {});

        probe.setWanted(true, 1000);
        assertEquals(0, failed.enabled);
        assertEquals(1, failed.released);
        probe.setWanted(false, 1200);
        probe.setWanted(true, 1500);
        assertEquals(1, healthy.enabled);
        probe.release();
        assertEquals(1, healthy.released);
    }

    @Test public void aFailureBeforeCreatingTheHandleAlsoBacksOff() {
        int[] opens = {0};
        MediaAudioVisualizer probe = new MediaAudioVisualizer(() -> {
            opens[0]++;
            throw new SecurityException("No capture resource");
        }, ignored -> {});
        probe.setWanted(true, 1000);
        probe.setWanted(true, 2000);
        assertEquals(1, opens[0]);
        probe.setWanted(true, 1000 + MediaAudioVisualizer.RETRY_MS);
        assertEquals(2, opens[0]);
    }

    private static final class FakeCapture implements MediaAudioVisualizer.Capture {
        final int result;
        boolean configurationFailed;
        int enabled, released;

        FakeCapture(int result) { this.result = result; }

        @Override public String configure() {
            if (configurationFailed) throw new IllegalStateException("Capture setup failed");
            return "ready";
        }

        @Override public int enable() { enabled++; return result; }
        @Override public void release() { released++; }
    }
}
