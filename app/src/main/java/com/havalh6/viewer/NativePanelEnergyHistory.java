package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/** Maps sparse trip-store aggregates to calendar slots and totals. */
final class NativePanelEnergyHistory {
    enum Period {
        WEEK("7 dias", 7), MONTH("30 dias", 30), YEAR("12 meses", 12), ALL("Todo o período", 0);

        final String label;
        final int count;
        Period(String label, int count) { this.label = label; this.count = count; }
        boolean monthly() { return this == YEAR || this == ALL; }

        long start(long now) {
            if (this == ALL) return 0;
            Calendar from = midnight(now);
            if (monthly()) from.set(Calendar.DAY_OF_MONTH, 1);
            from.add(monthly() ? Calendar.MONTH : Calendar.DATE, 1 - count);
            return from.getTimeInMillis();
        }
    }

    private static final String[] MONTHS = {"JAN", "FEV", "MAR", "ABR", "MAI", "JUN",
            "JUL", "AGO", "SET", "OUT", "NOV", "DEZ"};
    final ArrayList<Bar> bars = new ArrayList<>();
    final ArrayList<JSONObject> rows = new ArrayList<>();
    final NativePanelTripStats.Totals totals = new NativePanelTripStats.Totals();
    final double peak;
    private final Period period;

    NativePanelEnergyHistory(Period period, JSONArray daily, JSONArray monthly, JSONObject recorded, long now) {
        this.period = period;
        boolean byMonth = period.monthly();
        SimpleDateFormat fmt = new SimpleDateFormat(byMonth ? "yyyy-MM" : "yyyy-MM-dd", Locale.ROOT);
        Calendar cursor = midnight(now);
        if (byMonth) cursor.set(Calendar.DAY_OF_MONTH, 1);

        Map<String, JSONObject> byPeriod = new HashMap<>();
        JSONArray source = byMonth ? monthly : daily;
        if (source != null) for (int i = 0; i < source.length(); i++) {
            JSONObject row = source.optJSONObject(i);
            if (row == null) continue;
            String key = row.optString("period");
            if (!key.isEmpty()) byPeriod.put(key, row);
        }

        int unit = byMonth ? Calendar.MONTH : Calendar.DATE;
        int count = period.count;
        if (period == Period.ALL) {
            for (count = 1; count < 36; count++) {
                Calendar early = (Calendar) cursor.clone();
                early.add(Calendar.MONTH, -count);
                String key = fmt.format(early.getTime());
                boolean older = false;
                for (String p : byPeriod.keySet()) if (p.compareTo(key) <= 0) { older = true; break; }
                if (!older) break;
            }
        }
        cursor.add(unit, 1 - count);

        double max = 0;
        for (int i = 0; i < count; i++, cursor.add(unit, 1)) {
            JSONObject value = byPeriod.get(fmt.format(cursor.getTime()));
            boolean showLabel = byMonth ? count <= 12 || (count - 1 - i) % 3 == 0
                    : period == Period.WEEK || (count - 1 - i) % 5 == 0;
            String label = "";
            if (showLabel) {
                if (byMonth) label = MONTHS[cursor.get(Calendar.MONTH)];
                else if (period == Period.WEEK) label = "DSTQQSS".substring(cursor.get(Calendar.DAY_OF_WEEK) - 1,
                        cursor.get(Calendar.DAY_OF_WEEK));
                else label = Integer.toString(cursor.get(Calendar.DAY_OF_MONTH));
            }
            Bar bar = new Bar(label, value);
            bars.add(bar);
            max = Math.max(max, bar.km);
            if (value != null && period != Period.ALL) rows.add(value);
        }
        peak = max;

        if (period == Period.ALL) {
            ArrayList<String> keys = new ArrayList<>(byPeriod.keySet());
            java.util.Collections.sort(keys);
            String current = fmt.format(new java.util.Date(now));
            for (String key : keys) if (key.compareTo(current) <= 0) rows.add(byPeriod.get(key));
            if (recorded != null && recorded.has("km")) {
                totals.add(recorded);
                return;
            }
        }
        for (JSONObject row : rows) totals.add(row);
    }

