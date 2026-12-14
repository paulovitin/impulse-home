package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.util.Calendar;
import java.util.GregorianCalendar;

import static org.junit.Assert.*;

public class NativePanelEnergyHistoryTest {
    private static final long NOW = new GregorianCalendar(2026, Calendar.MARCH, 2, 13, 0).getTimeInMillis();

    @Test public void distanceAveragesUseCalendarSlotsAndActualDrivingTime() throws Exception {
        JSONArray days = new JSONArray().put(row("2026-02-23", 900, 800))
                .put(row("2026-02-24", 70, 35).put("driveMs", 3600000))
                .put(row("2026-03-02", 140, 70).put("driveMs", 7200000))
                .put(row("2026-03-03", 900, 800));
        NativePanelEnergyHistory week = new NativePanelEnergyHistory(
                NativePanelEnergyHistory.Period.WEEK, days, null, null, NOW);
        assertEquals("30,0 km por dia · 70 km/h em média", week.distanceAverages());
        assertEquals("105,0 km elétricos (50%)", week.electricDistance());
        JSONArray months = new JSONArray().put(row("2026-03", 120, 10).put("kwhIn", 3).put("kwhOut", 12));
        NativePanelEnergyHistory year = new NativePanelEnergyHistory(
                NativePanelEnergyHistory.Period.YEAR, null, months, null, NOW);
        assertEquals("10,0 km por mês", year.distanceAverages());
        assertEquals("3,0 kWh recuperados (25%)", year.recoveredEnergy());
        NativePanelEnergyHistory all = new NativePanelEnergyHistory(
                NativePanelEnergyHistory.Period.ALL, null, months, row("all", 0, 0), NOW);
        assertEquals("", all.distanceAverages());
        assertFalse(all.electricDistance().contains("%"));
        assertFalse(all.recoveredEnergy().contains("%"));
    }

    @Test public void fuelBasisUsesTheSameCutoffsInHistoryAndTripDetails() {
        assertTrue(Double.isNaN(NativePanelEnergyHistory.fuelRatio(.09, 0, .05, false)));
        assertTrue(Double.isNaN(NativePanelEnergyHistory.fuelRatio(100, 80, .049, true)));
        assertEquals(2, NativePanelEnergyHistory.fuelRatio(.1, 0, .05, false), .001);
        assertEquals(1, NativePanelEnergyHistory.fuelRatio(.05, .05, .05, true), .001);
        double engine = NativePanelEnergyHistory.fuelRatio(100, 40, 5, false);
        double entire = NativePanelEnergyHistory.fuelRatio(100, 40, 5, true);
        assertEquals("12.0", NativePanelEnergyPresentation.fuel(engine, false));
        assertEquals("8.3", NativePanelEnergyPresentation.fuel(engine, true));
        assertEquals("5.0", NativePanelEnergyPresentation.fuel(entire, true));
    }

    @Test public void monthlyComparisonStopsOnTheSameDateAndClampsShortMonths() throws Exception {
        JSONArray days = new JSONArray()
                .put(row("2026-02-01", 10, 3))
                .put(row("2026-02-02", 20, 6))
                .put(row("2026-02-03", 40, 12))
                .put(row("2026-02-28", 50, 25))
                .put(row("2026-03-01", 30, 10))
                .put(row("2026-03-03", 60, 18))
                .put(row("2026-04-01", 100, 95));
        NativePanelTripStats.MonthComparison early = NativePanelTripStats.compareMonths(days, NOW);
        assertTrue(early.comparable);
        assertEquals(2, early.day);
        assertEquals(2, early.previousDay);
        assertEquals(30, early.current.km, .001);
        assertEquals(30, early.previous.km, .001);
        assertEquals(9, early.previous.electric, .001);
        long march31 = new GregorianCalendar(2026, Calendar.MARCH, 31, 13, 0).getTimeInMillis();
        NativePanelTripStats.MonthComparison late = NativePanelTripStats.compareMonths(days, march31);
        assertEquals(31, late.day);
        assertEquals(28, late.previousDay);
        assertEquals(90, late.current.km, .001);
        assertEquals(120, late.previous.km, .001);
        assertFalse(NativePanelTripStats.compareMonths(new JSONArray(), NOW).comparable);
    }

