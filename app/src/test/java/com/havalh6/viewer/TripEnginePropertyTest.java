package com.havalh6.viewer;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static com.havalh6.viewer.TripEngine.*;
import static org.junit.Assert.*;

/** Event times in this fixture are offsets from a nonzero wall clock. */
public class TripEnginePropertyTest {
    private static final long START = 100_000_000;
    private static final double EPS = 1e-9;

    private static class Drive implements TripEngine.Listener {
        final TripEngine engine = new TripEngine(this);
        final List<TripPoint> points = new ArrayList<>();
        final List<TripStop> stops = new ArrayList<>();
        final List<TripSetting> settings = new ArrayList<>();
        final List<TripSummary> closed = new ArrayList<>();
        int discarded, opened;

        public void onTripOpened(long at) { opened++; }
        public void onPoint(long at, TripPoint point) { points.add(point); }
        public void onTripClosed(TripSummary summary) { closed.add(summary); }
        public void onTripDiscarded(long at) { discarded++; }
        public void onStop(long at, TripStop stop) { stops.add(stop); }
        public void onSetting(long at, TripSetting setting) { settings.add(setting); }

        void signal(String key, Object value, long elapsed) {
            engine.onSignal(key, String.valueOf(value), START + elapsed);
        }
        void go(double speed) {
            signal(KEY_SPEED, speed, 0);
            signal(KEY_READY, 1, 0);
        }
        void tick(long elapsed) { engine.tick(START + elapsed); }
        TripState saved() { return TripState.decode(engine.checkpoint()); }
    }

    @Test public void missingSpeedInAPairPreservesTheLastReadingUntilTheNextValidOne() {
        Drive drive = new Drive();
        drive.go(36);
        drive.signal(KEY_SPEED, "{7,}", 1000);
        drive.signal(KEY_SPEED, "{,}", 2000);
        drive.signal(KEY_SPEED, "{1,72}", 3000);
        drive.tick(4000);
        assertEquals(0.05, drive.engine.live(START + 4000).km, EPS);
    }

    @Test public void integralsTrackElapsedTimeAcrossReplaysGapsAndClockReversals() {
        Random r = new Random(0x7234234);
        long[] steps = {-1100, 0, 1, 399, 400, 1000, 3000, 9999, 10000, 10001};
        Drive d = new Drive();
        long t = 0, moving = 0, idle = 0;
        double distance = 0, electric = 0, combustion = 0, fuel = 0, out = 0, in = 0;
        d.go(0);
        for (int i = 0; i < 200; i++) {
            int speed = i % 4 == 0 ? 0 : i % 4 == 1 ? 1 : r.nextInt(150);
            boolean ice = r.nextBoolean(), runningRate = r.nextBoolean();
            int amps = r.nextBoolean() ? 50 : -25;
            d.signal(KEY_SPEED, speed, t);
            d.signal(KEY_FLOW, ice ? "v1|x|1|0|0" : "v1|x|0|0|0", t);
            d.signal(KEY_VOLTAGE, 400, t);
            d.signal(KEY_CURRENT, amps, t);
            d.signal(KEY_FUEL_INST, runningRate ? "{1,6}" : "{4,2}", t);
            long dt = steps[i % steps.length];
            t += dt;
            d.tick(t);
            if (dt > 0 && dt <= 10000) {
                double hours = dt / 3600000.0;
                double km = speed * hours;
                distance += km;
                if (speed == 0) idle += dt;
                else moving += dt;
                if (ice) combustion += km;
                else electric += km;
                fuel += runningRate ? .06 * km : 2 * hours;
                if (amps > 0) out += 20 * hours;
                else in += 10 * hours;
            }
            TripState s = d.saved();
            assertEquals(START + t, s.lastT);
            assertEquals(moving, s.driveMs);
            assertEquals(idle, s.idleMs);
            assertEquals(distance, s.distInt, EPS);
            assertEquals(electric, s.evKm, EPS);
            assertEquals(combustion, s.iceKm, EPS);
            assertEquals(fuel, s.fuelL, EPS);
            assertEquals(out, s.kwhOut, EPS);
            assertEquals(in, s.kwhIn, EPS);
        }
    }

    @Test public void liveDistanceInterpolatesAtMostOneTickAndOnlyNewOdometerReadingsRebaseIt() {
        // Upstream issue 9. Verify sub-kilometre updates with a coarse synthetic bus.
        for (int speed : new int[]{18, 36, 72, 108}) {
            Drive d = new Drive();
            d.signal(KEY_ODOMETER, 1000, 0);
            d.go(speed);
            for (int seconds = 1; seconds <= 12; seconds++) {
                d.signal(KEY_ODOMETER, 1000, seconds * 1000);
                double interpolated = Math.min(.1, speed * seconds / 3600.0);
                assertEquals(interpolated, d.engine.live(START + 1000 * seconds).km, EPS);
            }
            d.signal(KEY_ODOMETER, 1000.2, 12000);
            assertEquals(.2, d.engine.live(START + 12000).km, EPS);
            d.signal(KEY_ODOMETER, 1100, 12001);
            assertEquals(1, d.saved().odoJumps);
            assertEquals(.2, d.saved().odoKm, EPS);
        }
        for (long delay : new long[]{4999, 5000, 5001}) {
            Drive d = new Drive();
            d.go(36);
            d.signal(KEY_ODOMETER, 123, delay);
            assertEquals(delay < 5000, d.saved().odoFromOpen);
        }
    }

