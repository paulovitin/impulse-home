package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TripMapMathTest {
    @Test
    public void projectionMatchesTheSlippyMapConvention() {
        assertEquals(128.0, TripMapMath.worldX(0, 0), 1e-9);
        assertEquals(256.0, TripMapMath.worldX(180, 0), 1e-9);
        assertEquals(0.0, TripMapMath.worldX(-180, 0), 1e-9);
        assertEquals(128.0, TripMapMath.worldY(0, 0), 1e-9);
        assertEquals(0.0, TripMapMath.worldY(TripMapMath.MAX_LAT, 0), 1e-3);
        // Zoom doubles the world.
        assertEquals(2 * TripMapMath.worldX(-43.1, 11), TripMapMath.worldX(-43.1, 12), 1e-6);
        // North is up: a more southerly point has a larger y.
        assertTrue(TripMapMath.worldY(-23.0, 10) > TripMapMath.worldY(-22.9, 10));
    }

    @Test
    public void aOneKilometreTripIsFramedAtStreetZoom() {
        // ~1 km north-south at this latitude.
        int z = snapshot(-22.909, -22.900, -43.101, -43.100).zoom;
        assertTrue("got z" + z, z >= 14 && z <= 16);
    }

    @Test
    public void aLongTripZoomsOutUntilItFits() {
        // Rio de Janeiro to São Paulo.
        TripMapMath.Frame frame = snapshot(-23.55, -22.90, -46.63, -43.20);
        int z = frame.zoom;
        assertTrue("got z" + z, z >= 6 && z <= 8);
        double dx = TripMapMath.worldX(-43.20, z) - TripMapMath.worldX(-46.63, z);
        assertTrue(dx <= 640 - 72);
        double wider = TripMapMath.worldX(-43.20, z + 1) - TripMapMath.worldX(-46.63, z + 1);
        assertTrue("one zoom closer would not fit", wider > 640 - 72);
        assertEquals((TripMapMath.worldX(-46.63, z) + TripMapMath.worldX(-43.20, z)) / 2 - 320, frame.x, 1e-6);
        assertEquals((TripMapMath.worldY(-23.55, z) + TripMapMath.worldY(-22.90, z)) / 2 - 200, frame.y, 1e-6);
    }

    @Test
    public void aSinglePointUsesTheClosestZoom() {
        assertEquals(17, snapshot(-22.9, -22.9, -43.1, -43.1).zoom);
    }

    @Test
    public void crossingTheDateLineInEitherDirectionKeepsBothSidesAtStreetZoom() {
        TripMapMath.Frame east = snapshot(0, .0005, 179.99, -179.99);
        TripMapMath.Frame west = snapshot(.0005, 0, -179.99, 179.99);
        assertEquals(15, east.zoom);
        assertEquals(east.zoom, west.zoom);
        int world = TripMapMath.TILE << east.zoom;
        assertEquals(world - 320, east.x, 1e-6);
        assertEquals(-320, west.x, 1e-6);
        assertEquals(east.y, west.y, 1e-6);
        assertEquals((1 << east.zoom) - 1, TripMapMath.wrapTileX(-1, east.zoom));
        assertEquals(0, TripMapMath.wrapTileX(1 << east.zoom, east.zoom));
    }

    private static TripMapMath.Frame snapshot(double firstLat, double lastLat, double firstLon, double lastLon) {
        return TripMapMath.snapshotFrame(new double[]{firstLat, lastLat}, new double[]{firstLon, lastLon},
                640, 400, 36, 3, 17);
    }
}
