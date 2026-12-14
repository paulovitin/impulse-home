package com.havalh6.viewer;

import org.junit.Test;

import java.util.Arrays;

import static com.havalh6.viewer.NativeDesktopEditorGesture.*;
import static org.junit.Assert.*;

public class FrameAndGesturePropertyTest {
    @Test public void aStaleVsyncCannotPrimeRecoveryAndARequestHasOneInclusiveLifetime() {
        for (long budget : new long[]{10, 17, 16_666_666}) {
            for (long bad : new long[]{-budget, 0, budget, 3 * budget, 3 * budget + 1}) {
                NativeFramePacing pacing = new NativeFramePacing(budget);
                long t = 0;
                for (int i = 0; i < 4; i++) pacing.sample(t += budget, 2 * budget, budget, 0);
                pacing.sample(t + bad, 2 * budget, budget, 0);
                assertEquals(bad > 0 && bad <= 3 * budget, pacing.take(t + bad));
            }
            for (long age : new long[]{-1, 0, 1, 4 * budget, 4 * budget + 1}) {
                NativeFramePacing pacing = new NativeFramePacing(budget);
                for (int i = 1; i <= 5; i++) pacing.sample(i * budget, 2 * budget, budget, 0);
                assertEquals(age >= 0 && age <= 4 * budget, pacing.take(5 * budget + age));
                assertFalse(pacing.take(6 * budget));
            }
            for (long total : new long[]{budget, budget + 1, 2 * budget}) {
                for (long swap : new long[]{budget / 2, budget / 2 + 1, total, total + 1}) {
                    NativeFramePacing pacing = new NativeFramePacing(budget);
                    for (int i = 1; i <= 5; i++) pacing.sample(i * budget, total, swap, 0);
                    assertEquals(total > budget && swap > budget / 2 && swap <= total, pacing.take(5 * budget));
                }
            }
        }
    }

    @Test public void ringWrapKeepsPoseRequestAndDesktopTogether() {
        NativeScenePresentedFrames ring = new NativeScenePresentedFrames();
        float[] pose = new float[NativeSceneCameraPose.FRAME_VALUES];
        float[] out = pose.clone();
        for (int stamp = 0; stamp < 160; stamp++) {
            Arrays.fill(pose, stamp + .5f);
            ring.record(stamp, stamp + 100, stamp, stamp % 5 != 1, stamp % 2 == 0, pose);
            Arrays.fill(pose, -1);
            for (int prev = Math.max(0, stamp - 50); prev <= stamp; prev++) {
                boolean present = prev > 0 && stamp - prev < 48 && prev % 5 != 1;
                assertEquals(present, ring.displays(prev, prev % 2 == 0));
                assertEquals(present, ring.completesDesktopFlight(prev, prev));
                assertEquals(present ? prev + 100 : -1, ring.copyPose(prev, out));
                if (present) for (float component : out) assertEquals(prev + .5f, component, 0);
            }
        }
        ring.reset();
        assertEquals(-1, ring.copyPose(159, out));
    }

    @Test public void cancellationWinsEvenAfterReversingAndSubThresholdReleasesNeverSelectANeighbour() {
        for (int slop = 1; slop <= 16; slop++) {
            for (int distance = -2 * slop; distance <= 2 * slop; distance++) {
                assertEquals(End.RESTORE, end(true, true, distance, slop));
                assertEquals(End.NONE, end(true, false, distance, slop));
                assertEquals(Math.abs(distance) >= slop ? End.SNAP : End.RESTORE,
                        end(false, true, distance, slop));
                assertEquals(Math.abs(distance) >= slop, startsDrag(30, 60 + distance, 30, 60, slop));
                assertEquals(30 + distance, dragTranslation(distance, 80, 50), 0);
            }
        }
    }

    @Test public void snapAndEdgeRulesAreBoundedAtEmptyAndNarrowLayouts() {
        assertEquals(-1, snapIndex(new int[0], 0, 0, 0, 0, 1, 1));
        assertEquals(-1, snapIndex(new int[0], 0, 0, 100, 100, 1, 1));
        for (int count = 1; count <= 12; count++) {
            int[] centers = new int[count];
            for (int i = 0; i < count; i++) centers[i] = i * 100;
            for (int i = 0; i < count; i++) {
                assertEquals(i, nearest(centers, centers[i] + 50, i));
                assertEquals(i, nearest(centers, centers[i] - 50, i));
                assertEquals(Math.max(0, i - 1), snapIndex(centers, centers[i], 0, -400, 50, 20, 500));
                assertEquals(Math.min(i + 1, count - 1), snapIndex(centers, centers[i], 0, 400, -50, 20, 500));
            }
            assertEquals(0, nearest(centers, 50, count));
            assertEquals(0, nearest(centers, 50, -1));
        }
        for (int width = 0; width < 90; width++) {
            int edge = Math.min(20, width / 3);
            assertEquals(0, scrollDirection(edge, width, 20));
            assertEquals(0, scrollDirection(width - edge, width, 20));
            assertEquals(edge == 0 ? 0 : -1, scrollDirection(-1, width, 20));
            assertEquals(edge == 0 ? 0 : 1, scrollDirection(width + 1, width, 20));
        }
    }

    @Test public void stationaryFlingUsesTheExistingDirectionRuleAndThresholdsAreInclusive() {
        int[] centers = {10, 110, 210};
        assertEquals(1, snapIndex(centers, 110, 110, 20, 500, 20, 500));
        assertEquals(0, snapIndex(centers, 110, 110, 0, 501, 20, 500));
        assertEquals(1, nearest(centers, 60, 1));
    }
}