    @Test public void aTripIsDiscardedOnlyBelowBothMinimumsAndMayEndExactlyOnce() {
        for (long driveMs : new long[]{0, 59999, 60000, 60001}) {
            for (double distance : new double[]{0, .1999, .2, .2001}) {
                Drive d = new Drive();
                TripState checkpoint = new TripState();
                checkpoint.open = true;
                checkpoint.startMs = START;
                checkpoint.lastT = START + driveMs;
                checkpoint.driveMs = driveMs;
                checkpoint.distInt = distance;
                d.engine.restore(checkpoint, START + driveMs);
                d.engine.finishNow(START + driveMs);
                d.engine.finishNow(START + driveMs + 1);
                assertEquals(1, d.closed.size() + d.discarded);
                assertEquals(distance < .2 && driveMs < 60000 ? 1 : 0, d.discarded);
            }
        }
    }

    @Test public void restoreCannotReplaceAnActiveOrParkedTrip() {
        for (boolean parked : new boolean[]{false, true}) {
            Drive d = new Drive();
            d.go(10);
            if (parked) d.signal(KEY_READY, 0, 1);
            TripState stale = d.saved();
            stale.startMs--;
            assertThrows(AssertionError.class, () -> d.engine.restore(stale, START + 2));
            assertEquals(START, d.saved().startMs);
        }
    }

    @Test public void readyReplaysNeverExtendTheParkedMergeWindow() {
        for (long gap : new long[]{1, 599999, 600000, 600001}) {
            Drive d = new Drive();
            d.go(54);
            d.signal(KEY_READY, 0, 1000);
            d.signal(KEY_READY, 0, 1001);
            d.tick(1000 + gap);
            assertEquals(gap < 600000, d.engine.isOpen());
            d.signal(KEY_READY, 1, 1000 + gap);
            assertEquals(gap >= 600000 ? 2 : 1, d.opened);
            assertEquals(gap >= 600000 ? 1 : 0, d.discarded);
        }
    }

    @Test public void pointsRespectSpeedCadenceFixExpiryAndKnownPower() {
        for (double speed : new double[]{0, .99, 1, 1.01, 60}) {
            Drive d = new Drive();
            d.go(speed);
            d.signal(KEY_ICE, 0, 0);
            d.signal(KEY_VOLTAGE, 400, 0);
            d.signal(KEY_CURRENT, -50, 0);
            d.engine.onLocation(0, 0, 12, 50, START);
            long interval = speed >= 1 ? 1000 : 10000;
            for (int i = 0; i < 7; i++) {
                d.tick(i * interval);
                d.tick((i + 1) * interval - 1);
                assertEquals(i + 1, d.points.size());
                TripPoint p = d.points.get(i);
                assertEquals(i * interval <= 5000, p.hasFix());
                assertEquals(i * interval <= 5000 ? 12 : Double.NaN, p.alt, 0);
                assertEquals(-20, p.kw, 0);
                assertEquals(0, p.ice);
                assertEquals(speed * i * interval / 3600000, p.km, EPS);
            }
        }
    }

    @Test public void climbHysteresisAndFixAccuracyAreIndependent() {
        for (double accuracy : new double[]{25, 25.1, 50, 50.1}) {
            Drive d = new Drive();
            d.go(36);
            long t = START;
            for (double altitude : new double[]{100, 103, 97, 104, 99, 104}) {
                d.engine.onLocation(0, 0, altitude, accuracy, t += 1000);
            }
            TripState s = d.saved();
            assertEquals(accuracy <= 25 ? 9 : 0, s.climbM, 0);
            assertEquals(accuracy <= 50, Double.isFinite(s.endLat));
            assertEquals(.06, s.distInt, EPS);
        }
    }

    @Test public void navigationKeepsTheOriginalPlanAndClosesOnlyAtTheDestinationThreshold() {
        for (boolean turn : new boolean[]{true, false}) {
            for (int metres : new int[]{149, 150, 151, 299, 300, 301}) {
                Drive d = new Drive();
                d.go(36);
                d.engine.onNavigation(true, 0, 0, false, START);
                assertFalse(d.saved().guided);
                d.engine.onNavigation(true, 2100, 50.6, false, START + 1000);
                d.engine.onNavigation(true, metres, 7, turn, START + 2000);
                TripState s = d.saved();
                assertEquals(2.1, s.plannedKm, EPS);
                assertEquals(51, s.plannedS);
                assertEquals(.01, s.guideStartKm, EPS);
                assertEquals(.02, s.distInt, EPS);
                assertEquals(metres <= (turn ? 300 : 150), s.arrived);
                d.engine.onNavigation(false, 0, 0, false, START + 3000);
                assertEquals(metres <= 300, d.saved().arrived);
            }
        }
    }

    @Test public void repeatedGaugeUpdatesProduceOneStopPerKindAtThePeak() {
        for (boolean fuel : new boolean[]{false, true}) {
            int threshold = fuel ? 4 : 8;
            String key = fuel ? KEY_FUEL_PCT : KEY_SOC;
            for (int gain : new int[]{threshold - 1, threshold, threshold + 1, 30}) {
                Drive d = new Drive();
                d.go(0);
                d.signal(key, 30, 0);
                d.signal(KEY_READY, 0, 1000);
                for (int i = 0; i <= gain; i++) d.signal(key, 30 + i, 2000 + i);
                d.signal(key, 30 + gain, 2500);
                d.signal(key, 29 + gain, 3000);
                d.signal(KEY_READY, 1, 4000);
                d.tick(184000);
                assertTrue(d.stops.isEmpty());
                d.tick(184001);
                assertEquals(gain >= threshold ? 1 : 0, d.stops.size());
                if (gain < threshold) continue;
                TripStop stop = d.stops.get(0);
                assertEquals(fuel ? TripStop.REFUEL : TripStop.CHARGE, stop.kind);
                assertEquals(START + 1000, stop.t);
                assertEquals(gain * (fuel ? .55 : 1), stop.amount, EPS);
                assertEquals(30 + gain, stop.after, 0);
            }
        }
    }

