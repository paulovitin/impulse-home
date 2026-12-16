package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import org.junit.Test;

/** CloudPrune: which trips go when the account is full and the driver chose APAGAR ANTIGAS. */
public class CloudPruneTest {
    private static final long MB = 1L << 20;

    private static CloudStore.Item f(String id, String name, long mb) {
        return new CloudStore.Item(id, name, mb * MB);
    }

    private static final List<CloudStore.Item> FOLDER = Arrays.asList(
            f("c", "viagem-20261203-1000.mp4", 100),
            f("a1", "viagem-20261201-0800.mp4", 300),
            f("b", "viagem-20261202-0900.mp4", 400),
            f("a2", "viagem-20261201-0800-2.mp4", 200),
            f("x", "Impulse Viagens.html", 900),
            f("y", "viagem-sem-data.mp4", 900));

    @Test
    public void theOldestTripGoesWholeAndNoMore() {
        CloudPrune.Plan p = CloudPrune.plan(FOLDER, Collections.emptySet(), 450 * MB);
        assertEquals(Arrays.asList("a1", "a2"), p.ids);
        assertEquals(Arrays.asList("viagem-20261201-0800"), p.trips);
        assertEquals(500 * MB, p.bytes);
    }

    @Test
    public void moreRoomTakesTheNextOldest() {
        CloudPrune.Plan p = CloudPrune.plan(FOLDER, Collections.emptySet(), 600 * MB);
        assertEquals(Arrays.asList("viagem-20261201-0800", "viagem-20261202-0900"), p.trips);
        assertEquals(900 * MB, p.bytes);
    }

    @Test
    public void starredTripsAndOtherFilesStay() {
        CloudPrune.Plan p = CloudPrune.plan(FOLDER, new HashSet<>(Arrays.asList("viagem-20261201-0800")), 450 * MB);
        assertEquals(Arrays.asList("b", "c"), p.ids);
        assertTrue(!p.ids.contains("x") && !p.ids.contains("y"));
    }

    @Test
    public void nothingGoesWhenItCannotMakeRoom() {
        assertTrue(CloudPrune.plan(FOLDER, Collections.emptySet(), 2_000 * MB).ids.isEmpty());
        assertTrue("it fits already", CloudPrune.plan(FOLDER, Collections.emptySet(), 0).ids.isEmpty());
    }

    @Test
    public void dropboxsRenamedCopyIsPartOfItsTrip() {
        assertEquals("viagem-20261201-0800", CloudPrune.tripOf("viagem-20261201-0800 (1).mp4"));
        assertEquals("viagem-20261201-0800", CloudPrune.tripOf("viagem-20261201-0800-3.mp4"));
        assertEquals(null, CloudPrune.tripOf("viagem-20261201.mp4"));
        assertEquals(null, CloudPrune.tripOf(null));
    }

    @Test
    public void aTripInTheCarHasTheKeyOfItsFiles() {
        long start = 1_796_000_000_000L;
        assertEquals(CloudPrune.key(start), CloudPrune.tripOf(TripExport.videoName(start, 1)));
        assertEquals(CloudPrune.key(start), CloudPrune.tripOf(TripExport.videoName(start, 2)));
    }

    @Test
    public void theNeedIsTheTripAndAMarginPastWhatIsFree() {
        long gb = 1024 * MB;
        assertEquals(gb + CloudPrune.MARGIN - gb / 2, CloudPrune.need(gb, 14 * gb + gb / 2, 15 * gb));
        assertEquals("fits", 0, CloudPrune.need(gb, gb, 15 * gb));
        assertEquals("no size known", -1, CloudPrune.need(gb, gb, 0));
    }
}
