package com.havalh6.viewer;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.*;

public final class NativeWidgetBlurTest {
    @Test public void smallImagesClampToEdgesAndPreserveAlpha() {
        for (int n : new int[]{1, 2, 3, 16}) {
            int[] pixels = new int[n];
            Arrays.fill(pixels, 0x906e6e6e);
            NativeWidgetBlur.apply(pixels, 1, n);
            NativeWidgetBlur.apply(pixels, n, 1);
            for (int color : pixels) assertEquals(0x906e6e6e, color);
        }
    }

    @Test public void saturationPreservesNeutralColorsAndClampsIntenseOnes() {
        int[] pixels = {0xffdc8000};
        NativeWidgetBlur.apply(pixels, 1, 1);
        assertTrue((pixels[0] >> 16 & 255) > 220);
        assertEquals(0, pixels[0] & 255);
        pixels[0] = 0xff00ffff;
        NativeWidgetBlur.apply(pixels, 1, 1);
        assertEquals(0xff00ffff, pixels[0]);
    }

    @Test public void softensHighContrastInBothDirectionsWithoutWrapping() {
        int[] pixels = new int[21 * 21];
        Arrays.fill(pixels, 0xff000000);
        int middle = 10 * 21 + 10;
        pixels[middle] = 0xffffffff;
        NativeWidgetBlur.apply(pixels, 21, 21);
        int center = pixels[middle] & 255;
        assertTrue(center > 0 && center < 255);
        for (int distance = 1; distance <= 10; distance++) {
            assertEquals(pixels[middle - distance], pixels[middle + distance]);
            assertEquals(pixels[middle - 21 * distance], pixels[middle + 21 * distance]);
        }
        assertTrue((pixels[middle + 2] & 255) > 0);
        assertTrue((pixels[middle + 42] & 255) > 0);
        assertEquals(0xff000000, pixels[middle + 7]);
        assertEquals(0xff000000, pixels[middle - 7 * 21]);
    }
}