    @Test public void standingFillArmsAfterOneMinuteAndSettlesAfterFortyFiveSeconds() {
        for (int gain : new int[]{9, 10, 11}) {
            Drive d = new Drive();
            d.go(0);
            d.signal(KEY_FUEL_PCT, 15, 0);
            d.tick(0);
            d.tick(59999);
            d.tick(60000);
            d.signal(KEY_FUEL_PCT, 15 + gain, 61000);
            d.tick(105999);
            assertTrue(d.stops.isEmpty());
            d.tick(106000);
            d.signal(KEY_FUEL_PCT, 15 + gain, 106100);
            d.tick(151100);
            assertEquals(gain >= 10 ? 1 : 0, d.stops.size());
        }
    }

    @Test public void initialReadingsSurviveReplaysAndUnknownValuesCannotInventMeasurements() {
        Drive d = new Drive();
        d.signal(KEY_FUEL_PCT, 30, -1);
        d.signal(KEY_ODOMETER, 100, -1);
        d.go(36);
        TripState s = d.saved();
        assertEquals("30", s.rawFirst.get(KEY_FUEL_PCT));
        assertEquals("100", s.rawLast.get(KEY_ODOMETER));
        d.engine.onSignal(null, "ignored", START + 5);
        d.engine.onSignal(KEY_SPEED, null, START + 5);
        assertEquals(START, d.saved().lastT);
        for (int i = 1; i <= 3; i++) {
            d.signal(KEY_FUEL_PCT, 30 - i, i);
            d.signal(KEY_SOC, 60 - i, i);
        }
        s = d.saved();
        assertEquals(30, s.fuelPctStart, 0);
        assertEquals(27, s.fuelPctEnd, 0);
        assertEquals(59, s.socStart, 0);
        assertEquals(57, s.socEnd, 0);
        assertEquals("30", s.rawFirst.get(KEY_FUEL_PCT));
        assertEquals("27", s.rawLast.get(KEY_FUEL_PCT));
        for (String key : new String[]{KEY_FLOW, KEY_ICE, KEY_FUEL_INST}) d.signal(key, "", 4);
        d.tick(1000);
        assertEquals(-1, d.points.get(0).ice);
        assertTrue(Double.isNaN(d.points.get(0).fuelRate));
        assertTrue(Double.isNaN(d.points.get(0).kw));
        assertEquals(.01, d.saved().distInt, EPS);
        assertEquals(0, d.saved().evKm, 0);
        assertEquals(0, d.saved().iceKm, 0);
    }

    @Test public void stalePositionsCannotBecomeANewTripsOrigin() {
        for (int age : new int[]{-60000, -1, 4999, 5000, 5001, 29999, 30000, 30001}) {
            Drive d = new Drive();
            d.engine.onLocation(0, 0, 100, 5, START - age);
            d.go(18);
            d.tick(0);
            assertEquals(age >= 0 && age <= 5000, d.points.get(0).hasFix());
            assertEquals(age >= 0 && age <= 30000, Double.isFinite(d.saved().startLat));
            d.engine.onLocation(1, 1, 105, 5, START + 1);
            d.engine.onLocation(2, Double.NaN, 0, 5, START + 2);
            d.engine.onLocation(Double.NaN, 3, 0, 5, START + 3);
            assertEquals(age >= 0 && age <= 30000 ? 0 : 1, d.saved().startLat, 0);
            assertEquals(1, d.saved().endLon, 0);
            assertEquals(1, d.saved().endLat, 0);
        }
    }

    @Test public void deliveryLatencyDoesNotRewindMotionOrRefreshAnOldPosition() {
        Random random = new Random(0x91a7);
        Drive d = new Drive();
        d.go(36);
        long captured = -1;
        int source = 0;
        long[] ages = {-1, 0, 1, 999_000_000L, 4_000_000_000L, 5_000_000_000L, 5_000_000_001L};
        for (int i = 1; i <= 1000; i++) {
            long t = START + i * 1000L;
            if (random.nextBoolean()) {
                long age = ages[random.nextInt(ages.length)];
                d.engine.onLocation(i % 80, 1, 0, 1, t, age);
                if (age >= 0 && age <= 5_000_000_000L) {
                    captured = t * 1_000_000L - age;
                    source = i % 80;
                }
            }
            d.engine.tick(t);
            assertEquals(i, d.points.size());
            TripPoint p = d.points.get(i - 1);
            assertEquals(t * 1_000_000L - captured <= 5_000_000_000L, p.hasFix());
            if (p.hasFix()) assertEquals(source, p.lat, 0);
            assertEquals(i * 0.01, d.saved().distInt, EPS);
        }
    }

    @Test public void parkingAndGuidancePreserveTheFirstEdgeAcrossReplays() {
        Random random = new Random(0x623008);
        Drive d = new Drive();
        long now = START, parked = 0, nav = 0;
        int opened = 1, ended = 0;
        boolean open = true, far = false, cancelled = false;
        d.go(0);
        long[] gaps = {1, 599999, 600000, 3599999, 3600000};
        for (int step = 0; step < 3000; step++) {
            int event = random.nextInt(10);
            if (event >= 5) now += gaps[event - 5];
            boolean hold = far && !cancelled && now - nav < 3600000;
            if ((event == 0 || event >= 5) && parked > 0 && now - parked >= 600000 && !hold) {
                open = false;
                ended++;
                parked = nav = 0;
                far = cancelled = false;
            }
            if (event == 0) {
                d.engine.onSignal(KEY_READY, "1", now);
                if (!open) opened++;
                open = true;
                parked = 0;
            } else if (event == 1) {
                d.engine.onSignal(KEY_READY, "0", now);
                if (open && parked == 0) parked = now;
            } else if (event < 5) {
                d.engine.onNavigation(event != 4, event == 2 ? 301 : 300, 20, false, now);
                if (open && !cancelled) {
                    if (event == 4) cancelled = nav != 0;
                    else { nav = now; far = event == 2; }
                }
            } else d.engine.tick(now);
            assertEquals("step " + step, open, d.engine.isOpen());
            assertEquals(parked, d.saved().readyOffAt);
            assertEquals(opened, d.opened);
            assertEquals(ended, d.discarded);
            assertTrue(d.closed.isEmpty());
        }
    }

