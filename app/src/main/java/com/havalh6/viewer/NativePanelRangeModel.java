package com.havalh6.viewer;

final class NativePanelRangeModel {
    static final long ALT_INTERVAL_MS = 5000L;
    static final double KM_TO_MI = .621371;

    static final class Spec {
        final double batteryKwh, tankLitres, ratedEvKm;
        Spec(double batteryKwh, double tankLitres, double ratedEvKm) {
            this.batteryKwh = batteryKwh;
            this.tankLitres = tankLitres;
            this.ratedEvKm = ratedEvKm;
        }
    }

    static final class Estimate {
        final double ev, fuel, total, historyEv, historyFuel, tankLevel;
        final boolean historical, estimated;

        Estimate(double ev, double fuel, double historyEv, double historyFuel, double tankLevel,
                 boolean historical, boolean estimated) {
            this.ev = ev;
            this.fuel = fuel;
            this.total = total(ev, fuel);
            this.historyEv = historyEv;
            this.historyFuel = historyFuel;
            this.tankLevel = tankLevel;
            this.historical = historical;
            this.estimated = estimated;
        }
    }

    private static final Spec HEV = new Spec(1.6, 60, 0);
    private static final Spec PHEV19 = new Spec(19, 55, 115);
    private static final Spec PHEV34 = new Spec(34, 55, 170);

    private NativePanelRangeModel() {}

    static Spec spec(String trim) {
        Spec known = knownSpec(trim);
        return known == null ? PHEV34 : known;
    }

    static Spec knownSpec(String trim) {
        switch (trim) {
            case "hev": case "hev2": return HEV;
            case "phev19": case "phev-19": return PHEV19;
            case "phev34": case "phev-34": case "gt": return PHEV34;
            default: return null;
        }
    }

    static double distanceInUnit(double km, boolean miles) { return miles ? km * KM_TO_MI : km; }

    static boolean usesHistory(String mode, long wallTime) {
        return "hist".equals(mode) || "alt".equals(mode) && (wallTime / ALT_INTERVAL_MS & 1) != 0;
    }

    static Estimate estimate(Spec spec, boolean history, double soc, double tank, double vehicleEv, double vehicleFuel,
                             double evEfficiency, double fuelEfficiency) {
        double level = finite(tank) ? tank : finite(vehicleFuel) ? Math.min(100, Math.round(vehicleFuel / 7.5)) : Double.NaN;
        double litres = spec.tankLitres * level / 100;
        double historyEv = spec.ratedEvKm > 0 ? round(spec.batteryKwh * .9 * soc / 100 * evEfficiency) : Double.NaN;
        double historyFuel = round(litres * fuelEfficiency);
        double baseEv = spec.ratedEvKm > 0 ? round(spec.ratedEvKm * soc / 100) : Double.NaN;
        double baseFuel = round(litres * 10);
        double ev = choose(history, vehicleEv, historyEv, baseEv);
        double fuel = choose(history, vehicleFuel, historyFuel, baseFuel);
        boolean historical = finite(historyEv) && (history || !finite(vehicleEv))
                || finite(historyFuel) && (history || !finite(vehicleFuel));
        return new Estimate(ev, fuel, historyEv, historyFuel, level, historical,
                historical || finite(ev) && !finite(vehicleEv) || finite(fuel) && !finite(vehicleFuel));
    }

    static double evEfficiency(double km, double evKm, double out, double in) {
        return km > 5 && evKm >= 3 && out > .5 ? clamp(evKm / Math.max(.1, out - in), 2, 10) : Double.NaN;
    }

    static double fuelEfficiency(double km, double evKm, double litres) {
        double combustionKm = km - evKm;
        return km > 5 && combustionKm >= 3 && litres >= .5 ? clamp(combustionKm / litres, 5, 25) : Double.NaN;
    }

    static double referenceEvEfficiency(Spec spec, double recorded) {
        if (finite(recorded) && recorded > 0) return recorded;
        return spec.ratedEvKm > 0 ? spec.ratedEvKm / (.9 * spec.batteryKwh) : Double.NaN;
    }

    static double referenceFuelEfficiency(Spec spec, double recorded, double vehicleFuel, double level) {
        if (finite(recorded) && recorded > 0) return recorded;
        return finite(vehicleFuel) && vehicleFuel > 0 && finite(level) && level > 0
                ? vehicleFuel / (spec.tankLitres * level / 100) : Double.NaN;
    }

    static double total(double ev, double fuel) {
        if (!finite(ev) && !finite(fuel)) return Double.NaN;
        return (finite(ev) ? ev : 0) + (finite(fuel) ? fuel : 0);
    }

    static double share(double part, double total) {
        return total > 0 && finite(total) && part >= 0 && part <= total ? part / total * 100 : Double.NaN;
    }

    static double auxiliaryPercent(double volts, double reported) {
        return finite(reported) ? reported : finite(volts) ? round(clamp((volts - 11.5) / 1.3 * 100, 0, 100)) : Double.NaN;
    }

    static float auxiliaryFill(double percent, boolean charging) {
        if (charging) return 1f;
        return finite(percent) ? (float) (clamp(percent, 20, 100) / 100) : 0;
    }

    static double round(double value) { return finite(value) ? Math.round(value) : Double.NaN; }

    static boolean finite(double value) { return !Double.isNaN(value) && !Double.isInfinite(value); }

    static double clamp(double value, double min, double max) { return Math.max(min, Math.min(max, value)); }

    private static double choose(boolean history, double vehicle, double estimated, double fallback) {
        if (finite(vehicle) && !history) return vehicle;
        if (finite(estimated)) return estimated;
        return finite(vehicle) ? vehicle : fallback;
    }
}
