package com.havalh6.viewer;

import org.junit.Test;

import static com.havalh6.viewer.NativePanelEnergyWidgetLayout.COMPACT;
import static com.havalh6.viewer.NativePanelEnergyWidgetLayout.LARGE;
import static com.havalh6.viewer.NativePanelEnergyWidgetLayout.SQUARE;
import static com.havalh6.viewer.NativePanelEnergyWidgetLayout.TALL;
import static com.havalh6.viewer.NativePanelEnergyWidgetLayout.THREE_COLUMNS;
import static com.havalh6.viewer.NativePanelEnergyWidgetLayout.WIDE;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

public class NativePanelEnergyWidgetLayoutTest {
    @Test public void selectsTheDocumentedPiecesForEachOriginalSize() {
        check(1, 1, COMPACT, false, false, false, false, false);
        check(1, 2, TALL, true, true, false, false, false);
        check(2, 1, WIDE, true, false, false, false, false);
        check(3, 1, THREE_COLUMNS, true, true, true, false, true);
        check(2, 2, SQUARE, true, true, true, false, true);
        check(3, 2, LARGE, true, true, true, true, true);
    }

    private static void check(int width, int height, NativePanelEnergyWidgetLayout expected,
                              boolean chart, boolean levels, boolean tripTotals, boolean levelsTogether, boolean chartHeading) {
        NativePanelEnergyWidgetLayout layout = NativePanelEnergyWidgetLayout.of(width, height);
        assertSame(expected, layout);
        assertEquals(chart, layout.chart);
        assertEquals(levels, layout.levels);
        assertEquals(tripTotals, layout.tripTotals);
        assertEquals(levelsTogether, layout.levelsTogether);
        assertEquals(chartHeading, layout.chartHeading);
    }
}
