package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeScenePresentedFramesTest {
    @Test public void wrapKeepsExactly48FramesAndTheNewestDuplicateWins() {
        NativeScenePresentedFrames frames = new NativeScenePresentedFrames();
        float[] pose = new float[NativeSceneCameraPose.FRAME_VALUES];
        for (int i = 1; i <= 150; i++) {
            frames.record(i, i, true, false, pose);
            if (i >= 48) {
                assertEquals(i - 47, frames.copyPose(i - 47, pose));
                assertEquals(-1, frames.copyPose(i - 48, pose));
            }
        }
        frames.record(150, 151, false, true, pose);
        assertEquals(-1, frames.copyPose(150, pose));
        assertFalse(frames.displays(150, false));
        frames.record(150, 152, true, true, pose);
        assertEquals(152, frames.copyPose(150, pose));
    }

    @Test public void desktopDissolveWaitsForTheCompletedFlightOnTheDisplayedBuffer() {
        NativeScenePresentedFrames frames = new NativeScenePresentedFrames();
        float[] pose = new float[NativeSceneCameraPose.FRAME_VALUES];
        frames.record(100, 9, 0, true, false, pose);
        frames.record(110, 0, 3, false, false, pose);
        frames.record(120, 0, 3, true, false, pose);
        assertFalse(frames.completesDesktopFlight(100, 3));
        assertFalse(frames.completesDesktopFlight(110, 3));
        assertTrue(frames.completesDesktopFlight(120, 3));
        assertFalse(frames.completesDesktopFlight(120, 4));
        assertFalse(frames.completesDesktopFlight(100, 0));
        assertEquals(9, frames.copyPose(100, pose));
    }

    @Test public void dissolveRequiresTheRequestedLayersOnTheActualDisplayedBuffer() {
        NativeScenePresentedFrames frames = new NativeScenePresentedFrames();
        float[] pose = new float[NativeSceneCameraPose.FRAME_VALUES];
        frames.record(41, 0, true, false, pose);
        frames.record(42, 0, false, true, pose);
        frames.record(43, 0, true, true, pose);
        assertFalse(frames.displays(41,true));
        assertFalse(frames.displays(42,true));
        assertTrue(frames.displays(43,true));
        assertFalse(frames.displays(43,false));
        assertFalse(frames.displays(44,false));
        assertTrue(frames.displays(41,false));
        frames.reset();
        assertFalse(frames.displays(43,true));
    }

    @Test public void resolvesThePresentedFrameEvenWhenNewerFramesWereSubmitted() {
        NativeScenePresentedFrames frames = new NativeScenePresentedFrames();
        float[] pose = {15, 25, 1, 0, 0, 30, 0.5f, 0.4f, 9, 0};
        float[] result = new float[NativeSceneCameraPose.FRAME_VALUES];
        frames.record(100, 7, true, false, pose);
        pose[0] = 48;
        frames.record(125, 0, true, false, pose);
        pose[0] = 90;

        assertEquals(7, frames.copyPose(100, result));
        assertEquals(15, result[0], 0);
        assertEquals(0, frames.copyPose(125, result));
        assertEquals(48, result[0], 0);
        assertEquals(-1, frames.copyPose(124, result));
    }

    @Test public void rejectsIncompleteFramesAndBuffersFromThePreviousSurface() {
        NativeScenePresentedFrames frames = new NativeScenePresentedFrames();
        float[] pose = new float[NativeSceneCameraPose.FRAME_VALUES];
        frames.record(100, 8, true, false, pose);
        frames.record(125, 9, false, false, pose);

        assertEquals(-1, frames.copyPose(125, pose));
        assertEquals(8, frames.copyPose(100, pose));
        frames.reset();
        assertEquals(-1, frames.copyPose(100, pose));
    }

    @Test public void continuousOrbitKeepsOnlyRecentFrames() {
        NativeScenePresentedFrames frames = new NativeScenePresentedFrames();
        float[] pose = new float[NativeSceneCameraPose.FRAME_VALUES];
        float[] result = new float[NativeSceneCameraPose.FRAME_VALUES];
        for (int i = 1; i < 101; i++) {
            pose[0] = i;
            frames.record(i, 0, true, false, pose);
        }
        assertEquals(-1, frames.copyPose(1, result));
        assertEquals(0, frames.copyPose(99, result));
        assertEquals(99, result[0], 0);
        assertEquals(0, frames.copyPose(100, result));
        assertEquals(100, result[0], 0);
    }

    @Test public void pauseDuringGestureUsesThePhotoEvenWithNewerQueuedFrames() {
        for (int projection = 0; projection <= 1; projection++) {
            NativeScenePresentedFrames frames = new NativeScenePresentedFrames();
            NativeOrbitDamping drag = new NativeOrbitDamping();
            float[] photo = {15,25,2,.1f,-.2f,30,.6f,.3f,9,projection};
            float[] current = {50,28,4,.2f,-.1f,30,.7f,.4f,4.5f,projection};
            frames.record(100,0,true,false,photo);
            frames.record(110,0,true,false,current);
            assertFalse(frames.restoreInterruptedDrag(100,drag,current));
            drag.move(-180,36,false,1920,720,1,4.5,5,projection==1);
            drag.advance();
            current[0] += drag.yaw;
            drag.move(40,20,true,1920,720,.5f,4.5,5,projection==1);
            drag.advance();
            assertFalse(frames.restoreInterruptedDrag(105,drag,current));
            assertTrue(current[0] > 50);
            assertTrue(frames.restoreInterruptedDrag(100,drag,current));
            drag.cancel();
            org.junit.Assert.assertArrayEquals(photo,current,0);
            assertFalse(drag.interrupted());
            assertEquals(9,drag.takeDistance(current[8],5,projection==1),0);
            drag.move(0,0,true,1920,720,.5f,9,5,projection==1);
            drag.advance();
            assertFalse(drag.active());
            assertTrue(frames.restoreInterruptedDrag(100,drag,current));
        }
    }
}
