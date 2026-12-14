package com.havalh6.viewer;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static com.havalh6.viewer.NativeClimatePulse.Decision.*;
import static com.havalh6.viewer.NativePanelClimatePending.Phase;
import static org.junit.Assert.*;

public class HandoffPropertyTest {
    private static final String LEASE = "app.viewer.climate_handoff";
    private static final String NOTIFY = "car.hvac.panel_display_notify";
    private static final String CYCLE = "car.hvac.cycle_mode";
    private static final String DRIVER = "car.hvac.driver_temperature";

    @Test public void availabilityIsIndependentForBothChannelsAndRepliesExpireWithTheSession() {
        for (int mask = 0; mask < 4; mask++) {
            boolean body = (mask & 1) != 0, data = (mask & 2) != 0;
            ImpulseViewerAccess access = ImpulseViewerAccess.channels(body, data);
            assertEquals(body, access.allows(false));
            assertEquals(data, access.allows(true));
        }
        ClimateHandoff.Replies grants = new ClimateHandoff.Replies();
        List<Object> tickets = new ArrayList<>();
        tickets.add(null);
        for (int i = 0; i < 50; i++) {
            Object current = grants.begin();
            tickets.add(current);
            for (Object old : tickets) assertEquals(old == current, grants.accepts(old));
            if (i % 3 == 0) {
                grants.invalidate();
                for (Object old : tickets) assertFalse(grants.accepts(old));
            }
        }
    }

    @Test public void everyNotificationIsConsumedAtMostOnceAndMayBeCancelledBeforeItsTimer() {
        for (int event = 0; event < 8; event++) {
            for (long delay : new long[]{0, 399, 400, 401, 1200, 5000}) {
                NativeClimatePulse p = new NativeClimatePulse();
                assertEquals(NONE, p.accept(NOTIFY, "1", 1000));
                assertEquals(NONE, p.accept(LEASE, "1", 1500));
                assertEquals(NONE, p.accept(NOTIFY, " ", 1600));
                assertEquals(DEFER, p.accept(NOTIFY, "1", 2000));
                assertEquals(NONE, p.accept(NOTIFY, "1", 2001));
                switch (event) {
                    case 0: break;
                    case 1: p.suppress(2200); break;
                    case 2: p.desktopMotion(true, 2002); break;
                    case 3: p.desktopMotion(false, 2002); break;
                    case 4: assertEquals(CANCEL, p.accept(LEASE, "0", 2002)); break;
                    case 5: assertTrue(p.popupDismissed("climate")); break;
                    case 6: p.resetVehicleSession(); break;
                    case 7: break; // Revocation queued, timer sees the lease change first.
                }
                assertEquals(event == 0, p.canOpen(2002 + delay, event != 7));
                assertFalse(p.canOpen(8000, true));
            }
        }
    }

    @Test public void recirculationAloneCannotClaimThePopupButARecentControlChangeCan() {
        for (int gap : new int[]{0, 249, 250, 251, 650, 651}) {
            NativeClimatePulse p = new NativeClimatePulse();
            p.accept(LEASE, "1", 1000);
            p.accept(DRIVER, "20", 1001);
            p.accept(DRIVER, "21", 3000 - gap);
            p.accept(CYCLE, "0", 3000);
            assertEquals(gap <= 250 ? SHOW : DEFER, p.accept(NOTIFY, "1", 3000));
            assertEquals(gap <= 250, p.canOpen(3400, true));
            NativeClimatePulse late = new NativeClimatePulse();
            late.accept(LEASE, "1", 1000);
            late.accept(NOTIFY, "1", 3000);
            assertTrue(late.canOpen(3000, true));
            assertEquals(gap <= 650 ? CANCEL : NONE, late.accept(CYCLE, "1", 3000 + gap));
            NativeClimatePulse early = new NativeClimatePulse();
            early.accept(LEASE, "1", 1000);
            early.accept(CYCLE, "1", 3000 - gap);
            early.accept(NOTIFY, "1", 3000);
            assertEquals(gap > 250, early.canOpen(3400, true));
        }
    }

