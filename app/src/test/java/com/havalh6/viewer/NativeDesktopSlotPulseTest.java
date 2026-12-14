package com.havalh6.viewer;

import org.junit.Test;

import static com.havalh6.viewer.NativeDesktopWidgetPlacement.Mode.ADD;
import static com.havalh6.viewer.NativeDesktopWidgetPlacement.Mode.MOVE;
import static com.havalh6.viewer.NativeDesktopWidgetPlacement.Mode.RESIZE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeDesktopSlotPulseTest {
    @Test public void matchesTheAddSlotPulseWithoutAnimatingMoveOrResize() {
        assertEquals(1400L, NativeDesktopSlotPulse.HALF_PERIOD_MS * 2L);
        assertEquals(.72f, NativeDesktopSlotPulse.DIM_ALPHA, 0f);
        assertTrue(NativeDesktopSlotPulse.shouldPulse(ADD, true, true, 5));
        assertFalse(NativeDesktopSlotPulse.shouldPulse(MOVE, true, true, 5));
        assertFalse(NativeDesktopSlotPulse.shouldPulse(RESIZE, true, true, 5));
    }

    @Test public void skipsThePulseInTheBackgroundWithAnimationsOffOrWithNoTarget() {
        assertFalse(NativeDesktopSlotPulse.shouldPulse(ADD, false, true, 5));
        assertFalse(NativeDesktopSlotPulse.shouldPulse(ADD, true, false, 5));
        assertFalse(NativeDesktopSlotPulse.shouldPulse(ADD, true, true, 0));
    }
}
