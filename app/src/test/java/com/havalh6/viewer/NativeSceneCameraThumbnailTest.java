package com.havalh6.viewer;

import org.junit.Test;

import java.nio.ByteBuffer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNull;

public class NativeSceneCameraThumbnailTest {
    @Test public void thumbnailPreservesFilamentReadbackRowsAndDropsColorInTransparentTexels() {
        ByteBuffer topDown = ByteBuffer.wrap(new byte[] {
                (byte) 255, 0, 0, (byte) 255, 18, 25, 30, 0,
                0, 110, 0, 90, 0, 0, (byte) 255, (byte) 255
        });
        assertArrayEquals(new int[] {0xffff0000, 0, 0x5a006e00, 0xff0000ff},
                NativeSceneCameraThumbnail.uprightPixels(topDown, 2, 2));
    }

    @Test public void batteryDiagnosticPreservesTheHaloBeyondTheCore() {
        ByteBuffer raw = ByteBuffer.wrap(new byte[] {0, 5, 0, 0, 0, 14, 0, 115});
        assertArrayEquals(new int[] {0x00000500, 0x73000e00},
                NativeSceneCameraThumbnail.uprightPixels(raw, 2, 1, true));
        assertArrayEquals(new int[] {0, 0x73000e00},
                NativeSceneCameraThumbnail.uprightPixels(raw, 2, 1));
        assertNull(NativeSceneCameraThumbnail.uprightPixels(ByteBuffer.allocate(8), 2, 1, true));
    }

    @Test public void emptyFrameDoesNotReplacePresetLabelWithBlankTile() {
        assertNull(NativeSceneCameraThumbnail.uprightPixels(ByteBuffer.allocate(16), 2, 2));
    }
}
