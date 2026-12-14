package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class NativeSceneCameraFramingTest {
    @Test public void focusImportsTheWebRadiusAndFilmShiftAtTheSameAngle() {
        NativeSceneCameraPose web = NativeSceneCameraPose.fromLegacy(-.4005f,.4161f,.2214f,-.123f,.1168f);
        NativeSceneCameraPose calibrated = NativeSceneCameraFraming.forLayout(web,4.65,30,.365f,12.5);
        double expected = 4.65 * .768 / Math.sin(Math.PI/12) * Math.hypot(Math.hypot(.4005,.4161),.2214);
        assertEquals(expected,12.5/calibrated.zoom,.0001);
        assertEquals(.3832f,.365f+calibrated.panY,.0001);
        assertEquals(.623f,.5f+calibrated.panX,.0001);
        assertEquals(web.azimuth,calibrated.azimuth,0);
        assertEquals(web.elevation,calibrated.elevation,0);
    }

    @Test public void proceduralHomeUsesTheOriginalThreeQuarterViewAndGapDistance() {
        NativeSceneCameraPose home = NativeSceneCameraFraming.proceduralHome(1);
        assertEquals(Math.toDegrees(Math.atan2(.70,.66)),home.azimuth,.0001);
        assertEquals(Math.toDegrees(Math.atan2(.30,Math.hypot(.66,.70))),home.elevation,.0001);
        assertTrue(NativeSceneCameraFraming.proceduralHome(.2f).webRadius > home.webRadius * 2);
        assertEquals(.5f,.365f+NativeSceneCameraFraming.forLayout(home,4.65,30,.365f,12.5).panY,.0001);
    }

    @Test public void aBuiltInPickerViewUsesTheWebOrbitRadiusAndCentersVertically() {
        NativeSceneCameraPose preset = NativeSceneCameraFlight.preset("frontTopSide");
        double webRadius = Math.hypot(Math.hypot(.66, .70), .38);
        double webDistance = (4.65 * .6 * 1.28 / Math.sin(Math.PI / 12)) * webRadius;
        for (float bandCenter : new float[]{.365f, .50f, .61f}) {
            NativeSceneCameraPose pose = NativeSceneCameraFraming.forLayout(preset, 4.65, 30, bandCenter, 13.5);
            NativeSceneCameraFlight flight = new NativeSceneCameraFlight(pose, pose, 1.05f, false);
            assertEquals(.5f, flight.screenY(bandCenter, 1f), .0001);
            assertEquals(.62f, flight.screenX(.62f, 1f), .0001);
            assertEquals(webDistance, 13.5 / pose.zoom, .0001);
        }
    }

    @Test public void openingEventsUseTheSameCenteredWebCamerasAsThePicker() {
        String[] presets = {"top", "rear", "topSide"};
        double[] radii = {1.10, Math.hypot(1.12, .16), .79};
        for (int i = 0; i < presets.length; i++) {
            NativeSceneCameraPose preset = NativeSceneCameraFlight.preset(presets[i]);
            NativeSceneCameraPose pose = NativeSceneCameraFraming.forLayout(preset, 4.65, 30, .365f, 13.5);
            double distance = 4.65 * .768 / Math.sin(Math.PI / 12) * radii[i];
            assertEquals(.5f, .365f + pose.panY, .0001);
            assertEquals(distance, 13.5 / pose.zoom, .0001);
        }
    }

    @Test public void fovPreservesFramingAndNativeSavedFramesAreUntouched() {
        double normal = NativeSceneCameraFraming.webDistance(4.65,30,.62);
        double wide = NativeSceneCameraFraming.webDistance(4.65,60,.62);
        assertEquals(normal*Math.tan(Math.PI/12),wide*Math.tan(Math.PI/6),.0001);
        NativeSceneCameraPose nativePose = NativeSceneCameraPose.decode("45,20,1.2,0.1,0,30,0.6,0.4,8,0");
        assertSame(nativePose,NativeSceneCameraFraming.forLayout(nativePose,4.65,30,.365f,12.5));
    }

    @Test public void orbitStartsAtThePhotoRadiusAndOnlyDolliesWhenTheFovChanges() {
        NativeSceneCameraPose photo = NativeSceneCameraPose.decode("140,20,1.23,0.1,0,32,0.6,0.4,8.43,0");
        double arm = NativeSceneCameraFraming.dollyDistance(photo.frameDistance,photo.frameFov,photo.frameFov);
        assertEquals(photo.frameDistance,arm,0);
        double wider = NativeSceneCameraFraming.dollyDistance(arm,photo.frameFov,50);
        assertTrue(wider < arm);
        assertEquals(arm,NativeSceneCameraFraming.dollyDistance(wider,50,photo.frameFov),.00001);
    }
}
