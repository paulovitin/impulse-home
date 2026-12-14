package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;

/** Initial list size shared by the split and compact trip panes. */
final class NativePanelTripList {
    private static final int RECENT_TRIPS = 30;

    private NativePanelTripList() {}

    static int visibleCount(JSONArray trips, boolean showOlder, long selected) {
        int length = trips == null ? 0 : trips.length();
        if (showOlder || length <= RECENT_TRIPS) return length;
        // A restored selection may refer to a trip revealed through "Viagens anteriores".
        for (int i = RECENT_TRIPS; selected > 0 && i < length; i++) {
            JSONObject trip = trips.optJSONObject(i);
            if (trip != null && trip.optLong("startMs") == selected) return length;
        }
        return RECENT_TRIPS;
    }
}