    @Test public void synchronizedEchoesDoNotLookLikePassengerInput() {
        for (String key : new String[]{"car.hvac.power_mode", "car.hvac.auto_enable", "car.hvac.ac_enable"}) {
            NativeClimatePulse p = new NativeClimatePulse();
            p.accept(LEASE, "1", 1000);
            assertEquals(NONE, p.accept(key, "0", 1100));
            assertEquals(NONE, p.accept("car.hvac.sync_enable", "1", 1101));
            p.accept(DRIVER, "20", 1102);
            assertEquals(DEFER, p.accept(NOTIFY, "1", 2000));
            assertEquals(NONE, p.accept("car.hvac.pass_temperature", "20", 2001));
            assertEquals(SHOW, p.accept(key, "1", 2002));
            assertTrue(p.canOpen(2003, true));
            assertFalse(p.canOpen(2400, true));
        }
    }

    @Test public void deadlinesAndSeatLimitsRespectModeAndBounds() {
        for (boolean demo : new boolean[]{true, false}) {
            for (long age : new long[]{0, 259, 260, 1999, 2000, 3999, 4000, 4001}) {
                long first = demo ? 260 : 2000;
                Phase expected = age < first ? Phase.WAITING : !demo && age < 4000 ? Phase.RETRY : Phase.NONE;
                assertEquals(expected, NativePanelClimatePending.phase(age, false, demo));
                assertEquals(Phase.WAITING, NativePanelClimatePending.phase(age, true, demo));
                long next = expected == Phase.NONE ? 0 : (age < first ? first : 4000) - age;
                assertEquals(next, NativePanelClimatePending.nextChange(age, demo, expected));
            }
            for (int n = 0; n < 10; n++) {
                assertEquals(Math.max(demo ? 3 : 0, n <= 8 ? n : 0),
                        NativePanelClimatePending.seatLimit("{-1," + n + ",99}", demo));
            }
        }
        assertFalse(NativePanelClimatePending.confirmed(DRIVER, "0", "0.05"));
        assertTrue(NativePanelClimatePending.confirmed(DRIVER, "0", "0.049"));
    }

    @Test public void repeatedKeysKeepBothEdgesAndSessionResetDropsOnlyQueuedWork() {
        Random r = new Random(0xe307d41);
        TelemetryBatch batch = new TelemetryBatch();
        List<String> queued = new ArrayList<>(), seen = new ArrayList<>();
        for (int i = 0; i < 1000; i++) {
            if (i % 37 == 0) {
                queued.clear();
                batch.clear();
            }
            String key = r.nextBoolean() ? CYCLE : NOTIFY, value = Integer.toString(r.nextInt(2));
            assertEquals(queued.isEmpty(), batch.add(key, value));
            queued.add(key + value);
            if (r.nextInt(5) == 0 || i == 999) {
                batch.drain((k, v) -> seen.add(k + v));
                assertEquals(queued, seen);
                queued.clear();
                seen.clear();
            }
        }
    }

    @Test public void simultaneousControlAndRecirculationResolveAtTheExactGraceBoundary() {
        for (int age : new int[]{249, 250, 251}) {
            NativeClimatePulse p = new NativeClimatePulse();
            p.accept(LEASE, "1", 1000);
            p.accept(DRIVER, "0", 1100);
            p.accept(DRIVER, "0.05", 3000 - age);
            assertEquals(NONE, p.accept(NOTIFY, "0", 2999));
            assertEquals(age <= 250 ? SHOW : DEFER, p.accept(NOTIFY, "1", 3000));
            assertTrue(p.canOpen(3000, true));
            assertEquals(age <= 250 ? NONE : CANCEL, p.accept(CYCLE, "1", 3100));
        }
        NativeClimatePulse first = new NativeClimatePulse();
        first.accept(LEASE, "1", 0);
        first.accept(NOTIFY, "1", 0);
        assertTrue(first.canOpen(400, true));
    }

    @Test public void aLocalPassengerOverrideWinsUntilANewerSyncOrDriverReading() {
        for (boolean sync : new boolean[]{false, true}) {
            for (boolean passenger : new boolean[]{false, true}) {
                for (boolean driver : new boolean[]{false, true}) {
                    for (long stamp : new long[]{8, 9, 10, 11}) {
                        boolean follows = NativePanelClimateData.passengerFollowsDriver(sync, passenger, driver, stamp, 9, 10);
                        assertEquals(sync && !passenger && (driver || stamp <= 10), follows);
                    }
                }
            }
        }
        NativeClimatePulse p = new NativeClimatePulse();
        p.accept(LEASE, "1", 1000);
        p.accept(DRIVER, "20", 1001);
        p.accept("car.hvac.pass_temperature", "24", 1002);
        p.accept("car.hvac.sync_enable", "1", 1003);
        assertEquals(DEFER, p.accept(NOTIFY, "1", 2000));
        assertEquals(NONE, p.accept("car.hvac.pass_temperature", "20", 2001));
    }

