package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class NativePanelEnergyPresentationTest {
    @Test public void usesTheSelectedWindowTitleAndKeepsShortTripsVisibleOnTheHistoryPlot() {
        assertEquals("ÚLTIMOS 50 KM", NativePanelEnergyChart.Span.parse("50km", false).title);
        assertEquals("ÚLTIMOS 60 MIN", NativePanelEnergyChart.Span.parse("", true).title);
        assertEquals(.03, NativePanelEnergyPresentation.historyBarHeight(1, 100), .0001);
        assertEquals(.5, NativePanelEnergyPresentation.historyBarHeight(50, 100), .0001);
        assertEquals(0, NativePanelEnergyPresentation.historyBarHeight(0, 100), 0);
        assertEquals("4 km", NativePanelEnergyPresentation.historyBarLabel(4, 100, 2, 7));
        assertEquals("", NativePanelEnergyPresentation.historyBarLabel(4, 100, 2, 30));
        assertEquals("100 km", NativePanelEnergyPresentation.historyBarLabel(100, 100, 2, 30));
        assertEquals("4 km", NativePanelEnergyPresentation.historyBarLabel(4, 100, 29, 30));
    }

    @Test public void comparesTheDisplayedUnitsAndUsesPercentagePointsForEvShare() {
        NativePanelEnergyPresentation.Change kmPerL = NativePanelEnergyPresentation.relativeChange(15, 12, true, true);
        assertEquals("+25%", kmPerL.label);
        assertEquals(1, kmPerL.tone);
        NativePanelEnergyPresentation.Change per100 = NativePanelEnergyPresentation.relativeChange(100.0 / 15, 100.0 / 12, true, false);
        assertEquals("−20%", per100.label);
        assertEquals(1, per100.tone);
        assertEquals(0, NativePanelEnergyPresentation.relativeChange(10.1, 10, true, true).tone);
        assertEquals("—", NativePanelEnergyPresentation.relativeChange(15, 12, false, true).label);
        assertEquals("—", NativePanelEnergyPresentation.relativeChange(15, 0, true, true).label);
        assertEquals("−10 p.p.", NativePanelEnergyPresentation.shareChange(.3, .4, true).label);
        assertEquals(-1, NativePanelEnergyPresentation.shareChange(.3, .4, true).tone);
    }

    @Test public void fuelDisplayUsesConfiguredUnitsAndSuppressesMissingConsumption() {
        assertEquals("16.3", NativePanelEnergyPresentation.fuel(16.3, false));
        assertEquals("6.1", NativePanelEnergyPresentation.fuel(16.3, true));
        assertEquals("102", NativePanelEnergyPresentation.fuel(101.9, false));
        assertEquals("—", NativePanelEnergyPresentation.fuel(0, true));
        assertEquals("—", NativePanelEnergyPresentation.fuel(-2, false));
        assertEquals("—", NativePanelEnergyPresentation.fuel(Double.NaN, false));
        assertEquals("km/L", NativePanelEnergyPresentation.fuelUnit(false, true));
        assertEquals("L/100", NativePanelEnergyPresentation.fuelUnit(true, true));
        assertEquals("L/100 km", NativePanelEnergyPresentation.fuelUnit(true, false));
    }

    @Test public void electricDisplayKeepsRegenerationSignedButOnlyInEnergyUnits() {
        assertEquals("−11.8", NativePanelEnergyPresentation.electric(-11.8, false));
        assertEquals("—", NativePanelEnergyPresentation.electric(-11.8, true));
        assertEquals("8.5", NativePanelEnergyPresentation.electric(11.8, true));
        assertEquals("—", NativePanelEnergyPresentation.electric(Double.NaN, false));
        assertEquals("km/kWh", NativePanelEnergyPresentation.electricUnit(true, true));
        assertEquals("kWh/100", NativePanelEnergyPresentation.electricUnit(false, true));
        assertEquals("kWh/100 km", NativePanelEnergyPresentation.electricUnit(false, false));
        assertEquals("12.7", NativePanelEnergyPresentation.distance(12.7));
        assertEquals("126", NativePanelEnergyPresentation.distance(126.2));
        assertEquals("0.78", NativePanelEnergyPresentation.number(.78, 2));
    }

    @Test public void averagesIncludeOnlyAvailableValuesAndNameTheWindow() {
        assertEquals("Médias 10 min: 47.0 km/L · 19.7 kWh/100 · 66% elétrico",
                NativePanelEnergyPresentation.averages(NativePanelEnergyChart.Span.M10, 47, 19.7, .66, false, false));
        assertEquals("Médias 50 km: 5.0 km/kWh",
                NativePanelEnergyPresentation.averages(NativePanelEnergyChart.Span.KM50, Double.NaN, 20, Double.NaN, true, true));
        assertEquals("Médias 60 min: 5.0 L/100 · 0% elétrico",
                NativePanelEnergyPresentation.averages(NativePanelEnergyChart.Span.M60, 20, -21, 0, true, true));
        assertEquals("", NativePanelEnergyPresentation.averages(NativePanelEnergyChart.Span.M10,
                Double.NaN, Double.NaN, Double.NaN, false, false));
    }

    @Test public void peakLabelsStayInsideTheirEdgeAndTroughMargins() {
        assertEquals(.04f, NativePanelEnergyPresentation.peakX(-.1f), 0);
        assertEquals(.96f, NativePanelEnergyPresentation.peakX(1.2f), 0);
        assertEquals(.63f, NativePanelEnergyPresentation.peakX(.63f), 0);
        assertEquals(.16f, NativePanelEnergyPresentation.peakY(.02f, false), 0);
        assertEquals(.98f, NativePanelEnergyPresentation.peakY(1f, false), 0);
        assertEquals(.84f, NativePanelEnergyPresentation.peakY(.97f, true), 0);
        assertEquals(.02f, NativePanelEnergyPresentation.peakY(0f, true), 0);
    }
}
