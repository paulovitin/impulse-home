package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.TimeZone;

public class TripListTest {
    private static final long DAY = 86_400_000L;
    private static final long NOW = 1_796_930_000_000L;

    private static TripList.Item trip(long start, long minutes, double km, String a, String b) {
        return new TripList.Item(start, start + minutes * 60_000, km, a, b, TripList.NO_VIDEO);
    }

    private final List<TripList.Item> all = Arrays.asList(
            trip(NOW - DAY, 20, 5, "A", "B"),
            trip(NOW - 7 * DAY, 20, 5, "A", "B"),
            trip(NOW - 7 * DAY - 1, 20, 5, "A", "B"),
            trip(NOW - 60 * DAY, 20, 5, "A", "B"));

    @Test
    public void periodsAreRollingAndKeepTheOrder() {
        assertEquals(2, TripList.inPeriod(all, TripList.WEEK, NOW).size());
        assertEquals(3, TripList.inPeriod(all, TripList.MONTH, NOW).size());
        assertEquals(all, TripList.inPeriod(all, TripList.ALL, NOW));
    }

    @Test
    public void thePeriodWidensOnlyToShowTheTripPlaying() {
        assertEquals(TripList.WEEK, TripList.showing(all, TripList.WEEK, NOW, all.get(0).start));
        assertEquals(TripList.MONTH, TripList.showing(all, TripList.WEEK, NOW, all.get(2).start));
        assertEquals(TripList.ALL, TripList.showing(all, TripList.WEEK, NOW, all.get(3).start));
        assertEquals(TripList.MONTH, TripList.showing(all, TripList.MONTH, NOW, all.get(0).start));
        assertEquals("an unknown trip changes nothing", TripList.WEEK, TripList.showing(all, TripList.WEEK, NOW, 5));
    }

    @Test
    public void rowsReadShort() {
        assertEquals("A → B", TripList.title(all.get(0)));
        assertEquals("A", TripList.title(trip(0, 20, 5, "A", "A")));
        assertEquals("— → B", TripList.title(trip(0, 20, 5, null, "B")));
        assertEquals("Viagem", TripList.title(trip(0, 20, 5, null, null)));
        assertEquals("Parado", TripList.title(trip(0, 20, 0.04, "A", "A")));
        TimeZone utc = TimeZone.getTimeZone("UTC");
        assertEquals("qui 01/01 · 00:00 · 12 km · 1h39", TripList.meta(trip(0, 99, 12, "A", "A"), utc));
        assertEquals("qui 01/01 · 00:00 · 5,3 km · 9 min", TripList.meta(trip(0, 9, 5.26, "A", "A"), utc));
    }
}
