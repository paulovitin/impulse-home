package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class NativePanelTripListTest {
    @Test public void showsThirtyRecentEntriesAndCanRestoreOrRevealOlderTrips() throws Exception {
        JSONArray trips = new JSONArray();
        assertEquals(0, NativePanelTripList.visibleCount(null, true, 0));
        trips.put(new JSONObject().put("startMs", 80));
        assertEquals(1, NativePanelTripList.visibleCount(trips, false, 0));
        for (int id = 79; id >= 1; id--) trips.put(new JSONObject().put("startMs", id));
        assertEquals(30, NativePanelTripList.visibleCount(trips, false, 0));
        assertEquals(30, NativePanelTripList.visibleCount(trips, false, 51));
        assertEquals(80, NativePanelTripList.visibleCount(trips, false, 50));
        assertEquals(30, NativePanelTripList.visibleCount(trips, false, 100));
        assertEquals(80, NativePanelTripList.visibleCount(trips, true, 0));
    }
}
