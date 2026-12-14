package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class NativePanelTripFlowTest {
    private static final long NOW = 1_800_000_000_000L;

    @Test public void leavingThePickerRetainsOnlyTheSubmittedIdsForRetry() throws Exception {
        NativePanelEnergy.TripPick pick = new NativePanelEnergy.TripPick();
        pick.reset(true);
        assertEquals("", pick.snapshot());
        pick.ids.add(11L);
        pick.ids.add(21L);
        String request = pick.snapshot();
        assertFalse(pick.submitted(null));
        assertFalse(pick.submitted(""));
        assertFalse(pick.submitted("11"));
        assertTrue(pick.active);
        assertTrue(pick.submitted(request));
        assertFalse(pick.active);
        assertTrue(pick.ids.isEmpty());
        pick.reset(true);
        pick.ids.add(31L);
        assertEquals(new java.util.HashSet<>(java.util.Arrays.asList(11L, 21L)), TripExport.parseStarts(request));
        NativePanelEnergy.ExportStatus failed = new NativePanelEnergy.ExportStatus(
                new JSONObject().put("state", "error").put("reason", "write").toString());
        assertTrue(failed.canRetry(request));
        assertFalse(failed.canRetry(null));
        assertFalse(failed.canRetry(""));
        for (String state : new String[]{"idle", "running", "done"}) {
            assertFalse(new NativePanelEnergy.ExportStatus(new JSONObject().put("state", state).toString()).canRetry(request));
        }
    }

    @Test public void onlyTheCurrentFinishedExportCanBeShared() throws Exception {
        JSONObject done = new JSONObject().put("state", "done").put("scope", "selection")
                .put("zip", "first.zip").put("bluetooth", true).put("trips", 1).put("points", 42);
        NativePanelEnergy.ExportStatus first = new NativePanelEnergy.ExportStatus(done.toString());
        assertTrue(first.bluetooth);
        assertTrue(first.canShare(done.toString()));
        assertTrue(first.summary.contains("1 viagem · 42 amostras"));
        assertTrue(first.summary.contains("first.zip"));
        String pending = done.put("state", "running").toString();
        assertFalse(first.canShare(pending));
        NativePanelEnergy.ExportStatus running = new NativePanelEnergy.ExportStatus(pending);
        assertTrue(running.running);
        assertFalse(running.bluetooth);
        assertFalse(running.canShare(pending));
        String next = done.put("state", "done").put("zip", "second.zip").put("bluetooth", false).toString();
        NativePanelEnergy.ExportStatus second = new NativePanelEnergy.ExportStatus(next);
        assertFalse(first.canShare(next));
        assertTrue(second.canShare(next));
        assertFalse(second.bluetooth);
        assertEquals("second.zip", second.zip);
        assertFalse(second.summary.contains("first.zip"));
    }

    @Test public void missingZipAndFailedExportsNeverOfferSharing() throws Exception {
        JSONObject status = new JSONObject().put("state", "done").put("bluetooth", true);
        assertFalse(new NativePanelEnergy.ExportStatus(status.toString()).bluetooth);
        status.put("state", "error").put("zip", "old.zip").put("reason", "permission");
        NativePanelEnergy.ExportStatus failed = new NativePanelEnergy.ExportStatus(status.toString());
        assertTrue(failed.summary.contains("permissão"));
        assertFalse(failed.canShare(status.toString()));
        assertFalse(failed.bluetooth);
        assertFalse(new NativePanelEnergy.ExportStatus("invalid").bluetooth);
    }

    @Test public void demoUsesTheSameTripAndDailyHistoryAsTheDashboard() {
        NativePanelDemoTrips demo = new NativePanelDemoTrips(NOW);
        JSONObject live = demo.live(NOW);
        assertEquals(12.4, live.optDouble("km"), 1e-8);
        assertEquals(.64, live.optDouble("evShare"), 1e-8);
        assertEquals(11.8, live.optDouble("kwhPer100Km"), 1e-8);
        assertEquals(23 * 60_000, live.optLong("driveMs") + live.optLong("idleMs"));
        assertEquals(8, demo.trips.length());
        assertEquals("Riverside", demo.trips.optJSONObject(0).optString("startPlace"));
        assertEquals("0,54,85,95,51,100,79", demo.bars());
        assertEquals("0,0,4,100", NativePanelEnergyHistory.normalizedBars(new double[]{Double.NaN,0,.01,1}));
        assertEquals(343, demo.days().length());
        assertSame(demo.days(), demo.days());
        assertSame(demo.months(), demo.months());
        NativePanelEnergyHistory full = new NativePanelEnergyHistory(NativePanelEnergyHistory.Period.ALL,
                demo.days(), demo.months(), null, NOW);
        NativePanelTripStats.Totals totals = full.totals;
        assertEquals(686, totals.trips);
        assertEquals(9226.4, totals.km, .001);
        assertEquals(627.965165364679, totals.fuel, .001);
        assertEquals(totals.electric / totals.net, NativePanelDemoTrips.Efficiency.EV, .0001);
        assertEquals((totals.km - totals.electric) / totals.fuel, NativePanelDemoTrips.Efficiency.FUEL, .0001);
        assertEquals(3, demo.stopsFor(NativePanelEnergyHistory.Period.WEEK).optInt("charges"));
        assertEquals(14, demo.stopsFor(NativePanelEnergyHistory.Period.ALL).optInt("refuels"));
        JSONObject moving = demo.live(NOW + 90_000);
        JSONArray points = demo.detail(moving).optJSONArray("points");
        assertEquals(13.4, moving.optDouble("km"), .001);
        assertEquals(moving.optDouble("km"), points.optJSONArray(points.length() - 1).optDouble(9), .001);
    }

    @Test public void discardedTripReturnsToListAfterBoundedReadback() throws Exception {
        assertEquals(NativePanelTripLoad.Result.RETRY, NativePanelTripLoad.result(123, null, 0));
        assertEquals(NativePanelTripLoad.Result.RETRY, NativePanelTripLoad.result(123, new JSONObject(), 2));
        assertEquals(NativePanelTripLoad.Result.LIST, NativePanelTripLoad.result(123, null, 3));
        assertEquals(NativePanelTripLoad.Result.LIST, NativePanelTripLoad.result(123,
                new JSONObject().put("startMs", 456), 3));
        assertEquals(NativePanelTripLoad.Result.SAVED, NativePanelTripLoad.result(123,
                new JSONObject().put("startMs", 123), 3));
    }

    @Test public void savedDemoRouteHasSyntheticFixesAndMarkersAndLeavesSummaryUntouched() {
        NativePanelDemoTrips demos = new NativePanelDemoTrips(NOW);
        JSONObject saved = demos.trips.optJSONObject(0);
        JSONObject detail = demos.detail(saved);
        assertFalse(saved.has("points"));
        assertFalse(saved.has(NativePanelDemoTrips.SIMULATED_ROUTE));
        assertTrue(detail.optBoolean(NativePanelDemoTrips.SIMULATED_ROUTE));
        JSONArray points = detail.optJSONArray("points");
        assertTrue(points.length() > 2);
        double first = points.optJSONArray(0).optDouble(2);
        double last = points.optJSONArray(points.length() - 1).optDouble(2);
        assertNotEquals(first, last, 0);
        for (int i = 0; i < points.length(); i++) {
            JSONArray point = points.optJSONArray(i);
            assertTrue(validSyntheticCoordinate(point.optDouble(1)));
            assertTrue(validSyntheticCoordinate(point.optDouble(2)));
        }
        NativeRouteMapData map = new NativeRouteMapData(detail);
        assertTrue(map.route.size() >= 2);
        assertTrue(map.marks.stream().anyMatch(mark -> mark.halt));
        assertEquals(2, map.marks.stream().filter(mark -> !mark.halt).count());
    }

    @Test public void liveDemoKeepsTheTripIdentityAndExtendsItsCourseEveryFiveSeconds() {
        NativePanelDemoTrips demos = new NativePanelDemoTrips(NOW);
        JSONObject first = demos.live(NOW);
        JSONObject detail = demos.detail(first);
        int pointCount = detail.optJSONArray("points").length();
        long newest = detail.optJSONArray("points").optJSONArray(pointCount - 1).optLong(0);
        JSONObject oneSecond = demos.live(NOW + 1_000);
        assertTrue(oneSecond.optDouble("km") > first.optDouble("km"));
        assertSame(detail, demos.detail(oneSecond));
        JSONObject fiveSeconds = demos.live(NOW + 5_000);
        JSONObject extended = demos.detail(fiveSeconds);
        assertEquals(first.optLong("startMs"), fiveSeconds.optLong("startMs"));
        assertEquals(pointCount + 1, extended.optJSONArray("points").length());
        assertEquals(newest + 5_000, extended.optJSONArray("points").optJSONArray(pointCount).optLong(0));
        int maxCount = demos.detail(demos.live(NOW + 3_600_000)).optJSONArray("points").length();
        assertEquals(481, maxCount);
        assertEquals(maxCount, demos.detail(demos.live(NOW + 7_200_000)).optJSONArray("points").length());
    }

    @Test public void foreignTripNeverBecomesADemoRouteEvenWithTheSameIdentifier() throws Exception {
        NativePanelDemoTrips demos = new NativePanelDemoTrips(NOW);
        long id = demos.trips.optJSONObject(0).optLong("startMs");
        JSONObject foreign = new JSONObject().put("startMs", id)
                .put("route", new JSONArray().put(new JSONArray().put(1).put(1)));
        assertNull(demos.detail(foreign));
    }

    private static boolean validSyntheticCoordinate(double coordinate) {
        return coordinate > 0 && coordinate < .1;
    }
}