    @Test public void onlyTheTouchedCornerMayChangeTheWindowAction() {
        for (int mask = 0; mask < 16; mask++) {
            double[] shown = new double[4];
            for (int corner = 0; corner < 4; corner++) shown[corner] = (mask & 1 << corner) == 0 ? 1 : 2;
            for (int moved = 0; moved < 4; moved++) {
                double[] live = shown.clone();
                live[moved] = live[moved] == 1 ? 3 : 1;
                for (int corner = 0; corner < 4; corner++) {
                    assertEquals(corner != moved, NativePanelStatus.sameWindowAction(shown, live, corner));
                    double[] partial = java.util.Arrays.copyOf(live, 3);
                    assertFalse(NativePanelStatus.sameWindowAction(shown, partial, corner));
                }
            }
            assertEquals(Integer.bitCount(mask), NativePanelStatus.reportedWindows(shown, true));
        }
    }

    @Test public void fanStepsAreReachableAndWheelGesturesYieldOnlyToHorizontalSwipes() {
        for (int levels = 1; levels <= 10; levels++) {
            for (int width : new int[]{87, 200, 451}) {
                int previous = 0;
                for (int x = 0; x <= width; x++) {
                    int next = NativePanelClimateData.fanLevel(x, width, levels);
                    assertTrue(next == previous || next == previous + 1);
                    previous = next;
                }
                assertEquals(levels, previous);
            }
        }
        for (int dx = -25; dx <= 25; dx++) for (int dy = -25; dy <= 25; dy++) {
            assertEquals(Math.abs(dx) > Math.max(10, Math.abs(dy)),
                    NativePanelClimateData.yieldControlToDesktop(dx, dy, 10));
        }
        for (boolean popup : new boolean[]{true, false}) {
            float last = 1f, neighbor = 1f;
            for (int step = 0; step <= 100; step++) {
                float progress = NativePanelClimateData.wheelEase(step / 100f);
                float center = NativePanelClimateData.wheelCenterScale(popup, progress);
                float side = NativePanelClimateData.wheelNeighborScale(popup, progress);
                assertTrue(center > 0 && center <= last && last - center < .05);
                assertTrue(side >= neighbor && side - neighbor < .05);
                last = center;
                neighbor = side;
            }
        }
    }

    @Test public void anInvalidDriverEchoCannotReplaceAnExplicitPassengerTemperature() {
        NativeClimatePulse p = new NativeClimatePulse();
        String passenger = "car.hvac.pass_temperature";
        p.accept(LEASE, "1", 1000);
        p.accept("car.hvac.sync_enable", "1", 1001);
        p.accept(DRIVER, "20", 1002);
        p.accept(passenger, "24", 1003);
        p.accept(DRIVER, "unknown", 1004);
        assertEquals(DEFER, p.accept(NOTIFY, "1", 2000));
        assertEquals(NONE, p.accept(passenger, "24", 2001));
    }

    @Test public void staleOrTruncatedWindowVectorsCannotRestartExpiredTravel() {
        long timeout = NativeSceneState.openingCommandTimeoutMs(NativeSceneState.WINDOWS, 1f);
        for (int mask = 0; mask < 16; mask++) {
            NativeSceneOpeningStatus status = new NativeSceneOpeningStatus();
            String[] slots = new String[4];
            for (int i = 0; i < 4; i++) slots[i] = (mask & (1 << i)) == 0 ? "1" : "0";
            String report = "{" + String.join(",", slots) + "}";
            status.confirmWindows(report, 1);
            for (int i = 0; i < 4; i++) assertEquals("0".equals(slots[i]), status.reportsTravel(i, timeout));
            status.confirmWindows("{0,0}", timeout);
            assertFalse(status.reportsTravel(-1, timeout));
            status.confirmWindows(report, timeout + 1);
            assertFalse(status.reportsTravel(-1, timeout + 1));
            status.confirmWindows("{2,2,2,2}", timeout + 2);
            status.confirmWindows(report, timeout + 3);
            assertEquals(mask != 0, status.reportsTravel(-1, timeout + 3));
        }
    }
}