    @Test public void eachManualFinishCountsOnceAtTheTimeOrDistanceLimit() {
        Random random = new Random(0x7197);
        Drive d = new Drive();
        d.go(0);
        long t = START, driving = 0, distance = 0;
        int kept = 0, discarded = 0;
        for (int step = 0; step < 1500; step++) {
            int event = random.nextInt(6);
            if (event == 0) {
                d.engine.finishNow(t);
                if (driving >= 60000 || distance >= 720000) kept++;
                else discarded++;
                distance = driving = 0;
            } else {
                int speed = event == 1 ? 0 : event < 4 ? 72 : 1;
                long ms = event == 2 ? 9999 : event == 4 ? 59000 : event == 5 ? 1000 : 10000;
                d.engine.onSignal(KEY_SPEED, Integer.toString(speed), t);
                long until = t + ms;
                while (t < until) d.engine.tick(t = Math.min(t + 10000, until));
                distance += speed * ms;
                if (speed != 0) driving += ms;
            }
            assertEquals(kept, d.closed.size());
            assertEquals(discarded, d.discarded);
            assertEquals(1 + kept + discarded, d.opened);
            assertEquals(driving, d.saved().driveMs);
        }
    }

    @Test public void harshEventsAreCountedOncePerRunWithinTheSamplingWindow() {
        for (long dt : new long[]{399, 400, 1000, 3000, 3001}) {
            Drive d = new Drive();
            d.go(0);
            d.signal(KEY_SPEED, 40, dt);
            int expected = dt >= 400 && dt <= 3000 ? 1 : 0;
            assertEquals(expected, d.saved().harshAccel);
            if (expected == 0) continue;
            d.signal(KEY_SPEED, 80, 2 * dt);
            d.signal(KEY_SPEED, 40, 3 * dt);
            d.signal(KEY_SPEED, 0, 4 * dt);
            assertEquals(1, d.saved().harshAccel);
            assertEquals(1, d.saved().harshBrake);
            assertEquals(1, d.saved().stops);
            d.signal(KEY_SPEED, 40, 5 * dt);
            assertEquals(2, d.saved().harshAccel);
        }
        for (int peak : new int[]{5, 6}) {
            Drive d = new Drive();
            d.go(peak);
            d.signal(KEY_SPEED, 1, 1000);
            assertEquals(0, d.saved().stops);
            d.signal(KEY_SPEED, 0, 2000);
            assertEquals(peak == 6 ? 1 : 0, d.saved().stops);
        }
    }

    @Test public void readAndManualCloseIncludeMotionSinceTheLastCallback() {
        for (boolean withOdo : new boolean[]{true, false}) {
            Drive d = new Drive();
            if (withOdo) d.signal(KEY_ODOMETER, 0, 0);
            d.go(90);
            if (withOdo) d.signal(KEY_ODOMETER, .1, 4000);
            assertEquals(.15, d.engine.live(START + 6000).km, EPS);
            // A single odometer tick is below the 0.2 km retention threshold.
            // Keep both trips for a minute so their final distances are observable.
            for (int ms = 10000; ms <= 60000; ms += 10000) d.tick(ms);
            d.engine.finishNow(START + 63000);
            assertEquals(1, d.closed.size());
            assertEquals(1.575, d.closed.get(0).kmIntegrated, EPS);
            assertEquals(withOdo ? .1 : 1.575, d.closed.get(0).km, EPS);
            assertTrue(d.engine.isOpen());
            assertEquals(START + 63000, d.saved().startMs);
        }
    }

    @Test public void odometerChangesUseElapsedTimeAndRejectBackwardOrParkedMovement() {
        for (int dt : new int[]{0, 3600, 7200}) {
            for (double delta : new double[]{-.1, 0, .25, .4, .6, 1}) {
                Drive d = new Drive();
                d.signal(KEY_ODOMETER, 100, 0);
                d.go(36);
                d.signal(KEY_ODOMETER, 100 + delta, dt);
                boolean accepted = delta > 0 && delta <= .3 + 250.0 * dt / 3600000;
                TripState s = d.saved();
                assertEquals(accepted ? delta : 0, s.odoKm, EPS);
                assertEquals(accepted || delta == 0 ? 0 : 1, s.odoJumps);
                d.signal(KEY_READY, 0, dt + 100);
                d.signal(KEY_ODOMETER, 100.1 + delta, dt + 200);
                assertEquals(s.odoKm, d.saved().odoKm, 0);
            }
        }
    }

    @Test public void settingsSettleOnceAndIdenticalEchoesNeverPostponeTheWrite() {
        for (String key : TripSetting.KEYS) {
            Drive d = new Drive();
            d.signal(key, 1, -10);
            d.go(36);
            d.signal(key, 1, 4999);
            d.tick(5000);
            assertEquals(1, d.settings.size());
            d.signal(key, 2, 6000);
            d.signal(key, 2, 10999);
            d.tick(10999);
            assertEquals(1, d.settings.size());
            d.tick(11000);
            assertEquals(2, d.settings.size());
            TripSetting row = d.settings.get(1);
            assertEquals(START + 6000, row.t);
            assertEquals(.06, row.km, EPS);
            assertEquals(2, key.equals(TripSetting.KEY_DRIVE_MODE) ? row.driveMode
                    : key.equals(TripSetting.KEY_POWER_MODE) ? row.powerMode
                    : key.equals(TripSetting.KEY_RESERVE) ? row.reserve : row.socTarget);
        }
    }

