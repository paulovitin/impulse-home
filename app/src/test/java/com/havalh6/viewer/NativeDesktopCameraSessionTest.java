package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NativeDesktopCameraSessionTest {
    @Test public void keepsUnsavedFramingByDesktopWithoutReusingAbsolutePixels() {
        NativeDesktopCameraSession session = new NativeDesktopCameraSession();
        session.remember("drive", "30,20,1.2,0.15,-0.12,35,0.6,0.4,8,0");
        session.remember("energy", "72,25,1.4,0,0");
        session.remember("drive", "incomplete");
        assertEquals("30.0,20.0,1.2,0.15,-0.12", session.get("drive"));
        assertEquals("72.0,25.0,1.4,0.0,0.0", session.get("energy"));
        assertNull(session.get("never visited"));
        assertNull(new NativeDesktopCameraSession().get("drive"));
    }

    @Test public void rapidReturnKeepsTheLastSettledPoseAcrossBothDepartureCallbacks() {
        NativeDesktopCameraSession session = new NativeDesktopCameraSession();
        String rear = "180.0,8.0,1.0,0.0,0.0";
        String front = "0.0,7.0,1.0,0.0,0.0";
        session.leave("focus", rear);
        session.begin("drive");
        session.finish();
        session.leave("drive", front);

        session.begin("focus");
        session.leave("focus", front); // Commit while the old frame is still visible.
        session.finish();
        session.leave("focus", front); // Change notification after cancellation.
        assertEquals(rear, session.get("focus"));
        assertEquals(front, session.get("drive"));

        session.begin("focus");
        session.finish();
        session.leave("focus", front);
        assertEquals(front, session.get("focus"));
    }

    @Test public void departureCannotSaveThePreviousFrameUnderTheNewDesktop() {
        NativeDesktopCameraSession session = new NativeDesktopCameraSession();
        assertTrue(session.canCapture());
        int first = session.begin("drive");
        assertFalse(session.canCapture()); // Page committed, camera still held.
        int latest = session.begin("focus");
        if (session.active(first, "drive")) session.finish();
        assertFalse(session.canCapture()); // An obsolete callback cannot release the hold.
        if (session.active(latest, "focus")) session.finish();
        assertTrue(session.canCapture());
        session.begin("drive");
        session.finish(); // Cancelled transition.
        assertTrue(session.canCapture());
    }

    @Test public void supersededAndCancelledDesktopFlightsCannotEnableXray() {
        NativeDesktopCameraSession session = new NativeDesktopCameraSession();
        int first = session.begin("energy");
        assertTrue(session.active(first, "energy"));
        assertFalse(session.active(first, "drive"));
        int latest = session.begin("energy");
        assertFalse(session.active(first, "energy"));
        assertTrue(session.active(latest, "energy"));
        session.finish();
        assertFalse(session.active(latest, "energy"));
    }
}
