package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativePanelRangeModelTest {
    @Test public void previousChargesDistinguishProjectedErrorsFromDepletedResults() throws Exception {
        long start = new java.util.GregorianCalendar(2025, 1, 4, 12, 0).getTimeInMillis();
        JSONArray cycles = new JSONArray().put(new JSONObject().put("evKm", 15));
        for (String end : new String[]{"charge", "gap", "depleted", "other"}) {
            cycles.put(new JSONObject().put("id", start).put("end", end)
                    .put("soc0", 100).put("lastSoc", 40).put("evKm", 60)
                    .put("hist0", 100).put("lastHist", 30).put("oem0", 100).put("lastOem", 50));
        }
        for (boolean miles : new boolean[]{false, true}) {
            String[] lines = NativePanelRange.previous(cycles, miles).split("\n");
            assertEquals(4, lines.length);
            for (int i = 1; i <= 3; i++) {
                assertTrue(lines[i].startsWith("04/02"));
                assertTrue(lines[i].contains(miles ? "37 MI em EV" : "60 KM em EV"));
            }
            assertTrue(lines[1].endsWith("Recarregou · Hist. ≈−10% · Veíc. ≈+10%"));
            assertTrue(lines[2].endsWith("Incompleto · Hist. ≈−10% · Veíc. ≈+10%"));
            assertTrue(lines[3].endsWith("Esgotou · Hist. −40% · Veíc. −40%"));
        }
        JSONObject first = cycles.getJSONObject(1);
        first.remove("id");
        first.remove("lastHist");
        String line = NativePanelRange.previous(cycles, false).split("\n")[1];
        assertFalse(line.contains("/"));
        assertFalse(line.contains("Hist."));
        assertTrue(line.endsWith("Veíc. ≈+10%"));
    }

    @Test public void alternateUsesFiveSecondWallClockPhasesAndKeepsExplicitModes() {
        assertFalse(NativePanelRangeModel.usesHistory("alt", 4_999));
        assertTrue(NativePanelRangeModel.usesHistory("alt", 5_000));
        assertFalse(NativePanelRangeModel.usesHistory("alt", 10_000));
        assertTrue(NativePanelRangeModel.usesHistory("hist", 0));
        assertFalse(NativePanelRangeModel.usesHistory("oem", 5_000));
        assertEquals(1L, NativePanelRange.nextAlternateDelay(4_999));
        assertEquals(5_000L, NativePanelRange.nextAlternateDelay(5_000));
    }

    @Test public void variantsUseTheOriginalPackAndTankSpecs() {
        assertEquals(34, NativePanelRangeModel.spec("gt").batteryKwh, 0);
        assertEquals(170, NativePanelRangeModel.spec("phev34").ratedEvKm, 0);
        assertEquals(115, NativePanelRangeModel.spec("phev19").ratedEvKm, 0);
        assertEquals(19, NativePanelRangeModel.spec("phev19").batteryKwh, 0);
        assertEquals(55, NativePanelRangeModel.spec("phev19").tankLitres, 0);
        assertEquals(60, NativePanelRangeModel.spec("hev2").tankLitres, 0);
        assertEquals(1.6, NativePanelRangeModel.spec("hev").batteryKwh, 0);
    }

    @Test public void oemAndHistoryChooseTheirOwnFiguresWithPerFuelFallbacks() {
        NativePanelRangeModel.Spec spec = NativePanelRangeModel.spec("phev34");
        NativePanelRangeModel.Estimate oem = NativePanelRangeModel.estimate(spec, false, 64, Double.NaN, 42, 510, 5, 10);
        assertEquals(42, oem.ev, 0);
        assertEquals(510, oem.fuel, 0);
        assertEquals(68, oem.tankLevel, 0);
        assertFalse(oem.historical);

        NativePanelRangeModel.Estimate history = NativePanelRangeModel.estimate(spec, true, 64, 88, 42, 510, 5, Double.NaN);
        assertEquals(98, history.ev, 0);
        assertEquals(510, history.fuel, 0);
        assertTrue(history.historical);

        NativePanelRangeModel.Estimate estimated = NativePanelRangeModel.estimate(NativePanelRangeModel.spec("phev19"),
                false, 75, 20, Double.NaN, Double.NaN, Double.NaN, Double.NaN);
        assertEquals(86, estimated.ev, 0);
        assertEquals(110, estimated.fuel, 0);
        assertTrue(estimated.estimated);
        assertFalse(estimated.historical);
    }

    @Test public void hybridAndMissingSignalsCannotInventAnElectricRange() {
        NativePanelRangeModel.Estimate hybrid = NativePanelRangeModel.estimate(NativePanelRangeModel.spec("hev"),
                true, 80, 40, Double.NaN, Double.NaN, 5, 10);
        assertTrue(Double.isNaN(hybrid.ev));
        assertTrue(Double.isNaN(hybrid.historyEv));
        assertEquals(240, hybrid.total, 0);
        NativePanelRangeModel.Estimate missing = NativePanelRangeModel.estimate(NativePanelRangeModel.spec("phev34"),
                true, Double.NaN, Double.NaN, Double.NaN, Double.NaN, 5, 10);
        assertTrue(Double.isNaN(missing.total));
        assertFalse(missing.estimated);
    }

    @Test public void historyRequiresEnoughMileageAndAccountsForRegeneration() {
        assertTrue(Double.isNaN(NativePanelRangeModel.evEfficiency(5, 3, 2, 0)));
        assertEquals(5, NativePanelRangeModel.evEfficiency(14, 10, 3, 1), 0);
        assertEquals(10, NativePanelRangeModel.evEfficiency(14, 10, 3, 4), 0);
        assertEquals(10, NativePanelRangeModel.fuelEfficiency(16, 6, 1), 0);
        assertTrue(Double.isNaN(NativePanelRangeModel.fuelEfficiency(16, 14, 1)));
        assertEquals(85, NativePanelRangeModel.auxiliaryPercent(12.6, Double.NaN), 0);
        assertTrue(Double.isNaN(NativePanelRangeModel.auxiliaryPercent(Double.NaN, Double.NaN)));
    }

    @Test public void forecastIncludesTrendAndMeasuredBoundsWhileBreakingInvalidSamples() throws Exception {
        JSONObject cycle = new JSONObject("{\"soc0\":90,\"lastSoc\":60,\"evKm\":60,\"km\":78,\"oem0\":140,\"hist0\":165,"
                + "\"points\":[[0,90,0,0],[1,85,10,14],[2,null,14,25],[3,60,60,78]]}");
        NativePanelRangeForecast model = new NativePanelRangeForecast(cycle);
        assertTrue(model.measured);
        assertFalse(model.sampleValid(2));
        assertTrue(model.hasTrend());
        assertEquals(180, model.trend, 0);
        assertEquals(200, model.fullCharge, 0);
        assertEquals(200, model.axisKm, 0);
        assertEquals(.9, model.x(180), .00001);
        assertEquals(.4, NativePanelRangeForecast.y(60), .00001);
        assertFalse(new NativePanelRangeForecast(new JSONObject()).hasData());
        JSONArray past = new JSONArray("[{}, {\"soc0\":90,\"lastSoc\":40,\"evKm\":90},"
                + "{\"soc0\":82,\"lastSoc\":62,\"evKm\":30},{\"soc0\":60,\"lastSoc\":58,\"evKm\":50}]");
        assertEquals(171, new NativePanelRangeForecast.History(past).fullCharge, 0);
    }

    @Test public void closeForecastMarkersSeparateEvenAtThePlotEdgeAndResetAfterResize() throws Exception {
        NativePanelRangeForecast f = new NativePanelRangeForecast(new JSONObject()
                .put("soc0", 100).put("lastSoc", 0).put("evKm", 100).put("km", 100)
                .put("oem0", 100).put("hist0", 98));
        java.util.List<NativePanelRangeForecast.Marker> tags = f.markers(true, "MI");
        assertEquals(4, tags.size());
        assertEquals(NativePanelRangeForecast.Guide.HISTORY, tags.get(0).guide);
        assertEquals("61 MI", tags.get(0).distance);
        assertEquals("62 MI", tags.get(1).distance);
        assertFalse(f.hasTrend()); // No extrapolation beyond the measured cycle.
        f.position(tags, 160, 72, 4);
        for (int i = 0; i < tags.size(); i++) {
            assertEquals(i, tags.get(i).row);
            assertTrue(tags.get(i).left >= 0 && tags.get(i).left + 72 <= 160);
        }
        f.position(tags, 5000, 72, 4);
        assertEquals(0, tags.get(1).row);
        assertEquals(3, f.markers(false, "KM").size());
        assertEquals("98 KM", f.markers(false, "KM").get(0).distance);
    }

    @Test public void markersRequireActualForecastValuesAndReuseSpaceBetweenDistantTags() throws Exception {
        assertTrue(new NativePanelRangeForecast(new JSONObject()).markers(true, "KM").isEmpty());
        NativePanelRangeForecast f = new NativePanelRangeForecast(new JSONObject()
                .put("soc0", 90).put("hist0", 1).put("oem0", 170));
        java.util.List<NativePanelRangeForecast.Marker> tags = f.markers(true, "KM");
        assertEquals(2, tags.size());
        f.position(tags, 300, 72, 4);
        assertEquals(0, tags.get(0).left, 0);
        assertEquals(0, tags.get(0).row);
        assertEquals(0, tags.get(1).row);
        assertEquals(NativePanelRangeForecast.Guide.VEHICLE, tags.get(1).guide);
    }

    @Test public void forecastReportsDistancePerPointAndComparesOnlyWithAnApplicableTrim() throws Exception {
        JSONObject cycle = new JSONObject("{\"soc0\":92,\"lastSoc\":44,\"evKm\":85.6}");
        NativePanelRangeForecast forecast = new NativePanelRangeForecast(cycle);
        assertEquals(48, forecast.socUsed, 0);
        assertEquals(85.6 / 48, forecast.kmPerPercent, .000001);
        assertEquals(1.1081116, NativePanelRangeModel.distanceInUnit(forecast.kmPerPercent, true), .00001);
        assertEquals(178, forecast.fullCharge, 0);
        assertEquals(178.0 / 115 - 1, forecast.ratedDifference(NativePanelRangeModel.spec("phev-19").ratedEvKm), .000001);
        assertEquals(178.0 / 170 - 1, forecast.ratedDifference(NativePanelRangeModel.spec("gt").ratedEvKm), .000001);
        assertTrue(Double.isNaN(forecast.ratedDifference(NativePanelRangeModel.spec("hev").ratedEvKm)));
        assertTrue(NativePanelRangeModel.knownSpec("unrecognized") == null);
        assertTrue(Double.isNaN(forecast.ratedDifference(Double.NaN)));

        for (String end : new String[] {"92", "98", "null", "-1", "110"}) {
            cycle.put("lastSoc", new JSONObject("{\"value\":" + end + "}").get("value"));
            NativePanelRangeForecast invalid = new NativePanelRangeForecast(cycle);
            assertTrue(Double.isNaN(invalid.kmPerPercent));
            assertTrue(Double.isNaN(invalid.ratedDifference(170)));
        }
    }

    @Test public void rechargeHistoryUsesPriorCyclesSeparatelyFromTheWeightedProjection() throws Exception {
        JSONArray cycles = new JSONArray("[{\"soc0\":99,\"lastSoc\":12,\"evKm\":999},"
                + "{\"soc0\":90,\"lastSoc\":50,\"evKm\":100},{\"soc0\":80,\"lastSoc\":75,\"evKm\":5},"
                + "{\"soc0\":76,\"lastSoc\":72,\"evKm\":99},{\"soc0\":100,\"lastSoc\":50,\"evKm\":2},"
                + "{\"soc0\":101,\"lastSoc\":50,\"evKm\":99},{\"soc0\":90,\"lastSoc\":null,\"evKm\":99}]");
        NativePanelRangeForecast.History history = new NativePanelRangeForecast.History(cycles);
        assertEquals(52.5, history.perCharge, 0);
        assertEquals(85, history.socStart, 0);
        assertEquals(62.5, history.socEnd, 0);
        assertEquals(22.5, history.socUsed, 0);
        assertEquals(233, history.fullCharge, 0);
        NativePanelRangeForecast.History missing = new NativePanelRangeForecast.History(new JSONArray("[{\"hist0\":170},null,{}]"));
        assertTrue(Double.isNaN(missing.perCharge));
        assertTrue(Double.isNaN(missing.socStart));
        assertTrue(Double.isNaN(missing.socEnd));
        assertTrue(Double.isNaN(missing.socUsed));
        assertTrue(Double.isNaN(missing.fullCharge));
    }

    @Test public void rechargeMarkerUsesElectricDistanceOnlyDuringExternalCharging() throws Exception {
        JSONObject cycle = new JSONObject("{\"soc0\":90,\"lastSoc\":60,\"evKm\":60,\"km\":78,\"oem0\":140}");
        NativePanelRangeForecast forecast = new NativePanelRangeForecast(cycle);
        assertEquals(60, forecast.chargingMarker(NativePanelRangeForecast.charging(" {1,0} ", null, true)), 0);
        assertEquals(60, forecast.chargingMarker(NativePanelRangeForecast.charging(null, "v1|charge|0|0|0", true)), 0);
        assertFalse(NativePanelRangeForecast.charging("0", "v1|charge|0|0|0", true));
        assertFalse(NativePanelRangeForecast.charging("1", null, false));
        assertFalse(NativePanelRangeForecast.charging(null, "v1|charge|1|0|0", true));
        assertFalse(NativePanelRangeForecast.charging(null, "v1|charge|0|0|-1", true));
        assertFalse(NativePanelRangeForecast.charging(null, "v1|regen|0|-1|-1", true));
        assertFalse(NativePanelRangeForecast.charging(null, "", true));
        assertTrue(Double.isNaN(forecast.chargingMarker(false)));
        cycle.put("evKm", 0);
        assertTrue(Double.isNaN(new NativePanelRangeForecast(cycle).chargingMarker(true)));
        cycle.put("evKm", -1);
        assertTrue(Double.isNaN(new NativePanelRangeForecast(cycle).chargingMarker(true)));
        assertTrue(Double.isNaN(new NativePanelRangeForecast(new JSONObject("{\"evKm\":60}")).chargingMarker(true)));
    }

    @Test public void forecastErrorUsesRemainingRangeOnlyBeforeDepletion() throws Exception {
        JSONObject cycle = new JSONObject("{\"evKm\":80,\"oem0\":100,\"lastOem\":25}");
        assertEquals(.05, NativePanelRangeForecast.forecastError(cycle, "oem0", "lastOem"), .00001);
        cycle.put("end", "depleted");
        assertEquals(-.2, NativePanelRangeForecast.forecastError(cycle, "oem0", "lastOem"), .00001);
        assertTrue(Double.isNaN(NativePanelRangeForecast.forecastError(cycle, "hist0", "lastHist")));
    }

    @Test public void distributionUsesDistanceAndLeavesMissingOrEmptyEstimatesUnavailable() {
        assertEquals(7.608695652, NativePanelRangeModel.share(42, 552), .00001);
        assertEquals(100, NativePanelRangeModel.share(420, 420), 0);
        assertEquals(0, NativePanelRangeModel.share(0, 420), 0);
        assertTrue(Double.isNaN(NativePanelRangeModel.share(Double.NaN, 420)));
        assertTrue(Double.isNaN(NativePanelRangeModel.share(0, 0)));
        assertTrue(Double.isNaN(NativePanelRangeModel.share(420, 300)));
    }
}
