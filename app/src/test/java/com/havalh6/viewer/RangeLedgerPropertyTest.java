package com.havalh6.viewer;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class RangeLedgerPropertyTest {
    private static final long T = 1_000_000;

    // Record the values at each write, so a later in-place change to a Cycle
    // cannot make a missing save look successful.
    private static final class Writes implements RangeLedger.Store {
        final List<RangeLedger.Sample> samples = new ArrayList<>();
        final RangeLedger ledger = new RangeLedger(this);
        int saves, retained, prunes;
        String end;
        double persistedKm;
        public RangeLedger.Cycle loadLatestCycle() { return null; }
        public void saveCycle(RangeLedger.Cycle c) {
            saves++;
            end = c.endKind;
            persistedKm = c.km;
        }
        public void addSample(long id, RangeLedger.Sample s) {
            assertEquals(ledger.current().id, id);
            samples.add(s);
        }
        public void pruneCycles(int keep) { retained = keep; prunes++; }

        void input(double soc, double range) {
            ledger.onSignal(TripEngine.KEY_SOC, String.valueOf(soc));
            ledger.onSignal(RangeLedger.KEY_EV_RANGE, String.valueOf(range));
        }
        void start() {
            ledger.onCharge();
            input(60, 80);
            ledger.onTick(T, 1, 0, 0);
        }
    }

    @Test public void aChargeNeedsBothReadingsAndAUsableRange() {
        for (double range : new double[]{Double.NaN, 0, .5, .51}) {
            for (double forecast : new double[]{Double.NaN, 0, .5, 10}) {
                Writes w = new Writes();
                w.ledger.flush(T - 1);
                w.ledger.onCharge();
                w.ledger.onHistForecast(forecast, 60, T);
                w.input(Double.NaN, range);
                w.ledger.onTick(T, 1, 0, 0);
                assertNull(w.ledger.current());
                w.input(60, range);
                w.ledger.onTick(T + 1, 1, 0, 0);
                boolean started = !Double.isNaN(range) && (range > .5 || forecast > .5);
                assertEquals(started, w.ledger.current() != null);
                assertEquals(started ? 1 : 0, w.saves);
                assertEquals(w.saves, w.prunes);
                if (started) assertEquals(40, w.retained);
            }
        }
    }

    @Test public void forecastRequiresMatchingChargeFreshnessAndLessThanOneKilometre() {
        for (long age : new long[]{0, 120000, 120001}) {
            for (double delta : new double[]{-1.01, -1, 0, 1, 1.01}) {
                for (double distance : new double[]{.99, 1, 1.01}) {
                    Writes w = new Writes();
                    w.start();
                    w.ledger.onHistForecast(0, 60 + delta, T + 1 - age);
                    w.ledger.onTick(T + 1, 1, 0, distance);
                    double expected = age <= 120000 && Math.abs(delta) <= 1 && distance < 1
                            ? 0 : Double.NaN;
                    assertEquals(expected, w.ledger.current().hist0, 0);
                }
            }
        }
    }

    @Test public void samplesAndPeriodicSavesHaveIndependentThresholds() {
        for (int parked : new int[]{0, 1}) {
            Writes w = new Writes();
            w.ledger.onTick(T - 1, 0, 0, 0);
            w.start();
            w.ledger.onTick(T + 1, 1, 1.99, 3);
            w.ledger.onTick(T + 14999, parked, 1.99, 3);
            assertEquals(1, w.saves);
            w.ledger.onTick(T + 15000, parked, 1.99, 3);
            assertEquals(2, w.saves);
            assertEquals(3, w.persistedKm, 0);
            assertEquals(1, w.samples.size());
            w.ledger.onTick(T + 15001, 1, 2, 3);
            assertEquals(2, w.samples.size());
            w.input(59, 78);
            w.ledger.onTick(T + 15002, 1, 2, 3);
            assertEquals(3, w.samples.size());
            assertEquals(3, w.ledger.current().samples);
            assertEquals(4, w.saves);
            w.ledger.flush(T + 15003);
            assertEquals(5, w.saves);
        }
    }

    @Test public void chargeRestartsOnlyAtEightPointsWhileASmallLossCanTriggerASample() {
        for (double delta : new double[]{-1, -.99, 0, .99, 1, 7.99, 8, 8.01}) {
            Writes w = new Writes();
            w.start();
            w.input(60 + delta, 75);
            w.ledger.onTick(T + 1, 1, 0, 0);
            assertEquals(Math.abs(delta) >= 1 ? 2 : 1, w.samples.size());
            assertEquals(delta >= 8 ? 2 : 1, w.prunes);
            assertEquals(delta >= 8 ? T + 1 : T, w.ledger.current().id);
        }
    }

    @Test public void missingOdometerEstablishesABaselineAndOnlyUnexplainedDistanceEndsTheCycle() {
        for (double gap : new double[]{0, 2.99, 3, 3.01}) {
            Writes w = new Writes();
            w.start();
            w.ledger.onTick(T + 1, 1, .1, .5);
            w.ledger.onSignal(TripEngine.KEY_ODOMETER, "100");
            w.ledger.onTick(T + 2, 1, .5, 1);
            assertEquals(1, w.ledger.current().kmAtOdo, 0);
            w.ledger.onTick(T + 3, 1, .5, 2);
            assertEquals(1, w.ledger.current().kmAtOdo, 0);
            w.ledger.onSignal(TripEngine.KEY_ODOMETER, String.valueOf(102 + gap));
            w.ledger.onTick(T + 4, 1, .5, 3);
            assertEquals(gap > 3 ? RangeLedger.END_GAP : null, w.end);
            assertEquals(gap > 3, w.ledger.current() == null);
        }
    }

    @Test public void depletionRequiresFiveContinuousKilometresAfterTheLastRecovery() {
        Writes w = new Writes();
        w.start();
        for (int i = 1; i <= 5; i++) {
            w.input(15, i == 3 ? .51 : .5);
            w.ledger.onTick(T + i, 1, 0, i);
            assertNotNull(w.ledger.current());
        }
        w.ledger.onTick(T + 6, 1, 0, 8.99);
        assertNotNull(w.ledger.current());
        w.ledger.onTick(T + 7, 1, 0, 9);
        assertNull(w.ledger.current());
        assertEquals(RangeLedger.END_DEPLETED, w.end);
        assertEquals(9, w.persistedKm, 0);
    }

    @Test public void everyNewSampleStartsASeparateDistanceInterval() {
        Writes w = new Writes();
        w.start();
        for (int step = 1; step <= 12; step++) {
            w.ledger.onTick(T + step, 1, .5 * step, step);
            assertEquals(1 + step / 4, w.samples.size());
            assertEquals(2 * (step / 4), w.ledger.current().sampleEv, 0);
        }
    }

    @Test public void odometerBaselinesMoveOnlyOnANewReading() {
        Writes w = new Writes();
        w.start();
        w.ledger.onTick(T + 1, 1, .5, 1);
        assertTrue(Double.isNaN(w.ledger.current().lastOdo));
        assertEquals(0, w.ledger.current().kmAtOdo, 0);
        for (int i = 1; i <= 5; i++) {
            w.ledger.onSignal(TripEngine.KEY_ODOMETER, Integer.toString(100 + i));
            w.ledger.onTick(T + 2 * i, 1, .5, i);
            w.ledger.onTick(T + 2 * i + 1, 1, .5, i + .5);
            assertEquals(i, w.ledger.current().kmAtOdo, 0);
            assertEquals(100 + i, w.ledger.current().lastOdo, 0);
        }
    }
}
