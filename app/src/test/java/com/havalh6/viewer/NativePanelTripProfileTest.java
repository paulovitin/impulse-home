package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.*;

public class NativePanelTripProfileTest {
    @Test public void plotsSignedElectricPowerAgainstElapsedTimeEvenWhenStationary() throws Exception {
        JSONObject trip = new JSONObject().put("points", new JSONArray()
                .put(point(1_000, 0, -12, 20, 4, 1.2))
                .put(point(2_000, 0, -4, 20, 4, 1.2))
                .put(point(101_000, 45, 6, 25, 1, 8)));
        NativePanelTripProfile profile = new NativePanelTripProfile(trip, "ev", false);
        assertEquals("kW", profile.unit);
        assertTrue(profile.timed);
        assertEquals(-12, profile.values[0], .001);
        assertEquals(-4, profile.values[4], .001);
        assertTrue(Float.isNaN(profile.values[200]));
        assertEquals(6, profile.values[399], .001);
        assertEquals(4, profile.nearest(.40f));
        assertTrue(profile.low <= -12 && profile.high >= 6);
    }

    @Test public void showsFuelUnitsAndZerosForInactiveEngineOnRetainedUntimedRoutes() throws Exception {
        JSONObject trip = new JSONObject().put("route", new JSONArray()
                .put(new JSONArray("[1,1,0,3,4,2,20]"))
                .put(new JSONArray("[1,1,60,13,1,8,21]")));
        NativePanelTripProfile per100 = new NativePanelTripProfile(trip, "fuel", true);
        NativePanelTripProfile kmL = new NativePanelTripProfile(trip, "fuel", false);
        assertFalse(per100.timed);
        assertEquals("L/100 km", per100.unit);
        assertEquals("km/L", kmL.unit);
        assertEquals(0, per100.values[0], .001);
        assertEquals(8, per100.values[399], .001);
        assertEquals(12.5, kmL.values[399], .001);
        NativePanelTripProfile altitude = new NativePanelTripProfile(trip, "alt", false);
        assertTrue(altitude.high - altitude.low >= 20);
    }

    private static JSONArray point(long t, int speed, int kw, int altitude, int fuelMode, double litres) throws Exception {
        return new JSONArray().put(t).put(JSONObject.NULL).put(JSONObject.NULL).put(altitude)
                .put(speed).put(kw).put(fuelMode).put(litres);
    }
}
