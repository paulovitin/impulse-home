package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeHotspotTapTest {
    @Test public void holdDoesNotOpenMenuOrSuppressNextTap() {
        assertTrue(NativeHotspotTap.accepts(280, 0, 0, 1));
        assertFalse(NativeHotspotTap.accepts(281, 0, 0, 1));
        assertFalse(NativeHotspotTap.accepts(-1, 0, 0, 1));
        assertTrue(NativeHotspotTap.accepts(0, 0, 0, 1));
    }

    @Test public void releaseDistanceUsesBothAxesAndScreenDensity() {
        assertTrue(NativeHotspotTap.accepts(280, -12, 16, 2));
        assertFalse(NativeHotspotTap.accepts(90, -13, 16, 2));
        assertFalse(NativeHotspotTap.accepts(90, 11, 0, 1));
        assertTrue(NativeHotspotTap.accepts(90, 11, 0, 2));
    }

    @Test public void movingEngineButtonCannotStealOrRedirectATap() {
        assertFalse(NativeHotspotTap.acceptsRelease(false, true, 60, 0, 0, 1));
        assertFalse(NativeHotspotTap.acceptsRelease(true, false, 60, 0, 0, 1));
        assertFalse(NativeHotspotTap.acceptsRelease(false, true, 60, 64, 0, 1));
        assertTrue(NativeHotspotTap.acceptsRelease(false, false, 60, 0, 0, 1));
        assertTrue(NativeHotspotTap.acceptsRelease(true, true, 60, 0, 0, 1));
    }

    @Test public void engineClickKeepsItsOwnHoldTimingButRejectsReleaseOnlyDrags() {
        assertTrue(NativeHotspotTap.acceptsRelease(true, true, 600, 0, 0, 1));
        assertFalse(NativeHotspotTap.acceptsRelease(false, false, 600, 0, 0, 1));
        assertTrue(NativeHotspotTap.acceptsRelease(true, true, 90, 6, 8, 1));
        assertFalse(NativeHotspotTap.acceptsRelease(true, true, 90, 7, 8, 1));
        assertTrue(NativeHotspotTap.acceptsRelease(true, true, 90, 7, 8, 2));
    }

    @Test public void markerIncludesRadiusAndLaterMarkerWinsATie() {
        assertTrue(NativeHotspotTap.matches(42, 42, false, 30));
        assertFalse(NativeHotspotTap.matches(42.01, 42, false, 30));
        assertTrue(NativeHotspotTap.matches(16, 16, false, 30));
        assertFalse(NativeHotspotTap.matches(17, 16, false, 30));
        assertFalse(NativeHotspotTap.matches(31, 42, true, 30));
        assertTrue(NativeHotspotTap.matches(30, 42, true, 30));
        assertFalse(NativeHotspotTap.matches(16, 16, true, 30));
    }
}
