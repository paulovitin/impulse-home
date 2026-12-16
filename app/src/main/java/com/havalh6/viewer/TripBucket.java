package com.havalh6.viewer;

/**
 * What was driven in one kind of driving: a road class, or a speed bin. Only
 * moving time goes in, so a trip's totals minus its classes is what was used
 * standing still.
 */
final class TripBucket {
    /** Speed bins are this wide; the last one is open ended (120 km/h and up). */
    static final double BIN_KMH = 20;
    static final int BINS = 7;

    /** Integrated from speed, not the odometer: shares compare buckets with each other. */
    double km;
    long ms;
    double fuelL;
    double kwhOut;
    double kwhIn;
    double evKm;
    double iceKm;

    TripBucket() {
    }

    TripBucket(TripBucket o) {
        km = o.km;
        ms = o.ms;
        fuelL = o.fuelL;
        kwhOut = o.kwhOut;
        kwhIn = o.kwhIn;
        evKm = o.evKm;
        iceKm = o.iceKm;
    }

    static int binOf(double kmh) {
        return Math.max(0, Math.min(BINS - 1, (int) (kmh / BIN_KMH)));
    }

    static TripBucket[] bins() {
        TripBucket[] out = new TripBucket[BINS];
        for (int i = 0; i < BINS; i++) out[i] = new TripBucket();
        return out;
    }

    /** Nothing driven in it yet: the checkpoint leaves it out, and a missing one reads back empty. */
    boolean isEmpty() {
        return km == 0 && ms == 0 && fuelL == 0 && kwhOut == 0 && kwhIn == 0 && evKm == 0 && iceKm == 0;
    }

    String encode() {
        return km + "," + ms + "," + fuelL + "," + kwhOut + "," + kwhIn + "," + evKm + "," + iceKm;
    }

    /** A corrupt value leaves the bucket as it was. */
    void decode(String text) {
        String[] p = text.split(",");
        if (p.length != 7) return;
        TripBucket b = new TripBucket();
        try {
            b.km = Double.parseDouble(p[0]);
            b.ms = Long.parseLong(p[1]);
            b.fuelL = Double.parseDouble(p[2]);
            b.kwhOut = Double.parseDouble(p[3]);
            b.kwhIn = Double.parseDouble(p[4]);
            b.evKm = Double.parseDouble(p[5]);
            b.iceKm = Double.parseDouble(p[6]);
        } catch (NumberFormatException e) {
            return;
        }
        km = b.km;
        ms = b.ms;
        fuelL = b.fuelL;
        kwhOut = b.kwhOut;
        kwhIn = b.kwhIn;
        evKm = b.evKm;
        iceKm = b.iceKm;
    }
}
