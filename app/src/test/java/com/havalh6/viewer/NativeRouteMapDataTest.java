package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class NativeRouteMapDataTest {
    @Test public void onlyStationaryHaltsAreOptionalAndLimitedToTheExpandedMap() {
        NativeRouteMapData.Mark halt = new NativeRouteMapData.Mark(1, 1, 0, "", "Parada", true);
        NativeRouteMapData.Mark refill = new NativeRouteMapData.Mark(2, 1, 0, "", "Abastecimento", false);
        assertFalse(halt.visible(false, true));
        assertFalse(halt.visible(true, false));
        assertTrue(halt.visible(true, true));
        assertTrue(refill.visible(false, false));
        assertTrue(refill.visible(true, false));
    }
    @Test public void usesRecordedCompactRouteAndRetainsMetricBandsAndSnapshotOrigin() throws Exception {
        JSONArray route = new JSONArray()
                .put(new JSONArray().put(1).put(1).put(20).put(-2).put(0).put(0).put(100).put(90))
                .put(new JSONArray().put(1).put(1.01).put(120).put(30).put(1).put(9).put(180).put(91));
        NativeRouteMapData map = new NativeRouteMapData(new JSONObject().put("route", route)
                .put("snapshotView", "14,12345.25,67890.5"));

        assertEquals(2, map.route.size());
        assertEquals(4, map.band(map.route.get(1), "speed"));
        assertEquals(0, map.band(map.route.get(0), "ev"));
        assertEquals(3, map.band(map.route.get(1), "ev"));
        assertEquals(-1, map.band(map.route.get(0), "fuel"));
        assertEquals(3, map.band(map.route.get(1), "fuel"));
        assertEquals(4, map.band(map.route.get(1), "alt"));
        assertEquals("8,3–12,5", map.legend("fuel", false, false)[3]);
        assertEquals("8–12", map.legend("fuel", true, false)[3]);
        assertEquals(14, map.snapshot.zoom);
        assertEquals(12345.25, map.snapshot.x, .0001);
    }

    @Test public void wrapsTheAntimeridianAndFollowsTheLiveCarOnLongRoutes() throws Exception {
        NativeRouteMapData crossing = new NativeRouteMapData(new JSONObject().put("route", new JSONArray()
                .put(new JSONArray().put(0).put(179.98))
                .put(new JSONArray().put(0).put(-179.98))));
        NativeRouteMapData.Camera fit = crossing.fit(640, 400, 32, false);
        assertTrue(fit.zoom >= 13);
        assertTrue(Math.abs(crossing.route.get(0).x - crossing.route.get(1).x) < 0.1);

        NativeRouteMapData longTrip = new NativeRouteMapData(new JSONObject().put("route", new JSONArray()
                .put(new JSONArray().put(0).put(0))
                .put(new JSONArray().put(0).put(3))));
        NativeRouteMapData.Camera live = longTrip.fit(640, 400, 32, true);
        assertEquals(13, live.zoom);
        assertEquals(TripMapMath.worldX(3, 13), live.x, .001);
        assertTrue(longTrip.fit(640, 400, 32, false).zoom < 13);
    }

    @Test public void hitTestingFollowsTheRouteAcrossRepeatedCopiesOfTheWorld() throws Exception {
        JSONArray route = new JSONArray()
                .put(new JSONArray().put(0).put(179.99))
                .put(new JSONArray().put(0).put(-179.99));
        JSONArray stops = new JSONArray()
                .put(new JSONObject().put("lat", 0).put("lon", -179.99).put("kind", "charge"));
        NativeRouteMapData map = new NativeRouteMapData(new JSONObject().put("route", route).put("stops", stops));
        NativeRouteMapData.Mark mark = map.marks.get(0);
        int zoom = 13;
        double world = Math.scalb((double) TripMapMath.TILE, zoom);
        for (int copy = -2; copy <= 2; copy++) {
            NativeRouteMapData.Camera camera = new NativeRouteMapData.Camera(zoom,
                    Math.scalb(mark.x, zoom) + world * copy, Math.scalb(mark.y, zoom));
            assertEquals(world * copy, map.worldOffset(camera), .001);
            assertSame(mark, map.markAt(camera, 640, 400, 320, 200, 18, true, true));
        }
    }

    @Test public void overlappingMarksChooseTheClosestVisibleMarkAndRespectLayerOrderAtATie() throws Exception {
        NativeRouteMapData map = new NativeRouteMapData(new JSONObject().put("route", elevations(0, 0)));
        map.marks.clear();
        int zoom = 13;
        double anchor = 128;
        double ninePixels = Math.scalb(9d, -zoom);
        NativeRouteMapData.Mark refill = new NativeRouteMapData.Mark(anchor, anchor, 0, "", "Abastecimento", false);
        NativeRouteMapData.Mark charge = new NativeRouteMapData.Mark(anchor + ninePixels, anchor, 0, "", "Recarga", false);
        NativeRouteMapData.Mark halt = new NativeRouteMapData.Mark(anchor, anchor, 0, "", "Parada", true);
        NativeRouteMapData.Mark onlyHalt = new NativeRouteMapData.Mark(anchor - 4 * ninePixels, anchor, 0, "", "Parada", true);
        map.marks.add(refill);
        map.marks.add(charge);
        map.marks.add(halt);
        map.marks.add(onlyHalt);
        NativeRouteMapData.Camera camera =
                new NativeRouteMapData.Camera(zoom, Math.scalb(anchor, zoom), Math.scalb(anchor, zoom));
        assertSame(refill, map.markAt(camera, 640, 400, 320, 200, 18, true, true));
        assertSame(charge, map.markAt(camera, 640, 400, 329, 200, 18, true, true));
        assertSame(onlyHalt, map.markAt(camera, 640, 400, 284, 200, 18, true, true));
        assertNull(map.markAt(camera, 640, 400, 284, 200, 18, true, false));
        assertNull(map.markAt(camera, 640, 400, 284, 200, 18, false, true));
    }

    @Test public void liveRefreshKeepsTheTappedStopAtASharedLocation() throws Exception {
        JSONObject refill = new JSONObject().put("kind", "refuel").put("t", 200000).put("lat", 0).put("lon", 0);
        JSONObject charge = new JSONObject().put("kind", "charge").put("t", 200000).put("lat", 0).put("lon", 0)
                .put("amount", 15);
        JSONObject trip = new JSONObject().put("points", new JSONArray().put(point(100000, 15)).put(point(110000, 15)))
                .put("stops", new JSONArray().put(refill).put(charge));
        NativeRouteMapData map = new NativeRouteMapData(trip);
        NativeRouteMapData.Mark tapped = map.markAt(map.fit(640, 400, 32, true), 640, 400, 320, 200, 18, false, false);
        assertSame(map.marks.get(1), tapped);
        charge.put("amount", 20);
        NativeRouteMapData updated = new NativeRouteMapData(trip);
        NativeRouteMapData.Mark selected = updated.restoreSelection(tapped, false, false);
        assertSame(updated.marks.get(1), selected);
        assertTrue(selected.text.contains("+20%"));
        trip.put("stops", new JSONArray().put(charge).put(refill));
        NativeRouteMapData reordered = new NativeRouteMapData(trip);
        assertSame(reordered.marks.get(0), reordered.restoreSelection(tapped, true, true));
        charge.put("t", 300000);
        assertNull(new NativeRouteMapData(trip).restoreSelection(tapped, true, true));
    }

    @Test public void repeatedHaltsKeepTheirOwnDurationOnlyWhileVisible() throws Exception {
        JSONArray points = new JSONArray();
        for (int i = 0; i <= 3; i++) points.put(point(100000 + i * 10000, 0));
        points.put(point(140000, 30));
        for (int i = 0; i <= 3; i++) points.put(point(150000 + i * 10000, 0));
        JSONObject trip = new JSONObject().put("points", points);
        NativeRouteMapData map = new NativeRouteMapData(trip);
        NativeRouteMapData.Mark second = map.marks.get(1);
        points.put(point(190000, 0));
        NativeRouteMapData updated = new NativeRouteMapData(trip);
        assertSame(updated.marks.get(1), updated.restoreSelection(second, true, true));
        assertEquals("Parada · 40 s", updated.marks.get(1).text);
        assertNull(updated.restoreSelection(second, false, true));
        assertNull(updated.restoreSelection(second, true, false));
    }

    @Test public void aPinchThatSnapsBackDoesNotDisableLiveFollow() {
        NativeRouteMapData.Camera start = new NativeRouteMapData.Camera(13, 100000, 350000);
        int snapped = NativeRouteMapData.pinchZoom(13, 1.1f);
        assertFalse(start.movedTo(start.anchored(snapped, 800, 400, 500, 140, 500, 140)));
        assertFalse(start.movedTo(start.anchored(snapped, 800, 400, 500, 140, 512, 128)));
        assertTrue(start.movedTo(start.anchored(snapped, 800, 400, 500, 140, 513, 140)));
        assertTrue(start.movedTo(start.anchored(snapped, 800, 400, 500, 140, 500, 127)));
        assertTrue(start.movedTo(start.anchored(14, 800, 400, 500, 140, 500, 140)));
    }

    @Test public void snapZoomKeepsThePinchAnchorBelowTheMovingFingers() {
        NativeRouteMapData.Camera camera = new NativeRouteMapData.Camera(13, 100000, 350000);
        NativeRouteMapData.Camera next = camera.anchored(14, 800, 400, 500, 140, 470, 200);
        assertEquals(14, NativeRouteMapData.pinchZoom(13, 1.61f));
        assertEquals(13, NativeRouteMapData.pinchZoom(13, 1.28f));
        assertEquals(18, NativeRouteMapData.pinchZoom(18, 3f));
        assertEquals(13, NativeRouteMapData.pinchZoom(13, Float.POSITIVE_INFINITY));
        assertEquals(13, NativeRouteMapData.pinchZoom(13, 0));
        assertEquals((100000 + 500 - 400) * 2, next.x + 470 - 400, .001);
        assertEquals((350000 + 140 - 200) * 2, next.y + 200 - 200, .001);
    }

    @Test public void fuelBandEdgesMatchBothLegendsAndLeaveEngineOffUncolored() throws Exception {
        NativeRouteMapData map = new NativeRouteMapData(new JSONObject());
        assertEquals(-1, map.band(fix(50, 0, 0, 6), "fuel"));
        assertEquals(-1, map.band(fix(50, 0, 1, 0), "fuel"));
        assertEquals(-1, map.band(fix(50, 0, 1, Double.POSITIVE_INFINITY), "fuel"));
        assertEquals(3, map.band(fix(0, 0, 4, 0), "fuel"));
        assertEquals(1, map.band(fix(50, 0, 1, 4.99), "fuel"));
        assertEquals(2, map.band(fix(50, 0, 1, 5), "fuel"));
        assertEquals(3, map.band(fix(50, 0, 1, 8), "fuel"));
        assertEquals(4, map.band(fix(50, 0, 1, 12), "fuel"));
        assertEquals(null, map.legend("fuel", true, false)[0]);
        assertEquals("< 5 L/100 km", map.legend("fuel", true, false)[1]);
        assertEquals("> 20 km/L", map.legend("fuel", false, false)[1]);
        assertEquals("≥ 12 L/100 km", map.legend("fuel", true, false)[4]);
        assertEquals("≤ 8,3 km/L", map.legend("fuel", false, false)[4]);
    }

    @Test public void electricBandsKeepRegenerationAtRestAndUseTheSameThresholdInEitherUnit() throws Exception {
        NativeRouteMapData map = new NativeRouteMapData(new JSONObject());
        assertEquals(0, map.band(fix(0, -.1, 0, 0), "ev"));
        assertEquals(-1, map.band(fix(9.99, .9, 0, 0), "ev"));
        assertEquals(1, map.band(fix(10, .9, 0, 0), "ev"));
        assertEquals(2, map.band(fix(100, 10, 0, 0), "ev"));
        assertEquals(3, map.band(fix(100, 20, 0, 0), "ev"));
        assertEquals(4, map.band(fix(100, 35, 0, 0), "ev"));
        assertEquals("≥ 35 kWh/100 km", map.legend("ev", false, false)[4]);
        assertEquals("≤ 2,9 km/kWh", map.legend("ev", false, true)[4]);
        assertEquals(4, map.band(fix(110, 0, 0, 0), "speed"));
        assertEquals(-1, map.band(fix(-1, 0, 0, 0), "speed"));
        assertEquals("≥ 110 km/h", map.legend("speed", false, false)[4]);
    }

    @Test public void legendWrapsAndCentersItemsWithoutDroppingBands() {
        NativeRouteMapData.LegendLayout layout = new NativeRouteMapData.LegendLayout(
                new float[]{0, 93, 34, 47, 110}, 135);
        assertEquals(3, layout.count);
        assertEquals(127, layout.width, .001);
        assertEquals(-1, layout.row[0]);
        assertEquals(0, layout.row[1]);
        assertEquals(0, layout.row[2]);
        assertEquals(1, layout.row[3]);
        assertEquals(2, layout.row[4]);
        assertEquals(40, layout.x[3], .001);
        assertEquals(8.5, layout.x[4], .001);
    }

    @Test public void appliesFiveRelativeAltitudeBandsAndKeepsFlatTripsNeutral() throws Exception {
        NativeRouteMapData route = new NativeRouteMapData(new JSONObject().put("route", elevations(80, 81, 82, 83, 84, 85)));
        assertEquals(0, route.band(route.route.get(0), "alt"));
        assertEquals(1, route.band(route.route.get(1), "alt"));
        assertEquals(4, route.band(route.route.get(5), "alt"));
        assertEquals("≥ 84 m", route.legend("alt", false, false)[4]);
        NativeRouteMapData flat = new NativeRouteMapData(new JSONObject().put("route", elevations(80, 84)));
        assertEquals(2, flat.band(flat.route.get(0), "alt"));
        assertEquals("82 m", flat.legend("alt", false, false)[2]);
        NativeRouteMapData absent = new NativeRouteMapData(new JSONObject());
        assertEquals("Sem altitude", absent.legend("alt", false, false)[2]);
        assertEquals(-1, absent.band(fix(0, 0, 0, 0), "alt"));
    }

    @Test public void capsLiveStreetZoomAndParsesLegacySnapshotWhitespace() throws Exception {
        NativeRouteMapData close = new NativeRouteMapData(new JSONObject().put("route", elevations(80, 81))
                .put("snapshotView", " 16, 234.5 , 124.5 "));
        assertEquals(18, close.fit(640, 400, 32, false).zoom);
        assertEquals(16, close.fit(640, 400, 32, true).zoom);
        assertEquals(16, close.snapshot.zoom);
        assertEquals(234.5, close.snapshot.x, .0001);
    }

    @Test public void loadsSavedFramesWhoseOriginIsInThePreviousWorld() throws Exception {
        NativeRouteMapData map = new NativeRouteMapData(new JSONObject().put("snapshotView", "15,-320.000,4194104.000"));
        assertEquals(15, map.snapshot.zoom);
        assertEquals(-320, map.snapshot.x, .001);
        assertEquals(4194104, map.snapshot.y, .001);
    }

    private static NativeRouteMapData.Fix fix(double speed, double kW, int fuelMode, double fuel) {
        return new NativeRouteMapData.Fix(0, 0, speed, kW, fuelMode, fuel, 100);
    }

    private static JSONArray elevations(double... altitudes) throws Exception {
        JSONArray route = new JSONArray();
        for (int i = 0; i < altitudes.length; i++) {
            route.put(new JSONArray().put(0).put(i * .0001).put(0).put(0).put(0).put(0).put(altitudes[i]));
        }
        return route;
    }

    @Test public void dropsMissingCoordinatesAndUsesTimeToDistinguishBriefPausesFromHalts() throws Exception {
        JSONArray points = new JSONArray();
        for (int i = 0; i <= 35; i++) points.put(point(100000 + i * 1000, 2));
        points.put(new JSONArray().put(136000L).put(JSONObject.NULL).put(0));
        points.put(point(137000L, 25));
        points.put(point(138000L, 1));
        points.put(point(139000L, 1));
        JSONArray stops = new JSONArray().put(new JSONObject().put("kind", "charge").put("amount", 23)
                .put("before", 19).put("after", 42).put("lat", 0).put("lon", 0));
        NativeRouteMapData map = new NativeRouteMapData(new JSONObject().put("points", points).put("stops", stops));
        assertEquals(39, map.route.size());
        assertEquals(2, map.marks.size());
        assertEquals("Recarga · +23% · 19% → 42%", map.marks.get(0).text);
        assertEquals("Parada · 35 s", map.marks.get(1).text);
    }

    private static JSONArray point(long time, int speed) {
        return new JSONArray().put(time).put(0).put(0).put(0).put(speed);
    }
}
