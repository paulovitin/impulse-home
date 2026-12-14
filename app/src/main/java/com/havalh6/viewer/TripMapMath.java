package com.havalh6.viewer;

/**
 * Web Mercator ("slippy map") pixel math for the trip map snapshot. Pure Java so
 * the projection and the zoom choice are unit-tested off the car.
 */
final class TripMapMath {
    static final int TILE = 256;
    /** Web Mercator's latitude limit: beyond this the projection runs to infinity. */
    static final double MAX_LAT = 85.05112878;

    private TripMapMath() {}

    /** World pixel x of a longitude at zoom {@code z} (0 at -180°, TILE·2^z at +180°). */
    static double worldX(double lon, int z) {
        return (lon + 180.0) / 360.0 * TILE * (1L << z);
    }

    /** World pixel y of a latitude at zoom {@code z} (0 at the north edge). */
    static double worldY(double lat, int z) {
        double r = Math.toRadians(Math.max(-MAX_LAT, Math.min(MAX_LAT, lat)));
        return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * TILE * (1L << z);
    }

    /** The copy of a zoom-zero world coordinate closest to another point on the route. */
    static double wrapNear(double x, double reference) {
        return x + Math.rint((reference - x) / TILE) * TILE;
    }

    static int wrapTileX(int x, int zoom) {
        return x & ((1 << zoom) - 1);
    }

    static final class Frame {
        final int zoom;
        final double x;
        final double y;

        Frame(int zoom, double x, double y) {
            this.zoom = zoom;
            this.x = x;
            this.y = y;
        }
    }

    /** Fits ordered fixes, carrying longitudes into the adjoining world at the date line. */
    static Frame snapshotFrame(double[] lats, double[] lons,
                               int width, int height, int pad, int minZ, int maxZ) {
        double minLat = lats[0], maxLat = lats[0];
        double previous = worldX(lons[0], 0);
        double left = previous, right = previous;
        int size = Math.min(lats.length, lons.length);
        for (int i = 1; i < size; i++) {
            minLat = Math.min(minLat, lats[i]);
            maxLat = Math.max(maxLat, lats[i]);
            previous = wrapNear(worldX(lons[i], 0), previous);
            left = Math.min(left, previous);
            right = Math.max(right, previous);
        }
        double top = worldY(maxLat, 0), bottom = worldY(minLat, 0);
        int zoom = fitProjectedZoom(right - left, bottom - top, width, height, pad, minZ, maxZ);
        return new Frame(zoom, Math.scalb((left + right) / 2, zoom) - width / 2.0,
                Math.scalb((top + bottom) / 2, zoom) - height / 2.0);
    }

    private static int fitProjectedZoom(double dx, double dy,
                                        int width, int height, int pad, int minZ, int maxZ) {
        for (int z = maxZ; z > minZ; z--) {
            if (Math.scalb(dx, z) <= width - 2 * pad && Math.scalb(dy, z) <= height - 2 * pad) return z;
        }
        return minZ;
    }
}
