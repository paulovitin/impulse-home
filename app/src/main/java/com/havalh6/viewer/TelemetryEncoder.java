package com.havalh6.viewer;

import java.util.ArrayList;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The car's signals as a delta log, for one camera clip (ClipTelemetry writes it next to the MP4).
 * Pure Java: no Android, so it is unit-tested (TelemetryEncoderTest).
 *
 * <p>Format, one record per line, UTF-8:
 * <pre>
 * H6TLM 1 &lt;epoch ms of the clip's start&gt; &lt;clip name&gt;
 * #k &lt;id&gt; &lt;car key&gt;          the first time an id is used in this file
 * &lt;dt ms&gt; &lt;id&gt; &lt;value&gt;          dt since the previous record; value is the rest of the line
 * </pre>
 * A file starts with every signal's newest value at dt 0 (so a clip stands alone), then writes a
 * signal only when it moved by at least its band (numbers) or changed at all (anything else), and
 * no more often than its own interval. A change held back by the interval is not lost: it is
 * written once the interval has passed ({@link #flushDue}). Values are kept exactly as the car sent
 * them; the band only decides WHEN to write.
 */
final class TelemetryEncoder {
    static final String MAGIC = "H6TLM";
    static final int VERSION = 1;
    /** Default: 10 a second at most per signal. */
    static final long DEFAULT_MIN_MS = 100;

    static final class Spec {
        final String id;
        /** Numbers: smallest move written. 0: any change. */
        final double band;
        final long minMs;

        Spec(String id, double band, long minMs) {
            this.id = id;
            this.band = band;
            this.minMs = minMs;
        }
    }

    /** Car key -> how it is logged. Prefix rules ({@link #PREFIXES}) cover the warning lamps. */
    static final Map<String, Spec> SPECS = new LinkedHashMap<>();
    private static final Map<String, String> PREFIXES = new LinkedHashMap<>();

    private static void s(String key, String id, double band) {
        SPECS.put(key, new Spec(id, band, DEFAULT_MIN_MS));
    }

    private static void s(String key, String id, double band, long minMs) {
        SPECS.put(key, new Spec(id, band, minMs));
    }

    static {
        // Motion
        s("car.basic.vehicle_speed", "spd", 0.5);
        s("car.basic.gear_status", "gear", 0);
        s("car.basic.steering_wheel_angle", "steer", 2);
        s("car.basic.driving_ready_state", "ready", 0);
        s("car.drive_setting.drive_mode", "dmode", 0);
        s("car.ev_setting.power_model_config", "pmode", 0);
        s("car.basic.epb_state", "epb", 0);
        s("car.basic.hand_brake_status", "hbrake", 0);
        s("car.intelligent_driving_info.auto_hold_state", "ahold", 0);
        // Power
        s("car.ev_info.power_battery_voltage", "hvV", 1);
        s("car.ev_info.cur_charge_current", "hvA", 0.5);
        s("car.ev_info.power_battery_current", "hvA2", 0.5);
        s("haval.power.flow", "flow", 0);
        s("haval.power.ice", "ice", 0);
        s("car.basic.engine_speed", "rpm", 50);
        s("car.ev_info.motor_power", "mkw", 0.5);
        s("car.ev_info.motor_speed", "mrpm", 50);
        s("car.ev_info.rear_motor_speed", "rmrpm", 50);
        s("car.basic.instant_fuel_consumption", "fuelI", 0.2);
        s("car.ev_info.Instant_energy_consumption", "evI", 0.5);
        s("car.ev_info.energy_drive_state", "edrive", 0);
        s("car.ev_info.energy_output_percentage", "eout", 1);
        s("car.ev_info.energy_recovery_info", "regen", 0);
        s("car.ev_info.charging_state", "chg", 0);
        s("car.ev_info.hcu_power_train_state", "hcu", 0);
        // Energy
        s("car.ev_info.cur_battery_power_percentage", "soc", 0.5);
        s("car.ev_info.soc_of_battery", "soc2", 0.5);
        s("car.basic.remain_fuel_percentage", "fuel", 0.5);
        s("car.ev_info.electric_mode_remain_odometer", "evR", 1);
        s("car.ev_info.fuel_mode_remain_odometer", "fuelR", 1);
        s("car.basic.total_odometer", "odo", 0.1);
        // 12 V
        s("car.basic.battery_voltage", "v12", 0.05);
        s("car.basic.battery_power_level", "soc12", 1);
        // Lights
        s("car.basic.low_beam_light_status", "lowB", 0);
        s("car.basic.high_beam_light_status", "highB", 0);
        s("car.basic.left_turn_light_status", "turnL", 0);
        s("car.basic.right_turn_light_status", "turnR", 0);
        s("car.drive.setting.outline_lamps_state", "posL", 0);
        s("car.basic.front_fog_light_status", "fogF", 0);
        s("car.basic.rear_fog_light_status", "fogR", 0);
        s("car.basic.hazard_light_status", "hazard", 0);
        s("isNight", "night", 0);
        // Body: what the 3D car shows
        s("car.basic.door_status", "doors", 0);
        s("car.basic.door_lock_status", "locks", 0);
        s("car.basic.window_status", "windows", 0);
        s("car.basic.sunroof_status", "sunroof", 0);
        s("car.basic.sunshade_status", "shade", 0);
        s("car.basic.seat_belt_warning", "belt", 0);
        // Environment
        s("car.basic.outside_temp", "tOut", 0.5);
        s("car.basic.inside_temp", "tIn", 0.5);
        // Tyres: slow, and a long vector
        s("car.basic.tpms_status", "tpms", 0, 5_000);
        s("car.basic.tirepress_warning", "tpWarn", 0);
        s("car.basic.tiretemp_warning", "ttWarn", 0);
        // ADAS
        s("car.intelligent_driving_info.acc_state", "acc", 0);
        s("car.intelligent_driving_setting.las.lka_state", "lka", 0);
        s("car.intelligent_driving_info.hazard_brake_info", "aebInfo", 0);
        s("car.intelligent_driving_info.hazard_brake_state", "aeb", 0);
        // Blind spot, per side: what lights the mirror (Impulse's cluster arrows read the same
        // pair). Not the ipk_light.bsd_indicator lamp, which only says the system is on.
        s("car.ipk_info.bsd_lca_warning_reqleft", "bsdL", 0);
        s("car.ipk_info.bsd_lca_warning_reqright", "bsdR", 0);
        // Navigation: a JSON blob whose distance ticks every second
        s("app.navigation.directions", "nav", 0, 1_000);
        // Not car keys: ClipTelemetry's own GPS and accelerometer.
        s("gps.lat", "lat", 0.00001);
        s("gps.lon", "lon", 0.00001);
        s("gps.alt", "alt", 1, 1_000);
        s("gps.bearing", "hdg", 5);
        s("imu.ax", "ax", 0.3);
        s("imu.ay", "ay", 0.3);
        s("imu.az", "az", 0.3);
        // Every cluster warning lamp: rare, so nearly free.
        PREFIXES.put("car.ipk_light.", "L.");
    }

    /** How {@code key} is logged; null when it is not logged at all. */
    static Spec specOf(String key) {
        if (key == null) return null;
        Spec s = SPECS.get(key);
        if (s != null) return s;
        for (Map.Entry<String, String> e : PREFIXES.entrySet()) {
            if (key.startsWith(e.getKey())) {
                s = new Spec(e.getValue() + key.substring(e.getKey().length()), 0, DEFAULT_MIN_MS);
                SPECS.put(key, s);
                return s;
            }
        }
        return null;
    }

    // ── one file ────────────────────────────────────────────────────────────

    /** Newest value of every logged key, open file or not: the snapshot a new file starts with. */
    private final Map<String, String> latest = new HashMap<>();
    /** Per key, in the open file: the value last written and when. */
    private final Map<String, String> written = new HashMap<>();
    private final Map<String, Long> writtenAt = new HashMap<>();
    /** Keys whose newest value has not been written yet (held back by their interval). */
    private final Set<String> pending = new HashSet<>();
    private final Set<String> declared = new HashSet<>();
    private StringBuilder out;
    private long prevT;

    boolean isOpen() {
        return out != null;
    }

    /** Starts a file: the header, then every known value at dt 0. {@code t} is this clock's ms. */
    void open(long t, long epochMs, String clipName, StringBuilder sink) {
        out = sink;
        written.clear();
        writtenAt.clear();
        pending.clear();
        declared.clear();
        prevT = t;
        out.append(MAGIC).append(' ').append(VERSION).append(' ').append(epochMs).append(' ')
                .append(clipName).append('\n');
        List<String> keys = new ArrayList<>(latest.keySet());
        Collections.sort(keys);
        for (String k : keys) write(k, latest.get(k), t);
    }

    void close() {
        out = null;
    }

    /** A value from the car (or GPS / accelerometer). Returns true when it was written now. */
    boolean offer(String key, String value, long t) {
        Spec spec = specOf(key);
        if (spec == null || value == null) return false;
        value = clean(value);
        latest.put(key, value);
        if (out == null) return false;
        String last = written.get(key);
        if (last != null && !moved(spec, last, value)) {
            // Back within the band of what is written: nothing new to say.
            pending.remove(key);
            return false;
        }
        Long at = writtenAt.get(key);
        if (at != null && t - at < spec.minMs) {
            pending.add(key);
            return false;
        }
        write(key, value, t);
        return true;
    }

    /** Writes whatever an interval held back and is now due. Call a few times a second. */
    int flushDue(long t) {
        if (out == null || pending.isEmpty()) return 0;
        int n = 0;
        for (String k : new ArrayList<>(pending)) {
            Spec spec = specOf(k);
            Long at = writtenAt.get(k);
            if (spec == null || at == null || t - at >= spec.minMs) {
                pending.remove(k);
                write(k, latest.get(k), t);
                n++;
            }
        }
        return n;
    }

    private void write(String key, String value, long t) {
        Spec spec = specOf(key);
        if (spec == null || value == null) return;
        if (declared.add(spec.id)) out.append("#k ").append(spec.id).append(' ').append(key).append('\n');
        long dt = Math.max(0, t - prevT);
        prevT = Math.max(prevT, t);
        out.append(dt).append(' ').append(spec.id).append(' ').append(value).append('\n');
        written.put(key, value);
        writtenAt.put(key, t);
    }

    static boolean moved(Spec spec, String last, String now) {
        if (last.equals(now)) return false;
        if (spec.band <= 0) return true;
        try {
            return Math.abs(Double.parseDouble(now) - Double.parseDouble(last)) >= spec.band - 1e-9;
        } catch (NumberFormatException e) {
            return true; // not a number (any more): a change is a change
        }
    }

    /** One line per record: no newlines in a value. */
    static String clean(String v) {
        String t = v.trim();
        if (t.indexOf('\n') >= 0 || t.indexOf('\r') >= 0) t = t.replace("\r", " ").replace("\n", " ");
        return t;
    }

    static List<String> ids() {
        List<String> l = new ArrayList<>();
        for (Spec s : SPECS.values()) l.add(s.id);
        return l;
    }

    /** For a test: do two keys share an id? */
    static boolean idsUnique() {
        List<String> l = ids();
        return new HashSet<>(l).size() == l.size() && !l.contains("");
    }
}
