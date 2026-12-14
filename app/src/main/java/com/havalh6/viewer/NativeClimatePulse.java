package com.havalh6.viewer;

import java.util.HashMap;
import java.util.Map;

/** Correlates panel requests with HVAC echoes. Automatic air recirculation also pulses the panel. */
final class NativeClimatePulse {
    enum Decision { NONE, SHOW, DEFER, CANCEL }
    static final int GRACE_MS = 400;
    private static final int SLOP_MS = 250;
    private static final String DRIVER = "car.hvac.driver_temperature";
    private static final String PASS = "car.hvac.pass_temperature";
    private static final String SYNC = "car.hvac.sync_enable";
    private final Map<String, Double> confirmed = new HashMap<>();
    private boolean handoff, pending, automaticPopup;
    private long desktopQuietUntil;
    private boolean swiping;

    // A pulse belongs to the desktop where it arrived. A cancelled swipe
    // has the same 1200 ms quiet interval as a completed slide in the viewer.
    void desktopMotion(boolean dragging, long now) {
        swiping = dragging;
        desktopQuietUntil = now + 1200;
        pending = false;
        pulse = -1000;
    }

    private boolean suppressed(long now) {
        return swiping || now < desktopQuietUntil || now < suppressedUntil;
    }
    private long suppressedUntil, pulse = -1000, recirc = -2000, control = -2000;

    // A card request may switch desktops or be ignored during a swipe.
    void afterAutomaticOpen(String popup) { automaticPopup = "climate".equals(popup); }
    // Closing climate cancels its deferred notification, even for a manually opened panel.
    boolean popupDismissed(String popup) {
        automaticPopup = false;
        if (!"climate".equals(popup)) return false;
        pending = false;
        pulse = -1000;
        return true;
    }
    boolean ownsPopup(String popup) { return automaticPopup && "climate".equals(popup); }

    // The first snapshot after a service change must establish its own baseline.
    void resetVehicleSession() {
        confirmed.clear();
        handoff = pending = false;
        pulse = -1000;
        recirc = control = -2000;
        suppressedUntil = 0;
    }

    void suppress(long until) {
        suppressedUntil = until;
        pending = false;
        pulse = -1000;
    }

    Decision accept(String key, String value, long now) {
        switch (key) {
            case "app.viewer.climate_handoff":
                handoff = "1".equals(value);
                if (handoff) return Decision.NONE;
                pending = false;
                pulse = -1000;
                return Decision.CANCEL;
            case "car.hvac.panel_display_notify":
                if (!handoff || suppressed(now) || pending
                        || value.trim().isEmpty() || "0".equals(value.trim())) return Decision.NONE;
                pulse = now;
                pending = true;
                return control >= pulse - SLOP_MS ? Decision.SHOW : Decision.DEFER;
            case "car.hvac.cycle_mode":
                if (!changed(key, "0".equals(value.trim()) ? 1 : 0, 0, true)) break;
                recirc = now;
                if (!pending && now - pulse <= GRACE_MS + SLOP_MS && control < pulse - SLOP_MS)
                    return Decision.CANCEL;
                break;
            case DRIVER: case PASS:
                return controlEcho(key, NativePanelData.number(value), .05, now);
            case "car.hvac.fan_speed": case "car.hvac.blower_mode": case "car.hvac.setting.comfort_curve":
            case "car.comfort_setting.driver_seat_ventilation_level":
            case "car.comfort_setting.passenger_seat_ventilation_level":
                return controlEcho(key, NativePanelData.number(value), 0, now);
            case "car.hvac.power_mode": case "car.hvac.auto_enable":
            case SYNC: case "car.hvac.ac_enable":
            case "car.hvac.front_defrost_enable": case "car.hvac.rear_defrost_enable":
            case "car.hvac.anion_enable": case "car.hvac.aqs_enable":
            case "car.hvac.heating_enable":
            case "car.hvac.setting.auto_defrost_enable": case "car.hvac.setting.limit_enable":
                return controlEcho(key, NativePanelData.on(value.trim()) ? 1 : 0, 0, now);
        }
        return Decision.NONE;
    }

    private Decision controlEcho(String key, double value, double tolerance, long now) {
        boolean moved = changed(key, value, tolerance, false);
        // SYNC establishes the passenger baseline even before a passenger echo arrives.
        if ((DRIVER.equals(key) && NativePanelData.finite(value)) || SYNC.equals(key)) {
            Double sync = confirmed.get(SYNC);
            if (sync != null && sync == 1) {
                Double driver = confirmed.get(DRIVER);
                if (driver != null) confirmed.put(PASS, driver);
            }
        }
        if (!moved) return Decision.NONE;
        control = now;
        return pending ? Decision.SHOW : Decision.NONE;
    }

    private boolean changed(String key, double value, double tolerance, boolean firstCounts) {
        if (!NativePanelData.finite(value)) return false;
        Double previous = confirmed.put(key, value);
        // An initial recirculation echo can be the AUTO flip that requested the panel.
        if (previous == null) return firstCounts;
        return previous != value && Math.abs(previous - value) >= tolerance;
    }

    boolean canOpen(long now, boolean leaseActive) {
        // The immediate echo and the delayed callback share one request. Keep
        // its timestamp for late recirculation, but consume permission once.
        if (!pending) return false;
        pending = false;
        // Revocation may still be queued behind this timer in the telemetry batch.
        if (!leaseActive) pulse = -1000;
        return handoff && !suppressed(now) && pulse >= 0
                && (recirc < pulse - SLOP_MS || control >= pulse - SLOP_MS);
    }
}
