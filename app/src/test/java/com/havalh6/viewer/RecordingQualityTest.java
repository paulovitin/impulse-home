package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class RecordingQualityTest {
    @Test
    public void theBadgeGoesByTheShortSide() {
        assertEquals("FULL HD", RecordingPlayer.qualityLabel(1920, 1080));
        assertEquals("FULL HD", RecordingPlayer.qualityLabel(1080, 1920));
        assertEquals("HD", RecordingPlayer.qualityLabel(1280, 720));
        assertEquals("SD", RecordingPlayer.qualityLabel(640, 360));
        assertEquals("SD", RecordingPlayer.qualityLabel(1280, 719));
        assertEquals("", RecordingPlayer.qualityLabel(0, 720));
    }
}
