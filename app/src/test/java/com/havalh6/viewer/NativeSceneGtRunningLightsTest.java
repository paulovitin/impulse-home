package com.havalh6.viewer;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.zip.GZIPInputStream;

import static com.havalh6.viewer.NativeSceneGtRunningLights.AMBER;
import static com.havalh6.viewer.NativeSceneGtRunningLights.OFF;
import static com.havalh6.viewer.NativeSceneGtRunningLights.WHITE;
import static com.havalh6.viewer.NativeSceneGtRunningLights.tone;
import static com.havalh6.viewer.NativeSceneState.LEFT;
import static com.havalh6.viewer.NativeSceneState.POSITION;
import static com.havalh6.viewer.NativeSceneState.RIGHT;
import static org.junit.Assert.assertEquals;

public class NativeSceneGtRunningLightsTest {
    @Test public void indicatorChangesOnlyItsOwnHalfOfTheStrip() {
        assertEquals(WHITE, tone(POSITION, 0, LEFT));
        assertEquals(WHITE, tone(POSITION, 0, RIGHT));
        assertEquals(AMBER, tone(POSITION | LEFT, LEFT, LEFT));
        assertEquals(WHITE, tone(POSITION | LEFT, LEFT, RIGHT));
        assertEquals(OFF, tone(POSITION, LEFT, LEFT));
        assertEquals(WHITE, tone(POSITION, LEFT, RIGHT));
        assertEquals(AMBER, tone(RIGHT, RIGHT, RIGHT));
        assertEquals(OFF, tone(RIGHT, RIGHT, LEFT));
    }

    @Test public void hazardsDriveBothEmittersTogether() {
        assertEquals(AMBER, tone(POSITION | LEFT | RIGHT, LEFT | RIGHT, LEFT));
        assertEquals(AMBER, tone(POSITION | LEFT | RIGHT, LEFT | RIGHT, RIGHT));
        assertEquals(OFF, tone(POSITION, LEFT | RIGHT, LEFT));
        assertEquals(OFF, tone(POSITION, LEFT | RIGHT, RIGHT));
    }

    @Test public void bundledPackageDecompressesToTheMatcOutputLength() throws Exception {
        byte[] compressed = Base64.getDecoder().decode(NativeSceneGtRunningLights.PACKAGE);
        try (GZIPInputStream input = new GZIPInputStream(new ByteArrayInputStream(compressed))) {
            int length = 0;
            byte[] buffer = new byte[4096];
            int count;
            while ((count = input.read(buffer)) != -1) length += count;
            assertEquals(NativeSceneGtRunningLights.BINARY_SIZE, length);
        }
    }
}
