package com.havalh6.viewer;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativePanelColorPickerTest {
    private static final String ORIGINAL = "#102030";
    private static final String BLUE = "#2030FF";
    private static final String GREEN = "#20FF30";

    private final List<String> previews = new ArrayList<>();
    private final List<String> writes = new ArrayList<>();
    private final NativePanelColorPicker.Session session = new NativePanelColorPicker.Session(
            ORIGINAL,previews::add,() -> previews.add(ORIGINAL),writes::add);

    @Test public void fastChangesCoalesceAndCancelRestoresOnce() {
        assertTrue(session.queue(BLUE));
        assertFalse(session.queue(GREEN));
        session.flush();
        session.flush();
        session.finish(null);
        session.finish(null);
        assertEquals(Arrays.asList(GREEN,ORIGINAL),previews);
        assertTrue(writes.isEmpty());
    }

    @Test public void confirmCommitsLatestInputEvenBeforeItsPreview() {
        session.queue(BLUE);
        session.flush();
        session.queue(GREEN);
        session.finish(GREEN);
        session.flush();
        session.finish(null);
        assertEquals(Collections.singletonList(BLUE),previews);
        assertEquals(Collections.singletonList(GREEN),writes);
    }

    @Test public void confirmingTheOriginalSwatchPreservesItsUnderlyingSetting() {
        session.queue(BLUE);
        session.flush();
        session.queue(ORIGINAL);
        session.finish(ORIGINAL);
        assertEquals(Arrays.asList(BLUE,ORIGINAL),previews);
        assertTrue(writes.isEmpty());
    }

    @Test public void cancelBeforeFirstPreviewHasNoSideEffects() {
        session.queue(BLUE);
        session.finish(null);
        session.flush();
        assertTrue(previews.isEmpty());
        assertTrue(writes.isEmpty());
    }
}
