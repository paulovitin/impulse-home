package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;

public class TripMediaTest {
    /** Minutes after 05/12 00:00, so the car's real times read as they were. */
    private static long at(int day, int h, int m, int s) {
        return ((day - 5) * 24L * 3600 + h * 3600L + m * 60L + s) * 1000L;
    }

    // The car's trips on 05-06/12 (trips.db, 2026-12-06), times to the second.
    private static final TripMedia.Trip LONG = new TripMedia.Trip(at(5, 11, 20, 35), at(5, 13, 46, 31), 142);
    private static final TripMedia.Trip T1357 = new TripMedia.Trip(at(5, 13, 57, 7), at(5, 14, 13, 3), 7);
    private static final TripMedia.Trip T1634 = new TripMedia.Trip(at(5, 16, 34, 28), at(5, 16, 59, 25), 7);
    private static final TripMedia.Trip T1917 = new TripMedia.Trip(at(5, 19, 17, 34), at(5, 19, 33, 10), 6);
    private static final TripMedia.Trip T2211 = new TripMedia.Trip(at(5, 22, 11, 31), at(5, 22, 19, 41), 3);
    private static final TripMedia.Trip PARK = new TripMedia.Trip(at(6, 8, 54, 14), at(6, 11, 53, 28), 0);
    private static final List<TripMedia.Trip> TRIPS = Arrays.asList(LONG, T1357, T1634, T1917, T2211, PARK);

    private static TripMedia.Trip trip(long start, long end) {
        return TripMedia.tripFor(start, end, TRIPS);
    }

    @Test
    public void theCarsRecordingsLandInTheirTrips() {
        assertSame(LONG, trip(at(5, 13, 18, 50), at(5, 13, 45, 50)));
        assertSame(T1357, trip(at(5, 13, 57, 14), at(5, 14, 13, 14)));
        assertSame(T1634, trip(at(5, 16, 34, 43), at(5, 16, 55, 43)));
        assertSame(T1634, trip(at(5, 16, 57, 23), at(5, 16, 58, 23)));
        assertSame(T1917, trip(at(5, 19, 17, 36), at(5, 19, 34, 36)));
        assertSame(PARK, trip(at(6, 8, 54, 23), at(6, 9, 0, 23)));
        assertSame(PARK, trip(at(6, 9, 1, 46), at(6, 9, 4, 46)));
    }

    @Test
    public void aClipAfterEveryTripIsOutside() {
        assertNull(trip(at(6, 11, 56, 57), at(6, 11, 57, 57)));
        assertNull(TripMedia.tripFor(0, 1000, Collections.emptyList()));
    }

    @Test
    public void aRecordingAcrossTwoTripsGoesToTheLongerOverlap() {
        // 13:40 to 14:05 spans the end of the long trip (6 min) and the start of 13:57 (8 min).
        assertSame(T1357, trip(at(5, 13, 40, 0), at(5, 14, 5, 0)));
    }

    @Test
    public void justTouchingIsNotOverlapping() {
        assertEquals(0, TripMedia.overlap(0, 10, 10, 20));
        assertNull(trip(T2211.end, T2211.end + 60_000));
    }

    @Test
    public void coverageCountsOnlyTimeInsideTheTrip() {
        // The long trip has 27 of its 146 minutes on video.
        long ms = TripMedia.covered(LONG, Collections.singletonList(
                new long[]{at(5, 13, 18, 50), at(5, 13, 45, 50)}));
        assertEquals(27, ms / 60_000);
        assertEquals(0, TripMedia.covered(LONG, Collections.singletonList(new long[]{0, at(5, 11, 0, 0)})));
    }

    @Test
    public void videoIsSummedPerTripAndOutsideClipsAreLeftOut() {
        Map<Long, long[]> v = TripMedia.videoByTrip(Arrays.asList(
                new long[]{at(6, 11, 56, 57), at(6, 11, 57, 57)},
                new long[]{at(5, 16, 57, 23), at(5, 16, 58, 23)},
                new long[]{at(5, 16, 34, 43), at(5, 16, 55, 43)},
                new long[]{at(5, 13, 18, 50), at(5, 13, 45, 50)}), TRIPS);
        assertEquals(2, v.size());
        assertEquals(Arrays.asList(LONG.start, T1634.start), new ArrayList<>(v.keySet()));
        long[] t = v.get(T1634.start);
        assertEquals(at(5, 16, 34, 43), t[0]);
        assertEquals(at(5, 16, 58, 23), t[1]);
        assertEquals(22, t[2] / 60_000);
        assertTrue(TripMedia.videoByTrip(Collections.emptyList(), TRIPS).isEmpty());
    }

    @Test
    public void zeroKmForHoursIsParked() {
        assertTrue(PARK.parked());
        assertFalse(T2211.parked());
        // A short hop at walking pace, under ten minutes: still a trip.
        assertFalse(new TripMedia.Trip(0, 5 * 60_000, 0.2).parked());
    }
}
