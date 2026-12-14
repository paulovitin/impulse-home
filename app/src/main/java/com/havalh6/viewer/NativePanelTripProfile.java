package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;

/** Time-bucketed samples from a recorded trip or its retained route. */
final class NativePanelTripProfile {
    static final int BUCKETS = 400;
    final float[] values = new float[BUCKETS];
    final String metric, unit;
    final long start, end;
    final float low, high, scale;
    final boolean timed;
    final int count;

    NativePanelTripProfile(JSONObject trip, String metric, boolean fuelPer100) {
        this.metric = metric;
        unit = "ev".equals(metric) ? "kW" : "fuel".equals(metric) ? fuelPer100 ? "L/100 km" : "km/L"
                : "alt".equals(metric) ? "m" : "km/h";
        JSONArray rows = trip.optJSONArray("points");
        boolean route = rows == null || rows.length() < 2;
        if (route) rows = trip.optJSONArray("route");
        int size = rows == null ? 0 : rows.length();
        int timeColumn = route ? 7 : 0;
        long first = 0, last = 0;
        boolean hasTime = size > 1;
        for (int i = 0; i < size && hasTime; i++) {
            JSONArray row = rows.optJSONArray(i);
            long t = row == null ? 0 : row.optLong(timeColumn, 0);
            if (t <= 0 || t < last) hasTime = false;
            if (i == 0) first = t;
            last = t;
        }
        timed = hasTime && last > first;
        start = timed ? first : 0;
        end = timed ? last : size - 1;
        double span = Math.max(end - start, 1);
        double[] sums = new double[BUCKETS];
        int[] samples = new int[BUCKETS];
        for (int i = 0; i < size; i++) {
            JSONArray row = rows.optJSONArray(i);
            if (row == null) continue;
            double value = sample(row, route, metric, fuelPer100);
            if (!NativePanelData.finite(value)) continue;
            long offset = timed ? row.optLong(timeColumn) - start : i;
            int index = Math.max(0, Math.min(BUCKETS - 1, (int) (offset / span * BUCKETS)));
            sums[index] += value;
            samples[index]++;
        }
        boolean altitude = "alt".equals(metric);
        double min = altitude ? Double.POSITIVE_INFINITY : 0, max = Double.NEGATIVE_INFINITY;
        int finite = 0;
        for (int i = 0; i < BUCKETS; i++) {
            float value = samples[i] == 0 ? Float.NaN : (float) (sums[i] / samples[i]);
            values[i] = value;
            if (NativePanelData.finite(value)) {
                min = Math.min(value, min);
                max = Math.max(value, max);
                finite++;
            }
        }
        count = finite;
        if (finite == 0) { min = 0; max = 1; }
        if ("ev".equals(metric)) max = Math.max(0, max);
        if (altitude && max - min < 20) {
            double middle = (min + max) / 2;
            min = middle - 10;
            max = middle + 10;
        }
        if (max - min < .000001) max = min + 1;
        double tick = niceStep((max - min) / 5);
        low = (float) (Math.floor(min / tick + 1e-9) * tick);
        high = (float) (Math.ceil(max / tick - 1e-9) * tick);
        scale = (float) tick;
    }

    int nearest(float fraction) {
        int center = Math.max(0, Math.min(BUCKETS - 1, (int) (fraction * BUCKETS)));
        for (int offset = 0; offset < BUCKETS; offset++) {
            int before = center - offset, after = center + offset;
            if (before >= 0 && NativePanelData.finite(values[before])) return before;
            if (after < BUCKETS && NativePanelData.finite(values[after])) return after;
        }
        return -1;
    }

    private static double sample(JSONArray row, boolean route, String metric, boolean fuelPer100) {
        switch (metric) {
            case "ev": return row.optDouble(route ? 3 : 5);
            case "fuel":
                double rate = row.optDouble(route ? 5 : 7);
                int mode = row.optInt(route ? 4 : 6);
                return mode == TripSignals.FUEL_RUNNING && rate > 0 ? Math.min(40, fuelPer100 ? rate : 100 / rate) : 0;
            case "alt": return row.optDouble(route ? 6 : 3);
            default: return row.optDouble(route ? 2 : 4);
        }
    }

    private static double niceStep(double wanted) {
        double power = Math.pow(10, Math.floor(Math.log10(wanted)));
        for (double part : new double[]{1, 2, 2.5, 5}) {
            if (part * power >= wanted - 1e-9) return part * power;
        }
        return 10 * power;
    }
}
