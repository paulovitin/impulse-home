package com.havalh6.viewer;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RecordingAgeTest {
    private static final long DAY = 24L * 3600_000L;
    private static final long NOW = 1_797_000_000_000L;

    @Test
    public void aClipPastTheDaysGoes() {
        assertTrue(CameraRecorder.tooOld(NOW - 8 * DAY, NOW, 7));
        assertFalse(CameraRecorder.tooOld(NOW - 6 * DAY, NOW, 7));
    }

    @Test
    public void withNoLimitNoClipIsTooOld() {
        assertFalse(CameraRecorder.tooOld(NOW - 3650 * DAY, NOW, 0));
        assertFalse(CameraRecorder.tooOld(0, NOW, 0));
    }

    @Test
    public void semLimiteIsOneOfTheChoices() {
        boolean found = false;
        for (int d : CameraRecorder.DAY_CHOICES) found |= d == 0;
        assertTrue(found);
    }
}
