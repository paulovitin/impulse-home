package com.havalh6.viewer;

/**
 * Says whether the car is driving in the city or on the road, from the speed
 * pattern alone: the car publishes no road type or speed limit. A plain speed
 * threshold would read a fast avenue as a highway, so road needs a sustained
 * speed with no recent stop, and leaving it needs a sustained slowdown or a stop.
 * See docs/features/city-and-road-consumption.md.
 */
final class RoadClassifier {
    // Tunables. All provisional until measured on real drives.
    static final double ROAD_ENTER_KMH = 70;
    static final long ROAD_ENTER_MS = 30_000L;
    static final long ROAD_NO_STOP_MS = 60_000L;
    static final double ROAD_EXIT_KMH = 55;
    static final long ROAD_EXIT_MS = 20_000L;

    /** Samples further apart than this are a gap, not driving: stopped ones come every 10 s. */
    static final long REPLAY_MAX_STEP_MS = 15_000L;

    private boolean road;
    private long fastMs;
    private long slowMs;
    private long sinceStopMs;

    /** The class at each stored sample, for colouring a saved route. NaN speed keeps the last class. */
    static boolean[] replay(long[] times, double[] speeds) {
        RoadClassifier c = new RoadClassifier();
        boolean[] out = new boolean[times.length];
        boolean on = false;
        for (int i = 1; i < times.length; i++) {
            long dt = times[i] - times[i - 1];
            if (dt > REPLAY_MAX_STEP_MS || dt < 0) {
                c.reset();
                on = false;
            } else if (!Double.isNaN(speeds[i])) {
                on = c.advance(speeds[i], dt);
            }
            out[i] = on;
        }
        return out;
    }

    /** Forgets the pattern: a new trip, or a restart, begins in the city. */
    void reset() {
        road = false;
        fastMs = 0;
        slowMs = 0;
        sinceStopMs = 0;
    }

    /** Advances by {@code dtMs} driven at {@code kmh}; true when that stretch is road. */
    boolean advance(double kmh, long dtMs) {
        if (kmh < TripEngine.MOVING_KMH) {
            reset();
            return false;
        }
        sinceStopMs += dtMs;
        fastMs = kmh >= ROAD_ENTER_KMH ? fastMs + dtMs : 0;
        slowMs = kmh < ROAD_EXIT_KMH ? slowMs + dtMs : 0;
        if (!road && fastMs >= ROAD_ENTER_MS && sinceStopMs >= ROAD_NO_STOP_MS) road = true;
        else if (road && slowMs >= ROAD_EXIT_MS) road = false;
        return road;
    }
}
