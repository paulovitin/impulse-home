package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Locale;

/** Synthetic trip rows stay separate from the database and from export selections. */
final class NativePanelDemoTrips {
    static final String SIMULATED_ROUTE = "simulatedRoute";
    private static final int LIVE_STEPS = 480, SAVED_STEPS = 80;
    private static final long LIVE_INTERVAL_MS = 5_000, INITIAL_DRIVE_MS = 1_260_000, INITIAL_IDLE_MS = 120_000;
    private static final int HISTORY_DAYS = 400;
    private static final double INITIAL_KM = 12.4;
    private static final String[] STARTS = {"Riverside", "Downtown", "Parkview", "Lakeside"};
    private static final String[] ENDS = {"Downtown", "Riverside", "Harbor", "Parkview"};
    final JSONArray trips = new JSONArray();
    private final long sessionTime;
    private JSONArray days, months;
    private String bars;
    private final long liveStart;
    private final JSONArray livePoints = new JSONArray();
    private long liveAt = Long.MIN_VALUE;
    private JSONObject live, liveDetail;

    NativePanelDemoTrips() { this(System.currentTimeMillis()); }

    NativePanelDemoTrips(long now) {
        sessionTime = now;
        liveStart = now - INITIAL_DRIVE_MS - INITIAL_IDLE_MS;
        Calendar at = NativePanelEnergyHistory.midnight(now);
        for (int i = 0; i < 8; i++) {
            if (i % 2 == 1) at.add(Calendar.DATE, -1);
            at.set(Calendar.HOUR_OF_DAY, i % 2 == 0 ? 18 : 8);
            at.set(Calendar.MINUTE, 10 + i * 3);
            double km = Math.round((6 + 9 * Math.abs(Math.sin(i * 2.3))) * 10) / 10d;
            double litres = km / (14 + 4 * Math.cos(i));
            long start = at.getTimeInMillis();
            try {
                trips.put(new JSONObject().put("startMs", start).put("endMs", start + Math.round(km * 150_000))
                        .put("km", km).put("kmIntegrated", km * 1.03).put("evShare", .58).put("evKm", km * .58)
                        .put("fuelL", litres).put("kmPerL", km / litres).put("kwhOut", km * .15)
                        .put("kwhIn", km * .05).put("kwhPer100Km", 10).put("driveMs", Math.round(km * 140_000))
                        .put("idleMs", 90_000).put("harshAccel", i % 3).put("harshBrake", i % 2)
                        .put("maxKmh", 60 + i * 4).put("climbM", 12 + i * 5).put("stops", 3 + i)
                        .put("startPlace", STARTS[i % 4]).put("endPlace", ENDS[i % 4]).put("detailKept", 1));
            } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        }
    }

    private static double dayKm(int i) {
        return Math.round((18 + 14 * Math.abs(Math.sin(i * 1.7))) * 10) / 10d;
    }

    private static double dayFuel(double km, int i) { return km / (15 + 3 * Math.sin(i)); }
    private static double dayPower(int i) { return .14 + .05 * Math.sin(i * 2.3); }

    // The dashboard needs only the rates. Build the calendar rows on the first History visit.
    static final class Efficiency {
        static final double EV, FUEL;
        static {
            double km = 0, fuel = 0, out = 0;
            for (int i = 0; i < HISTORY_DAYS; i++) {
                if (i % 7 == 6) continue;
                double distance = dayKm(i);
                km += distance;
                fuel += dayFuel(distance, i);
                out += distance * dayPower(i);
            }
            EV = NativePanelRangeModel.evEfficiency(km, km * .55, out, km * .04);
            FUEL = NativePanelRangeModel.fuelEfficiency(km, km * .55, fuel);
        }
    }

    String bars() {
        if (bars == null) {
            double[] week = new double[7];
            for (int i = 0; i < 6; i++) week[6 - i] = dayPower(i);
            bars = NativePanelEnergyHistory.normalizedBars(week);
        }
        return bars;
    }

    JSONArray days() {
        if (days != null) return days;
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        Calendar at = NativePanelEnergyHistory.midnight(sessionTime);
        at.add(Calendar.DATE, 1 - HISTORY_DAYS);
        days = new JSONArray();
        for (int i = HISTORY_DAYS - 1; i >= 0; i--, at.add(Calendar.DATE, 1)) {
            if (i % 7 == 6) continue;
            double km = dayKm(i);
            try {
                days.put(new JSONObject().put("period", fmt.format(at.getTime())).put("trips", 2)
                        .put("km", km).put("driveMs", Math.round(km * 110_000)).put("fuelL", dayFuel(km,i))
                        .put("kwhOut", km * dayPower(i)).put("kwhIn", km * .04).put("evKm", km * .55));
            } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        }
        return days;
    }

    JSONArray months() {
        if (months == null) months = NativePanelEnergyHistory.groupMonths(days());
        return months;
    }

    JSONObject stopsFor(NativePanelEnergyHistory.Period period) {
        switch (period) {
            case WEEK: return stopTotals(0, 0, 3, 150);
            case MONTH: return stopTotals(1, 70, 9, 540);
            case YEAR: return stopTotals(12, 820, 52, 3100);
            default: return stopTotals(14, 950, 60, 3600);
        }
    }

