package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NativeSceneCameraPoseTest {
    @Test public void savedOrbitKeepsExtremeDistancesAndTheWebPolarLimits() {
        NativeSceneCameraPose side = NativeSceneCameraPose.decode("90,7.125,.43,0,.5361111");
        assertEquals(.43, side.zoom, .000001);
        assertEquals(.5361111, side.panY, .000001);
        assertEquals(89.99994, NativeSceneCameraPose.decode("0,95,5,0,0").elevation, .00001);
        assertEquals(Math.toDegrees(.035), NativeSceneCameraPose.decode("0,-1,5,0,0").elevation, .00001);
        assertEquals(5, NativeSceneCameraPose.decode("0,25,5,0,0").zoom, .00001);
    }

    @Test public void legacyLeftViewAndPanSurviveConversionAndRoundTrip() {
        NativeSceneCameraPose legacy = NativeSceneCameraPose.fromLegacy(0.5f, 0.5f, 0.3f, -0.1f, 0.1168f);
        NativeSceneCameraPose restored = NativeSceneCameraPose.decode(legacy.encode());
        assertEquals(45f, restored.azimuth, 0.0001f);
        assertEquals(22.98977f, restored.elevation, 0.0001f);
        assertEquals(1.301889f, restored.zoom, 0.0001f);
        assertEquals(0.1f, restored.panX, 0);
        assertEquals(0f, restored.panY, 0);
        assertFalse(restored.hasFrame());
    }

    @Test public void malformedSlotsFailWithoutChangingAnotherView() {
        assertNull(NativeSceneCameraPose.decode("90,NaN,1,0,0"));
        assertNull(NativeSceneCameraPose.decode("90,20,1"));
        assertNull(NativeSceneCameraPose.fromLegacy(0, 0, 0, 0, 0));
    }

    @Test public void displayedFrameRetainsTheCameraProjectionAndFilmShift() {
        float[] frame = {156.934f, 21.423f, 1.19f, 0.19f, 0.03f, 26.13f, 0.69f, 0.406f, 9.563f, 1f};
        NativeSceneCameraPose saved = NativeSceneCameraPose.fromFrame(frame);
        NativeSceneCameraPose restored = NativeSceneCameraPose.decode(saved.encode());
        assertTrue(restored.hasFrame());
        assertTrue(restored.frameOrthographic);
        assertEquals(frame[0], restored.azimuth, 0f);
        assertEquals(frame[1], restored.elevation, 0f);
        assertEquals(frame[5], restored.frameFov, 0f);
        assertEquals(frame[6], restored.frameX, 0f);
        assertEquals(frame[7], restored.frameY, 0f);
        assertEquals(frame[8], restored.frameDistance, 0f);
    }

    @Test public void rejectsImpossibleDisplayedProjections() {
        assertNull(NativeSceneCameraPose.decode("90,20,1,0,0,0,0.5,0.5,7,0"));
        assertNull(NativeSceneCameraPose.decode("90,20,1,0,0,30,0.5,0.5,-7,0"));
        assertNull(NativeSceneCameraPose.decode("90,20,1,0,0,30,0.5,0.5,7,2"));
        assertNull(NativeSceneCameraPose.decode("90,20,1,0,0,30,0.5,0.5,7,true"));
    }

    @Test public void cancelledPreviewSeedsTheNewOrbitWithoutPublishingTheOldBufferAsNew() {
        float[] frame = {0,7,1,0,0,30,.5f,.5f,16.746332f,0};
        NativeScenePresentedFrames history = new NativeScenePresentedFrames();
        history.record(10,0,true,false,frame);
        NativeSceneCameraPose pending = NativeSceneCameraPose.decode("73,26,8,.08,.02,30,.58,.385,1.395528,1");
        pending.seedFrame(frame);
        assertEquals(pending.encode(),NativeSceneCameraPose.fromFrame(frame).encode());
        assertEquals(1.395528,NativeSceneCameraFraming.dollyDistance(frame[8],frame[5],30),.000001);
        float[] displayed = new float[frame.length];
        assertEquals(0,history.copyPose(10,displayed));
        assertEquals(16.746332,displayed[8],.000001);
        assertEquals(-1,history.copyPose(11,displayed));

        // A relative view has no historical distance to reuse.
        NativeSceneCameraPose.decode("45,20,1,0,0").seedFrame(frame);
        assertEquals(0,frame[8],0);
        assertNull(NativeSceneCameraPose.fromFrame(frame));
    }

    @Test public void orthographicZoomSurvivesPhotoAndRelativeDesktopRoundTrip() {
        NativeDesktopCameraSession session = new NativeDesktopCameraSession();
        for (float fit : new float[]{3.25f,11.79f,21.5f}) {
            for (float distance : new float[]{.05f,1.395528f,500f}) {
                float[] frame = {73,26,fit/distance,.08f,.02f,30,.58f,.385f,distance,1};
                NativeSceneCameraPose photo = NativeSceneCameraPose.fromFrame(frame);
                assertEquals(distance,photo.frameDistance,0);
                session.remember("focus",photo.encode());
                NativeSceneCameraPose saved = NativeSceneCameraPose.decode(session.get("focus"));
                assertEquals(distance,fit/saved.zoom,distance*.00001);
                assertEquals(.08f,saved.panX,0);
                assertEquals(.02f,saved.panY,0);
            }
        }
    }
}
