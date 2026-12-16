package com.havalh6.viewer;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RoadClassifierTest {
    private final RoadClassifier c = new RoadClassifier();

    /** Drives {@code seconds} at {@code kmh} in 1 s steps; the class of the last one. */
    private boolean drive(double kmh, int seconds) {
        boolean road = false;
        for (int i = 0; i < seconds; i++) road = c.advance(kmh, 1000);
        return road;
    }

    @Test
    public void roadNeedsSustainedSpeedAndNoRecentStop() {
        assertFalse(drive(90, 59));
        assertTrue(drive(90, 1));
    }

    @Test
    public void aStoredTripReplaysLikeItWasDrivenAndAGapStartsOver() {
        long[] t = new long[150];
        double[] v = new double[150];
        for (int i = 0; i < t.length; i++) {
            t[i] = i * 1000L + (i >= 100 ? 600_000L : 0);
            v[i] = 90;
        }
        boolean[] road = RoadClassifier.replay(t, v);
        assertFalse(road[59]);
        assertTrue(road[60]);
        assertFalse("after the gap", road[100]);
        assertFalse(road[149]);
    }

    @Test
    public void aFastAvenueIsNotARoad() {
        assertFalse(drive(65, 600));
    }

    @Test
    public void aShortBurstIsNotARoad() {
        drive(40, 120);
        assertFalse(drive(90, 29));
        drive(60, 1);
        assertFalse("the hold starts over", drive(90, 29));
    }

    @Test
    public void aSlowTruckDoesNotLeaveTheRoad() {
        drive(100, 90);
        assertTrue(drive(60, 300));
        assertTrue(drive(50, 19));
        assertTrue("recovered before the hold ran out", drive(90, 1));
    }

    @Test
    public void aSustainedSlowdownLeavesTheRoad() {
        drive(100, 90);
        assertFalse(drive(50, 20));
    }

    @Test
    public void aStopLeavesTheRoadAtOnce() {
        drive(100, 90);
        assertFalse(drive(0, 1));
        assertFalse(drive(100, 59));
        assertTrue(drive(100, 1));
    }
}
