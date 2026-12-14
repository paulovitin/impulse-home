package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

import static com.havalh6.viewer.NativePanelRangeModel.clamp;
import static com.havalh6.viewer.NativePanelRangeModel.finite;

final class NativePanelRangeForecast {
    final double socStart, socEnd, socUsed, evKm, totalKm, vehicle, history, trend, fullCharge, axisKm;
    final double kmPerPercent;
    final double[] km, soc;
    final boolean measured;

    NativePanelRangeForecast(JSONObject cycle) {
        socStart = validSoc(cycle.optDouble("soc0"));
        socEnd = validSoc(cycle.optDouble("lastSoc"));
        evKm = positiveOrZero(cycle.optDouble("evKm"));
        double total = positiveOrZero(cycle.optDouble("km"));
        totalKm = finite(total) ? total : finite(evKm) ? evKm : 0;
        vehicle = cycle.optDouble("oem0");
        history = cycle.optDouble("hist0");
        socUsed = Math.max(0, socStart - socEnd);
        kmPerPercent = socUsed > 0 && evKm > 0 ? evKm / socUsed : Double.NaN;
        trend = NativePanelRangeModel.round(socStart * kmPerPercent);
        fullCharge = NativePanelRangeModel.round(kmPerPercent * 100);
        JSONArray points = cycle.optJSONArray("points");
        int count = points == null ? 0 : points.length();
        km = new double[count];
        soc = new double[count];
        double max = Math.max(10, totalKm);
        boolean adjacent = false;
        boolean pair = false;
        for (int i = 0; i < count; i++) {
            JSONArray point = points.optJSONArray(i);
            km[i] = point == null ? Double.NaN : point.optDouble(3);
            soc[i] = point == null ? Double.NaN : validSoc(point.optDouble(1));
            boolean valid = sampleValid(i);
            if (valid) max = Math.max(max, km[i]);
            pair |= adjacent && valid;
            adjacent = valid;
        }
        measured = pair;
        for (double km : new double[]{evKm, vehicle, history, trend}) if (finite(km)) max = Math.max(max, km);
        axisKm = Math.ceil(max * 1.08 / 10) * 10;
    }

    boolean hasData() { return measured || finite(socStart) && (vehicle > 0 || history > 0); }
    boolean hasTrend() { return measured && trend > totalKm && finite(socEnd); }
    boolean sampleValid(int i) { return finite(km[i]) && km[i] >= 0 && finite(soc[i]); }
    double ratedDifference(double ratedKm) { return ratedKm > 0 && finite(ratedKm) ? fullCharge / ratedKm - 1 : Double.NaN; }
    double chargingMarker(boolean charging) { return charging && hasData() && evKm > 0 ? evKm : Double.NaN; }
    double x(double distance) { return distance / axisKm; }
    static double y(double percent) { return 1 - clamp(percent, 0, 100) / 100; }

    enum Guide {
        TREND("TENDÊNCIA"), HISTORY("HISTÓRICO"), VEHICLE("VEÍCULO"), CHARGE("RECARGA");
        final String title;
        Guide(String title) { this.title = title; }
    }

    static final class Marker {
        final Guide guide;
        final double km;
        final String distance;
        float left;
        int row;

        Marker(Guide guide, double km, String unit) {
            this.guide = guide;
            this.km = km;
            distance = Math.round(NativePanelRangeModel.distanceInUnit(km, "MI".equals(unit))) + " " + unit;
        }
    }

    List<Marker> markers(boolean charging, String unit) {
        List<Marker> markers = new ArrayList<>(4);
        if (!hasData()) return markers;
        if (trend > 0 && finite(trend)) markers.add(new Marker(Guide.TREND, trend, unit));
        if (history > 0 && finite(history)) markers.add(new Marker(Guide.HISTORY, history, unit));
        if (vehicle > 0 && finite(vehicle)) markers.add(new Marker(Guide.VEHICLE, vehicle, unit));
        if (finite(chargingMarker(charging))) markers.add(new Marker(Guide.CHARGE, evKm, unit));
        markers.sort((a, b) -> Double.compare(a.km, b.km));
        return markers;
    }

    // Keep each line at the actual distance. Only the labels move at the plot edges.
    void position(List<Marker> markers, float width, float tagWidth, float gap) {
        for (int i = 0; i < markers.size(); i++) {
            Marker m = markers.get(i);
            m.left = (float) clamp(x(m.km) * width - tagWidth / 2, 0, Math.max(0, width - tagWidth));
            int occupied = 0;
            for (int j = 0; j < i; j++) {
                Marker other = markers.get(j);
                if (m.left - other.left < tagWidth + gap) occupied |= 1 << other.row;
            }
            m.row = Integer.numberOfTrailingZeros(~occupied);
        }
    }

    static boolean charging(String state, String powerFlow, boolean plugIn) {
        if (!plugIn) return false;
        Boolean signal = TripSignals.parseBool(state);
        if (signal != null) return signal;
        NativeScenePowerPacket packet = NativeScenePowerPacket.parse(powerFlow);
        return packet != null && NativeScenePowerMotion.plugAllowed(true, "charge".equals(packet.state),
                packet.ice, packet.front, packet.rear);
    }

    static final class History {
        final double perCharge, socStart, socEnd, socUsed, fullCharge;

        History(JSONArray cycles) {
            double km = 0, start = 0, end = 0;
            int count = 0;
            for (int i = 1; cycles != null && i < cycles.length(); i++) {
                JSONObject cycle = cycles.optJSONObject(i);
                if (cycle == null) continue;
                double driven = cycle.optDouble("evKm");
                double startSoc = validSoc(cycle.optDouble("soc0"));
                double endSoc = validSoc(cycle.optDouble("lastSoc"));
                if (!(startSoc - endSoc >= 5) || !(driven > 2) || !finite(driven)) continue;
                km += driven;
                start += startSoc;
                end += endSoc;
                count++;
            }
            perCharge = count > 0 ? km / count : Double.NaN;
            socStart = count > 0 ? start / count : Double.NaN;
            socEnd = count > 0 ? end / count : Double.NaN;
            socUsed = count > 0 ? (start - end) / count : Double.NaN;
            fullCharge = count > 0 ? NativePanelRangeModel.round(km * 100 / (start - end)) : Double.NaN;
        }
    }

    private static double validSoc(double soc) { return soc >= 0 && soc <= 100 ? soc : Double.NaN; }
    private static double positiveOrZero(double km) { return finite(km) && km >= 0 ? km : Double.NaN; }

    static double forecastError(JSONObject cycle, String initialKey, String remainingKey) {
        double initial = cycle.optDouble(initialKey);
        double driven = cycle.optDouble("evKm");
        double remaining = "depleted".equals(cycle.optString("end")) ? 0 : cycle.optDouble(remainingKey);
        return initial > 1 && finite(driven) && finite(remaining) ? (driven + remaining) / initial - 1 : Double.NaN;
    }
}
