package com.havalh6.viewer;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Turns the car's signal stream and GPS fixes into trips.
 *
 * <p>Pure Java and single-threaded: the Android side ({@link TripRecorder}) owns
 * the thread, the clock, the database and the location listener, and calls in
 * here. That keeps every rule below testable on a desktop JVM.
 *
 * <p><b>Why integrate rather than read the trip computer.</b> The bus only
 * carries AVERAGES whose reset rules are unknown, so a trip's fuel, energy and EV
 * share are added up here from instantaneous values. The trip-computer keys are
 * still captured raw at both ends ({@link TripState#rawFirst}) so the first real
 * drives can validate these integrals against the car's own numbers.
 *
 * <p><b>The stream is change-only.</b> A steady cruise sends no new
 * {@code vehicle_speed}, so integration advances on every event AND on the
 * recorder's 1 s tick, holding the last value. A gap longer than
 * {@link #MAX_STEP_MS} is not integrated across: that is a frozen process or a
 * clock correction, not driving.
 */
final class TripEngine {
    static final String KEY_READY = "car.basic.driving_ready_state";
    static final String KEY_SPEED = "car.basic.vehicle_speed";
    static final String KEY_ODOMETER = "car.basic.total_odometer";
    static final String KEY_VOLTAGE = "car.ev_info.power_battery_voltage";
    static final String KEY_CURRENT = "car.ev_info.cur_charge_current";
    static final String KEY_FUEL_INST = "car.basic.instant_fuel_consumption";
    static final String KEY_ICE = "haval.power.ice";
    static final String KEY_FLOW = "haval.power.flow";
    static final String KEY_FUEL_PCT = "car.basic.remain_fuel_percentage";
    /** Impulse Android Auto telemetry (JSON). Parsed by TripRecorder, fed to {@link #onNavigation}. */
    static final String KEY_NAV = "app.navigation.directions";
    /** Traction battery state of charge, percent. */
    static final String KEY_SOC = "car.ev_info.cur_battery_power_percentage";

    /** Trip-computer keys recorded raw at both ends of a trip, for validation only. */
    static final Set<String> RAW_KEYS = new HashSet<>(Arrays.asList(
            KEY_ODOMETER,
            KEY_FUEL_PCT,
            "car.basic.avg_fuel_consumption",
            "car.basic.cur_journey_avg_fuel_consume",
            "car.ev_info.avg_energy_consume_info_since_startup",
            "car.basic.accumulated_odometer",
            "car.basic.accumulated_drivetime",
            "car.basic.vehicle_speed_since_reset",
            "car.ev_info.cycle_fuel_consume_info",
            "car.ev_info.cycle_energy_consume_info"));

    // Tunables. All provisional until measured on real drives.
    /** READY off for less than this (a fuel stop) keeps the same trip. */
    static final long MERGE_GAP_MS = 10 * 60_000L;
    static final long MAX_STEP_MS = 10_000L;
    /** Below both, a READY cycle was not a trip (moved the car in the driveway). */
    static final double MIN_TRIP_KM = 0.2;
    static final long MIN_TRIP_DRIVE_MS = 60_000L;
    static final double MOVING_KMH = 1.0;
    static final long POINT_MOVING_MS = 1_000L;
    static final long POINT_STOPPED_MS = 10_000L;
    static final long FIX_FRESH_MS = 5_000L;
    static final double FIX_MAX_ACCURACY_M = 50;
    static final double CLIMB_MAX_ACCURACY_M = 25;
    static final double CLIMB_HYSTERESIS_M = 3;
    static final double HARSH_ACCEL_MS2 = 3.0;
    static final double HARSH_BRAKE_MS2 = -3.5;
    /** Speed samples closer than this are too noisy to differentiate. */
    static final long ACCEL_MIN_DT_MS = 400L;
    static final long ACCEL_MAX_DT_MS = 3_000L;
    static final double STOP_BELOW_KMH = 1.0;
    static final double STOP_ARMED_ABOVE_KMH = 5.0;
    /** The odometer ticks every 100 m; interpolation between ticks never exceeds one tick. */
    static final double ODOMETER_TICK_KM = 0.1;
    /** Always allow this much odometer change between readings (a few ticks of jitter). */
    static final double ODOMETER_SLACK_KM = 3 * ODOMETER_TICK_KM;
    /** Faster than this between two odometer readings is not driving. */
    static final double ODOMETER_MAX_KMH = 250;
    /** Android Auto remaining distance at or under this is "arrived". */
    static final double ARRIVAL_M = 150;
    /** Guidance that has sent nothing for this long is a lost session and no longer holds a trip open. */
    static final long GUIDANCE_HOLD_MAX_MS = 60 * 60_000L;
    /** A setting change is written once the settings have held this long: a slider drag is one change. */
    static final long SETTING_SETTLE_MS = 5_000L;
    /** Impulse DASHBOARD_FUEL_TANK_CAPACITY_LITERS: one tank size across both apps (docs/engineering). */
    static final double TANK_LITRES = 55.0;
    /** A fuel level this much higher after a stop is a refuel, not gauge noise. */
    static final double REFUEL_MIN_PCT = 4.0;
    /** A battery level this much higher after a stop is a charge. */
    static final double CHARGE_MIN_PCT = 8.0;
    /** Level readings this soon after setting off still belong to the stop: gauges settle slowly. */
    static final long LEVEL_SETTLE_MS = 3 * 60_000L;
    /**
     * Standing still this long with READY on arms the in-trip level baseline. A fill
     * does not need the car switched off -- the owner refuelled 8% -> 100% on
     * 2026-09-23 without READY ever dropping and the stop was missed entirely -- but a
     * baseline taken the moment the wheels stop would track gauge slosh at every light.
     */
    static final long STAND_ARM_MS = 60_000L;
    /** An in-trip fill whose gauge has not climbed for this long is finished. */
    static final long STAND_SETTLE_MS = 45_000L;
    /**
     * The in-trip arm needs a coarser gain than {@link #REFUEL_MIN_PCT}. Its baseline is
     * the level when the car came to rest, which can be a slosh trough, so a few points
     * of recovery while it stands reads as a gain against it; READY-off has no such
     * baseline problem. 10 points is 5.5 L -- above any slosh, below any real fill.
     */
    static final double STAND_REFUEL_MIN_PCT = 10.0;

    interface Listener {
        void onTripOpened(long startMs);
        void onPoint(long startMs, TripPoint point);
        void onTripClosed(TripSummary summary);
        void onTripDiscarded(long startMs);
        /** A refuel or charge noticed across a stop; {@code startMs} is the trip it belongs to. */
        void onStop(long startMs, TripStop stop);
        /** The driving settings changed (or the trip opened): in force from {@code setting.t}. */
        void onSetting(long startMs, TripSetting setting);
    }

    private final Listener listener;
    private TripState st = new TripState();
    // Not checkpointed: after a restart the pattern is read afresh.
    private final RoadClassifier roadClassifier = new RoadClassifier();

    // IDLE and INTERRUPTED await a fresh READY reading. OFF and PARKED have heard READY=0.
    private enum State {
        IDLE, OFF, DRIVING, PARKED, INTERRUPTED;

        boolean off() { return this == OFF || this == PARKED; }
    }
    private enum Event { READY_ON, READY_OFF, TICK, SLEEP, RESTORE, FINISH }
    private State state = State.IDLE;

    // Latest values. Not checkpointed: Impulse replays them after a restart.
    private double kmh = Double.NaN;
    private double volt = Double.NaN;
    private double amp = Double.NaN;
    private double odo = Double.NaN;
    private double fuelPct = Double.NaN;
    private double soc = Double.NaN;
    // What the tank / battery held when READY last went off, and where. Not checkpointed:
    // TripRecorder re-primes them from the last stored trip after a restart (primeParked).
    private double parkedFuelPct = Double.NaN;
    private double parkedSoc = Double.NaN;
    private boolean awaitingParkedSoc;
    private double parkedLat = Double.NaN;
    private double parkedLon = Double.NaN;
    private long parkedAt;
    private long resumedAt;
    private TripStop refuelCandidate;
    private TripStop chargeCandidate;
    // The in-trip arm: since when the car has stood still with READY on, and what the
    // gauges read once it had stood STAND_ARM_MS. Not checkpointed -- a fill spanning a
    // process restart is caught by the parked arm's primeParked instead.
    private long standingSince;
    private double standFuelPct = Double.NaN;
    private double standSoc = Double.NaN;
    /** When a candidate last grew, so an in-trip fill settles without a READY cycle. */
    private long candGrewAt;
    private final java.util.List<TripStop> pendingStops = new java.util.ArrayList<>();
    private int fuelMode = TripSignals.FUEL_UNKNOWN;
    private double fuelRate = Double.NaN;
    private Boolean ice;
    private double lat = Double.NaN;
    private double lon = Double.NaN;
    private double alt = Double.NaN;
    private long fixT;
    private final Map<String, String> latestRaw = new HashMap<>();
    // Driving settings (TripSetting). Not checkpointed: Impulse replays them after a restart.
    private int driveMode = TripSetting.UNKNOWN;
    private int powerMode = TripSetting.UNKNOWN;
    private int reserve = TripSetting.UNKNOWN;
    private int socTarget = TripSetting.UNKNOWN;
    /**
     * A change not written yet: when the burst began, with the trip's totals then,
     * and when it last moved. Written by {@link #tick} once it has held
     * {@link #SETTING_SETTLE_MS}, and on close.
     */
    private TripSetting settingAt;
    private long settingMovedAt;

    TripEngine(Listener listener) {
        this.listener = listener;
    }

    boolean isOpen() {
        return state == State.DRIVING || state == State.PARKED || state == State.INTERRUPTED;
    }

    void onSignal(String key, String raw, long t) {
        if (key == null || raw == null) return;
        advance(t);
        if (RAW_KEYS.contains(key)) {
            latestRaw.put(key, raw);
            if (isOpen()) {
                if (!st.rawFirst.containsKey(key)) st.rawFirst.put(key, raw);
                st.rawLast.put(key, raw);
            }
        }
        switch (key) {
            case KEY_READY: {
                Boolean on = TripSignals.parseReady(raw);
                if (on != null) transition(on ? Event.READY_ON : Event.READY_OFF, t, null);
                break;
            }
            case KEY_SPEED: {
                double v = TripSignals.parseNumber(raw);
                if (TripSignals.inRange(v, 0, 300)) onSpeed(v, t);
                break;
            }
            case KEY_ODOMETER: {
                double v = TripSignals.parseNumber(raw);
                if (TripSignals.inRange(v, 0, 2_000_000)) onOdometer(v, t);
                break;
            }
            case KEY_VOLTAGE: {
                double v = TripSignals.parseNumber(raw);
                volt = TripSignals.inRange(v, 1, 1000) ? v : Double.NaN;
                break;
            }
            case KEY_CURRENT: {
                double v = TripSignals.parseNumber(raw);
                amp = TripSignals.inRange(v, -1000, 1000) ? v : Double.NaN;
                break;
            }
            case KEY_FUEL_INST: {
                TripSignals.FuelRate r = TripSignals.parseFuelInst(raw);
                fuelMode = r == null ? TripSignals.FUEL_UNKNOWN : r.mode;
                fuelRate = r == null ? Double.NaN : r.value;
                break;
            }
            case KEY_ICE: {
                Boolean on = TripSignals.parseBool(raw);
                if (on != null) ice = on;
                break;
            }
            case KEY_FLOW: {
                Boolean on = TripSignals.parseFlowIce(raw);
                if (on != null) ice = on;
                break;
            }
            case KEY_FUEL_PCT: {
                double v = TripSignals.parseNumber(raw);
                if (TripSignals.inRange(v, 0, 100)) {
                    fuelPct = v;
                    if (isOpen()) {
                        if (Double.isNaN(st.fuelPctStart)) st.fuelPctStart = v;
                        st.fuelPctEnd = v;
                    }
                    onLevel(true, v, t);
                }
                break;
            }
            case TripSetting.KEY_DRIVE_MODE:
            case TripSetting.KEY_POWER_MODE:
            case TripSetting.KEY_RESERVE:
            case TripSetting.KEY_SOC_TARGET: {
                int v = TripSetting.parse(key, raw);
                if (v != TripSetting.UNKNOWN) onSetting(key, v, t);
                break;
            }
            case KEY_SOC: {
                double v = TripSignals.parseNumber(raw);
                if (TripSignals.inRange(v, 0, 100)) {
                    // The startup snapshot publishes READY, speed, then SOC.
                    // Only the first stationary reading may describe the previous stop.
                    if (awaitingParkedSoc && !Double.isNaN(parkedSoc)
                            && state == State.DRIVING && kmh == 0
                            && st.maxKmh == 0 && resumedAt > 0 && t - resumedAt <= LEVEL_SETTLE_MS) {
                        openCandidate(false, parkedSoc, v, parkedAt, parkedLat, parkedLon, t, CHARGE_MIN_PCT);
                    }
                    awaitingParkedSoc = false;
                    soc = v;
                    if (isOpen()) {
                        if (Double.isNaN(st.socStart)) st.socStart = v;
                        st.socEnd = v;
                    }
                    onLevel(false, v, t);
                }
                break;
            }
            default:
                break;
        }
    }

    void onLocation(double latitude, double longitude, double altitude, double accuracyM, long t) {
        onLocation(latitude, longitude, altitude, accuracyM, t, 0);
    }

    /** {@code ageNanos}: how long before {@code t} the fix was taken; a callback can be delivered late. */
    void onLocation(double latitude, double longitude, double altitude, double accuracyM,
                    long t, long ageNanos) {
        // Vehicle signals are integrated at receipt. Only the fix predates this callback.
        advance(t);
        if (ageNanos < 0 || ageNanos > FIX_FRESH_MS * 1_000_000L) return;
        if (Double.isNaN(latitude) || Double.isNaN(longitude)) return;
        if (!(accuracyM <= FIX_MAX_ACCURACY_M)) return;
        lat = latitude;
        lon = longitude;
        alt = altitude;
        fixT = t - (ageNanos + 999_999L) / 1_000_000L;
        if (!isOpen()) return;
        if (Double.isNaN(st.startLat)) {
            st.startLat = latitude;
            st.startLon = longitude;
        }
        st.endLat = latitude;
        st.endLon = longitude;
        if (!Double.isNaN(altitude) && accuracyM <= CLIMB_MAX_ACCURACY_M) {
            if (Double.isNaN(st.altRef)) {
                st.altRef = altitude;
            } else if (altitude > st.altRef + CLIMB_HYSTERESIS_M) {
                st.climbM += altitude - st.altRef;
                st.altRef = altitude;
            } else if (altitude < st.altRef - CLIMB_HYSTERESIS_M) {
                st.altRef = altitude;
            }
        }
    }

    /**
     * Android Auto guidance, parsed by the recorder from
     * {@code app.navigation.directions}. Records the plan as Android Auto first
     * stated it (remaining distance and time when guidance began during this
     * trip) and whether the car got there. The payload carries no destination
     * NAME -- only distances and manoeuvres -- so the trip's end place comes from
     * the geocoder instead.
     */
    void onNavigation(boolean active, double remainingM, double remainingS, boolean destinationTurn, long t) {
        advance(t);
        if (!isOpen()) return;
        if (active) {
            if (!st.guided) {
                if (!(remainingM > 0)) return;  // wait for the first figure
                st.guided = true;
                st.plannedKm = remainingM / 1000.0;
                st.plannedS = remainingS > 0 ? Math.round(remainingS) : 0;
                st.guideStartKm = liveKm();
                st.guideStartT = t;
            }
            st.lastNavT = t;
            if (st.guideEndT != 0 || Double.isNaN(remainingM)) return;
            st.lastRemainingM = remainingM;
            if (remainingM <= ARRIVAL_M || (destinationTurn && remainingM <= 2 * ARRIVAL_M)) endGuidance(t, true);
        } else if (st.guided && st.guideEndT == 0) {
            // Android Auto clears guidance on arrival as well as on cancel, so an
            // end within reach of the destination still counts as arrived.
            if (!Double.isNaN(st.lastRemainingM) && st.lastRemainingM <= 2 * ARRIVAL_M) {
                endGuidance(t, true);
            } else {
                endGuidance(t, false);
            }
        }
    }

    private void endGuidance(long t, boolean arrived) {
        st.arrived = arrived;
        st.guideEndT = t;
        st.guideEndKm = liveKm();
    }

    /**
     * Seeds the parked levels after a restart from the last stored trip, so a
     * refuel made while this process was not running is still noticed when the
     * gauge reads higher on the next start. Never overwrites a level already known.
     */
    void primeParked(double fuelPctAtEnd, double socAtEnd, double atLat, double atLon, long at) {
        if (Double.isNaN(parkedFuelPct)) parkedFuelPct = fuelPctAtEnd;
        if (Double.isNaN(parkedSoc)) {
            parkedSoc = socAtEnd;
            awaitingParkedSoc = state == State.IDLE && Double.isNaN(soc) && !Double.isNaN(socAtEnd);
        }
        if (Double.isNaN(parkedLat)) {
            parkedLat = atLat;
            parkedLon = atLon;
        }
        if (parkedAt == 0) parkedAt = at;
    }

    private void park(long t) {
        awaitingParkedSoc = false;
        flushCandidates();
        // A level not read yet this session keeps what primeParked supplied.
        if (!Double.isNaN(fuelPct)) parkedFuelPct = fuelPct;
        if (!Double.isNaN(soc)) parkedSoc = soc;
        if (!Double.isNaN(lat)) {
            parkedLat = lat;
            parkedLon = lon;
        }
        parkedAt = t;
        resumedAt = 0;
        standingSince = 0;
        standFuelPct = Double.NaN;
        standSoc = Double.NaN;
    }

    /**
     * A fuel or battery level reading. A level clearly above the baseline is a refuel /
     * charge, and there are two baselines because there are two ways to fill a car:
     *
     * <ul>
     *   <li>switched off -- the level at READY-off, credited to the parking spot. Read
     *       while parked or within {@link #LEVEL_SETTLE_MS} of setting off again.</li>
     *   <li>still READY -- the level once the car had stood still for
     *       {@link #STAND_ARM_MS}, credited to where it stood. Without this arm a fill
     *       taken without switching off is invisible; see {@link #STAND_ARM_MS}.</li>
     * </ul>
     *
     * A gauge that keeps climbing as it settles grows the same stop rather than adding
     * another, whichever arm opened it.
     */
    private void onLevel(boolean fuel, double v, long t) {
        TripStop c = fuel ? refuelCandidate : chargeCandidate;
        if (c != null) {
            if (v > c.after) {
                c.after = v;
                c.amount = amountOf(fuel, c.before, v);
                candGrewAt = t;
            }
            return;
        }
        double parked = fuel ? parkedFuelPct : parkedSoc;
        // Electric battery charging never occurs while READY is on.
        // Only fuel float gauges require settle time after setting off.
        boolean duringStop = state != State.DRIVING || (fuel && resumedAt > 0 && t - resumedAt <= LEVEL_SETTLE_MS);
        // Only return when the parked arm really owns the reading: the settle window after
        // setting off is also duringStop, and with no READY-off baseline there is nothing
        // for it to compare against -- a fill that early must still reach the in-trip arm.
        if (duringStop && !Double.isNaN(parked)) {
            openCandidate(fuel, parked, v, parkedAt > 0 ? parkedAt : t, parkedLat, parkedLon, t,
                    fuel ? REFUEL_MIN_PCT : CHARGE_MIN_PCT);
            return;
        }
        double stood = fuel ? standFuelPct : standSoc;
        if (standingSince > 0 && !Double.isNaN(stood)) {
            openCandidate(fuel, stood, v, standingSince, lat, lon, t,
                    fuel ? STAND_REFUEL_MIN_PCT : CHARGE_MIN_PCT);
        }
    }

    /** A gain of at least {@code minGain} over {@code before} becomes the pending candidate. */
    private void openCandidate(boolean fuel, double before, double v, long at,
                               double atLat, double atLon, long t, double minGain) {
        if (v - before < minGain) return;
        TripStop stop = new TripStop(fuel ? TripStop.REFUEL : TripStop.CHARGE, at,
                atLat, atLon, before, v, amountOf(fuel, before, v));
        if (fuel) refuelCandidate = stop; else chargeCandidate = stop;
        candGrewAt = t;
    }

    /**
     * Arms, holds or drops the in-trip baseline. Driving off ends a fill -- nobody fills
     * a moving car -- and the baseline is re-taken from scratch at the next real stop, so
     * a gauge that sloshed down during the drive cannot leave a low baseline behind for a
     * later reading to clear {@link #STAND_REFUEL_MIN_PCT} against.
     */
    private void trackStanding(long t, boolean moving) {
        if (moving) {
            flushCandidates();
            standingSince = 0;
            standFuelPct = Double.NaN;
            standSoc = Double.NaN;
            return;
        }
        if (standingSince == 0) standingSince = t;
        if (t - standingSince < STAND_ARM_MS) return;
        if (Double.isNaN(standFuelPct)) standFuelPct = fuelPct;
        if (Double.isNaN(standSoc)) standSoc = soc;
        if (candGrewAt > 0 && t - candGrewAt >= STAND_SETTLE_MS) flushCandidates();
    }

    /** Litres the way Impulse derives them (percent x 55 L); percentage points for a charge. */
    private static double amountOf(boolean fuel, double before, double after) {
        return fuel ? (after - before) * TANK_LITRES / 100.0 : after - before;
    }

    /** Once the gauges have had time to settle after setting off, the stop is final. */
    private void settleStops(long t) {
        if (resumedAt == 0 || state != State.DRIVING || t - resumedAt <= LEVEL_SETTLE_MS) return;
        flushCandidates();
        parkedFuelPct = Double.NaN;
        parkedSoc = Double.NaN;
        awaitingParkedSoc = false;
        resumedAt = 0;
    }

    private void flushCandidates() {
        if (refuelCandidate != null) {
            emitStop(refuelCandidate);
            if (!Double.isNaN(parkedFuelPct)) parkedFuelPct = refuelCandidate.after;
            if (!Double.isNaN(standFuelPct)) standFuelPct = refuelCandidate.after;
        }
        if (chargeCandidate != null) {
            emitStop(chargeCandidate);
            if (!Double.isNaN(parkedSoc)) parkedSoc = chargeCandidate.after;
            if (!Double.isNaN(standSoc)) standSoc = chargeCandidate.after;
        }
        refuelCandidate = null;
        chargeCandidate = null;
        candGrewAt = 0;
    }

    /** To the open trip, or held for the next one when the car is parked between trips. */
    private void emitStop(TripStop stop) {
        if (isOpen()) {
            listener.onStop(st.startMs, stop);
        } else {
            boolean merged = false;
            for (TripStop p : pendingStops) {
                if (stop.kind.equals(p.kind)) {
                    if (stop.after > p.after) {
                        p.after = stop.after;
                        p.amount = amountOf(TripStop.REFUEL.equals(stop.kind), p.before, stop.after);
                    }
                    merged = true;
                    break;
                }
            }
            if (!merged) pendingStops.add(stop);
        }
    }

    /** Called by the recorder about once a second. */
    void tick(long t) {
        advance(t);
        settleStops(t);
        if (!isOpen()) return;
        if (settingAt != null && t - settingMovedAt >= SETTING_SETTLE_MS) flushSetting();
        transition(Event.TICK, t, null);
        if (state != State.DRIVING) return;
        boolean moving = !Double.isNaN(kmh) && kmh >= MOVING_KMH;
        trackStanding(t, moving);
        long interval = moving ? POINT_MOVING_MS : POINT_STOPPED_MS;
        if (st.lastPointT == 0 || t - st.lastPointT >= interval) {
            st.lastPointT = t;
            boolean fresh = freshFix(t, FIX_FRESH_MS);
            double kw = !Double.isNaN(volt) && !Double.isNaN(amp) ? volt * amp / 1000.0 : Double.NaN;
            listener.onPoint(st.startMs, new TripPoint(t,
                    fresh ? lat : Double.NaN, fresh ? lon : Double.NaN, fresh ? alt : Double.NaN,
                    kmh, kw, fuelMode, fuelRate, ice == null ? -1 : (ice ? 1 : 0), liveKm()));
        }
    }

    /**
     * The head unit slept with this trip open: the recorder's monotonic clock
     * says its ticks stopped for longer than a stop may last, and READY=0 never
     * reached it. Nobody drives with the head unit asleep, so the trip ends
     * where its data stopped, and READY must be heard again before the next
     * one opens. Owner report 2026-09-14: parked at home, the trip never
     * concluded. Not inferred from a wall-clock gap: a forward NTP/GNSS
     * correction while driving must keep the trip (clockJumpsAreNotIntegrated).
     */
    void closeInterrupted(long t) {
        transition(Event.SLEEP, t, null);
    }

    /**
     * Android Auto is guiding and the car has not reached the destination (owner,
     * 2026-09-14): a stop, however long, does not end the trip until guidance
     * ends -- arrived or cancelled -- and then the READY-off rules apply as usual.
     * Within 2 x ARRIVAL_M counts as reached. Guidance silent for
     * GUIDANCE_HOLD_MAX_MS is a lost session and holds nothing.
     */
    private boolean guidingNow(long t) {
        return isOpen() && st.guided && st.guideEndT == 0
                && !(st.lastRemainingM <= 2 * ARRIVAL_M)
                && t - st.lastNavT < GUIDANCE_HOLD_MAX_MS;
    }

    /**
     * The driver's FINALIZAR VIAGEM. Closes the open trip now (at READY-off if
     * the car is already off; a READY cycle too short to be a trip is discarded
     * as usual). If the car is still READY the next trip starts at this moment,
     * so driving on is recorded from here.
     */
    void finishNow(long t) {
        advance(t);
        transition(Event.FINISH, t, null);
    }

    /** The open trip as of {@code t}, or null. */
    TripSummary live(long t) {
        advance(t);
        return isOpen() ? new TripSummary(st, t, liveKm()) : null;
    }

    String checkpoint() {
        assert isOpen() == st.open;
        return st.encode();
    }

    /**
     * Resume after a restart. A trip whose READY-off (or last sample, if READY
     * never went off -- the power was simply cut) is older than the merge gap is
     * closed at that moment rather than left open forever.
     */
    void restore(TripState saved, long now) {
        if (saved == null || !saved.open) return;
        transition(Event.RESTORE, now, saved);
    }

    private boolean stopExpired(long t) {
        return t - st.readyOffAt >= MERGE_GAP_MS && !guidingNow(t);
    }

    private void transition(Event event, long t, TripState saved) {
        assert isOpen() == st.open : "checkpoint disagrees with trip";
        assert (event == Event.RESTORE) == (saved != null);
        State before = state;
        long offAt = st.readyOffAt;
        switch (event) {
            case READY_ON: {
                long resumed = resumedAt;
                TripState previous = st;
                boolean resume = isOpen() && (offAt <= 0 || !stopExpired(t));
                if (resume) {
                    st.readyOffAt = 0;
                    state = State.DRIVING;
                } else {
                    if (isOpen()) close(offAt);
                    open(t);
                }
                if (before != State.DRIVING) resumedAt = t;
                assert state == State.DRIVING && (st == previous) == resume;
                assert before != State.DRIVING || resume && resumedAt == resumed : "replayed READY";
                break;
            }
            case READY_OFF: {
                long parked = parkedAt;
                state = isOpen() ? State.PARKED : State.OFF;
                if (isOpen() && offAt == 0) st.readyOffAt = t;
                // Sampling the gauges again here could hide a refill.
                if (!before.off()) park(t);
                assert !before.off() || parkedAt == parked && (offAt == 0 || st.readyOffAt == offAt);
                break;
            }
            case TICK:
                if (state != State.DRIVING && offAt > 0 && stopExpired(t)) close(offAt);
                break;
            case SLEEP:
                if (!isOpen()) break;
                state = State.INTERRUPTED;
                if (!guidingNow(t)) close(offAt > 0 ? offAt : st.lastT);
                else if (offAt == 0) st.readyOffAt = st.lastT;
                break;
            case RESTORE:
                assert !isOpen() : "restore would replace an active trip";
                st = saved;
                state = State.INTERRUPTED;
                settingAt = null;
                if (st.readyOffAt == 0) st.readyOffAt = st.lastT;
                if (stopExpired(t)) close(st.readyOffAt);
                break;
            case FINISH:
                if (!isOpen()) break;
                close(offAt > 0 ? offAt : t);
                if (before == State.DRIVING) open(t);
                break;
        }
        assert isOpen() == st.open;
        assert state != State.DRIVING || st.readyOffAt == 0;
    }

    /** A fix from after {@code t} (the clock went back) is as useless as an old one. */
    private boolean freshFix(long t, long limit) {
        return fixT > 0 && t >= fixT && t - fixT <= limit;
    }

    private void open(long t) {
        assert !isOpen();
        state = State.DRIVING;
        st = new TripState();
        roadClassifier.reset();
        st.open = true;
        st.startMs = t;
        st.lastT = t;
        if (!Double.isNaN(odo)) {
            st.odoStart = odo;
            st.odoLast = odo;
            st.lastOdoT = t;
            st.odoFromOpen = true;
        }
        st.fuelPctStart = fuelPct;
        st.fuelPctEnd = fuelPct;
        st.socStart = soc;
        st.socEnd = soc;
        st.rawFirst.putAll(latestRaw);
        st.rawLast.putAll(latestRaw);
        if (freshFix(t, 30_000L)) {
            st.startLat = lat;
            st.startLon = lon;
            st.endLat = lat;
            st.endLon = lon;
        }
        st.vPrev = kmh;
        st.lastSpeedT = Double.isNaN(kmh) ? 0 : t;
        st.wasMoving = !Double.isNaN(kmh) && kmh > STOP_ARMED_ABOVE_KMH;
        listener.onTripOpened(t);
        // The settings the trip starts with: written once the replay at READY has settled.
        settingAt = snapshotSetting(t, 0, 0, 0, 0, 0, 0, 0);
        settingMovedAt = t;
        // Stops noticed while no trip was open (parked between trips) belong to this one.
        for (TripStop stop : pendingStops) {
            listener.onStop(t, stop);
            if (TripStop.CHARGE.equals(stop.kind)) parkedSoc = Double.NaN;
            if (TripStop.REFUEL.equals(stop.kind)) parkedFuelPct = Double.NaN;
        }
        pendingStops.clear();
    }

    private void close(long endT) {
        assert isOpen();
        // A level read while parked at the end of this trip belongs to this trip.
        flushCandidates();
        flushSetting();
        if (st.guided && st.guideEndT == 0) {
            // Still guiding when the car was switched off: at the door counts as arrived.
            st.arrived = !Double.isNaN(st.lastRemainingM) && st.lastRemainingM <= 2 * ARRIVAL_M;
            st.guideEndT = endT;
            st.guideEndKm = finalKm();
        }
        state = state.off() ? State.OFF : State.IDLE;
        st.open = false;
        TripSummary summary = new TripSummary(st, endT, finalKm());
        long startMs = st.startMs;
        st = new TripState();
        if (summary.km < MIN_TRIP_KM && summary.driveMs < MIN_TRIP_DRIVE_MS) {
            assert !(summary.km >= MIN_TRIP_KM || summary.driveMs >= MIN_TRIP_DRIVE_MS);
            listener.onTripDiscarded(startMs);
        } else {
            listener.onTripClosed(summary);
        }
    }

    private void advance(long t) {
        if (!isOpen()) return;
        long dt = t - st.lastT;
        if (dt <= 0) {
            if (dt < 0) st.lastT = t;  // the clock went back: rebase, integrate nothing
            return;
        }
        st.lastT = t;
        if (dt > MAX_STEP_MS) return;
        if (state != State.DRIVING) return;
        double hours = dt / 3_600_000.0;
        double km = 0;
        double fuel = 0;
        boolean moving = false;
        if (!Double.isNaN(kmh)) {
            km = kmh * hours;
            st.distInt += km;
            moving = kmh >= MOVING_KMH;
            if (moving) st.driveMs += dt; else st.idleMs += dt;
            if (moving && Boolean.FALSE.equals(ice)) {
                st.evKm += km;
                st.evMs += dt;
            } else if (moving && Boolean.TRUE.equals(ice)) {
                st.iceKm += km;
            }
            if (fuelMode == TripSignals.FUEL_RUNNING && fuelRate > 0) fuel += fuelRate / 100.0 * km;
        }
        if (fuelMode == TripSignals.FUEL_IDLE && fuelRate > 0) fuel += fuelRate * hours;
        st.fuelL += fuel;
        double kwh = !Double.isNaN(volt) && !Double.isNaN(amp) ? volt * amp / 1000.0 * hours : 0;
        if (kwh >= 0) st.kwhOut += kwh; else st.kwhIn -= kwh;
        if (Double.isNaN(kmh)) return;
        boolean onRoad = roadClassifier.advance(kmh, dt);
        st.roadNow = !moving ? "" : onRoad ? "road" : "city";
        if (!moving) return;
        addTo(onRoad ? st.road : st.city, km, dt, fuel, kwh);
        addTo(st.speedBins[TripBucket.binOf(kmh)], km, dt, fuel, kwh);
    }

    private void addTo(TripBucket b, double km, long dt, double fuel, double kwh) {
        b.km += km;
        b.ms += dt;
        b.fuelL += fuel;
        if (kwh >= 0) b.kwhOut += kwh; else b.kwhIn -= kwh;
        if (Boolean.FALSE.equals(ice)) b.evKm += km;
        else if (Boolean.TRUE.equals(ice)) b.iceKm += km;
    }

    private void onSpeed(double v, long t) {
        if (state == State.DRIVING) {
            if (v > st.maxKmh) st.maxKmh = v;
            if (v > STOP_ARMED_ABOVE_KMH) {
                st.wasMoving = true;
            } else if (v < STOP_BELOW_KMH && st.wasMoving) {
                st.stops++;
                st.wasMoving = false;
            }
            countHarsh(v, t);
        }
        kmh = v;
    }

    private void countHarsh(double v, long t) {
        if (st.lastSpeedT > 0) {
            long dt = t - st.lastSpeedT;
            if (dt < ACCEL_MIN_DT_MS) return;  // keep the older sample as the reference
            if (dt <= ACCEL_MAX_DT_MS && !Double.isNaN(st.vPrev)) {
                double a = (v - st.vPrev) / 3.6 / (dt / 1000.0);
                if (a >= HARSH_ACCEL_MS2) {
                    if (!st.inAccel) st.harshAccel++;
                    st.inAccel = true;
                } else if (a < HARSH_ACCEL_MS2 / 2) {
                    st.inAccel = false;
                }
                if (a <= HARSH_BRAKE_MS2) {
                    if (!st.inBrake) st.harshBrake++;
                    st.inBrake = true;
                } else if (a > HARSH_BRAKE_MS2 / 2) {
                    st.inBrake = false;
                }
            }
        }
        st.vPrev = v;
        st.lastSpeedT = t;
    }

    /**
     * Distance of record is the SUM of plausible odometer increases, not
     * last-minus-first. Measured on the emulator 2026-09-13: a trip resumed
     * inside the merge gap received an odometer 1000 km above its start value
     * and reported 1001 km. A car's odometer does not jump, but a replayed or
     * corrupt value would destroy a trip the same way, so any change larger than
     * the car could have driven since the previous reading, or while READY is
     * known off, re-bases instead of counting.
     *
     * <p>A LOWER reading re-bases too, rather than being ignored. The first
     * version dropped any value below the last one ("the odometer never runs
     * backwards"), and on the emulator a single spike to 9999.0 then latched out
     * every real reading that followed. Re-basing costs at most one tick.
     */
    private void onOdometer(double v, long t) {
        odo = v;
        if (!isOpen()) return;
        if (Double.isNaN(st.odoLast)) {
            st.odoStart = v;
            st.odoLast = v;
            st.lastOdoT = t;
            st.odoFromOpen = st.distInt < 0.05;
            st.distIntAtOdo = st.distInt;
            return;
        }
        if (v == st.odoLast) return;
        double delta = v - st.odoLast;
        long dt = st.lastOdoT > 0 ? Math.max(0, t - st.lastOdoT) : 0;
        double plausible = ODOMETER_SLACK_KM + ODOMETER_MAX_KMH * dt / 3_600_000.0;
        if (delta > 0 && delta <= plausible && !state.off()) {
            st.odoKm += delta;
        } else {
            st.odoJumps++;
        }
        st.odoLast = v;
        st.lastOdoT = t;
        st.distIntAtOdo = st.distInt;
    }

    private void onSetting(String key, int v, long t) {
        int before = TripSetting.KEY_DRIVE_MODE.equals(key) ? driveMode
                : TripSetting.KEY_POWER_MODE.equals(key) ? powerMode
                : TripSetting.KEY_RESERVE.equals(key) ? reserve : socTarget;
        if (before == v) return;  // Impulse replays unchanged values
        switch (key) {
            case TripSetting.KEY_DRIVE_MODE: driveMode = v; break;
            case TripSetting.KEY_POWER_MODE: powerMode = v; break;
            case TripSetting.KEY_RESERVE: reserve = v; break;
            default: socTarget = v; break;
        }
        if (!isOpen()) return;
        // The burst's first moment owns the totals; later moves only update the values.
        if (settingAt == null) {
            settingAt = snapshotSetting(t, liveKm(), st.kwhOut, st.kwhIn, st.fuelL, st.evKm, st.driveMs, st.idleMs);
        }
        settingMovedAt = t;
    }

    private TripSetting snapshotSetting(long t, double km, double kwhOut, double kwhIn, double fuelL,
                                        double evKm, long driveMs, long idleMs) {
        return new TripSetting(t, driveMode, powerMode, reserve, socTarget, km, kwhOut, kwhIn, fuelL, evKm, driveMs, idleMs);
    }

    /**
     * Writes the pending change with the values in force now, unless they are
     * what this trip already has (a burst that ended where it began, or a replay
     * after a restart).
     */
    private void flushSetting() {
        TripSetting at = settingAt;
        settingAt = null;
        if (at == null || !isOpen()) return;
        String sig = TripSetting.signature(driveMode, powerMode, reserve, socTarget);
        if (sig.equals(st.settingsSig)) return;
        st.settingsSig = sig;
        listener.onSetting(st.startMs, new TripSetting(at.t, driveMode, powerMode, reserve, socTarget,
                at.km, at.kwhOut, at.kwhIn, at.fuelL, at.evKm, at.driveMs, at.idleMs));
    }

    private double odoDelta() {
        return Double.isNaN(st.odoLast) ? Double.NaN : st.odoKm;
    }

    /** Odometer ticks, interpolated by the speed integral since the last tick. */
    private double liveKm() {
        double delta = odoDelta();
        if (Double.isNaN(delta)) return st.distInt;
        double extra = Math.max(0, Math.min(ODOMETER_TICK_KM, st.distInt - st.distIntAtOdo));
        double km = delta + extra;
        return st.odoFromOpen ? km : Math.max(km, st.distInt);
    }

    private double finalKm() {
        double delta = odoDelta();
        if (Double.isNaN(delta)) return st.distInt;
        // Odometer known from the start and it moved: it is the distance of record.
        if (st.odoFromOpen && delta >= ODOMETER_TICK_KM) return delta;
        return Math.max(delta, st.distInt);
    }
}
