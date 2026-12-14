package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativePanelRangeWidgetLayoutTest {
    @Test public void nativePresetsMatchTheOriginalWidgetSizesAndNavigation() {
        assertEquals(NativePanelRangeWidgetLayout.COMPACT, NativePanelRangeWidgetLayout.of(1, 1));
        assertEquals(NativePanelRangeWidgetLayout.INLINE, NativePanelRangeWidgetLayout.of(2, 1));
        assertEquals(NativePanelRangeWidgetLayout.STACKED, NativePanelRangeWidgetLayout.of(3, 1));
        assertEquals(NativePanelRangeWidgetLayout.TALL, NativePanelRangeWidgetLayout.of(2, 2));
        assertEquals(NativePanelRangeWidgetLayout.FULL, NativePanelRangeWidgetLayout.of(3, 2));
        for (NativePanelRangeWidgetLayout layout : NativePanelRangeWidgetLayout.values()) {
            assertEquals(layout == NativePanelRangeWidgetLayout.FULL, layout.historyShortcut());
            assertEquals(layout == NativePanelRangeWidgetLayout.FULL, layout.showsCapacity());
        }
        assertFalse(NativePanelRangeWidgetLayout.STACKED.tall());
        assertTrue(NativePanelRangeWidgetLayout.TALL.tall());
        assertTrue(NativePanelRangeWidgetLayout.FULL.tall());
    }
}
