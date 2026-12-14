package com.havalh6.viewer;

import org.iq80.snappy.Snappy;
import org.junit.Test;

import java.io.IOException;
import java.util.Arrays;
import java.util.Random;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertThrows;

public class LegacyBlockTest {
    @Test public void decodesBlocksWrittenByTheFixtureLibrary() throws IOException {
        Random random = new Random(1907);
        for (int length : new int[]{4, 59, 60, 61, 127, 128, 255, 256, 257, 4096, 65536, 65537, 1 << 20, 4 << 20}) {
            for (int pattern = 0; pattern < 3; pattern++) {
                byte[] plain = new byte[length];
                random.nextBytes(plain);
                if (pattern == 1) Arrays.fill(plain, (byte) 7);
                if (pattern == 2) for (int i = 257; i < length; i++) plain[i] = plain[i % 257];
                byte[] encoded = Snappy.compress(plain);
                byte[] file = Arrays.copyOf(new byte[]{0, 1, 2}, encoded.length + 8);
                System.arraycopy(encoded, 0, file, 3, encoded.length);
                assertArrayEquals(plain, LegacyLevelDb.decodeSnappy(file, 3, encoded.length, length));
                assertThrows(IOException.class, () -> LegacyLevelDb.decodeSnappy(file, 3, encoded.length, length - 1));
                assertThrows(IOException.class, () -> LegacyLevelDb.decodeSnappy(file, 3, encoded.length - 1, length));
            }
        }
    }

    @Test public void copyOffsetsMayOverlapForAllThreeWidths() throws IOException {
        for (byte[] encoded : new byte[][] {
                {6, 4, 'a', 'b', 1, 2},
                {6, 4, 'a', 'b', 14, 2, 0},
                {6, 4, 'a', 'b', 15, 2, 0, 0, 0}}) {
            assertArrayEquals(new byte[]{'a','b','a','b','a','b'},
                    LegacyLevelDb.decodeSnappy(encoded, 0, encoded.length, 6));
        }
    }

    @Test public void rejectsMalformedOrOversizedBlocks() {
        for (byte[] data : new byte[][] {
                {}, {-128}, {-128, -128, -128, -128, -128, 0}, {-1, -1, -1, -1, 15},
                {0}, {3, 8, 1, 2, 3}, {4}, {4, 12, 1, 2, 3}, {4, 12, 1, 2, 3, 4, 0},
                {4, 16, 1, 2, 3, 4, 5}, {4, -4, -1, -1, -1, -1},
                {4, 1, 0}, {4, 1, 1}, {4, 15, -1, -1, -1, -1}, {4, 0, 1, 1, 1}}) {
            assertThrows(IOException.class, () -> LegacyLevelDb.decodeSnappy(data, 0, data.length, Integer.MAX_VALUE));
        }
    }
}