    @Test public void restoringAndResumingAgreeAtTheMergeBoundary() {
        for (long gap : new long[]{599999, 600000, 600001}) {
            Drive before = new Drive();
            before.go(108);
            before.signal(KEY_READY, 0, 10000);
            Drive restored = new Drive();
            restored.engine.restore(before.saved(), START + 10000 + gap);
            assertEquals(gap < 600000, restored.engine.isOpen());
            before.signal(KEY_READY, 1, 10000 + gap);
            restored.signal(KEY_READY, 1, 10000 + gap);
            assertEquals(before.saved().startMs, restored.saved().startMs);
            assertEquals(gap >= 600000 ? 1 : 0, restored.closed.size());
        }
    }

    @Test public void initialParkedChargeIsNotRecountedAfterTheResumeWindow() {
        for (int age : new int[]{179999, 180000, 180001}) {
            Drive d = new Drive();
            d.engine.primeParked(40, 20, 0, 0, START - 1000);
            d.engine.primeParked(0, 0, 1, 1, START - 500);
            d.go(0);
            d.signal(KEY_SOC, 70, age);
            d.signal(KEY_FUEL_PCT, 60, age);
            d.tick(180002);
            assertEquals(age <= 180000 ? 2 : 0, d.stops.size());
            for (TripStop stop : d.stops) {
                assertEquals(START - 1000, stop.t);
                assertEquals(0, stop.lat, 0);
            }
            d.signal(KEY_FUEL_PCT, 60, 180003);
            d.signal(KEY_SOC, 70, 180004);
            d.signal(KEY_SPEED, 36, 180005);
            d.tick(180006);
            assertEquals(age <= 180000 ? 2 : 0, d.stops.size());
        }
    }

    @Test public void sensorTrafficWithoutReadyCannotRecordAPhantomTrip() {
        Drive d = new Drive();
        d.engine.onLocation(0, 0, 40, 5, START);
        d.engine.onNavigation(true, 5000, 900, false, START + 1);
        d.signal(KEY_ODOMETER, 5000, 2);
        d.signal(TripSetting.KEY_DRIVE_MODE, 1, 3);
        d.signal(KEY_SPEED, 36, 4);
        d.tick(10000);
        d.engine.closeInterrupted(START + 11000);
        d.engine.restore(null, START + 12000);
        d.engine.restore(new TripState(), START + 12000);
        TripState s = d.saved();
        assertTrue(d.closed.isEmpty() && d.points.isEmpty() && d.settings.isEmpty());
        assertEquals(0, d.discarded);
        assertFalse(s.open || s.guided);
        assertEquals(0, s.lastT);
        assertTrue(Double.isNaN(s.odoStart));
        assertTrue(Double.isNaN(s.startLat));
        d.signal(KEY_READY, 1, 13000);
        assertEquals(5000, d.saved().odoStart, 0);
        assertEquals(0, d.saved().startLat, 0);
    }

    @Test public void eachParkedStopMovesToTheFirstTripOnlyOnce() {
        Drive d = new Drive();
        d.engine.primeParked(30, 20, 0, 0, START - 10000);
        d.signal(KEY_SOC, 80, 0);
        d.signal(KEY_FUEL_PCT, 60, 1);
        d.signal(KEY_READY, 0, 2);
        assertTrue(d.stops.isEmpty());
        d.signal(KEY_READY, 1, 3000);
        assertEquals(2, d.stops.size());
        assertEquals(TripStop.REFUEL, d.stops.get(0).kind);
        assertEquals(TripStop.CHARGE, d.stops.get(1).kind);
        d.signal(KEY_SPEED, 108, 3000);
        d.engine.finishNow(START + 13000);
        assertEquals(2, d.opened);
        assertEquals(2, d.stops.size());
    }

    @Test public void anUnchangedGaugeEchoDoesNotPostponeSettlingOrStartAnotherFill() {
        for (String key : new String[]{KEY_FUEL_PCT, KEY_SOC}) {
            Drive d = new Drive();
            d.go(0);
            d.signal(key, 20, 0);
            d.tick(0);
            d.tick(60000);
            d.signal(key, 40, 61000);
            d.signal(key, 40, 100000);
            d.tick(106000);
            assertEquals(1, d.stops.size());
            d.signal(key, 45, 110000);
            d.tick(155000);
            assertEquals(1, d.stops.size());
            d.signal(key, 60, 160000);
            d.engine.finishNow(START + 161000);
            assertEquals(2, d.stops.size());
            assertEquals(40, d.stops.get(1).before, 0);
        }
    }

    @Test public void onlyAStillActiveRouteCanKeepAParkedTripOpenAcrossSleep() {
        for (int metres : new int[]{300, 301}) {
            for (int silence : new int[]{3599999, 3600000}) {
                Drive d = new Drive();
                d.go(108);
                d.engine.onNavigation(true, 1000, 60, false, START);
                d.engine.onNavigation(true, metres, 10, false, START + 10000);
                d.signal(KEY_READY, 0, 11000);
                d.tick(12000);
                d.engine.closeInterrupted(START + 10000 + silence);
                boolean held = metres > 300 && silence < 3600000;
                assertEquals(held, d.engine.isOpen());
                if (held) {
                    assertEquals(START + 11000, d.saved().readyOffAt);
                } else {
                    assertEquals(1, d.closed.size());
                    assertEquals(START + 11000, d.closed.get(0).endMs);
                    assertEquals(metres <= 300, d.closed.get(0).arrived);
                }
            }
        }
    }

