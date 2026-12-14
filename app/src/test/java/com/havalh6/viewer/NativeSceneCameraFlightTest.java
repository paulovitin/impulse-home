package com.havalh6.viewer;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class NativeSceneCameraFlightTest {
    @Test public void onlyAnUnchangedDisplayedProjectionCanSettleInOneFrame() {
        NativeSceneCameraPose saved = NativeSceneCameraPose.decode("134,21,1.5,.123,.02,30,.623,.385,9.17,0");
        NativeSceneCameraFlight same = new NativeSceneCameraFlight(saved, saved, .85f, true);
        assertTrue(same.alreadyDisplayed(.5f,.365f,30,false));
        org.junit.Assert.assertFalse(same.alreadyDisplayed(.45f,.365f,30,false));
        org.junit.Assert.assertFalse(same.alreadyDisplayed(.5f,.365f,35,false));
        org.junit.Assert.assertFalse(same.alreadyDisplayed(.5f,.365f,30,true));
        for (String changed : new String[]{"135,21,1.5,.123,.02,30,.623,.385,9.17,0",
                "134,21,1.5,.123,.02,30,.623,.385,9.18,0", "134,21,1.5,.123,.02"}) {
            NativeSceneCameraFlight moving = new NativeSceneCameraFlight(saved,
                    NativeSceneCameraPose.decode(changed), .85f, true);
            org.junit.Assert.assertFalse(moving.alreadyDisplayed(.5f,.365f,30,false));
            assertEquals(.5f, moving.advance(.425f), .00001f);
        }
    }

    @Test public void cameraFliesTheShortArcAcrossTheAzimuthSeam() {
        NativeSceneCameraPose from = new NativeSceneCameraPose(350, 20, 1, 0.2f, -0.1f);
        NativeSceneCameraPose to = new NativeSceneCameraPose(-330, 35, 1.2f, 0, 0);
        NativeSceneCameraFlight flight = new NativeSceneCameraFlight(from, to, 0.85f, true);
        float halfway = flight.advance(0.425f);
        assertEquals(0.5f, halfway, 0.0001f);
        assertEquals(10f, flight.azimuth(halfway), 0.0001f);
        assertEquals(30f, flight.azimuth(flight.advance(1f)), 0.0001f);
    }

    @Test public void eventFlightEasesOutWithoutChangingItsDuration() {
        NativeSceneCameraPose home = new NativeSceneCameraPose(40, 25, 1, 0, 0);
        NativeSceneCameraFlight flight = new NativeSceneCameraFlight(home,
                NativeSceneCameraFlight.preset("top"), 1.2f, false);
        assertEquals(0.875f, flight.advance(0.6f), 0.0001f);
        assertEquals(1f, flight.advance(0.6f), 0f);
    }

    @Test public void eventInterruptionResumesTheSelectedTargetAndItsSavedFraming() {
        NativeSceneCameraPose start = new NativeSceneCameraPose(25, 30, 1, 0, 0);
        NativeSceneCameraPose destination = new NativeSceneCameraPose(120, 45, 1.24f, .20f, -.07f);
        NativeSceneCameraFlight selected = new NativeSceneCameraFlight(start, destination, 1.05f, false);
        float interruptedAt = selected.advance(.46f);
        NativeSceneCameraPose visible = new NativeSceneCameraPose(selected.azimuth(interruptedAt), 38, 1.12f, .1f, -.03f);
        assertSame(visible, NativeSceneCameraFlight.eventReturnPose(null, visible));
        NativeSceneCameraPose restore = NativeSceneCameraFlight.eventReturnPose(selected, visible);
        assertSame(destination, restore);

        NativeSceneCameraPose event = NativeSceneCameraFlight.preset("rear");
        NativeSceneCameraFlight resumed = new NativeSceneCameraFlight(event, restore, 1.15f, false);
        float arrived = resumed.advance(1.15f);
        assertEquals(destination.azimuth % 360, resumed.azimuth(arrived) % 360, .0001f);
        assertEquals(.70f, resumed.screenX(.50f, arrived), .0001f);
        assertEquals(.53f, resumed.screenY(.60f, arrived), .0001f);
        assertEquals(1.24f, resumed.to.zoom, 0f);
    }

    @Test public void desktopFlightStartsFromThePreviousLayoutAndEndsOnTheSavedPan() {
        NativeSceneCameraPose from = NativeSceneCameraPose.decode("350,20,1,0,0,30,0.25,0.4,8,0");
        NativeSceneCameraPose to = new NativeSceneCameraPose(40, 20, 1, 0.1f, -0.1f);
        NativeSceneCameraFlight flight = new NativeSceneCameraFlight(from, to, 0.85f, true);
        assertEquals(0.25f, flight.screenX(0.5f, 0), 0.0001f);
        assertEquals(0.425f, flight.screenX(0.5f, 0.5f), 0.0001f);
        assertEquals(0.6f, flight.screenX(0.5f, 1), 0.0001f);
        assertEquals(0.4f, flight.screenY(0.6f, 0), 0.0001f);
        assertEquals(0.5f, flight.screenY(0.6f, 1), 0.0001f);
    }

    @Test public void sideAndRoofPresetsMatchTheVehicleRelativeAxes() {
        NativeSceneCameraPose right = NativeSceneCameraFlight.preset("side");
        NativeSceneCameraPose left = NativeSceneCameraFlight.preset("sideLeft");
        assertTrue(right.azimuth > 85);
        assertEquals(-right.azimuth, left.azimuth, 0.0001f);
        assertEquals(right.elevation, left.elevation, 0.0001f);

        NativeSceneCameraPose doors = NativeSceneCameraFlight.preset("top");
        NativeSceneCameraPose roof = NativeSceneCameraFlight.preset("topSide");
        assertEquals(135f, doors.azimuth, 0.0001f);
        assertEquals(90f, roof.azimuth, 0.0001f);
        assertEquals(70f, doors.elevation, 0.0001f);
        assertTrue(roof.zoom > doors.zoom);
    }

    @Test public void rotationStartsAfterTheSelectedSavedViewAndSkipsEmptySlots() {
        Map<String, NativeSceneCameraPose> slots = new HashMap<>();
        NativeSceneCameraPose pose = NativeSceneCameraFlight.preset("front");
        assertNull(NativeSceneCameraFlight.nextSlot(slots, "desktop"));
        slots.put("view1", pose);
        slots.put("view4", pose);
        assertEquals("view1", NativeSceneCameraFlight.nextSlot(slots, "desktop"));
        assertEquals("view4", NativeSceneCameraFlight.nextSlot(slots, "view1"));
        assertEquals("view1", NativeSceneCameraFlight.nextSlot(slots, "view4"));
        assertEquals("view1", NativeSceneCameraFlight.nextSlot(slots, "view0"));
    }

    @Test public void pointerDownRestartsTheMinuteEvenWithoutDrag() {
        NativeSceneCameraFlight.Automation camera = new NativeSceneCameraFlight.Automation();
        assertFalse(camera.cycleDue(59.9f,true));
        camera.startGesture();
        assertFalse(camera.cycleDue(.2f,true));
        assertTrue(camera.cycleDue(59.8f,true));
        assertFalse(camera.cycleDue(59f,true));
        assertFalse(camera.cycleDue(1f,false));
        assertFalse(camera.cycleDue(1f,true));
    }

    @Test public void gestureSkipsReturnButKeepsTheEventHoldAndResetsTheCycle() {
        NativeSceneCameraFlight.Automation camera = new NativeSceneCameraFlight.Automation();
        NativeSceneCameraPose previous = NativeSceneCameraFlight.preset("front");
        assertTrue(camera.enter("top"));
        camera.startGesture();
        assertFalse(camera.enter("top"));
        assertFalse(camera.cycleDue(60f,true));
        assertNull(camera.finish(previous));
        assertFalse(camera.inEvent());
        assertFalse(camera.cycleDue(59f,true));
        assertTrue(camera.cycleDue(1f,true));
        assertTrue(camera.enter("top"));
        assertSame(previous,camera.finish(previous));
    }

    @Test public void aDifferentOpeningSupersedesThePreviousOverride() {
        NativeSceneCameraFlight.Automation camera = new NativeSceneCameraFlight.Automation();
        NativeSceneCameraPose previous = NativeSceneCameraFlight.preset("side");
        assertTrue(camera.enter("top"));
        camera.startGesture();
        assertTrue(camera.enter("rear"));
        assertSame(previous,camera.finish(previous));
    }
}