    static double fuelRatio(double km, double electric, double litres, boolean totalDistance) {
        if (!(litres >= TripSummary.MIN_FUEL_FOR_RATIO_L)) return Double.NaN;
        if (totalDistance) return km > 0 ? km / litres : Double.NaN;
        double engineKm = km - electric;
        return engineKm >= .1 ? engineKm / litres : Double.NaN;
    }

    String distanceAverages() {
        // Include empty days and months. The lifetime chart is capped at 36
        // bars, so its width is not a valid denominator for lifetime distance.
        String perSlot = period == Period.ALL ? "" : NativePanelData.limit(totals.km / period.count, 1,
                period.monthly() ? " km por mês" : " km por dia");
        String speed = totals.driveMs > 0 && totals.km > 0
                ? NativePanelData.limit(totals.km * 3600000 / totals.driveMs, 0, " km/h em média") : "";
        return NativePanelGlance.joined(perSlot, speed);
    }

    String electricDistance() {
        String share = totals.km >= .1 ? " (" + Math.round(100 * totals.electric / totals.km) + "%)" : "";
        return NativePanelData.limit(totals.electric, 1, " km elétricos") + share;
    }

    String recoveredEnergy() {
        String share = totals.drawn > 0 && totals.recovered > 0
                ? " (" + Math.round(100 * totals.recovered / totals.drawn) + "%)" : "";
        return NativePanelData.limit(totals.recovered, 1, " kWh recuperados") + share;
    }

    static String normalizedBars(double[] values) {
        double peak = 0;
        for (double v : values) if (Double.isFinite(v)) peak = Math.max(peak, v);
        StringBuilder csv = new StringBuilder();
        for (double v : values) {
            if (csv.length() > 0) csv.append(',');
            csv.append(peak > 0 && v > 0 && Double.isFinite(v) ? Math.max(4, Math.round(v * 100 / peak)) : 0);
        }
        return csv.toString();
    }

    static Calendar midnight(long now) {
        Calendar date = Calendar.getInstance();
        date.setTimeInMillis(now);
        date.set(Calendar.HOUR_OF_DAY, 0);
        date.set(Calendar.MINUTE, 0);
        date.set(Calendar.SECOND, 0);
        date.set(Calendar.MILLISECOND, 0);
        return date;
    }

    static JSONArray groupMonths(JSONArray daily) {
        Map<String, NativePanelTripStats.Totals> grouped = new java.util.TreeMap<>();
        for (int i = 0; i < daily.length(); i++) {
            JSONObject day = daily.optJSONObject(i);
            if (day == null) continue;
            String key = day.optString("period");
            if (key.length() < 7) continue;
            String month = key.substring(0, 7);
            NativePanelTripStats.Totals total = grouped.get(month);
            if (total == null) {
                total = new NativePanelTripStats.Totals();
                grouped.put(month, total);
            }
            total.add(day);
        }
        JSONArray months = new JSONArray();
        for (Map.Entry<String, NativePanelTripStats.Totals> entry : grouped.entrySet()) {
            NativePanelTripStats.Totals t = entry.getValue();
            try {
                months.put(new JSONObject().put("period", entry.getKey()).put("trips", t.trips)
                        .put("km", t.km).put("evKm", t.electric).put("fuelL", t.fuel)
                        .put("kwhOut", t.drawn).put("kwhIn", t.recovered).put("driveMs", t.driveMs));
            } catch (JSONException ignored) { /* Ignore corrupted rows. */ }
        }
        return months;
    }

    static final class Bar {
        final String label;
        final double km, electric;
        Bar(String label, JSONObject row) {
            this.label = label;
            km = row == null ? 0 : Math.max(0, row.optDouble("km", 0));
            electric = row == null ? 0 : NativePanelData.clamp(row.optDouble("evKm", 0), 0, km);
        }
    }
}