    @Test public void completedGuidanceIgnoresLateUpdatesEvenIfAnotherTurnArrives() {
        Drive d = new Drive();
        d.go(36);
        d.engine.onNavigation(true, 1500, 0, false, START);
        d.engine.onNavigation(true, 150, 1, false, START + 1000);
        d.engine.onNavigation(true, 5000, 50, false, START + 2000);
        TripState s = d.saved();
        assertTrue(s.arrived);
        assertEquals(150, s.lastRemainingM, 0);
        assertEquals(START + 1000, s.guideEndT);
        assertEquals(0, s.plannedS);
    }

    @Test public void aLateFirstFuelReadingBecomesTheBaselineAndEveryPointReportsItsEngineMode() {
        Drive d = new Drive();
        d.go(18);
        d.signal(KEY_FUEL_PCT, 52, 10);
        d.signal(KEY_FUEL_PCT, 50, 20);
        assertEquals(52, d.saved().fuelPctStart, 0);
        assertEquals(50, d.saved().fuelPctEnd, 0);
        for (int i = 0; i < 8; i++) {
            d.signal(KEY_ICE, i % 2, 1000 * (i + 1));
            d.tick(1000 * (i + 1));
            assertEquals(i % 2, d.points.get(i).ice);
        }
        assertEquals(4000, d.saved().evMs);
    }

    @Test public void exactAccelerationThresholdsAndIrregularIntervalsUseSeconds() {
        for (long step : new long[]{500, 1000, 2000}) {
            for (double acceleration : new double[]{2.9, 3, 3.1, 3.4, 3.5, 3.6}) {
                double peak = acceleration * 3.6 * step / 1000;
                Drive d = new Drive();
                d.go(0);
                d.signal(KEY_SPEED, peak, step);
                d.signal(KEY_SPEED, 0, 2 * step);
                assertEquals(acceleration >= 3 ? 1 : 0, d.saved().harshAccel);
                assertEquals(acceleration >= 3.5 ? 1 : 0, d.saved().harshBrake);
            }
        }
    }

    @Test public void lateOdometerWithoutATickCannotEraseIntegratedDistance() {
        Drive d = new Drive();
        d.go(108);
        d.signal(KEY_ODOMETER, 100, 10000);
        d.engine.finishNow(START + 20000);
        assertEquals(1, d.closed.size());
        assertEquals(.6, d.closed.get(0).km, EPS);
    }

    @Test public void initialReadinessDoesNotCreateAZeroTimestampFixOrAHarshStop() {
        Drive d = new Drive();
        d.signal(KEY_READY, 1, 0);
        d.signal(KEY_SPEED, 6, 500);
        d.tick(500);
        assertTrue(Double.isNaN(d.saved().startLat));
        assertFalse(d.points.get(0).hasFix());
        assertEquals(0, d.saved().harshAccel);
        // The raw speed timestamp is transient. The next sample can use it
        // for acceleration, but a restarted recorder must learn it again.
        assertEquals(0, d.saved().lastSpeedT);
        d.signal(KEY_SPEED, 18, 1000);
        assertEquals(1, d.saved().harshAccel);
        d.signal(KEY_SPEED, 0, 1500);
        assertEquals(1, d.saved().stops);
        Drive slow = new Drive();
        slow.signal(KEY_READY, 1, 0);
        slow.signal(KEY_SPEED, 5, 500);
        slow.signal(KEY_SPEED, 0, 1000);
        assertEquals(0, slow.saved().stops);
    }

    @Test public void unfinishedNavigationSurvivesAnInterruptedStop() {
        Drive d = new Drive();
        d.go(36);
        d.engine.onNavigation(true, 5000, 600, false, START);
        d.engine.onNavigation(true, Double.NaN, 0, true, START + 10000);
        assertEquals(5000, d.saved().lastRemainingM, 0);
        d.engine.closeInterrupted(START + 12000);
        assertTrue(d.engine.isOpen());
        assertEquals(START + 10000, d.saved().readyOffAt);
        d.signal(KEY_READY, 1, 15000);
        assertEquals(START, d.saved().startMs);
    }

    @Test public void consecutiveParkedReadingsCannotRecreateASettledStop() {
        for (String key : new String[]{KEY_FUEL_PCT, KEY_SOC}) {
            Drive d = new Drive();
            d.signal(key, 10, 0);
            d.go(36);
            d.signal(KEY_READY, 0, 1000);
            d.signal(key, 60, 2000);
            d.signal(KEY_READY, 1, 3000);
            d.tick(4000);
            assertEquals(1, d.stops.size());
            d.signal(key, 60, 5000);
            d.tick(6000);
            assertEquals(1, d.stops.size());
        }
    }

    @Test public void pendingStopsExpireAfterTheirFirstDeliveryEvenWithALateGaugeReplay() {
        Drive d = new Drive();
        d.engine.primeParked(20, 30, 0, 0, START - 1000);
        d.signal(KEY_FUEL_PCT, 50, 0);
        d.signal(KEY_SOC, 70, 0);
        d.signal(KEY_READY, 0, 1);
        d.signal(KEY_READY, 1, 2);
        d.signal(KEY_FUEL_PCT, 60, 100);
        d.signal(KEY_SPEED, 36, 200);
        d.tick(300);
        assertEquals(2, d.stops.size());
    }

