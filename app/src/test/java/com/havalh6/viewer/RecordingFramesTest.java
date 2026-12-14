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
        assertEquals("{\"state\":\"busy\",\"frames\":[\"a\",\"b\",\"c\"]}", RecordingFrames.page(false, urls, 0));
        assertEquals("{\"state\":\"busy\",\"frames\":[\"c\"]}", RecordingFrames.page(false, urls, 2));
        assertEquals("{\"state\":\"done\",\"frames\":[]}", RecordingFrames.page(true, urls, 3));
    }

    @Test
    public void noLengthNoFrames() {
        assertTrue(RecordingFrames.spread(new long[]{}, 12).isEmpty());
        assertTrue(RecordingFrames.spread(new long[]{0, -5}, 12).isEmpty());
    }
}
