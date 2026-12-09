package com.havalh6.viewer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Recordings -> trips (docs/features/trips-and-recordings.md). A recording belongs to the trip it
 * overlaps most; one that overlaps none is "Fora de viagem". Times are epoch ms on both sides: clip
 * names are local time, but CameraRecorder.startOf parses them in the car's own zone, and on the car
 * they agree with trip times to within seconds (checked 2026-12-06). Pure, so it runs in a JVM test.
 */
final class TripMedia {
    /** A trip this short in distance and this long in time is parked time, not a drive. */
    static final double PARKED_MAX_KM = 0.5;
    static final long PARKED_MIN_MS = 10 * 60_000L;

    private TripMedia() {}

    static final class Trip {
        final long start;
        final long end;
        final double km;

        Trip(long start, long end, double km) {
            this.start = start;
            this.end = Math.max(start, end);
            this.km = km;
        }

        boolean parked() {
            return km < PARKED_MAX_KM && end - start >= PARKED_MIN_MS;
        }
    }

    static long overlap(long aStart, long aEnd, long bStart, long bEnd) {
        return Math.max(0, Math.min(aEnd, bEnd) - Math.max(aStart, bStart));
    }

    /** The trip [start, end) shares most time with, or null: outside every trip. */
    static Trip tripFor(long start, long end, List<Trip> trips) {
        Trip best = null;
        long bestMs = 0;
        for (Trip t : trips) {
            long o = overlap(start, end, t.start, t.end);
            if (o > bestMs) {
                bestMs = o;
                best = t;
            }
        }
        return best;
    }

    /**
     * The trips that have video now, keyed by trip start: {first video ms, last video ms, video ms
     * inside the trip}. Recordings outside every trip are left out. Oldest trip first.
     */
    static Map<Long, long[]> videoByTrip(List<long[]> recordings, List<Trip> trips) {
        Map<Long, long[]> out = new LinkedHashMap<>();
        List<long[]> sorted = new ArrayList<>(recordings);
        sorted.sort((a, b) -> Long.compare(a[0], b[0]));
        for (long[] r : sorted) {
            Trip t = tripFor(r[0], r[1], trips);
            if (t == null) continue;
            long[] v = out.get(t.start);
            long in = overlap(r[0], r[1], t.start, t.end);
            if (v == null) {
                out.put(t.start, new long[]{r[0], r[1], in});
            } else {
                v[0] = Math.min(v[0], r[0]);
                v[1] = Math.max(v[1], r[1]);
                v[2] += in;
            }
        }
        return out;
    }

    /** How much of the trip has video: the recordings' time inside it, in ms. */
    static long covered(Trip trip, List<long[]> recordings) {
        long n = 0;
        for (long[] r : recordings) n += overlap(r[0], r[1], trip.start, trip.end);
        return n;
    }
}
