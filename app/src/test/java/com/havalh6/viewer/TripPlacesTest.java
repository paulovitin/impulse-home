package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.ContextWrapper;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.util.List;

/** A trip's place names and their towns (TripMapWorker fills them, the export carries them). Synthetic data only. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28, manifest = Config.NONE)
public class TripPlacesTest {
    private static final long TRIP = 100_000;

    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private TripStore store;

    @Before public void setUp() throws IOException {
        File root = tmp.newFolder("app");
        Context context = new ContextWrapper(RuntimeEnvironment.getApplication()) {
            @Override public Context getApplicationContext() { return this; }
            @Override public File getDatabasePath(String name) {
                return new File(name).isAbsolute() ? new File(name) : new File(root, name);
            }
        };
        store = new TripStore(context, new File(root, "trips.db").getAbsolutePath());
        TripState state = new TripState();
        state.open = true;
        state.startMs = TRIP;
        store.insertTrip(new TripSummary(state, TRIP + 60_000, 10));
    }

    @After public void tearDown() {
        store.close();
    }

    private boolean needsPlaces() {
        List<TripStore.PendingMap> pending = store.pendingMaps(5, 10);
        return !pending.isEmpty() && pending.get(0).needPlaces;
    }

    private void set(String startPlace, String startCity) {
        store.getWritableDatabase().execSQL("UPDATE trips SET start_place = ?, start_city = ? WHERE start_ms = ?",
                new Object[]{startPlace, startCity, TRIP});
    }

    @Test public void aTripIsNamedOnceWithItsTown() {
        assertTrue("a new trip waits for its names", needsPlaces());
        store.setTripPlaces(TRIP, "Centro", "Praia", "Cidade A", "Cidade B");
        assertFalse(needsPlaces());
    }

    @Test public void aTripNamedBeforeTownsWereKeptIsNamedAgain() {
        set("Centro", null);
        assertTrue(needsPlaces());
        // Tried, nothing found: not asked again.
        set("", null);
        assertFalse(needsPlaces());
        set("Centro", "");
        assertFalse(needsPlaces());
    }

    @Test public void theExportCarriesEachEndsTown() throws Exception {
        store.setTripPlaces(TRIP, "Centro", "Praia", "Cidade A", "Cidade B");
        StringWriter json = new StringWriter();
        store.exportTrips(json, new StringWriter(), TRIP + 120_000, null);
        JSONObject trip = new JSONObject(json.toString()).getJSONArray("trips").getJSONObject(0);
        assertEquals("Centro", trip.getString("startPlace"));
        assertEquals("Cidade A", trip.getString("startCity"));
        assertEquals("Cidade B", trip.getString("endCity"));
    }

    @Test public void theExportKeepsTheCountOfHaltsBesideTheRefuels() throws Exception {
        store.getWritableDatabase().execSQL("UPDATE trips SET stops = 6 WHERE start_ms = ?", new Object[]{TRIP});
        StringWriter json = new StringWriter();
        store.exportTrips(json, new StringWriter(), TRIP + 120_000, null);
        JSONObject trip = new JSONObject(json.toString()).getJSONArray("trips").getJSONObject(0);
        assertEquals(6, trip.getLong("stopCount"));
        assertTrue("the refuels and charges stay a list", trip.get("stops") instanceof org.json.JSONArray);
    }
}
