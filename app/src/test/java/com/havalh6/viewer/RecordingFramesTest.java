package com.havalh6.viewer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public class RecordingFramesTest {
    @Test
    public void framesSpreadEvenlyOverTheClips() {
        List<long[]> f = RecordingFrames.spread(new long[]{60_000, 60_000, 0, 120_000}, 4);
        assertEquals(4, f.size());
        assertArrayEquals(new long[]{0, 30_000}, f.get(0));
        assertArrayEquals(new long[]{1, 30_000}, f.get(1));
        assertArrayEquals(new long[]{3, 30_000}, f.get(2));
        assertArrayEquals(new long[]{3, 90_000}, f.get(3));
    }

    @Test
    public void aPageHoldsOnlyTheFramesNotSentYet() {
        List<String> urls = java.util.Arrays.asList("a", "b", "c");
        List<Integer> at = java.util.Arrays.asList(0, 4, 2);
        assertEquals("{\"state\":\"busy\",\"n\":6,\"at\":[0,4,2],\"frames\":[\"a\",\"b\",\"c\"]}", RecordingFrames.page(false, 6, urls, at, 0));
        assertEquals("{\"state\":\"busy\",\"n\":6,\"at\":[2],\"frames\":[\"c\"]}", RecordingFrames.page(false, 6, urls, at, 2));
        assertEquals("{\"state\":\"done\",\"n\":6,\"at\":[],\"frames\":[]}", RecordingFrames.page(true, 6, urls, at, 3));
    }

    @Test
    public void theWholeTripFirstThenTheGapsHalvedAndEachOnce() {
        assertArrayEquals(new int[]{0, 1, 2, 3, 4, 5, 6, 7, 8, 9}, RecordingFrames.order(10));
        int[] o = RecordingFrames.order(240);
        assertEquals(0, o[0]);
        assertEquals("first pass every 8th, the whole trip", 232, o[29]);
        assertEquals(4, o[30]);
        boolean[] seen = new boolean[240];
        for (int i : o) {
            assertTrue(!seen[i]);
            seen[i] = true;
        }
        assertArrayEquals(new int[]{0}, RecordingFrames.order(1));
        assertEquals(0, RecordingFrames.order(0).length);
    }

    @Test
    public void aShortVideoHasFewerFrames() {
        assertEquals(1, RecordingFrames.count(500));
        assertEquals(4, RecordingFrames.count(20_000));
        assertEquals(240, RecordingFrames.count(1_200_000));
        assertEquals(720, RecordingFrames.count(3_600_000));
        assertEquals(720, RecordingFrames.count(7_200_000));
    }

    @Test
    public void noLengthNoFrames() {
        assertTrue(RecordingFrames.spread(new long[]{}, 12).isEmpty());
        assertTrue(RecordingFrames.spread(new long[]{0, -5}, 12).isEmpty());
    }
}
