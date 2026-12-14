package com.havalh6.viewer;

import org.junit.Test;
import static org.junit.Assert.*;

public class NativePanelEnergyChartTest {
    @Test public void powerBandsMatchTheClippedScaleExactly() {
        NativePanelEnergyChart.Scale scale = new NativePanelEnergyChart.Scale();
        for (int low : new int[]{-80, 0}) {
            scale.fit(low, 117, 8);
            float zero = scale.powerY(0, 7, 151);
            for (float power : new float[]{-150, -9.25f, -0f, 0f, .1f, 33, 163}) {
                assertEquals(scale.powerY(Math.max(0, power), 7, 151), scale.bandY(power, true, 7, 151, zero), 0);
                assertEquals(scale.powerY(Math.min(0, power), 7, 151), scale.bandY(power, false, 7, 151, zero), 0);
            }
        }
    }

    @Test public void detailedWindowsFitTheFastestAllowedSamplesAfterRingWrap() {
        NativePanelEnergyChart.Samples series = new NativePanelEnergyChart.Samples(14_400);
        for (int i = 0; i <= 15_000; i++) assertTrue(series.append(i * 900L, 0, i, 7));
        NativePanelEnergyChart.Density detail = NativePanelEnergyChart.Density.DETAIL;
        for (NativePanelEnergyChart.Span span : NativePanelEnergyChart.Span.values()) {
            int expected = span.distance ? 14_400 : (int) Math.ceil(span.size / 900);
            int capacity = series.windowCapacity(span, detail);
            assertEquals(expected, capacity);
            NativePanelEnergyChart.Window view = new NativePanelEnergyChart.Window(capacity);
            series.collect(view, span, detail, 15_000 * 900L);
            assertEquals(expected, view.count);
            assertEquals(expected, view.kwCount);
            assertEquals(15_001 - expected, view.kw[0], 0);
            assertEquals(15_000, view.kw[expected - 1], 0);
        }
    }

    @Test public void fillsDistanceWindowsAndDoesNotIntegrateAcrossMissingSamples() {
        NativePanelEnergyChart.Samples series = new NativePanelEnergyChart.Samples(5);
        series.append(1000, 36, 10, 7);
        assertFalse(series.append(1100, 36, 80, 30));
        series.append(2000, 36, -5, Double.NaN);
        series.append(10_000, 36, 15, 8);
        NativePanelEnergyChart.Window view = new NativePanelEnergyChart.Window(5);
        series.collect(view, NativePanelEnergyChart.Span.KM10, NativePanelEnergyChart.Density.DETAIL, 11_000);
        assertEquals(3, view.count);
        assertEquals(.999f, view.x[0], .0001f);
        assertTrue(view.linked[1]);
        assertEquals(1, view.x[1], .0001f);
        assertEquals(view.x[1], view.x[2], 0);
        assertFalse(view.linked[2]);
        assertEquals(20, view.kwSum, .0001);
        assertEquals(2, view.fuelCount);
    }

    @Test public void groupsByAbsoluteTimeInsteadOfMovingBucketEdges() {
        NativePanelEnergyChart.Samples series = new NativePanelEnergyChart.Samples(10);
        series.append(31_000, 0, 4, 9);
        series.append(32_000, 0, 6, Double.NaN);
        series.append(46_000, 0, -10, 7);
        NativePanelEnergyChart.Window first = new NativePanelEnergyChart.Window(42);
        NativePanelEnergyChart.Window next = new NativePanelEnergyChart.Window(42);
        series.collect(first, NativePanelEnergyChart.Span.M10, NativePanelEnergyChart.Density.SMOOTH, 600_000);
        series.collect(next, NativePanelEnergyChart.Span.M10, NativePanelEnergyChart.Density.SMOOTH, 601_000);
        assertEquals(2, next.count);
        assertEquals(5, next.kw[0], .0001);
        assertEquals(9, next.fuel[0], .0001);
        assertFalse(next.linked[1]);
        assertEquals(1f / 600, first.x[0] - next.x[0], .0001);
    }

    @Test public void modelsLevelLossGainAndMissingTripStart() {
        NativePanelEnergyLevel discharge = new NativePanelEnergyLevel(60, 74);
        assertEquals(60, discharge.base, 0);
        assertEquals("−4,8 kWh · −14%", discharge.delta(34, " kWh", 1));
        NativePanelEnergyLevel gain = new NativePanelEnergyLevel(90, 35);
        assertEquals(35, gain.base, 0);
        assertEquals("+30 L · +55%", gain.delta(55, " L", 0));
        assertEquals("", new NativePanelEnergyLevel(80, Double.NaN).delta(34, " kWh", 1));
        assertEquals("", new NativePanelEnergyLevel(Double.NaN, 80).delta(34, " kWh", 1));
    }

