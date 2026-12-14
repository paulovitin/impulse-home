package com.havalh6.viewer;

import org.junit.Test;

import java.nio.ByteBuffer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class NativeSceneStudioLightTest {
    @Test public void neutralStudioHasAnHdrStripAboveAndDimmerFillBelow() {
        int size = 32;
        ByteBuffer cube = NativeSceneStudioLight.cubemap(size);
        assertEquals(6 * size * size * 3 * Float.BYTES, cube.remaining());
        assertEquals(5f, red(cube, size, 2, size / 2, size / 2), 0f);
        assertEquals(0.5f, red(cube, size, 3, size / 2, size / 2), 0f);
        assertTrue(red(cube, size, 2, size / 2, size - 1) < 0.02f);
        assertEquals(5f, red(cube, size, 2, size - 8, size / 2), 0f);
    }

    private static float red(ByteBuffer cube, int size, int face, int row, int col) {
        return cube.getFloat(((face * size + row) * size + col) * 3 * Float.BYTES);
    }
}
