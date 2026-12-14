package com.havalh6.viewer;

import org.junit.Test;

import static com.havalh6.viewer.NativeRailPress.Target.*;
import static org.junit.Assert.*;

public class NativeRailPressTest {
    private final NativeRailPress press = new NativeRailPress();

    @Test public void openingHoldCannotRemoveACardOnRelease() {
        assertNull(press.up(10, 10, 8, REMOVE));
        assertFalse(press.arm());
        press.down(10, 10, BODY);
        assertNull(press.up(11, 10, 8, REMOVE));
        press.down(10, 10, REMOVE);
        assertNull(press.up(11, 10, 8, MENU));
    }

    @Test public void movementAndCancellationCannotTurnIntoATapOrDelayedDrag() {
        press.down(10, 10, REMOVE);
        assertFalse(press.move(10, 19, 8));
        assertFalse(press.arm());
        assertNull(press.up(10, 10, 8, REMOVE));
        press.down(10, 10, REMOVE);
        assertNull(press.up(19, 10, 8, REMOVE));
        press.down(10, 10, MENU);
        press.cancel();
        assertFalse(press.arm());
        assertNull(press.up(10, 10, 8, MENU));
    }

    @Test public void dragConsumesTheTapAndFreshBadgeTapsStillWorkOnce() {
        press.down(10, 10, REMOVE);
        assertTrue(press.arm());
        assertFalse(press.arm());
        assertNull(press.up(10, 10, 8, REMOVE));
        for (NativeRailPress.Target target : new NativeRailPress.Target[]{REMOVE, MENU}) {
            press.down(10, 10, target);
            assertTrue(press.move(12, 9, 8));
            assertEquals(target, press.up(11, 10, 8, target));
            assertNull(press.up(11, 10, 8, target));
        }
    }
}
