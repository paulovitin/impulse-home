package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeSceneOpeningStatusTest {
    @Test public void windowEchoRequiresWellFormedNeighbors() {
        NativeSceneOpeningStatus status = new NativeSceneOpeningStatus();
        status.begin(NativeSceneState.WINDOWS, 1, 100, Float.NaN, 10);
        assertFalse(status.confirmWindows("{2,x,1,1}", 20));
        assertTrue(status.moving("fl", 20));
        assertTrue(status.confirmWindows("[2,0,1,1]", 30));
        assertFalse(status.moving("fl", 30));
    }

    @Test public void repeatedMotionReadingsDoNotKeepTheTravelLabelOrRearmALock() {
        NativeSceneOpeningStatus status = new NativeSceneOpeningStatus();
        assertFalse(status.confirmWindows("{0,1,1,1}", 10));
        assertTrue(status.reportsTravel(0, 11));
        assertFalse(status.moving("windows", 11));
        status.confirmWindows("{0,0,1,1}", 2010);
        assertEquals(3610, status.expire(3590));
        assertFalse(status.reportsTravel(0, 3610));
        assertTrue(status.reportsTravel(1, 3610));
        status.confirmWindows("{0,0,1,1}", 7000);
        assertFalse(status.reportsTravel(-1, 7000));
        assertEquals(Long.MAX_VALUE, status.expire(7000));
        status.confirmWindows("{1,1,1,1}", 7100);
        status.begin(NativeSceneState.WINDOWS, 1, 100, Float.NaN, 7200);
        status.confirmWindows("{0,1,1,1}", 9600);
        assertTrue(status.reportsTravel(0, 10799));
        assertFalse(status.reportsTravel(0, 10800));
        status.clear();
        status.confirmWindows("{0,1,1,1}", 11000);
        assertTrue(status.reportsTravel(-1, 11001));
    }

    @Test public void groupWindowLockClearsEachCornerOnlyOnItsRequestedEndpoint() {
        NativeSceneOpeningStatus status = new NativeSceneOpeningStatus();
        status.begin(NativeSceneState.WINDOWS, 4, 100, Float.NaN, 10);
        assertFalse(status.confirmWindows("{1,3,0,3}", 20));
        assertTrue(status.confirmWindows("{2,3,0,1}", 30));
        assertFalse(status.moving("fl", 31));
        assertTrue(status.moving("fr", 31));
        assertTrue(status.moving("windows", 31));
        assertEquals(3610, status.expire(3590));
        assertEquals(Long.MAX_VALUE, status.expire(3610));
        assertFalse(status.moving("windows", 3610));
    }

    @Test public void silentRoofStopsMovingButTheNextToggleStillReversesTheScene() {
        for (int panel : new int[]{NativeSceneState.ROOF, NativeSceneState.SHADE}) {
            String key = panel == NativeSceneState.ROOF ? "sunroof" : "curtain";
            String signal = panel == NativeSceneState.ROOF ? "car.basic.sunroof_status" : "car.basic.sunshade_status";
            NativeSceneState scene = new NativeSceneState();
            NativeSceneOpeningStatus status = new NativeSceneOpeningStatus();
            NativePanelRoofGesture.Owner owner = new NativePanelRoofGesture.Owner();
            scene.signal(signal, "0", 0);
            scene.setOpeningCommand(panel, 1, 0);
            status.begin(panel, 1, 100, 0, 0);
            status.expire(11400);
            scene.applyExpiredOpeningEchoes(11_400_000_000L);
            assertFalse(status.moving(key, 11400));
            assertFalse(status.roofReport(panel, Double.NaN));
            assertEquals(1f, scene.target[panel], 0f);
            assertTrue(owner.open(status.visualTarget(key, 11400), 0, 2));
            status.begin(panel, 1, 0, 0, 11401);
            assertFalse(owner.open(status.visualTarget(key, 11401), 0, 2));
            assertTrue(status.roofReport(panel, 50));
            assertEquals(0, status.visualTarget(key, 11800));
            assertEquals(-1, status.visualTarget(key, 11801));
            status.begin(panel, 1, 100, 0, 12000);
            assertTrue(status.roofReport(panel, 0));
            assertEquals(-1, status.visualTarget(key, 23400));
            status.begin(panel, 1, 100, 0, 24000);
            status.expire(35400);
            assertEquals(100, status.visualTarget(key, 36000));
            assertTrue(status.roofReport(panel, 0));
            assertEquals(-1, status.visualTarget(key, 36000));
            status.begin(panel, 1, 100, 0, 37000);
            status.clear();
            assertEquals(-1, status.visualTarget(key, 37001));
        }
    }

    @Test public void hatchRetainsItsHardwareLockAndRoofGroupTargetCanBeReversed() {
        NativeSceneOpeningStatus status = new NativeSceneOpeningStatus();
        status.begin(NativeSceneState.TRUNK, 1, 100, 0, 10);
        status.begin(NativeSceneState.ROOF, 1, 100, 0, 20);
        assertEquals(100, status.target("sunroof", 25));
        status.begin(NativeSceneState.ROOF, 1, 0, 0, 25);
        assertEquals(0, status.target("sunroof", 26));
        assertTrue(status.moving("trunk", 6409));
        assertFalse(status.moving("trunk", 6410));
        assertTrue(status.moving("sunroof", 10000));
    }

    @Test public void partialPacketsCannotRestartTravelAfterACollectiveCommand() {
        NativeSceneOpeningStatus status = new NativeSceneOpeningStatus();
        status.begin(NativeSceneState.WINDOWS, 4, 100, Float.NaN, 10);
        assertTrue(status.confirmWindows("{0,2,2,2}", 20));
        assertFalse(status.moving("fr", 20));
        assertTrue(status.moving("fl", 20));
        assertFalse(status.confirmWindows("{2,2,2}", 3000));
        assertFalse(status.reportsTravel(-1, 3000));
        assertTrue(status.moving("windows", 3000));
        assertFalse(status.confirmWindows("{0,2,2,2}", 3400));
        assertTrue(status.reportsTravel(0, 3609));
        assertFalse(status.reportsTravel(-1, 3610));
        assertEquals(Long.MAX_VALUE, status.expire(3610));
        status.confirmWindows("{x,2,2,2}", 4000);
        status.confirmWindows("{0,2,2,2}", 4800);
        assertFalse(status.reportsTravel(0, 4800));
        status.confirmWindows("{3,2,2,2}", 4900);
        status.confirmWindows("{0,2,2,2}", 5000);
        assertTrue(status.reportsTravel(0, 5000));
        assertEquals(8600, status.expire(5000));
    }
}