    @Test public void plausibleOdometerBoundaryIsInclusiveAndDuplicateOdometerTicksAreNoOps() {
        for (long elapsed : new long[]{0, 360, 3600, 7200}) {
            double boundary = 3 * .1 + 250 * elapsed / 3600000.0;
            for (double value : new double[]{boundary, Math.nextUp(boundary)}) {
                Drive d = new Drive();
                d.signal(KEY_ODOMETER, 0, 0);
                d.go(90);
                d.signal(KEY_ODOMETER, value, elapsed);
                d.signal(KEY_ODOMETER, value, elapsed + 20);
                assertEquals(START + elapsed, d.saved().lastOdoT);
                assertEquals(value == boundary ? value : 0, d.saved().odoKm, 0);
            }
        }
    }

    @Test public void exactlyHalfTheHarshThresholdKeepsAnEventLatched() {
        Drive accel = new Drive();
        accel.go(0);
        accel.signal(KEY_SPEED, 11, 1000);
        accel.signal(KEY_SPEED, 21.8, 3000); // +1.5 m/s²
        accel.signal(KEY_SPEED, 40, 4000);
        assertEquals(1, accel.saved().harshAccel);

        Drive brake = new Drive();
        brake.go(60);
        brake.signal(KEY_SPEED, 28, 1000);
        brake.signal(KEY_SPEED, 15.4, 3000); // -1.75 m/s²
        brake.signal(KEY_SPEED, 0, 4000);
        assertEquals(1, brake.saved().harshBrake);
    }

    @Test public void timestampZeroRepresentsNoFixAndNoPreviousSpeedSample() {
        Drive d = new Drive();
        d.engine.onSignal(KEY_SPEED, "0", 0);
        d.engine.onSignal(KEY_READY, "1", 0);
        d.engine.onSignal(KEY_SPEED, "45", 1000);
        d.engine.tick(1000);
        assertEquals(0, d.saved().harshAccel);
        assertEquals(1000, d.saved().idleMs);
        assertFalse(d.points.get(0).hasFix());
        assertTrue(Double.isNaN(d.points.get(0).alt));
    }

    @Test public void anUnknownSpeedMustNotPrimeTheFirstAccelerationInterval() {
        Drive d = new Drive();
        d.signal(KEY_READY, 1, 0);
        d.signal(KEY_SPEED, 10, 10);
        d.signal(KEY_SPEED, 35, 1010);
        assertEquals(1, d.saved().harshAccel);
        Drive withoutOdo = new Drive();
        withoutOdo.go(90);
        assertEquals(.25, withoutOdo.engine.live(START + 10000).km, EPS);
        assertTrue(Double.isNaN(withoutOdo.saved().odoLast));
    }

    @Test public void aReplayedReadySignalAloneNeverSplitsAnActiveTrip() {
        Drive d = new Drive();
        d.go(40);
        for (long t : new long[]{1, MERGE_GAP_MS, MERGE_GAP_MS + 1, 5 * MERGE_GAP_MS}) {
            d.signal(KEY_READY, 1, t);
            assertEquals(START, d.saved().startMs);
            assertEquals(1, d.opened);
        }
    }

    @Test public void aFixRequiresAPositiveTimestampEvenWhenItsCoordinatesAreValid() {
        for (int t : new int[]{0, 1}) {
            Drive d = new Drive();
            d.engine.onLocation(1, 2, 3, 1, t);
            d.engine.onSignal(KEY_READY, "1", 100);
            d.engine.tick(1000);
            assertEquals(t > 0, !Double.isNaN(d.saved().startLat));
            assertEquals(t > 0, d.points.get(0).hasFix());
        }
    }

    @Test public void noElapsedTimeCreditBeforeTheFirstDatedOdometerSample() {
        for (int t : new int[]{0, 1}) {
            Drive d = new Drive();
            d.engine.onSignal(KEY_ODOMETER, "12", t);
            d.engine.onSignal(KEY_READY, "1", t);
            d.engine.onSignal(KEY_ODOMETER, "13", 20000);
            assertEquals(t == 0 ? 0 : 1, d.saved().odoKm, 0);
            assertEquals(t == 0 ? 1 : 0, d.saved().odoJumps);
        }
    }

    @Test public void aRestartWithoutAParkingTimeUsesTheFirstHigherReading() {
        for (String key : new String[]{KEY_FUEL_PCT, KEY_SOC}) {
            Drive d = new Drive();
            d.engine.primeParked(20, 20, 0, 0, 0);
            d.signal(key, 60, 300);
            d.signal(KEY_READY, 1, 500);
            d.signal(KEY_SPEED, 40, 600);
            d.tick(700);
            assertEquals(1, d.stops.size());
            assertEquals(START + 300, d.stops.get(0).t);
        }
    }

    @Test public void onlyADatedRestartOpensTheParkedSettleWindow() {
        for (int t : new int[]{0, 1}) {
            for (String key : new String[]{KEY_FUEL_PCT, KEY_SOC}) {
                Drive d = new Drive();
                d.engine.primeParked(20, 20, 0, 0, 0);
                d.engine.onSignal(KEY_SPEED, "0", t);
                d.engine.onSignal(KEY_READY, "1", t);
                d.engine.onSignal(key, "60", 100);
                d.engine.onSignal(KEY_SPEED, "40", 200);
                d.engine.tick(300);
                assertEquals(t, d.stops.size());
            }
        }
    }

    @Test public void aPartialCheckpointCannotOverrideDistanceWithoutAnOdometerReading() {
        for (String last : new String[]{"", "odoLast=invalid\n"}) {
            Drive d = new Drive();
            TripState restored = TripState.decode("open=1\nstartMs=1\nlastT=2\ndistInt=3.5\n"
                    + "odoFromOpen=1\nodoKm=9\n" + last);
            d.engine.restore(restored, 3);
            assertEquals(3.5, d.engine.live(4).km, 0);
            d.engine.finishNow(5);
            assertEquals(3.5, d.closed.get(0).km, 0);
        }
    }

