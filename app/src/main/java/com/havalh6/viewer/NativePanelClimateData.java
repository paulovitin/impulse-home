package com.havalh6.viewer;

final class NativePanelClimateData {
    static final int STANDARD = 0;
    static final int STACKED = 1;
    static final int WIDE = 2;
    static final int SCRUB_THRESHOLD = 8;
    static final int WHEEL_SETTLE_MS = 200;
    static final int FAN_LIFT_MS = 120;
    static final int SEAT_FADE_MS = 150;

    private NativePanelClimateData() {}

    static int popupLayout(boolean expanded, int width, int columnsAt) {
        if (!expanded) return STANDARD;
        return width >= columnsAt ? WIDE : STACKED;
    }

    static int popupCabinWidth(int available, int cabinWidth) {
        return Math.min(cabinWidth, Math.round(available * .33f));
    }

    static int popupWheelWidth(int available, int wheelWidth, int seatWidth) {
        return Math.max(1, Math.min(wheelWidth, available - seatWidth));
    }

    static boolean widgetHasCabin(int columns, int rows) { return columns == 2 && rows == 2; }

    static int widgetWheelWidth(int available, int wheelWidth, int seats, int cabinReserve) {
        return Math.max(1, Math.min(wheelWidth, (available - seats - cabinReserve) / 2));
    }

    static boolean yieldControlToDesktop(float horizontal, float vertical, int threshold) {
        return Math.abs(horizontal) > threshold && Math.abs(horizontal) > Math.abs(vertical);
    }

    static String weatherCondition(String sky) {
        switch (sky) {
            case "sunny": return "Ensolarado";
            case "night": return "Céu limpo";
            case "partly-cloudy": return "Parcialmente nublado";
            case "fog": return "Neblina";
            case "lightning": return "Trovoadas";
            case "snowy": return "Neve";
            case "pouring": return "Pancadas de chuva";
            case "rainy": return "Chuva";
            case "cloudy": return "Nublado";
            default: return "";
        }
    }

    static boolean passengerFollowsDriver(boolean sync, boolean passengerPending, boolean driverOrSyncPending,
                                          long passengerAt, long driverAt, long syncAt) {
        return sync && !passengerPending && (driverOrSyncPending || passengerAt <= Math.max(driverAt, syncAt));
    }

    static final class TemperaturePreview {
        private double driver = Double.NaN;

        boolean active() { return NativePanelData.finite(driver); }

        boolean hold(double value) {
            if (Double.compare(driver, value) == 0) return false;
            driver = value;
            return true;
        }

        double driverOr(double committed) { return active() ? driver : committed; }

        boolean clear() { return hold(Double.NaN); }
    }

    static int fanLevel(float x, int width, int levels) {
        if (width <= 0 || levels <= 0 || x <= 0) return 0;
        return Math.min(levels, (int) Math.ceil(x / width * levels));
    }

    static boolean cabinAir(boolean power, double pm) {
        return power && NativePanelData.finite(pm) && pm > 0;
    }

    enum Indicator { DISABLED, OFF, ON }

    static Indicator indicator(boolean available, boolean requiresRunning,
                               boolean running, boolean selected) {
        if (!available || requiresRunning && !running) return Indicator.DISABLED;
        return running && selected ? Indicator.ON : Indicator.OFF;
    }

    static boolean ionsOn(boolean signal, boolean power, double driverTemperature, boolean anion) {
        return signal && power && temperatureAvailable(driverTemperature) && anion;
    }

    static boolean temperatureAvailable(double value) {
        return NativePanelData.finite(value) && value >= 0;
    }

    static float wheelOffset(float offset) {
        return NativePanelData.finite(offset) ? offset : 0f;
    }

    static float wheelPitch(boolean popup, float scale) {
        float current = popup ? 70 : 46;
        float neighbor = popup ? 24 : 16;
        return (current * 1.02f + neighbor * 1.25f) * .5f * scale;
    }

    private static float wheelRatio(boolean popup) {
        return popup ? 70f / 24f : 46f / 16f;
    }

    static float wheelCenterScale(boolean popup, float distance) {
        return 1f - distance * (1f - 1f / wheelRatio(popup));
    }

    static float wheelNeighborScale(boolean popup, float focus) {
        return 1f + focus * (wheelRatio(popup) - 1f) * .35f;
    }

    static float wheelEase(float elapsedFraction) {
        float remaining = 1f - elapsedFraction;
        return 1f - remaining * remaining * remaining;
    }

    static int seatOpacity(float selectedFraction) { return Math.round(127.5f * (1f + selectedFraction)); }

    static int seatColor(int idle, int active, float selectedFraction) {
        return 0xff000000 | blendChannel(idle >> 16, active >> 16, selectedFraction) << 16
                | blendChannel(idle >> 8, active >> 8, selectedFraction) << 8
                | blendChannel(idle, active, selectedFraction);
    }

    private static int blendChannel(int idle, int active, float fraction) {
        int start = idle & 255;
        return Math.round(start + ((active & 255) - start) * fraction);
    }

    static float wheelRollOffset(double previous, double next) {
        if (!temperatureAvailable(previous) || !temperatureAvailable(next)) return 0f;
        return next > previous ? -1f : next < previous ? 1f : 0f;
    }

    static String airQuality(double pm) {
        if (!NativePanelData.finite(pm) || pm < 0) return "";
        long rounded = Math.round(pm);
        if (rounded <= 12) return "EXCELENTE";
        if (rounded <= 35) return "BOM";
        return rounded <= 75 ? "MODERADO" : "RUIM";
    }
}
