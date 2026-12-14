package com.havalh6.viewer;

/** A resource level and its change since the current trip began. */
final class NativePanelEnergyLevel {
    final double now, start, base, change;

    NativePanelEnergyLevel(double now, double start) {
        this.now = percent(now);
        this.start = percent(start);
        base = !NativePanelData.finite(this.now) ? 0 : NativePanelData.finite(this.start)
                ? Math.min(this.now, this.start) : this.now;
        change = NativePanelData.finite(this.now) && NativePanelData.finite(this.start) ? this.now - this.start : 0;
    }

    String delta(double capacity, String unit, int digits) {
        if (!NativePanelData.finite(now) || !NativePanelData.finite(start)) return "";
        long percentage = Math.round(change);
        if (percentage == 0) return "sem mudança";
        String pct = (percentage > 0 ? "+" : "−") + Math.abs(percentage) + "%";
        if (!(capacity > 0)) return pct;
        return (change > 0 ? "+" : "−") + NativePanelData.limit(Math.abs(change) * capacity / 100, digits, unit)
                + " · " + pct;
    }

    private static double percent(double value) {
        return NativePanelData.finite(value) ? NativePanelData.clamp(value, 0, 100) : Double.NaN;
    }
}
