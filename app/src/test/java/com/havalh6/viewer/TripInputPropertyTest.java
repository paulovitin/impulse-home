package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.*;

public class TripInputPropertyTest {
    @Test public void emptyNumericSlotsNeverSubstituteTheMetric() {
        for (String raw : new String[]{"{,}", "{,,}", "{7,}", "{7,,}", "{0,  }", "{,,2}", "{,"}) {
            assertTrue(raw, Double.isNaN(TripSignals.parseNumber(raw)));
        }
        assertEquals(7, TripSignals.parseNumber("{7}"), 0);
        assertEquals(2.5, TripSignals.parseNumber("{,2.5,9}"), 0);
    }

    @Test public void theFirstSlotControlsReadyWhileTheSecondCarriesTheMeasurement() {
        assertNull(TripSignals.parseReady(null));
        assertNull(TripSignals.parseFlowIce(null));
        assertNull(TripSignals.parseFuelInst(null));
        assertTrue(Double.isNaN(TripSignals.parseNumber(null)));
        for (String text : new String[]{"{,1}", "{ , 0}", "{}", ""}) {
            assertNull(TripSignals.parseReady(text));
            assertNull(TripSignals.parseBool(text));
        }
        for (int value = -2; value <= 8; value++) {
            assertEquals(value, TripSignals.parseNumber("{ " + value + " }"), 0);
            for (int other = 0; other <= 32; other++) {
                String raw = "{ " + value + ", " + other + " }";
                assertEquals(value != -1 && value != 0, TripSignals.parseReady(raw).booleanValue());
                assertEquals(value == 1, TripSignals.parseBool(raw).booleanValue());
                assertEquals(other, TripSignals.parseNumber(raw), 0);
            }
        }
        for (String raw : new String[]{"Infinity", "-Infinity", "1e400", "NaN", "{1,?}"}) {
            assertTrue(raw, Double.isNaN(TripSignals.parseNumber(raw)));
        }
    }

    @Test public void fuelUnitsHaveDifferentInclusiveCeilingsAndMissingValuesStayUnknown() {
        for (double sentinel : new double[]{1023, 2047, 6553.5, 65535}) {
            assertTrue(TripSignals.isSentinel(sentinel));
            assertFalse(TripSignals.isSentinel(Math.nextDown(sentinel)));
            assertNull(TripSignals.parseFuelInst("{1," + sentinel + "}"));
        }
        for (int mode : new int[]{1, 4}) {
            double max = mode == 1 ? 60 : 10;
            for (double n : new double[]{-0.01, 0, .1, max - .1, max, Math.nextUp(max)}) {
                TripSignals.FuelRate rate = TripSignals.parseFuelInst("{" + mode + "," + n + "}");
                if (n < 0 || n > max) {
                    assertNull(rate);
                } else {
                    assertEquals(mode, rate.mode);
                    assertEquals(n, rate.value, 0);
                }
            }
        }
        assertEquals(TripSignals.FUEL_UNKNOWN, TripSignals.parseFuelInst("{9,1}").mode);
    }

    @Test public void tyreReadingsAgreeAcrossUnitsAndEveryCornerCanChangeIndependently() {
        // Issue 14. Exercise the input and unit conversion without assuming a transport cadence.
        for (int kpa = 120; kpa <= 480; kpa++) {
            double bar = kpa / 100.0;
            assertEquals(bar, NativePanelStatus.pressureBar(kpa), 1e-10);
            assertEquals(bar, NativePanelStatus.pressureBar(bar), 1e-10);
            assertEquals(bar, NativePanelStatus.pressureBar(bar * 14.5037738), .0001);
        }
        for (int mask = 0; mask < 16; mask++) {
            String[] bits = new String[4];
            for (int i = 0; i < 4; i++) bits[i] = Integer.toString((mask >> i) & 1);
            assertEquals(mask, NativePanelStatus.tireCornerFlags("{" + String.join(",", bits) + "}"));
        }
        for (double invalid : new double[]{0, 6, 14, 73, 99, 501, Double.NaN}) {
            assertTrue(Double.isNaN(NativePanelStatus.pressureBar(invalid)));
        }
    }
}
