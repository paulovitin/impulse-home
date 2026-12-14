package com.havalh6.viewer;

import org.junit.Test;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import static org.junit.Assert.*;

public class NetworkInputTest {
    @Test public void theLimitIsInclusiveAndOnlyOneExtraByteIsRead() throws IOException {
        for (int limit : new int[]{0, 1, 8191, 8192, 8193, NetworkInput.GEOCODE_BYTES}) {
            byte[] value = new byte[limit];
            if (limit > 0) value[limit - 1] = 42;
            assertArrayEquals(value, NetworkInput.read(new ByteArrayInputStream(value), limit));
            ByteArrayInputStream oversized = new ByteArrayInputStream(new byte[limit + 100]);
            assertThrows(IOException.class, () -> NetworkInput.read(oversized, limit));
            assertEquals(99, oversized.available());
        }
    }

    @Test public void dimensionsAndPixelCountAreCheckedBeforeAllocation() {
        assertTrue(NetworkInput.fits(4096, 1024, NetworkInput.ART_PIXELS));
        assertTrue(NetworkInput.fits(1024, 1024, NetworkInput.TILE_PIXELS));
        assertFalse(NetworkInput.fits(1024, 1025, NetworkInput.TILE_PIXELS));
        assertFalse(NetworkInput.fits(4097, 1, NetworkInput.ART_PIXELS));
        assertFalse(NetworkInput.fits(1, 4097, NetworkInput.ART_PIXELS));
        assertFalse(NetworkInput.fits(-1, -1, NetworkInput.ART_PIXELS));
        assertFalse(NetworkInput.fits(65536, 65536, NetworkInput.ART_PIXELS));
    }
}
