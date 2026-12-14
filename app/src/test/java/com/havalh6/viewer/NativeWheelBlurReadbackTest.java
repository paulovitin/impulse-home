package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.*;

public class NativeWheelBlurReadbackTest {
    private final NativeWheelBlurReadback capture = new NativeWheelBlurReadback();

    private int start() {
        capture.invalidate();
        assertTrue(capture.ready());
        int id = capture.begin();
        assertTrue(capture.busy());
        assertFalse(capture.ready());
        return id;
    }

    @Test public void queuedFilterIsNotAnOutstandingGpuRead() {
        int id = start();
        assertTrue(capture.startFilter(id));
        assertFalse(capture.timeout());
        assertFalse(capture.startFilter(id));
        assertTrue(capture.busy());
        assertTrue(capture.finish(id));
        assertFalse(capture.finish(id));
        assertFalse(capture.busy());
        assertFalse(capture.ready());
    }

    @Test public void timeoutRearmsExactlyOnceAndLateFirstPairCannotCancelSecondRead() {
        int first = start();
        assertTrue(capture.timeout());
        assertTrue(capture.ready());
        int second = capture.begin();
        assertFalse(capture.waitingFor(first));
        assertFalse(capture.startFilter(first));
        assertTrue(capture.waitingFor(second));
        assertFalse(capture.timeout());
        assertFalse(capture.busy());
        assertFalse(capture.ready());
        assertFalse(capture.timeout());
        assertTrue(capture.startFilter(second));
        assertTrue(capture.finish(second));
        assertFalse(capture.ready());
    }

    @Test public void lateFirstPairCanAvoidTheRetryUntilTheNextCaptureStarts() {
        int id = start();
        assertTrue(capture.timeout());
        assertTrue(capture.startFilter(id));
        assertFalse(capture.ready());
        assertTrue(capture.finish(id));
        assertFalse(capture.ready());
    }

    @Test public void newRimGetsItsOwnRetryAndCannotInstallObsoleteResults() {
        int old = start();
        capture.invalidate();
        assertFalse(capture.ready());
        assertTrue(capture.timeout());
        assertFalse(capture.startFilter(old));
        assertTrue(capture.ready());
        int next = capture.begin();
        assertTrue(capture.timeout());
        assertTrue(capture.startFilter(next));
        capture.invalidate();
        assertFalse(capture.ready());
        assertFalse(capture.finish(next));
        assertTrue(capture.ready());
    }

    @Test public void failedCaptureOrShutdownStopsAllWorkUntilNextInvalidation() {
        int id = start();
        capture.cancel();
        assertFalse(capture.startFilter(id));
        assertFalse(capture.timeout());
        assertFalse(capture.ready());
        int next = start();
        assertTrue(capture.startFilter(next));
        capture.cancel();
        assertFalse(capture.finish(next));
        assertFalse(capture.ready());
    }
}
