package com.havalh6.viewer;

/** Cluster-compatible values for the native graph series. */
final class NativePanelGraphsSignal {
    private NativePanelGraphsSignal() {}

    static double fuel(String raw, boolean average) {
        if (raw == null || raw.isEmpty()) return Double.NaN;
        if (average && !raw.trim().startsWith("{")) {
            double value = TripSignals.parseNumber(raw);
            return TripSignals.inRange(value, 0, 40) ? value : Double.NaN;
        }
        TripSignals.FuelRate rate = TripSignals.parseFuelInst(raw);
        if (rate == null || rate.mode == TripSignals.FUEL_UNKNOWN) return Double.NaN;
        if (rate.mode == TripSignals.FUEL_IDLE || rate.value == 0) return 0;
        double value = Math.floor(1000 / rate.value) / 10;
        return TripSignals.inRange(value, 0, 40) ? value : Double.NaN;
    }

    static double electric(double kw, double speed, double previous) {
        if (!NativePanelData.finite(kw) || !TripSignals.inRange(speed, 0, 300)) return Double.NaN;
        double consumption = speed > .5 ? kw * 100 / speed : 0;
        if (speed > .5 && speed < 10) {
            double x = speed / 10;
            consumption *= x * x * x * (4 - 3 * x);
        }
        return NativePanelData.finite(previous) ? previous * .7 + consumption * .3 : consumption;
    }
}
