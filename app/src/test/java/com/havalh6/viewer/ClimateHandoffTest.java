package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class ClimateHandoffTest {
    @Test public void onlyTheRegisteredViewerMayBindToTheSharedClimateService() {
        assertTrue(ClimateHandoff.supportsPackage("com.havalh6.viewer"));
        assertFalse(ClimateHandoff.supportsPackage("com.havalh6.impulsenative"));
        assertFalse(ClimateHandoff.supportsPackage("com.havalh6.viewer.nativepreview"));
        assertFalse(ClimateHandoff.supportsPackage(null));
    }

    @Test public void lateGrantAndRevocationCannotCrossViewerSwitchOrReconnect() {
        ClimateHandoff.Replies original = new ClimateHandoff.Replies();
        ClimateHandoff.Replies parallel = new ClimateHandoff.Replies();
        Object first = original.begin();
        assertTrue(original.accepts(first));
        original.invalidate(); // pause, even before the delayed RELEASE
        Object second = parallel.begin();
        assertFalse(original.accepts(first));
        assertTrue(parallel.accepts(second));
        parallel.invalidate(); // disconnect
        Object reconnected = parallel.begin();
        assertFalse(parallel.accepts(second));
        assertTrue(parallel.accepts(reconnected));
        Object resumed = original.begin();
        assertFalse(original.accepts(first));
        assertTrue(original.accepts(resumed));
        assertFalse(original.accepts(reconnected));
    }
}
