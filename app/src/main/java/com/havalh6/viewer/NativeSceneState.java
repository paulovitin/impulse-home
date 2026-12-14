package com.havalh6.viewer;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class NativeSceneState {
    static final int TRUNK = 4;
    static final int WINDOWS = 5;
    static final int ROOF = 9;
    static final int SHADE = 10;
    static final int MIRRORS = 11;
    static final int XRAY = 12; // Projected engine shortcut, not a movable body part.

    static final int LOW = 1;
    static final int HIGH = 1 << 1;
    static final int POSITION = 1 << 2;
    static final int FOG_FRONT = 1 << 3;
    static final int FOG_REAR = 1 << 4;
    static final int LEFT = 1 << 5;
    static final int RIGHT = 1 << 6;
    static final int HAZARD = 1 << 7;
    static final int BRAKE = 1 << 8;
    static final int REVERSE = 1 << 9;
    static final int READY = 1 << 10;
    static final int POSITION_REAR = 1 << 11;
    static final long BLINK_NANOS = 420_000_000L;
    static final long POWER_FRESH_NANOS = 120_000_000_000L;
    private static final long BRAKE_HOLD_NANOS = 600_000_000L;
    private static final int SPEED_HISTORY = 32;
    private static final float MANUAL_TRAVEL_SEC = 1f / (0.02f * 60f);
    private static final long OPENING_ECHO_PAD_MS = 400;
    private static final long ROOF_FULL_TRAVEL_MS = 11_000;
    private static final float WHEEL_RADIANS_PER_KMH_SECOND = 15.2f / 40f;

    private static final float[] TRAVEL_SEC = {
            MANUAL_TRAVEL_SEC, MANUAL_TRAVEL_SEC, MANUAL_TRAVEL_SEC, MANUAL_TRAVEL_SEC,
            1f / (.0028f * 60f), 1f / (.005f * 60f), 1f / (.005f * 60f), 1f / (.005f * 60f),
            1f / (.005f * 60f), 1f / (.0015f * 60f), 1f / (.0015f * 60f), MANUAL_TRAVEL_SEC
    };

    // Publish accepted targets, never animation progress or a suppressed command echo.
    static final class OpeningTargets {
        private final int[] percent = new int[TRAVEL_SEC.length];
        volatile Runnable changed;

        private void publish(int panel, float target) {
            int value = Math.round(target * 100);
            synchronized (this) {
                if (percent[panel] == value) return;
                percent[panel] = value;
            }
            Runnable listener = changed;
            if (listener != null) listener.run();
        }

        synchronized void copyInto(int[] out) {
            System.arraycopy(percent, 0, out, 0, percent.length);
        }
    }

    final OpeningTargets openingTargets = new OpeningTargets();
    final float[] opening = new float[TRAVEL_SEC.length];
    final float[] target = new float[TRAVEL_SEC.length];
    private final float[] travelSeconds = TRAVEL_SEC.clone();
    private final long[] openingCommandUntil = new long[TRAVEL_SEC.length];
    private final float[] pendingOpeningEcho = new float[TRAVEL_SEC.length];
    private final double[] lastOpeningSignal = new double[TRAVEL_SEC.length];
    private final float[] openingGestureOrigin = new float[TRAVEL_SEC.length];
    private final float[] previousGestureTarget = new float[TRAVEL_SEC.length];
    private final boolean[] manualOpeningCommand = new boolean[TRAVEL_SEC.length];
    int lights;
    private int reportedLights;
    int powerIce;
    int powerFront;
    int powerRear;
    boolean powerPlugged;
    boolean powerRegen;
    boolean powerFlowKnown;
    private boolean charging;
    private long packedAt = Long.MIN_VALUE;
    private long chargingAt = Long.MIN_VALUE;
    private long driveAt = Long.MIN_VALUE;
    private long rpmAt = Long.MIN_VALUE;
    private long socAt = Long.MIN_VALUE;
    private long voltsAt = Long.MIN_VALUE;
    private long ampsAt = Long.MIN_VALUE;
    private int driveMode = -1;
    private boolean engineRunning;
    float batterySoc = Float.NaN;
    float batteryVolts = Float.NaN;
    float batteryAmps = Float.NaN;
    // Publish the accepted targets, including a held preview, for the motion panel.
    private volatile float motionSpeedKmh;
    private volatile int steeringTenths;

    float motionSpeedKmh() { return motionSpeedKmh; }
    int steeringTenths() { return steeringTenths; }

    float speed;
    float steer;
    float steerTarget;
    float wheelRoll;
    private float movingFrameSeconds;
    float wheelRepeatRadians = (float) Math.toRadians(72);
    float wheelBlurOpacity, wheelShutterMix, wheelShutterArc;
    boolean configuredBrakeSignal;
    boolean reverse;
    private boolean selectedReverse;
    private float gear = Float.NaN;
    private boolean autoHold;
    private boolean parkingBrake;
    private boolean handbrake;
    private long brakeUntil;
    private long leftBlinkStart, rightBlinkStart;
    private final long[] speedTimes = new long[SPEED_HISTORY];
    private final float[] speedSamples = new float[SPEED_HISTORY];
    private int nextSpeedSample;
    private int speedSampleCount;
    private boolean vehicleStopped;
    private float lastVehicleSpeed = Float.NaN;
    private float lastVehicleSteer = Float.NaN;
    private boolean speedPreviewHeld;
    private boolean steeringPreviewHeld;

    NativeSceneState() {
        Arrays.fill(pendingOpeningEcho, Float.NaN);
        Arrays.fill(lastOpeningSignal, Float.NaN);
    }

    boolean setSpeedPreview(float value) {
        if (!Float.isFinite(value)) return false;
        // The motion slider controls signed roll, wind and reflections independently
        // of the selected gear. The reverse lamp still follows the vehicle.
        boolean wasReverse = reverse;
        speedPreviewHeld = true;
        reverse = value < 0;
        return setSpeed(value) || wasReverse != reverse;
    }

    boolean setSteeringPreview(float value) {
        if (!Float.isFinite(value)) return false;
        steeringPreviewHeld = true;
        return setSteering(value);
    }

    private static final float CAMERA_MOVE_KMH = 2f;

    boolean drivingForCamera() { return speed > CAMERA_MOVE_KMH; }

    boolean setSpeed(float value) {
        if (!Float.isFinite(value)) return false;
        // The motion panel displays signed speed even when the magnitude stays the same.
        float signed = clamp(value, -320f, 320f);
        value = Math.abs(signed);
        // Preserve crossings of the event and cycle threshold even within the motion deadband.
        if (Math.abs(signed - motionSpeedKmh) < 0.025f && (signed < 0) == (motionSpeedKmh < 0)
                && (value == 0f) == (speed == 0f)
                && (value > CAMERA_MOVE_KMH) == drivingForCamera()) return false;
        speed = value;
        motionSpeedKmh = signed;
        return true;
    }

    boolean setSteering(float value) {
        if (!Float.isFinite(value)) return false;
        value = clamp(value, -35f, 35f);
        int tenths = Math.round(value * 10f);
        if (tenths == steeringTenths) return false;
        steerTarget = tenths / 10f;
        steeringTenths = tenths;
        return true;
    }

    boolean setOpening(int index, float value) {
        return setOpening(index, value, false);
    }

    boolean setOpening(int index, float value, boolean slider) {
        if (!validOpening(index, value)) return false;
        clearOpeningCommand(index);
        return targetOpening(index, value, slider);
    }

    private boolean validOpening(int index, float value) {
        return index >= 0 && index < target.length && Float.isFinite(value) && value >= 0;
    }

    private boolean targetOpening(int index, float value, boolean slider) {
        value = clamp(value, 0, 1);
        float travel = slider && (index == ROOF || index == SHADE) ? MANUAL_TRAVEL_SEC : TRAVEL_SEC[index];
        if (value == target[index] && (opening[index] == value || travel == travelSeconds[index])) return false;
        travelSeconds[index] = travel;
        target[index] = value;
        openingTargets.publish(index, value);
        return true;
    }

    // A new slider gesture or preset takes its origin from the latest report.
    // Preserve the existing travel guard until the next target actually arrives.
    void beginRoofGesture(int index) {
        if (index == ROOF || index == SHADE) manualOpeningCommand[index] = false;
    }

    boolean setOpeningCommand(int index, float value, long now) {
        return setOpeningCommand(index, value, false, now);
    }

    boolean setOpeningCommand(int index, float value, boolean manual, long now) {
        if (!validOpening(index, value)) return false;
        if (index < TRUNK || index > SHADE) return setOpening(index, value, manual);
        float previousTarget = target[index];
        targetOpening(index, value, manual);
        boolean active = now < openingCommandUntil[index];
        boolean sameGesture = active && manual && manualOpeningCommand[index];
        float confirmed = (float) lastOpeningSignal[index];
        if (!sameGesture) {
            openingGestureOrigin[index] = confirmed;
            previousGestureTarget[index] = active ? previousTarget : Float.NaN;
            // A failed window or hatch command settles at the last known hardware state.
            pendingOpeningEcho[index] = index < ROOF ? confirmed : Float.NaN;
            // Without telemetry the Web viewer restores the previous hatch state
            // or the initial closed window pose. Neither fallback confirms a reading.
            if (index < ROOF && !Float.isFinite(confirmed)) {
                pendingOpeningEcho[index] = index == TRUNK && previousTarget > 0f ? 1f : 0f;
            }
        }
        manualOpeningCommand[index] = manual;
        float from = openingGestureOrigin[index];
        // The mesh can lag behind the roof. Measure from the bus as in _roofBusKindLevel,
        // retaining the gesture origin and previous target for reversals below.
        float position = index >= ROOF && Float.isFinite(confirmed) ? confirmed : opening[index];
        float distance = Math.abs(target[index] - position);
        if (Float.isFinite(from)) distance = Math.max(distance, Math.abs(target[index] - from));
        else if (manual) distance = Math.max(target[index], 1f - target[index]);
        // A reversal may arrive before any telemetry from the command being reversed.
        if (active) distance = Math.max(distance, Math.abs(previousTarget - target[index]));
        if (index >= ROOF && sameGesture && previousTarget == target[index]) {
            // Slider commit repeats the preview. Measure from the preceding command
            // and the latest report, even if the reversal already looks complete.
            float prior = previousGestureTarget[index];
            if (Float.isFinite(prior)) distance = Math.max(distance, Math.abs(prior - target[index]));
            if (Float.isFinite(confirmed)) distance = Math.max(distance, Math.abs(confirmed - target[index]));
        }
        openingCommandUntil[index] = now + openingCommandTimeoutMs(index, distance) * 1_000_000L;
        return true;
    }

    static long openingCommandTimeoutMs(int panel, float distance) {
        if (panel == TRUNK) return 6_000 + OPENING_ECHO_PAD_MS;
        if (panel >= WINDOWS && panel < ROOF) return 3_200 + OPENING_ECHO_PAD_MS;
        return Math.round(clamp(distance, 0f, 1f) * ROOF_FULL_TRAVEL_MS) + OPENING_ECHO_PAD_MS;
    }

    // The Web roof setters round the visual percentage after converting the slide signal.
    // Keep the original fraction for travel timing, including while buffering echoes.
    private static float displayedLevel(int index, double fraction) {
        return index >= ROOF ? Math.round(fraction * 100) / 100f : (float) fraction;
    }

    private boolean acceptOpeningSignal(int index, double fraction, long now) {
        lastOpeningSignal[index] = fraction;
        float value = displayedLevel(index, fraction);
        if (now < openingCommandUntil[index]) {
            boolean matchingWindowEndpoint = index >= WINDOWS && index < ROOF
                    && (value == 0f || value == 1f) && value == target[index];
            if (!matchingWindowEndpoint) {
                if (pendingOpeningEcho[index] == value) return false;
                pendingOpeningEcho[index] = value;
                return true;
            }
        }
        clearOpeningCommand(index);
        return targetOpening(index, value, false);
    }

    private void clearOpeningCommand(int index) {
        openingCommandUntil[index] = 0;
        pendingOpeningEcho[index] = Float.NaN;
        manualOpeningCommand[index] = false;
    }

    // A new service can use a different telemetry format. Keep the displayed
    // geometry and manual previews, but never combine samples across sessions.
    void resetVehicleSession() {
        resetOpeningSession();
        speedSampleCount = nextSpeedSample = 0;
        vehicleStopped = selectedReverse = autoHold = parkingBrake = handbrake = false;
        gear = Float.NaN;
        brakeUntil = 0;
        configuredBrakeSignal = false;
        if (!speedPreviewHeld) {
            setSpeed(0);
            movingFrameSeconds = 0;
            lastVehicleSpeed = Float.NaN;
            reverse = false;
        }
        if (!steeringPreviewHeld) lastVehicleSteer = Float.NaN;
        lights &= ~reportedLights;
        if ((lights & LOW) == 0) lights &= ~HIGH;
        reportedLights = 0;

        powerFlowKnown = charging = engineRunning = false;
        packedAt = chargingAt = driveAt = rpmAt = socAt = voltsAt = ampsAt = Long.MIN_VALUE;
        driveMode = -1;
        batterySoc = batteryVolts = batteryAmps = Float.NaN;
        powerIce = powerFront = powerRear = 0;
        powerPlugged = powerRegen = false;
    }

    boolean resetOpeningSession() {
        boolean changed = false;
        for (int panel = TRUNK; panel <= SHADE; panel++) {
            if (openingCommandUntil[panel] != 0) {
                // Retire the requested pose at the last reported level. Without
                // a reading, stop where the mesh is instead of inventing one.
                double reported = lastOpeningSignal[panel];
                clearOpeningCommand(panel);
                changed |= targetOpening(panel, Double.isFinite(reported) ? displayedLevel(panel, reported) : opening[panel], false);
            }
            lastOpeningSignal[panel] = Float.NaN;
            openingGestureOrigin[panel] = previousGestureTarget[panel] = Float.NaN;
        }
        return changed;
    }

    void applyExpiredOpeningEchoes(long now) {
        for (int index = TRUNK; index <= SHADE; index++) {
            if (openingCommandUntil[index] == 0 || now < openingCommandUntil[index]) continue;
            float pending = pendingOpeningEcho[index];
            clearOpeningCommand(index);
            if (Float.isFinite(pending)) targetOpening(index, pending, false);
        }
    }

    long nextOpeningEchoNanos(long now) {
        long wait = Long.MAX_VALUE;
        for (int index = TRUNK; index <= SHADE; index++) {
            if (openingCommandUntil[index] > now && Float.isFinite(pendingOpeningEcho[index])) {
                wait = Math.min(wait, openingCommandUntil[index] - now);
            }
        }
        return wait;
    }

    boolean setLight(int flag, boolean enabled, long now) {
        reportedLights &= ~flag;
        int previous = lights;
        lights = withLight(lights, flag, enabled);
        // Each newly enabled turn starts lit. Hazard starts both on the same tick.
        int started = lights & ~previous;
        if ((started & (LEFT | HAZARD)) != 0) leftBlinkStart = now;
        if ((started & (RIGHT | HAZARD)) != 0) rightBlinkStart = now;
        return previous != lights;
    }

    private boolean setReportedLight(int flag, boolean enabled, long now) {
        boolean changed = setLight(flag, enabled, now);
        reportedLights |= flag;
        return changed;
    }

    static int withLight(int lights, int flag, boolean enabled) {
        // A repeated bus value must not clear an unrelated indicator.
        if (((lights & flag) != 0) == enabled) return lights;
        lights &= ~excludedLights(flag,enabled);
        int updated = enabled ? lights | flag : lights & ~flag;
        return (updated & LOW) != 0 ? updated : updated & ~HIGH;
    }

    static boolean autoNightForBeams(int lights, String rawLow, String rawHigh) {
        return (lights & (LOW | HIGH)) != 0 || reportedBeamOn(rawLow) || reportedBeamOn(rawHigh);
    }

    private static boolean reportedBeamOn(String value) {
        return "1".equals(value) || "true".equals(value);
    }

    enum Signal {
        SPEED("car.basic.vehicle_speed"),
        STEERING("car.basic.steering_wheel_angle"),
        DOORS("car.basic.door_status"),
        WINDOWS("car.basic.window_status"),
        SUNROOF("car.basic.sunroof_status"),
        SUNSHADE("car.basic.sunshade_status"),
        MIRROR_FOLD("car.drive.setting.outside_view_mirror_fold_state"),
        LOW_BEAM("car.basic.low_beam_light_status"),
        HIGH_BEAM("car.basic.high_beam_light_status"),
        POSITION_LAMPS("car.drive.setting.outline_lamps_state"),
        FRONT_FOG("car.basic.front_fog_light_status"),
        REAR_FOG("car.basic.rear_fog_light_status"),
        LEFT_TURN("car.basic.left_turn_light_status"),
        RIGHT_TURN("car.basic.right_turn_light_status"),
        HAZARDS("car.basic.hazard_light_status"),
        DRIVING_READY("car.basic.driving_ready_state"),
        AUTO_HOLD("car.intelligent_driving_info.auto_hold_state"),
        EPB("car.basic.epb_state"),
        HANDBRAKE("car.basic.hand_brake_status"),
        BRAKE_LIGHT("car.basic.brake_light_status"),
        REVERSE_LIGHT("car.basic.reverse_light_status"),
        GEAR("car.basic.gear_status"),
        POWER_FLOW("haval.power.flow"),
        DRIVE_ENERGY("car.ev_info.energy_drive_state"),
        ENGINE_RPM("car.basic.engine_speed"),
        CHARGING("car.ev_info.charging_state"),
        BATTERY_SOC("car.ev_info.cur_battery_power_percentage"),
        BATTERY_VOLTS("car.ev_info.power_battery_voltage"),
        BATTERY_AMPS("car.ev_info.cur_charge_current");

        private static final Map<String, Signal> BY_KEY = new HashMap<>();
        static {
            for (Signal signal : values()) BY_KEY.put(signal.key, signal);
        }

        final String key;

        Signal(String key) {
            this.key = key;
        }

        boolean reportsPower() {
            switch (this) {
                case POWER_FLOW: case DRIVE_ENERGY: case ENGINE_RPM: case CHARGING:
                case BATTERY_SOC: case BATTERY_VOLTS: case BATTERY_AMPS:
                    return true;
                default:
                    return false;
            }
        }

        static Signal forKey(String key) {
            return BY_KEY.get(key);
        }
    }

    static int excludedLights(int flag, boolean enabled) {
        if (flag == LOW && !enabled) return HIGH;
        if (flag == HAZARD) return LEFT | RIGHT;
        if (flag == LEFT || flag == RIGHT) return HAZARD;
        return 0;
    }

    // Mirror only explicit lamp selections, not blink phases or inferred braking.
    int previewLightSignal(String key, String value) {
        Signal signal = Signal.forKey(key);
        if (signal == null) return 0;
        switch (signal) {
            case LOW_BEAM: case HIGH_BEAM: case POSITION_LAMPS:
            case FRONT_FOG: case REAR_FOG: case LEFT_TURN: case RIGHT_TURN:
            case HAZARDS: case DRIVING_READY: case BRAKE_LIGHT: case REVERSE_LIGHT: case GEAR:
                int before = lights;
                signal(signal, value, 0);
                return before ^ lights;
            default: return 0;
        }
    }

    boolean previewLightOn(int index) {
        return (lights & (1 << index)) != 0;
    }

    boolean signal(String key, String value, long now) {
        return signal(Signal.forKey(key), value, now);
    }

    boolean signal(Signal key, String value, long now) {
        if (key == null || value == null) return false;
        switch (key) {
            case SPEED:
                return telemetrySpeed(number(value), now);
            case STEERING:
                return telemetrySteering(-number(value) / 14.3f);
            case DOORS:
                return doors(value, now);
            case WINDOWS:
                return windows(value, now);
            case SUNROOF: {
                float level = number(value, false);
                if (!Float.isFinite(level) || level < 0) return false;
                double percent = level == 0 ? 0 : level > 100 ? 25 : 25 + (level / 100.0) * 75;
                return acceptOpeningSignal(ROOF, percent / 100, now);
            }
            case SUNSHADE: {
                float level = number(value, false);
                return Float.isFinite(level) && level >= 0 && acceptOpeningSignal(SHADE, Math.min(1.0, level / 100.0), now);
            }
            case MIRROR_FOLD: {
                float level = number(value, false);
                if (level != 0 && level != 1) return false;
                return setOpening(MIRRORS, 1f - level);
            }
            case LOW_BEAM:
                return busLight(LOW, value, now);
            case HIGH_BEAM:
                return busLight(HIGH, value, now);
            case POSITION_LAMPS:
                return busLight(POSITION, value, now);
            case FRONT_FOG:
                return busLight(FOG_FRONT, value, now);
            case REAR_FOG:
                return busLight(FOG_REAR, value, now);
            case LEFT_TURN:
                return busLight(LEFT, value, now);
            case RIGHT_TURN:
                return busLight(RIGHT, value, now);
            case HAZARDS:
                return busLight(HAZARD, value, now);
            case DRIVING_READY:
                Boolean ready = TripSignals.parseReady(value);
                return ready != null && setReportedLight(READY, ready, now);
            case AUTO_HOLD:
                autoHold = Boolean.TRUE.equals(TripSignals.parseBool(value));
                return true;
            case EPB:
                parkingBrake = Boolean.TRUE.equals(TripSignals.parseBool(value));
                return true;
            case HANDBRAKE:
                handbrake = Boolean.TRUE.equals(TripSignals.parseBool(value));
                return true;
            case BRAKE_LIGHT:
                float brake = number(value);
                if (!Float.isFinite(brake) || brake < 0) return false;
                boolean wasConfigured = configuredBrakeSignal;
                configuredBrakeSignal = true;
                return setReportedLight(BRAKE, brake > 0, now) || !wasConfigured;
            case REVERSE_LIGHT:
                return busLight(REVERSE, value, now);
            case GEAR:
                String raw = value.trim();
                float nextGear = "P".equalsIgnoreCase(raw) ? 3f : number(value);
                if (Float.isFinite(nextGear) && nextGear >= 0) {
                    if (nextGear == gear) return false;
                    gear = nextGear;
                    if (gear == 3) {
                        selectedReverse = false;
                        if (!speedPreviewHeld) reverse = false;
                        setReportedLight(REVERSE, false, now);
                    }
                    return true;
                }
                if (raw.length() == 1 && "RND".contains(raw.toUpperCase(Locale.ROOT))) {
                    selectedReverse = "R".equalsIgnoreCase(raw);
                    if (!speedPreviewHeld) reverse = selectedReverse;
                    gear = selectedReverse ? 2f : 0f;
                    setReportedLight(REVERSE, selectedReverse, now);
                    return true;
                }
                return false;
            case POWER_FLOW:
                return powerFlow(value, now);
            case DRIVE_ENERGY: {
                float mode = number(value);
                if (!Float.isFinite(mode) || mode < 0 || mode != (int) mode) return false;
                boolean changed = mode != driveMode || !powerFresh(driveAt, now);
                driveMode = (int) mode;
                driveAt = now;
                if (!powerFlowKnown) updateFallbackPower(now);
                return changed && !powerFlowKnown;
            }
            case ENGINE_RPM: {
                double rpm = TripSignals.parseNumber(value);
                if (!TripSignals.inRange(rpm, 0, 10_000)) return false;
                boolean running = rpm >= 400f;
                boolean changed = running != engineRunning || !powerFresh(rpmAt, now);
                engineRunning = running;
                rpmAt = now;
                if (!powerFlowKnown) updateFallbackPower(now);
                return changed && !powerFlowKnown && powerFresh(driveAt, now);
            }
            case CHARGING:
                Boolean plugged = TripSignals.parseBool(value);
                if (plugged == null) return false;
                boolean chargeChanged = plugged != charging || !powerFresh(chargingAt, now);
                chargingAt = now;
                charging = plugged;
                if (!powerFlowKnown) updateFallbackPower(now);
                return chargeChanged && !powerFlowKnown;
            case BATTERY_SOC: {
                float soc = (float) TripSignals.parseNumber(value);
                if (!TripSignals.inRange(soc, 0, 100)) return false;
                boolean changed = soc != batterySoc || !powerFresh(socAt, now);
                batterySoc = soc;
                socAt = now;
                return changed;
            }
            case BATTERY_VOLTS: {
                float volts = (float) TripSignals.parseNumber(value);
                if (!TripSignals.inRange(volts, 50, 1000)) return false;
                boolean changed = volts != batteryVolts || !powerFresh(voltsAt, now);
                batteryVolts = volts;
                voltsAt = now;
                return changed;
            }
            case BATTERY_AMPS: {
                float amps = (float) TripSignals.parseNumber(value);
                if (!TripSignals.inRange(amps, -1200, 1200)) return false;
                boolean changed = amps != batteryAmps || !powerFresh(ampsAt, now);
                batteryAmps = amps;
                ampsAt = now;
                return changed;
            }
            default:
                return false;
        }
    }

    private boolean telemetrySpeed(float value, long now) {
        if (!Float.isFinite(value) || Math.abs(value) > 320f) return false;
        // The preview can hold the wheel speed and its reference sample.
        // Standstill lamps still follow every valid bus sample, including the first.
        boolean wasStopped = vehicleStopped;
        vehicleStopped = value == 0;
        float oldSpeed = lastVehicleSpeed;
        if (speedPreviewHeld && Float.isFinite(oldSpeed) && Math.abs(value - oldSpeed) >= 0.5f) {
            speedPreviewHeld = false;
        }
        if (!speedPreviewHeld || !Float.isFinite(oldSpeed)) lastVehicleSpeed = value;
        boolean changed = !speedPreviewHeld && setSpeed(value);
        if (!speedPreviewHeld) reverse = selectedReverse || value < 0;
        float measuredSpeed = Math.abs(value);
        long previousBrakeUntil = brakeUntil;
        if (!configuredBrakeSignal) {
            for (int i = 1; i <= speedSampleCount; i++) {
                int sample = (nextSpeedSample - i + SPEED_HISTORY) % SPEED_HISTORY;
                long elapsed = now - speedTimes[sample];
                if (elapsed < 400_000_000L) continue;
                float seconds = elapsed / 1e9f;
                if (elapsed <= 2_000_000_000L && (speedSamples[sample] - measuredSpeed) / 3.6f >= seconds) {
                    brakeUntil = now + BRAKE_HOLD_NANOS;
                }
                break;
            }
        }
        speedTimes[nextSpeedSample] = now;
        speedSamples[nextSpeedSample] = measuredSpeed;
        nextSpeedSample = (nextSpeedSample + 1) % SPEED_HISTORY;
        speedSampleCount = Math.min(SPEED_HISTORY, speedSampleCount + 1);
        return changed || previousBrakeUntil != brakeUntil || oldSpeed != lastVehicleSpeed
                || wasStopped != vehicleStopped;
    }

    private boolean telemetrySteering(float value) {
        if (!Float.isFinite(value)) return false;
        float angle = clamp(value, -35f, 35f);
        // Measure bus jitter against the last accepted sample, including during a preview.
        if (Float.isFinite(lastVehicleSteer) && Math.abs(angle - lastVehicleSteer) < .5f) return false;
        if (steeringPreviewHeld && !Float.isFinite(lastVehicleSteer)) {
            lastVehicleSteer = angle;
            return false;
        }
        steeringPreviewHeld = false;
        lastVehicleSteer = angle;
        return setSteering(angle);
    }

    private boolean busLight(int flag, String value, long now) {
        float signal = number(value);
        return Float.isFinite(signal) && signal >= 0 && setReportedLight(flag, signal > 0, now);
    }

    private boolean doors(String value, long now) {
        int[] levels = slots(value, true);
        if (levels == null) return false;
        boolean changed = false;
        for (int corner = 0; corner < 4 && corner < levels.length; corner++) {
            if (levels[corner] >= 0) changed |= setOpening(corner, levels[corner] == 0 ? 0f : 1f);
        }
        if (levels.length >= 6 && levels[5] >= 0) {
            changed |= acceptOpeningSignal(TRUNK, levels[5] == 0 ? 0f : 1f, now);
        }
        return changed;
    }

    private boolean windows(String value, long now) {
        int[] levels = slots(value, false);
        if (levels == null || levels.length != 4) return false;
        boolean changed = false;
        for (int corner = 0; corner < 4 && corner < levels.length; corner++) {
            switch (levels[corner]) {
                case 0:
                    // Moving retains this pane's last bus state, even if a local
                    // preview changed its target. Never acknowledge a command with 0.
                    int pane = WINDOWS + corner;
                    if (openingCommandUntil[pane] == 0 && Double.isFinite(lastOpeningSignal[pane])) {
                        changed |= targetOpening(pane, (float) lastOpeningSignal[pane], false);
                    }
                    break;
                case 1: changed |= acceptOpeningSignal(WINDOWS + corner, 0f, now); break;
                case 2: changed |= acceptOpeningSignal(WINDOWS + corner, 1f, now); break;
                case 3: changed |= acceptOpeningSignal(WINDOWS + corner, 0.45f, now); break;
                default: break;
            }
        }
        return changed;
    }

    private boolean powerFlow(String value, long now) {
        NativeScenePowerPacket packet = NativeScenePowerPacket.parse(value);
        if (packet == null) return false;
        int ice = packet.ice ? 1 : 0;
        boolean plug = "charge".equals(packet.state);
        boolean regen = "regen".equals(packet.state);
        boolean changed = !powerFresh(packedAt, now) || plug != powerPlugged || regen != powerRegen || ice != powerIce
                || packet.front != powerFront || packet.rear != powerRear;
        powerFlowKnown = true;
        packedAt = now;
        powerPlugged = plug;
        powerRegen = regen;
        powerIce = ice;
        powerFront = packet.front;
        powerRear = packet.rear;
        return changed;
    }

    private void updateFallbackPower(long now) {
        powerPlugged = powerFresh(chargingAt, now) && charging;
        boolean driveFresh = powerFresh(driveAt, now);
        powerIce = !powerPlugged && driveFresh && powerFresh(rpmAt, now) && engineRunning ? 1 : 0;
        powerFront = powerRear = 0;
        powerRegen = false;
        if (powerPlugged || !driveFresh) return;
        switch (driveMode) {
            case 1: case 32:
                powerPlugged = true;
                powerFront = 1;
                return;
            case 30:
                powerPlugged = true;
                powerFront = powerRear = 1;
                return;
            case 33:
                powerPlugged = true;
                powerRear = 1;
                return;
            case 12: case 18: case 23: case 45: case 46:
                powerPlugged = true;
                return;
            case 14: case 15: case 16: case 17: case 20: case 22: case 36: case 42:
                powerFront = 1;
                return;
            case 34: case 41:
                powerRear = 1;
                return;
            case 31: case 35: case 37: case 40:
                powerFront = powerRear = 1;
                return;
            case 6: case 13: case 38:
                powerRegen = true;
                powerFront = -1;
                return;
            case 39:
                powerRegen = true;
                powerRear = -1;
                return;
            case 3:
                return;
            default:
                break;
        }
    }

    float packKw() {
        return batteryVolts * batteryAmps / 1000f;
    }

    boolean readPowerFlow(long now) {
        if (!powerFlowKnown) updateFallbackPower(now);
        return !powerFlowKnown || powerFresh(packedAt, now);
    }

    float powerSoc(long now) {
        return powerFresh(socAt, now) ? batterySoc : Float.NaN;
    }

    float packKw(long now) {
        return powerFresh(voltsAt, now) && powerFresh(ampsAt, now) ? packKw() : Float.NaN;
    }

    long nextPowerChangeNanos(long now) {
        long delay = powerFlowKnown ? powerDelay(packedAt, now)
                : Math.min(powerDelay(chargingAt, now), Math.min(powerDelay(driveAt, now), powerDelay(rpmAt, now)));
        return Math.min(delay, powerDelay(socAt, now));
    }

    private static long powerDelay(long at, long now) {
        return powerFresh(at, now) ? POWER_FRESH_NANOS - (now - at) : Long.MAX_VALUE;
    }

    private static boolean powerFresh(long at, long now) {
        return at != Long.MIN_VALUE && now - at < POWER_FRESH_NANOS;
    }

    boolean hasPowerData() {
        return powerFlowKnown || chargingAt != Long.MIN_VALUE || driveAt != Long.MIN_VALUE
                || socAt != Long.MIN_VALUE || voltsAt != Long.MIN_VALUE || ampsAt != Long.MIN_VALUE;
    }

    // Blink phases and the rear light strip do not represent separate switch positions.
    int automaticLamps(int visible) {
        return visible & ~lights & (POSITION | BRAKE);
    }

    int visibleLights(long now) {
        int visible = lights;
        boolean stoppedInGear = vehicleStopped && Float.isFinite(gear) && gear != 3 && !parkingBrake && !handbrake;
        if (!configuredBrakeSignal && (now < brakeUntil || autoHold || stoppedInGear)) visible |= BRAKE;
        if ((visible & (LOW | BRAKE)) != 0) visible |= POSITION_REAR;
        if ((visible & (READY | LOW | HIGH)) != 0) visible |= POSITION;
        visible |= blinkingSides();
        if ((visible & LEFT) != 0 && ((now - leftBlinkStart) / BLINK_NANOS & 1) != 0) visible &= ~LEFT;
        if ((visible & RIGHT) != 0 && ((now - rightBlinkStart) / BLINK_NANOS & 1) != 0) visible &= ~RIGHT;
        return visible;
    }

    int blinkingSides() {
        return (lights & HAZARD) != 0 ? LEFT | RIGHT : lights & (LEFT | RIGHT);
    }

    static boolean showRunningLamp(int visible, int blinking, int sides) {
        return (visible & POSITION) != 0 && (blinking & sides) == 0;
    }

    boolean showPlugFlow() {
        return powerPlugged;
    }

    long nextLightChangeNanos(long sampledAt, long frameCost) {
        // Lights were sampled before rendering. An edge crossed during submission
        // needs a fresh frame immediately, even if the brake hold has expired.
        long delay = nextLightChangeNanos(sampledAt);
        return delay == Long.MAX_VALUE ? delay : Math.max(0L, delay - frameCost);
    }

    long nextLightChangeNanos(long now) {
        long wait = brakeUntil > now && !configuredBrakeSignal ? brakeUntil - now : Long.MAX_VALUE;
        int sides = blinkingSides();
        if ((sides & LEFT) != 0) wait = Math.min(wait, BLINK_NANOS - (now - leftBlinkStart) % BLINK_NANOS);
        if ((sides & RIGHT) != 0) wait = Math.min(wait, BLINK_NANOS - (now - rightBlinkStart) % BLINK_NANOS);
        return wait;
    }

    void advanceFrame(float seconds) {
        float dt = clamp(seconds, 0f, .1f);
        // The browser samples the current moving frame before both roll and blur.
        // Parked camera and panel animations must not change this estimate.
        if (speed > 0.025f) {
            movingFrameSeconds = movingFrameSeconds > 0f ? .92f * movingFrameSeconds + .08f * dt : dt;
        }
        tick(dt, movingFrameSeconds);
        updateWheelBlur(dt, movingFrameSeconds);
    }

    void tick(float dt) {
        tick(dt, dt);
    }

    void tick(float dt, float wheelDt) {
        for (int i = 0; i < opening.length; i++) {
            opening[i] = approach(opening[i], target[i], dt / travelSeconds[i]);
        }
        // The Web viewer applies the latest accepted angle directly, including sign changes.
        steer = steerTarget;
        if (speed > 0.025f) {
            // The stock wheels repeat every 72°. Cap the visible step before the
            // spokes can alias into an apparent reverse rotation.
            float step = Math.min(0.45f * wheelRepeatRadians, speed * wheelDt * WHEEL_RADIANS_PER_KMH_SECOND);
            wheelRoll = (wheelRoll + (reverse ? -step : step)) % 6.2831855f;
        }
    }

    void updateWheelBlur(float frameIntervalSec, float smoothedIntervalSec) {
        if (speed <= 6f) {
            wheelBlurOpacity = wheelShutterMix = wheelShutterArc = 0;
            return;
        }
        float interval = smoothedIntervalSec > 0 ? smoothedIntervalSec : 1f / 18f;
        float aliasKmh = 0.45f * wheelRepeatRadians / (WHEEL_RADIANS_PER_KMH_SECOND * interval);
        float bakedStart = clamp(aliasKmh, 8f, 27f);
        float baked = clamp((speed - bakedStart) / 3f, 0f, 1f);
        wheelBlurOpacity = Math.max(baked, clamp((speed - 6f) / 3f, 0f, 1f));
        wheelShutterMix = 1f - baked;
        // The Web shutter receives the animation loop's frame interval capped at 100 ms.
        float shutterInterval = clamp(frameIntervalSec, 0f, 0.10f);
        float angularTravel = shutterInterval * speed * WHEEL_RADIANS_PER_KMH_SECOND * 0.6f;
        float speedFloor = Math.max(0, speed - 10f) * (float) Math.toRadians(1.8f);
        wheelShutterArc = Math.min(wheelRepeatRadians * 0.8f, Math.max(angularTravel, speedFloor));
    }

    boolean moving() {
        return speed > 0.025f || steer != steerTarget || openingsMoving();
    }

    boolean openingsMoving() {
        for (int i = 0; i < opening.length; i++) {
            if (opening[i] != target[i]) return true;
        }
        return false;
    }

    boolean roofMoving() {
        return target[ROOF] != opening[ROOF] || target[SHADE] != opening[SHADE];
    }

    String eventCamera() {
        for (int i = 0; i < TRUNK; i++) {
            if (target[i] > 0.04f || opening[i] > 0.04f) return "top";
        }
        if (target[TRUNK] > 0.04f || opening[TRUNK] > 0.04f) return "rear";
        if (target[ROOF] > 0.04f || opening[ROOF] > 0.04f
                || target[SHADE] > 0.04f || opening[SHADE] > 0.04f) return "topSide";
        return null;
    }

    static float number(String text) {
        return number(text, true);
    }

    private static float number(String text, boolean allowSwitch) {
        if (text == null) return Float.NaN;
        String value = text.trim();
        if (value.startsWith("{") && value.endsWith("}")) {
            value = value.substring(1, value.length() - 1).trim();
        }
        int delimiter = value.indexOf(',');
        if (delimiter >= 0) value = value.substring(0, delimiter).trim();
        if (allowSwitch) {
            if ("true".equalsIgnoreCase(value) || "on".equalsIgnoreCase(value)) return 1f;
            if ("false".equalsIgnoreCase(value) || "off".equalsIgnoreCase(value)) return 0f;
        }
        try {
            float parsed = Float.parseFloat(value);
            return Float.isFinite(parsed) ? parsed : Float.NaN;
        } catch (NumberFormatException ignored) {
            return Float.NaN;
        }
    }

    // Status accepts whole codes serialized as decimals. Never round a fractional
    // code into an acknowledgement of a requested window endpoint.
    private static int slot(String value) {
        int dot = value.indexOf('.');
        if (dot > 0 && dot + 1 < value.length()) {
            for (int i = dot + 1; i < value.length(); i++) {
                if (value.charAt(i) != '0') throw new NumberFormatException();
            }
            value = value.substring(0, dot);
        }
        return Integer.parseInt(value);
    }

    static int[] slots(String text, boolean permitMask) {
        String value = text.trim();
        boolean wrapped = (value.startsWith("{") && value.endsWith("}"))
                || (value.startsWith("[") && value.endsWith("]"));
        boolean vector = wrapped || value.indexOf(',') >= 0;
        if (wrapped) value = value.substring(1, value.length() - 1);
        try {
            if (!vector) {
                if (!permitMask) return null;
                int mask = slot(value);
                if (mask < 0) return null;
                int[] result = new int[6];
                for (int i = 0; i < result.length; i++) result[i] = mask >> i & 1;
                return result;
            }
            String[] parts = value.split(",", -1);
            int[] result = new int[parts.length];
            for (int i = 0; i < parts.length; i++) result[i] = slot(parts[i].trim());
            return result;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    static float approach(float from, float to, float step) {
        if (from < to) return Math.min(from + step, to);
        return Math.max(from - step, to);
    }

    static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    static String trim(String value) {
        if (value == null) return "hev";
        switch (value.toLowerCase(Locale.ROOT)) {
            case "gt": return "gt";
            case "phev19": return "phev19";
            case "phev":
            case "phev34": return "phev34";
            default: return "hev";
        }
    }

    static String plate(String value) {
        if (value == null) return "";
        String text = value.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        return text.substring(0, Math.min(7, text.length()));
    }
}
