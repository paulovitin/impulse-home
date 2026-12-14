package com.havalh6.viewer;

/** Confirmation timing and comparison used by the WebView climate controls. */
final class NativePanelClimatePending {
    static final String SEAT_LIMIT = "car.comfort_setting.seat_ventilation_max_level";
    static final String DRIVER_SEAT = "car.comfort_setting.driver_seat_ventilation_level";
    static final String PASSENGER_SEAT = "car.comfort_setting.passenger_seat_ventilation_level";
    static final long CONFIRM_MS = 2_000;
    static final long EXPIRE_MS = 2 * CONFIRM_MS;
    static final long DEMO_CONFIRM_MS = 260;

    enum Phase {
        NONE(0, 1f),
        WAITING(800, .45f, 1f),
        RETRY(1_100, 1f, .35f, 1f);

        final long duration;
        final float[] alpha;

        Phase(long duration, float... alpha) {
            this.duration = duration;
            this.alpha = alpha;
        }
    }

    private NativePanelClimatePending() {}

    static boolean confirmed(String key, String target, String reading) {
        if (NativePanelData.equivalent(target, reading)) return true;
        // _climSame tolerates minor rounding differences only for cabin setpoints.
        if (!"car.hvac.driver_temperature".equals(key) && !"car.hvac.pass_temperature".equals(key)) return false;
        return Math.abs(NativePanelData.number(target) - NativePanelData.number(reading)) < .05;
    }

    static int seatLimit(String raw, boolean demo) {
        int max = demo ? 3 : 0;
        for (double value : NativePanelData.vector(raw)) {
            if (value <= 8) max = Math.max((int) value, max);
        }
        return max;
    }

    static boolean supports(String key) {
        switch (key) {
            case "car.hvac.power_mode":
            case "car.hvac.driver_temperature":
            case "car.hvac.pass_temperature":
            case "car.hvac.fan_speed":
            case "car.hvac.ac_enable":
            case "car.hvac.auto_enable":
            case "car.hvac.sync_enable":
            case "car.hvac.cycle_mode":
            case "car.hvac.blower_mode":
            case "car.hvac.front_defrost_enable":
            case "car.hvac.rear_defrost_enable":
            case "car.hvac.anion_enable":
            case "car.hvac.aqs_enable":
            case "car.hvac.setting.auto_defrost_enable":
            case "car.hvac.setting.limit_enable":
            case "car.hvac.setting.comfort_curve":
            case DRIVER_SEAT:
            case PASSENGER_SEAT:
            case "app.impulse.max_ac_on_unlock":
            case "app.impulse.seat_vent_with_ac":
                return true;
            default:
                return false;
        }
    }

    static Phase phase(long age, boolean staged, boolean demo) {
        if (staged) return Phase.WAITING;
        if (demo) return age < DEMO_CONFIRM_MS ? Phase.WAITING : Phase.NONE;
        if (age < CONFIRM_MS) return Phase.WAITING;
        return age < EXPIRE_MS ? Phase.RETRY : Phase.NONE;
    }

    static long nextChange(long age, boolean demo, Phase phase) {
        if (phase == Phase.NONE) return 0;
        if (demo) return DEMO_CONFIRM_MS - age;
        return (phase == Phase.WAITING ? CONFIRM_MS : EXPIRE_MS) - age;
    }
}