    @Test public void retainsEmptyCalendarSlotsAndUsesDistanceForStackedBars() throws Exception {
        JSONArray days = new JSONArray()
                .put(row("2026-02-20", 100, 0))
                .put(row("2026-02-26", 10, 4))
                .put(row("2026-03-01", 6, 7))
                .put(row("2026-03-03", 200, 0));
        NativePanelEnergyHistory history = new NativePanelEnergyHistory(
                NativePanelEnergyHistory.Period.WEEK, days, null, null, NOW);
        assertEquals(7, history.bars.size());
        assertEquals(10, history.peak, .0001);
        assertEquals(10, history.bars.get(2).km, .0001);
        assertEquals(4, history.bars.get(2).electric, .0001);
        assertEquals(0, history.bars.get(3).km, 0);
        assertEquals(6, history.bars.get(5).electric, .0001);
        assertEquals(16, history.totals.km, .0001);
        assertEquals(10, history.totals.electric, .0001);
        assertEquals(2, history.totals.trips);
        assertEquals("2026-02-24", new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT)
                .format(NativePanelEnergyHistory.Period.WEEK.start(NOW)));
    }

    @Test public void usesMonthlyRowsForTheLastYearAndTheStoreTotalsForLifetime() throws Exception {
        JSONArray months = new JSONArray().put(row("2022-01", 90, 25))
                .put(row("2025-04", 15, 8))
                .put(row("2026-03", 18, 12))
                .put(row("2026-04", 30, 20));
        NativePanelEnergyHistory year = new NativePanelEnergyHistory(
                NativePanelEnergyHistory.Period.YEAR, null, months, null, NOW);
        assertEquals(12, year.bars.size());
        assertEquals("ABR", year.bars.get(0).label);
        assertEquals("MAR", year.bars.get(11).label);
        assertEquals(33, year.totals.km, .0001);
        NativePanelEnergyHistory all = new NativePanelEnergyHistory(
                NativePanelEnergyHistory.Period.ALL, null, months, row("lifetime", 123, 45), NOW);
        assertEquals(36, all.bars.size());
        assertEquals(3, all.rows.size());
        assertEquals(123, all.totals.km, .0001);
        assertEquals(45, all.totals.electric, .0001);
    }

    @Test public void groupsDemoDaysByMonthAndPricesOnlyNetElectricUse() throws Exception {
        JSONArray months = NativePanelEnergyHistory.groupMonths(new JSONArray()
                .put(row("2026-01-02", 10, 8)).put(row("2026-01-03", 7, 2)).put(row("2026-02-03", 1, 0)));
        assertEquals(2, months.length());
        assertEquals("2026-01", months.getJSONObject(0).getString("period"));
        assertEquals(17, months.getJSONObject(0).getDouble("km"), .0001);
        JSONObject event = new JSONObject().put("fuelL", 2).put("kwhOut", 5).put("kwhIn", 6);
        NativePanelPrice.Cost cost = NativePanelPrice.Cost.of(event, 6, 1);
        assertTrue(cost.known);
        assertEquals(12, cost.total(), .0001);
        assertEquals(0, cost.electric, .0001);
        assertFalse(NativePanelPrice.Cost.of(event, Double.NaN, Double.NaN).known);
    }

    @Test public void appendsOnlyNewRoutePointsAndThinsOldPointsBeforeNewOnes() throws Exception {
        NativePanelTripStats.RouteUpdate route = NativePanelTripStats.appendRoute(
                new JSONArray("[[100],[200]]"), new JSONArray("[[200],[300],[300],[400],[500]]"), 200, 3);
        assertEquals("[[100],[200],[300],[400],[500]]", route.points.toString());
        assertEquals(500, route.latest);
        JSONArray saved = new JSONArray(), next = new JSONArray();
        for (int i = 1; i <= 13; i++) saved.put(new JSONArray().put(i));
        for (int i = 14; i <= 20; i++) next.put(new JSONArray().put(i));
        NativePanelTripStats.RouteUpdate compact = NativePanelTripStats.appendRoute(saved, next, 13, 16);
        assertEquals("[[1],[3],[5],[7],[9],[11],[12],[13],[14],[15],[16],[17],[18],[19],[20]]", compact.points.toString());
        assertEquals(20, compact.latest);
    }

    @Test public void usesTheSavedDrivingStopCountFromTheSummary() throws Exception {
        JSONObject summary = new JSONObject().put("stops", 6);
        JSONObject detail = new JSONObject().put("km", 10).put("stops",
                new JSONArray().put(new JSONObject().put("kind", "charge")));
        String values = NativePanelTripStats.driving(detail, summary);
        assertTrue(values.contains("6 paradas"));
        assertFalse(values.contains("1 parada"));
        assertFalse(NativePanelTripStats.driving(detail, null).contains("paradas"));
    }

    @Test public void pricesFuelAndElectricityAtTheTripDateUsingTheBlendedInventory() throws Exception {
        long fuelStop = 60_000;
        long duplicate = 120_000;
        long electricStop = 9_000_000;
        long following = 18_000_000;
        String stops = new JSONArray()
                .put(stop("refuel", fuelStop, 10, 60, 20))
                .put(stop("refuel", duplicate, Double.NaN, 60, 20))
                .put(stop("charge", electricStop, 20, 80, 60))
                .put(stop("refuel", following, 50, 80, 15)).toString();
        JSONObject paid = new JSONObject().put("refuel:" + duplicate, 8).put("charge:" + electricStop, 2);
        NativePanelPrice.Timeline timeline = new NativePanelPrice.Timeline(stops, paid, 6, 1, 50, 20);
        assertEquals(6, timeline.at(false, fuelStop - 1), .0001);
        assertEquals(7.6, timeline.at(false, fuelStop), .0001);
        assertEquals(7.6, timeline.at(false, duplicate), .0001);
        assertEquals(1, timeline.at(true, electricStop - 1), .0001);
        assertEquals(1.75, timeline.at(true, electricStop), .0001);
        assertEquals(7.0, timeline.at(false, following), .0001);
        assertEquals(1.75, timeline.at(true, following), .0001);
        JSONObject row = new JSONObject().put("fuelL", 3).put("kwhOut", 4).put("kwhIn", 1);
        NativePanelPrice.Cost partial = NativePanelPrice.Cost.of(row, 6, Double.NaN);
        assertTrue(partial.known && partial.partial);
        assertEquals(18, partial.total(), .0001);
    }

    private static JSONObject stop(String kind, long at, double before, double after, double amount) throws Exception {
        return new JSONObject().put("kind", kind).put("t", at)
                .put("before", Double.isNaN(before) ? JSONObject.NULL : before).put("after", after).put("amount", amount);
    }

    private static JSONObject row(String period, double km, double ev) throws Exception {
        return new JSONObject().put("period", period).put("km", km).put("evKm", ev).put("trips", 1);
    }
}