    @Test public void wideWorkspaceOnlyDefaultsToAnHourWithoutAnExplicitChoice() {
        assertSame(NativePanelEnergyChart.Span.M10, NativePanelEnergyChart.Span.parse("", false));
        assertSame(NativePanelEnergyChart.Span.M60, NativePanelEnergyChart.Span.parse("", true));
        assertSame(NativePanelEnergyChart.Span.KM50, NativePanelEnergyChart.Span.parse("50km", true));
    }

    @Test public void axisFitsSmallReadingsAndKeepsHighPowerAndRegenerationInView() {
        NativePanelEnergyChart.Scale scale = new NativePanelEnergyChart.Scale();
        scale.fit(0, 3.3, 2);
        assertEquals(4, scale.high);
        assertEquals(0, scale.low);
        assertEquals(5, scale.fuelTop);
        assertEquals(110, scale.powerY(0, 10, 110), 0);
        scale.fit(-87, 263, 23);
        assertEquals(300, scale.high);
        assertEquals(-100, scale.low);
        assertEquals(40, scale.fuelTop);
        float zero = scale.powerY(0, 10, 110);
        assertEquals(85, zero, .01);
        assertEquals(10, scale.fuelY(40, 10, zero), .01);
        assertTrue(scale.powerY(230, 10, 110) < scale.powerY(190, 10, 110));
        assertTrue(scale.powerY(-70, 10, 110) > zero);
    }

    @Test public void windowEconomyExcludesFuelFromElectricSamplesAndIntervalsOverThreeSeconds() {
        NativePanelEnergyChart.Samples series = new NativePanelEnergyChart.Samples(8);
        series.append(1_000, 90, 40, 30, NativePanelEnergyChart.ENGINE_RUNNING);
        series.append(3_000, 90, 20, 30, NativePanelEnergyChart.ENGINE_RUNNING);
        series.append(5_000, 90, -10, 40, NativePanelEnergyChart.ELECTRIC);
        series.append(8_100, 180, 100, 24, NativePanelEnergyChart.ENGINE_RUNNING);
        NativePanelEnergyChart.Window output = new NativePanelEnergyChart.Window(8);
        series.collect(output, NativePanelEnergyChart.Span.M10, NativePanelEnergyChart.Density.DETAIL, 9_000);
        assertEquals(4, output.count);
        assertTrue(Float.isNaN(output.fuel[2]));
        assertFalse(output.linked[3]);
        assertEquals(100 / 15d, output.fuelEconomy(), .0001);
        assertEquals(50 / 9d, output.electricConsumption(), .0001);
        assertEquals(.5, output.electricShare(), .0001);
        assertEquals(40, output.scale.fuelTop);
    }

    @Test public void smoothedControlPointsCannotOvershootTheirSegment() {
        assertEquals(20, NativePanelEnergyChart.boundedControl(10, 0, 120, 20), 0);
        assertEquals(10, NativePanelEnergyChart.boundedControl(10, 120, 0, 20), 0);
        assertEquals(12, NativePanelEnergyChart.boundedControl(10, 0, 12, 20), 0);
    }

    @Test public void timeWindowSurvivesRingWrapAndIgnoresTheOpenLeftEdge() {
        NativePanelEnergyChart.Samples series = new NativePanelEnergyChart.Samples(3);
        series.append(500, 0, 200, Double.NaN);
        series.append(2_000, 0, 100, Double.NaN);
        series.append(3_000, 0, 9, Double.NaN);
        series.append(4_000, 0, 10, Double.NaN);
        NativePanelEnergyChart.Window output = new NativePanelEnergyChart.Window(3);
        series.collect(output, NativePanelEnergyChart.Span.M10, NativePanelEnergyChart.Density.DETAIL, 602_000);
        assertEquals(2, output.count);
        assertEquals(19, output.kwSum, .0001);
        assertEquals(10, output.scale.high);
    }

    @Test public void noElectricEconomyWithoutValidPowerAndRecuperationIsNotKmPerKwh() {
        NativePanelEnergyChart.Samples series = new NativePanelEnergyChart.Samples(3);
        series.append(1_000, 90, Double.NaN, 30);
        series.append(4_000, 90, Double.NaN, 30);
        series.append(7_000, 90, Double.NaN, 30);
        NativePanelEnergyChart.Window output = new NativePanelEnergyChart.Window(3);
        series.collect(output, NativePanelEnergyChart.Span.M10, NativePanelEnergyChart.Density.DETAIL, 7_000);
        assertTrue(Double.isNaN(output.electricConsumption()));
        assertEquals(-2, NativePanelEnergyChart.electricDisplay(-2, false), 0);
        assertTrue(Double.isNaN(NativePanelEnergyChart.electricDisplay(-2, true)));
        assertTrue(Double.isNaN(NativePanelEnergyChart.electricDisplay(.5, true)));
        assertEquals(5, NativePanelEnergyChart.electricDisplay(20, true), 0);
    }
}
