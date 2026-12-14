package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativePanelGraphsSeriesTest {
    @Test public void secondaryPowerKeepsTheFullKpiWindowAndWrapsInOrder() {
        NativePanelGraphsSeries.History history = new NativePanelGraphsSeries.History(2);
        for (int i = 0; i <= 1440; i++) {
            long at = 1000L + i * 125;
            history.record(0, at, i);
            history.record(1, at, i);
        }
        assertEquals(1441, history.count[0]);
        assertEquals(721, history.count[1]);
        assertEquals(721, history.times[1].length);
        for (int metric = 0; metric < 2; metric++) {
            assertEquals(1000, history.times[metric][history.index(metric, 0)]);
            assertEquals(181000, history.times[metric][history.index(metric, history.count[metric] - 1)]);
        }
        history.record(0, 181124, -1);
        assertEquals(181000, history.lastAt[0]);
        history.record(0, 181125, 42);
        assertEquals(1441, history.count[0]);
        for (int i = 0; i <= 1440; i++) assertEquals(1125 + i * 125, history.times[0][history.index(0, i)]);
        assertEquals(-1, history.values[0][history.index(0, 1439)], 0);
        assertEquals(42, history.values[0][history.index(0, 1440)], 0);
        assertEquals(1000, history.times[1][history.index(1, 0)]);
    }

    @Test public void plotBuffersFitTheFastestVisibleAxisAndRightEdgeOnly() {
        assertEquals(180000, NativePanelGraphsSeries.window(1));
        assertEquals(1442, NativePanelGraphsSeries.plotSlots(1, 0));
        assertEquals(722, NativePanelGraphsSeries.plotSlots(1, 2));
        assertEquals(722, NativePanelGraphsSeries.plotSlots(1, -1));
        assertEquals(20000, NativePanelGraphsSeries.window(0));
        assertEquals(162, NativePanelGraphsSeries.plotSlots(0, 1));
    }

    @Test public void simulatedPowerCrossesZeroAndNeverFillsHolesInVehicleTelemetry() {
        assertEquals(0, NativePanelGraphsSeries.demo(0, 0), 0);
        assertTrue(NativePanelGraphsSeries.demo(0, 500) > 35);
        assertTrue(NativePanelGraphsSeries.demo(0, 2000) < -15);
        assertEquals(16, NativePanelGraphsSeries.demo(1, 0), 0);
        assertTrue(NativePanelGraphsSeries.simulated(true, false));
        assertFalse(NativePanelGraphsSeries.simulated(false, false));
        assertFalse(NativePanelGraphsSeries.simulated(true, true));
    }

    @Test public void barsAverageSamplesOnlyInsideTheirTimeBinAndKeepEmptyBinsEmpty() {
        NativePanelGraphsSeries.Bins bars = new NativePanelGraphsSeries.Bins();
        bars.reset(4);
        bars.add(.1f, 8);
        bars.add(.2f, -2);
        bars.add(.25f, 28);
        bars.add(1, 14);
        bars.add(1.01f, 100);
        bars.add(-.01f, 100);
        bars.add(.6f, Float.NaN);
        assertEquals(3, bars.mean(0), 0);
        assertEquals(28, bars.mean(1), 0);
        assertTrue(Float.isNaN(bars.mean(2)));
        assertEquals(14, bars.mean(3), 0);
        bars.reset(500);
        assertEquals(256, bars.count);
        assertTrue(Float.isNaN(bars.mean(0)));
    }

    @Test public void cubicSegmentsAndRegularDotsUseTheSameBoundedCurve() {
        float c1 = NativePanelGraphsSeries.endpoint(8, 16, -100);
        float c2 = NativePanelGraphsSeries.endpoint(16, 8, 100);
        assertEquals(8, c1, 0);
        assertEquals(16, c2, 0);
        assertEquals(12, NativePanelGraphsSeries.curveY(8, c1, c2, 16, .5f), 0);
        assertEquals(8, NativePanelGraphsSeries.curveY(8, c1, c2, 16, 0), 0);
        assertEquals(16, NativePanelGraphsSeries.curveY(8, c1, c2, 16, 1), 0);
    }

    @Test public void draggingCannotPushTheEditorOutsideTheWorkspace() {
        assertEquals(60, NativePanelGraphsDrag.fit(10, 60, 860, 300), 0);
        assertEquals(560, NativePanelGraphsDrag.fit(710, 60, 860, 300), 0);
        assertEquals(470, NativePanelGraphsDrag.fit(470, 60, 860, 300), 0);
        assertEquals(20, NativePanelGraphsDrag.fit(50, 20, 300, 395), 0);
    }

    @Test public void editorChipsWrapRatherThanShrinkingPastTheReadableWidth() {
        assertEquals(1, NativePanelGraphsChips.columns(58, 68, 4, 4));
        assertEquals(1, NativePanelGraphsChips.columns(139, 68, 4, 4));
        assertEquals(2, NativePanelGraphsChips.columns(140, 68, 4, 4));
        assertEquals(3, NativePanelGraphsChips.columns(215, 68, 4, 4));
        assertEquals(4, NativePanelGraphsChips.columns(500, 68, 4, 4));
    }
}
