package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class NativePanelRangeReadingsTest {
    @Test public void pairedRangeReadingsUseTheMeasurementAndNeverSubstituteTheStatus() {
        assertEquals(50, NativePanelRange.Snapshot.reading("{0,50}"), 0);
        assertEquals(0, NativePanelRange.Snapshot.reading(" {1, 0} "), 0);
        assertEquals(12.5, NativePanelRange.Snapshot.reading("{0,12.5}"), 0);
        assertEquals(12.5, NativePanelRange.Snapshot.reading("12,5"), 0);
        assertEquals(350, NativePanelRange.Snapshot.reading("{350}"), 0);
        for (String raw : new String[]{null, "", "{,}", "{1,}", "{1,-1}", "{1,NaN}", "{1,invalid}"}) {
            assertTrue(Double.isNaN(NativePanelRange.Snapshot.reading(raw)));
        }
    }

    @Test public void efficiencyDisplayFallsBackToModelAndReportedFuelReadings() {
        NativePanelRangeModel.Spec phev = NativePanelRangeModel.spec("phev34");
        assertEquals(18.0, 100 / NativePanelRangeModel.referenceEvEfficiency(phev, Double.NaN), .001);
        assertEquals(4.0, NativePanelRangeModel.referenceEvEfficiency(phev, 4), .001);
        assertTrue(Double.isNaN(NativePanelRangeModel.referenceEvEfficiency(
                NativePanelRangeModel.spec("hev"), Double.NaN)));
        assertEquals(10, NativePanelRangeModel.referenceFuelEfficiency(phev, Double.NaN, 275, 50), .001);
        assertEquals(14, NativePanelRangeModel.referenceFuelEfficiency(phev, 14, 275, 50), .001);
        assertTrue(Double.isNaN(NativePanelRangeModel.referenceFuelEfficiency(phev, Double.NaN, 275, 0)));
        assertTrue(Double.isNaN(NativePanelRangeModel.referenceFuelEfficiency(phev, Double.NaN, Double.NaN, 50)));
    }

    @Test public void auxiliaryIconDistinguishesChargingFromUnknownAndLowLevels() {
        assertEquals(0, NativePanelRangeModel.auxiliaryFill(Double.NaN, false), .001);
        assertEquals(.2f, NativePanelRangeModel.auxiliaryFill(5, false), .001);
        assertEquals(.41f, NativePanelRangeModel.auxiliaryFill(41, false), .001);
        assertEquals(1, NativePanelRangeModel.auxiliaryFill(41, true), .001);
    }
}
