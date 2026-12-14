package com.havalh6.viewer;

import java.util.Locale;

/** Numbers and the fixed series palette used by the Consumo charts. */
final class NativePanelEnergyPresentation {
    static final int DRIVE = 0xff63d9e7;
    static final int REGEN = 0xff3ee08a;
    static final int FUEL = 0xfff2994a;

    private NativePanelEnergyPresentation() {}

    static String number(double value, int digits) {
        if (!NativePanelData.finite(value)) return NativePanelData.DASH;
        if (digits == 0) return Long.toString(Math.round(value)).replace('-', '−');
        return String.format(Locale.ROOT, digits == 2 ? "%.2f" : "%.1f", value).replace('-', '−');
    }

    static String fuel(double kmPerL, boolean litresPer100) {
        if (!(kmPerL > 0) || !NativePanelData.finite(kmPerL)) return NativePanelData.DASH;
        double value = litresPer100 ? 100 / kmPerL : kmPerL;
        return number(value, value >= 100 ? 0 : 1);
    }

    static String electric(double kwhPer100, boolean distancePerKwh) {
        return number(NativePanelEnergyChart.electricDisplay(kwhPer100, distancePerKwh), 1);
    }

    static String distance(double km) { return number(km, km >= 100 ? 0 : 1); }

    static String fuelUnit(boolean litresPer100, boolean shortUnit) {
        return litresPer100 ? shortUnit ? "L/100" : "L/100 km" : "km/L";
    }

    static String electricUnit(boolean distancePerKwh, boolean shortUnit) {
        return distancePerKwh ? "km/kWh" : shortUnit ? "kWh/100" : "kWh/100 km";
    }

    static String averages(NativePanelEnergyChart.Span span, double kmPerL, double kwhPer100, double electricShare,
                           boolean litresPer100, boolean distancePerKwh) {
        StringBuilder text = new StringBuilder();
        append(text, fuel(kmPerL, litresPer100), fuelUnit(litresPer100, true));
        append(text, electric(kwhPer100, distancePerKwh), electricUnit(distancePerKwh, true));
        if (NativePanelData.finite(electricShare)) append(text, number(electricShare * 100, 0) + "% elétrico", "");
        return text.length() == 0 ? "" : "Médias " + span.label + ": " + text;
    }

    private static void append(StringBuilder text, String value, String unit) {
        if (NativePanelData.DASH.equals(value)) return;
        if (text.length() > 0) text.append(" · ");
        text.append(value);
        if (!unit.isEmpty()) text.append(' ').append(unit);
    }

    static float peakX(float fraction) { return Math.max(.04f, Math.min(.96f, fraction)); }

    static float peakY(float fraction, boolean trough) {
        return trough ? Math.max(.02f, Math.min(.84f, fraction)) : Math.max(.16f, Math.min(.98f, fraction));
    }

    static double historyBarHeight(double km, double peak) {
        return km > 0 && peak > 0 ? Math.max(.03, km / peak) : 0;
    }

    static String historyBarLabel(double km, double peak, int index, int count) {
        return km >= .5 && (count <= 14 || km == peak || index == count - 1) ? number(km, 0) + " km" : "";
    }

    static final class Change {
        final String label;
        final int tone;

        Change(String label, int tone) {
            this.label = label;
            this.tone = tone;
        }
    }

    static Change relativeChange(double current, double previous, boolean comparable, Boolean higherIsBetter) {
        if (!comparable || !Double.isFinite(current) || !Double.isFinite(previous) || previous <= 0) return new Change("—", 0);
        double delta = current / previous - 1;
        int tone = higherIsBetter == null || Math.abs(delta) < .03 ? 0 : (delta > 0) == higherIsBetter ? 1 : -1;
        return new Change(signedDelta(delta * 100, "%"), tone);
    }

    static Change shareChange(double current, double previous, boolean comparable) {
        if (!comparable || !Double.isFinite(current) || !Double.isFinite(previous)) return new Change("—", 0);
        double delta = (current - previous) * 100;
        long rounded = Math.round(delta);
        int tone = Math.abs(rounded) < 3 ? 0 : Long.signum(rounded);
        return new Change(signedDelta(rounded, " p.p."), tone);
    }

    private static String signedDelta(double value, String suffix) {
        return (value < 0 ? "−" : "+") + Math.round(Math.abs(value)) + suffix;
    }
}
