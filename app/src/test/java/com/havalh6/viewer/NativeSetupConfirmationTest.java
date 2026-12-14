package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeSetupConfirmationTest {
    private final NativeSetupConfirmation gate = new NativeSetupConfirmation();

    @Test public void earlyTapIsConsumedJustOnceWhenTheSelectedCarLoads() {
        assertFalse(gate.loaded(true));
        assertFalse(gate.request(true, false));
        assertTrue(gate.waiting());
        assertTrue(gate.loaded(true));
        assertFalse(gate.loaded(true));
        assertFalse(gate.waiting());
    }

    @Test public void failureRequiresANewTapAndSuccessfulRetry() {
        assertFalse(gate.request(true, false));
        assertFalse(gate.loaded(false));
        assertFalse(gate.waiting());
        assertFalse(gate.loaded(true));
        assertFalse(gate.request(false, true));
        assertTrue(gate.loaded(true));
    }

    @Test public void loadedModelConfirmsImmediately() {
        assertTrue(gate.request(false, false));
        assertFalse(gate.waiting());
    }
}