    private static JSONObject stopTotals(int refuels, int fuel, int charges, int charge) {
        try {
            return new JSONObject().put("refuels", refuels).put("refuelPct", fuel)
                    .put("charges", charges).put("chargePct", charge);
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
    }

    JSONObject live(long now) {
        long extra = Math.max(liveAt, Math.max(0, now - liveStart - INITIAL_DRIVE_MS - INITIAL_IDLE_MS) / 1000 * 1000);
        if (extra == liveAt) return live;
        liveAt = extra;
        double increasedKm = extra / 90_000d;
        double km = INITIAL_KM + increasedKm;
        try {
            live = new JSONObject().put("open", true).put("startMs", liveStart)
                    .put("km", km).put("kmIntegrated", km + .3).put("driveMs", INITIAL_DRIVE_MS + extra)
                    .put("idleMs", INITIAL_IDLE_MS).put("evShare", .64).put("kwhPer100Km", 11.8)
                    .put("kmPerL", 16.2 + .6 * Math.sin(now / 20_000d)).put("fuelL", .77 + increasedKm / 16.2 * .36)
                    .put("kwhOut", 1.9 + increasedKm * .12).put("kwhIn", .4 + increasedKm * .03)
                    .put("maxKmh", 72).put("stops", 6).put("harshAccel", 1).put("harshBrake", 0)
                    .put("climbM", 38).put("socStart", 72).put("socEnd", 58)
                    .put("fuelPctStart", 64).put("fuelPctEnd", 62);
        } catch (JSONException impossible) { throw new IllegalStateException(impossible); }
        return live;
    }

    JSONObject detail(JSONObject t) {
        if (!owns(t)) return null;
        try {
            long start = t.optLong("startMs"), span = t.optLong("driveMs") + t.optLong("idleMs");
            if (t == live) return liveDetail(t, span);
            JSONObject out = new JSONObject(t.toString());
            JSONArray points = new JSONArray();
            double km = t.optDouble("km", 0);
            double variant = (start >>> 18) % 5 / 500d;
            int steps = Math.max(SAVED_STEPS, (int) ((span + 7_999) / 8_000));
            for (int i = 0; i <= steps; i++) {
                double ratio = i / (double) steps;
                points.put(point(start + Math.round(span * ratio), ratio, km * ratio, variant));
            }
            return out.put(SIMULATED_ROUTE, true).put("points", points).put("stops", stops(points));
        } catch (JSONException ignored) { return t; }
    }

    private boolean owns(JSONObject trip) {
        if (trip == null) return false;
        if (trip == live) return true;
        for (int i = 0; i < trips.length(); i++) if (trip == trips.optJSONObject(i)) return true;
        return false;
    }

    private JSONObject liveDetail(JSONObject summary, long elapsed) throws JSONException {
        int last = Math.min(LIVE_STEPS, (int) (Math.max(0, elapsed) / LIVE_INTERVAL_MS));
        if (liveDetail != null && livePoints.length() == last + 1) return liveDetail;
        for (int i = livePoints.length(); i <= last; i++) {
            long dt = i * LIVE_INTERVAL_MS;
            long initial = INITIAL_DRIVE_MS + INITIAL_IDLE_MS;
            double km = dt <= initial ? INITIAL_KM * dt / initial : INITIAL_KM + (dt - initial) / 90_000d;
            livePoints.put(point(liveStart + dt, i / (double) LIVE_STEPS, km, 0));
        }
        liveDetail = new JSONObject(summary.toString()).put(SIMULATED_ROUTE, true)
                .put("points", livePoints).put("stops", stops(livePoints));
        return liveDetail;
    }

    private static JSONArray point(long at, double ratio, double km, double variant) throws JSONException {
        // A fictional course around the equator and prime meridian, independent of device location.
        double a = ratio * Math.PI * 1.8;
        boolean halted = ratio >= .34 && ratio <= .42;
        double position = halted ? .34 : ratio <= .42 ? ratio : ratio - .08;
        double turn = position * Math.PI * 1.8;
        double lat = .035 + variant + .022 * Math.sin(turn) + .004 * Math.sin(turn * 3);
        double lon = .035 + .027 * Math.cos(turn) - .006 * Math.sin(turn * 2);
        double speed = halted ? 0 : 15 + 58 * Math.max(0, Math.sin(ratio * Math.PI * 2.25));
        double kw = halted ? 0 : 8 + 14 * Math.sin(a * 5 + .9);
        double elevation = 68 + 37 * Math.sin(Math.PI * ratio);
        boolean engine = ratio > .45 && ratio < .73;
        return new JSONArray().put(at).put(lat).put(lon).put(elevation).put(speed).put(kw)
                .put(engine ? TripSignals.FUEL_RUNNING : TripSignals.FUEL_UNKNOWN)
                .put(engine ? 5.2 + 1.8 * Math.sin(ratio * 24) : 0).put(engine ? 1 : 0).put(km);
    }

    private static JSONArray stops(JSONArray points) throws JSONException {
        JSONArray stops = new JSONArray();
        if (points.length() >= 50) {
            JSONArray point = points.getJSONArray(48);
            stops.put(new JSONObject().put("kind", "charge").put("amount", 12).put("t", point.optLong(0))
                    .put("lat", point.optDouble(1)).put("lon", point.optDouble(2)));
        }
        if (points.length() >= 80) {
            JSONArray point = points.getJSONArray(76);
            stops.put(new JSONObject().put("kind", "refuel").put("amount", 7.5).put("t", point.optLong(0))
                    .put("lat", point.optDouble(1)).put("lon", point.optDouble(2)));
        }
        return stops;
    }
}
