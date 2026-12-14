package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class NativeDesktopThumbnailTest {
    @Test public void carGapStaysInItsOriginalPositionInTheThumbnail() {
        NativeDesktopThumbnail region = NativeDesktopThumbnail.crop(300, 138, 1560, 580, 1920, 720, 224, 84);
        assertNotNull(region);
        assertEquals(35, region.left);
        assertEquals(16, region.top);
        assertEquals(182, region.right);
        assertEquals(68, region.bottom);
        assertEquals(300f / 1920, region.relativeLeft, .00001f);
        assertEquals(1560f / 1920, region.relativeRight, .00001f);
        assertEquals(16f / 84, region.relativeTop, .00001f);
        assertEquals(68f / 84, region.relativeBottom, .00001f);
    }

    @Test public void clipsOverscanAndPreservesATinyRegion() {
        NativeDesktopThumbnail full = NativeDesktopThumbnail.crop(-50, -20, 2100, 800, 1920, 720, 224, 84);
        assertNotNull(full);
        assertEquals(0, full.left);
        assertEquals(0, full.top);
        assertEquals(224, full.right);
        assertEquals(84, full.bottom);
        NativeDesktopThumbnail lastPixel = NativeDesktopThumbnail.crop(1919, 719, 1920, 720, 1920, 720, 224, 84);
        assertNotNull(lastPixel);
        assertEquals(223, lastPixel.left);
        assertEquals(83, lastPixel.top);
        assertEquals(224, lastPixel.right);
        assertEquals(84, lastPixel.bottom);
    }

    @Test public void rejectsInvalidOrInaccessibleAreas() {
        assertNull(NativeDesktopThumbnail.crop(100, 100, 100, 101, 1920, 720, 224, 84));
        assertNull(NativeDesktopThumbnail.crop(-30, 100, -10, 400, 1920, 720, 224, 84));
        assertNull(NativeDesktopThumbnail.crop(0, 0, 100, 100, 0, 720, 224, 84));
        assertNull(NativeDesktopThumbnail.crop(0, 0, 100, 100, 1920, 720, 224, 0));
    }
}