    @Test public void missingCheckpointTimesCannotStartTheReadyOffTimer() {
        Drive d = new Drive();
        d.engine.restore(TripState.decode("open=1\n"), 1);
        d.engine.tick(MERGE_GAP_MS + 1);
        assertTrue(d.engine.isOpen());
        d.engine.onSignal(KEY_READY, "0", MERGE_GAP_MS + 2);
        d.engine.tick(2 * MERGE_GAP_MS + 2);
        assertFalse(d.engine.isOpen());
    }

    @Test public void interruptionAfterDrivingDoesNotResurrectConsumedParkedLevels() {
        for (boolean parked : new boolean[]{true, false}) {
            Drive d = new Drive();
            if (parked) {
                d.engine.primeParked(10, 20, 0, 0, START - 1);
                d.signal(KEY_SOC, 40, 0);
                d.signal(KEY_READY, 0, 1);
                d.signal(KEY_READY, 1, 2);
            } else {
                d.go(0);
                d.signal(KEY_SOC, 20, 0);
                d.tick(0);
                d.tick(60000);
                d.signal(KEY_SOC, 40, 61000);
                d.tick(106000);
            }
            assertEquals(1, d.stops.size());
            // Driving clears the separate, still-standing baseline. After
            // sleep there is no new parked reference until READY goes off.
            d.signal(KEY_SPEED, 40, 107000);
            d.tick(108000);
            long wake = 108000 + MERGE_GAP_MS;
            d.engine.closeInterrupted(START + wake);
            d.signal(KEY_SOC, 60, wake + 1);
            d.signal(KEY_READY, 0, wake + 2);
            d.signal(KEY_READY, 1, wake + 3);
            assertEquals(1, d.stops.size());
        }
    }

    @Test public void pendingStopsSurviveRecoveryOfAnOlderTripWithoutCountingTheSameFillTwice() {
        // Exercise the engine's recovery API with queued readings. A stale
        // checkpoint closes immediately, before the next real READY cycle.
        for (String key : new String[]{KEY_SOC, KEY_FUEL_PCT}) {
            for (int value : new int[]{28, 30, 40, 60}) {
                Drive d = new Drive();
                d.engine.primeParked(10, 10, 0, 0, START - 1);
                d.signal(key, 30, 0);
                d.signal(key, 20, 1); // a dip in the gauge must not lower the peak
                d.signal(KEY_READY, 0, 1);
                d.engine.restore(TripState.decode("open=1\nstartMs=1\nlastT=2\n"), START + 2);
                d.signal(key, value, 3);
                d.signal(KEY_READY, 0, 4);
                d.signal(KEY_READY, 1, 5);
                assertEquals(1, d.stops.size());
                TripStop stop = d.stops.get(0);
                assertEquals(10, stop.before, 0);
                int peak = Math.max(30, value);
                assertEquals(peak, stop.after, 0);
                assertEquals((peak - 10) * (KEY_SOC.equals(key) ? 1 : .55), stop.amount, EPS);
            }
        }
    }

    @Test public void aChargeReportedAcrossWakeUsesTheMostRecentSettledLevel() {
        Drive d = new Drive();
        d.engine.primeParked(10, 20, 0, 0, START - 1);
        d.signal(KEY_SOC, 40, 0);
        d.signal(KEY_READY, 1, 1);
        d.signal(KEY_SPEED, 40, 2);
        d.tick(3);
        assertEquals(1, d.stops.size());
        long wake = 3 + MERGE_GAP_MS;
        d.engine.closeInterrupted(START + wake);
        d.signal(KEY_SOC, 40, wake + 1);
        d.signal(KEY_READY, 0, wake + 2);
        d.signal(KEY_READY, 1, wake + 3);
        assertEquals(1, d.stops.size());
    }

    @Test public void undatedGaugeChangesWaitForMovementBeforeSettling() {
        for (int t : new int[]{0, 1}) {
            Drive d = new Drive();
            d.engine.primeParked(10, 20, 0, 0, 0);
            d.engine.onSignal(KEY_SOC, "40", t);
            d.engine.onSignal(KEY_READY, "1", 2);
            d.engine.tick(2);
            d.engine.tick(2 + STAND_ARM_MS);
            assertEquals(t, d.stops.size());
            d.engine.onSignal(KEY_SPEED, "40", 3 + STAND_ARM_MS);
            d.engine.tick(3 + STAND_ARM_MS);
            assertEquals(1, d.stops.size());
        }
    }

    @Test public void aTickDuringTheCloseCallbackCannotPublishAPointWithoutAnOwner() {
        Drive d = new Drive() {
            @Override public void onTripClosed(TripSummary summary) {
                super.onTripClosed(summary);
                assertFalse(engine.isOpen());
                engine.tick(START + 10000);
            }
        };
        d.go(108);
        d.engine.finishNow(START + 10000);
        assertEquals(1, d.closed.size());
        assertEquals(2, d.opened);
        assertTrue(d.points.isEmpty());
        d.tick(11000);
        assertEquals(1, d.points.size());
    }

    @Test public void equivalentStationaryReadingsKeepTheSameCheckpointMaximum() {
        Drive d = new Drive();
        d.go(0);
        // The checkpoint is text. A signed zero must not change "0.0" to "-0.0".
        String maximum = Double.toString(d.saved().maxKmh);
        for (String value : new String[]{"0", "-0.0", "0.00", "{1,-0}"}) {
            d.signal(KEY_SPEED, value, 500);
            assertEquals(maximum, Double.toString(d.saved().maxKmh));
        }
    }
}
