package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NativeSceneStateTest {
    private static final long NOW = 3_000_000_000L;
    private static final String DOOR = "car.basic.door_status";
    private static final String WINDOW = "car.basic.window_status";
    private static final String SPEED = "car.basic.vehicle_speed";
    private static final String ROOF = "car.basic.sunroof_status";
    private static final String GEAR = "car.basic.gear_status";

    @Test public void aNewServiceCannotInheritMotionOrBrakingFromTheOldOne() {
        NativeSceneState state = new NativeSceneState();
        state.signal(GEAR, "R", NOW);
        state.signal(SPEED, "80", NOW);
        state.advanceFrame(.016f);
        float angle = state.wheelRoll;
        assertTrue(state.moving());
        state.resetVehicleSession();
        state.advanceFrame(.016f);
        assertFalse(state.moving());
        assertEquals(angle, state.wheelRoll, 0f);
        assertEquals(0f, state.wheelBlurOpacity, 0f);
        state.signal(SPEED, "12", NOW + 500_000_000L);
        assertFalse(state.reverse);
        assertEquals(0, state.visibleLights(NOW + 500_000_000L) & (NativeSceneState.BRAKE | NativeSceneState.REVERSE));
    }

    @Test public void reconnectRetiresReportedBlinkingButKeepsManualLights() {
        NativeSceneState state = new NativeSceneState();
        state.signal("car.basic.hazard_light_status", "1", NOW);
        state.signal("car.basic.brake_light_status", "1", NOW);
        state.setLight(NativeSceneState.LOW, true, NOW);
        assertEquals(NativeSceneState.BLINK_NANOS, state.nextLightChangeNanos(NOW));
        state.resetVehicleSession();
        assertEquals(Long.MAX_VALUE, state.nextLightChangeNanos(NOW));
        assertEquals(NativeSceneState.LOW, state.lights);
        assertFalse(state.configuredBrakeSignal);
        assertTrue(state.signal("car.basic.hazard_light_status", "1", NOW + 1));
        state.setLight(NativeSceneState.HAZARD, true, NOW + 2);
        state.resetVehicleSession();
        assertEquals(NativeSceneState.HAZARD | NativeSceneState.LOW, state.lights);
    }

    @Test public void aNewServiceCanUseOemFlowAfterThePreviousOneSentPackedFlow() {
        NativeSceneState state = new NativeSceneState();
        state.signal("haval.power.flow", "v1|ev|0|1|0", NOW);
        state.signal("car.ev_info.cur_battery_power_percentage", "85", NOW);
        state.signal("car.ev_info.power_battery_voltage", "350", NOW);
        state.setSpeedPreview(-35);
        state.resetVehicleSession();
        assertFalse(state.hasPowerData());
        assertEquals(-35f, state.motionSpeedKmh(), 0f);
        assertTrue(state.reverse);
        assertTrue(state.signal("car.ev_info.energy_drive_state", "39", NOW + 1));
        assertTrue(state.readPowerFlow(NOW + 1));
        assertEquals(0, state.powerFront);
        assertEquals(-1, state.powerRear);
        state.signal("car.ev_info.cur_charge_current", "3", NOW + 1);
        assertTrue(Float.isNaN(state.packKw(NOW + 1)));
    }

    @Test public void wholeDecimalWindowEchoConfirmsTheHotspotAndTheAnimatedGlassTogether() {
        NativeSceneState state = new NativeSceneState();
        NativeSceneOpeningStatus status = new NativeSceneOpeningStatus();
        int panel = NativeSceneState.WINDOWS;
        state.signal(WINDOW, "{1,1,1,1}", NOW);
        state.setOpeningCommand(panel, 1, NOW);
        status.begin(panel, 1, 100, 0, NOW / 1_000_000L);
        String traveling = "{3.0,1.0,1,1}";
        state.signal(WINDOW, traveling, NOW + 500_000_000L);
        assertFalse(status.confirmWindows(traveling, NOW / 1_000_000L + 500));
        assertTrue(status.moving("fl", NOW / 1_000_000L + 500));
        String arrived = "{2.00,1.0,1,1}";
        state.signal(WINDOW, arrived, NOW + 2_000_000_000L);
        assertTrue(status.confirmWindows(arrived, NOW / 1_000_000L + 2000));
        assertFalse(status.moving("fl", NOW / 1_000_000L + 2000));
        state.applyExpiredOpeningEchoes(NOW + 4_000_000_000L);
        assertEquals(1f, state.target[panel], 0);
        assertFalse(state.signal(WINDOW, "{1.01,1,1,1}", NOW + 5_000_000_000L));
        assertEquals(1f, state.target[panel], 0);
        assertTrue(state.signal(DOOR, "{0.0,0,0,0,0,5.0}", NOW));
        assertEquals(1f, state.target[NativeSceneState.TRUNK], 0);
    }

    @Test public void switchTextCannotReplaceBufferedRoofPositionOrMoveMirrors() {
        NativeSceneState state = new NativeSceneState();
        state.signal(ROOF, "0", NOW);
        state.setOpeningCommand(NativeSceneState.ROOF, 1f, NOW);
        state.signal(ROOF, "{200,0}", NOW + 1_000_000_000L);
        assertFalse(state.signal(ROOF, "off", NOW + 2_000_000_000L));
        state.applyExpiredOpeningEchoes(NOW + 12_000_000_000L);
        assertEquals(.25f, state.target[NativeSceneState.ROOF], 0);
        assertFalse(state.signal(NativeSceneState.Signal.SUNSHADE, "true", NOW));
        assertFalse(state.signal(NativeSceneState.Signal.MIRROR_FOLD, "false", NOW));
        assertTrue(state.signal(NativeSceneState.Signal.LOW_BEAM, "on", NOW));
    }

    @Test public void firstSnapshotAfterServiceReplacementBypassesAllPreviousTravelGuards() {
        NativeSceneState car = new NativeSceneState();
        NativeSceneOpeningStatus panel = new NativeSceneOpeningStatus();
        car.signal(DOOR, "{0,0,0,0,0,0}", NOW);
        car.signal(WINDOW, "{1,1,1,1}", NOW);
        car.signal(ROOF, "0", NOW);
        car.signal(NativeSceneState.Signal.SUNSHADE, "0", NOW);
        for (int i = NativeSceneState.TRUNK; i <= NativeSceneState.SHADE; i++) {
            car.setOpeningCommand(i, 1, i >= NativeSceneState.ROOF, NOW);
            panel.begin(i, 1, 100, 0, NOW / 1_000_000L);
        }
        car.tick(.2f);
        long next = NOW + 300_000_000L;
        car.signal(ROOF, "200", next - 1);
        panel.clear();
        car.resetOpeningSession();
        assertFalse(panel.moving("windows", next / 1_000_000L));
        assertEquals(Long.MAX_VALUE, car.nextOpeningEchoNanos(next));
        car.signal(WINDOW, "{3,1,2,1}", next);
        car.signal(DOOR, "{1,0,0,0,0,0}", next);
        car.signal(ROOF, "20", next);
        car.signal(NativeSceneState.Signal.SUNSHADE, "70", next);
        int[] actual = new int[car.opening.length];
        int[] expected = {100,0,0,0,0,45,0,100,0,40,70,0};
        car.openingTargets.copyInto(actual);
        org.junit.Assert.assertArrayEquals(expected, actual);
        car.applyExpiredOpeningEchoes(next + 12_000_000_000L);
        car.openingTargets.copyInto(actual);
        org.junit.Assert.assertArrayEquals(expected, actual);
    }

    @Test public void sessionChangePreservesReportedEndpointsAndAllowsTheNextSnapshotToOverrideThem() {
        NativeSceneState car = new NativeSceneState();
        int glass = NativeSceneState.WINDOWS;
        car.setOpeningCommand(glass, 1f, NOW);
        car.setOpeningCommand(NativeSceneState.TRUNK, 1f, NOW);
        car.setOpeningCommand(NativeSceneState.ROOF, 1f, NOW);
        car.signal(WINDOW, "{2,1,1,1}", NOW + 1);
        car.signal(DOOR, "{0,0,0,0,0,5}", NOW + 1);
        car.signal(ROOF, "100", NOW + 1);
        car.resetOpeningSession();
        assertEquals(1f, car.target[glass], 0);
        assertEquals(1f, car.target[NativeSceneState.TRUNK], 0);
        assertEquals(1f, car.target[NativeSceneState.ROOF], 0);
        car.signal(WINDOW, "{1,1,1,1}", NOW + 2);
        car.signal(DOOR, "{0,0,0,0,0,0}", NOW + 2);
        car.signal(ROOF, "0", NOW + 2);
        assertEquals(0f, car.target[glass], 0);
        assertEquals(0f, car.target[NativeSceneState.TRUNK], 0);
        assertEquals(0f, car.target[NativeSceneState.ROOF], 0);
    }

    @Test public void losingServiceStopsSpeculationWithoutResettingIndependentModelControls() {
        NativeSceneState car = new NativeSceneState();
        int roof = NativeSceneState.ROOF;
        int glass = NativeSceneState.WINDOWS;
        car.setOpening(0, .8f);
        car.setOpening(roof, .5f, true);
        car.signal(WINDOW, "{2,1,1,1}", NOW);
        car.setOpeningCommand(glass, 0f, NOW);
        car.setOpeningCommand(NativeSceneState.TRUNK, 1f, NOW);
        car.tick(.25f);
        float hatch = car.opening[NativeSceneState.TRUNK];
        assertTrue(car.resetOpeningSession());
        assertEquals(hatch, car.target[NativeSceneState.TRUNK], 0f);
        assertEquals(1f, car.target[glass], 0f);
        assertEquals(.8f, car.target[0], 0f);
        assertEquals(.5f, car.target[roof], 0f);
        assertFalse(car.resetOpeningSession());
        // A later request without a snapshot uses the normal unknown-window
        // fallback, not the open position reported by the previous service.
        car.setOpeningCommand(glass, 0f, NOW + 1);
        car.applyExpiredOpeningEchoes(NOW + 4_000_000_000L);
        assertEquals(0f, car.target[glass], 0f);
    }

    @Test public void simulationReadoutUsesAcceptedOpeningTargetsAndDeferredEchoes() {
        NativeSceneState state = new NativeSceneState();
        int[] shown = new int[state.opening.length];
        state.signal(DOOR,"{1,0,0,0,0,5}",NOW);
        state.signal(WINDOW,"{3,2,1,1}",NOW);
        state.signal(NativeSceneState.Signal.MIRROR_FOLD,"0",NOW);
        state.signal(ROOF,"200",NOW);
        state.signal(NativeSceneState.Signal.SUNSHADE,"40",NOW);
        state.openingTargets.copyInto(shown);
        org.junit.Assert.assertArrayEquals(new int[]{100,0,0,0,100,45,100,0,0,25,40,100},shown);

        int[] changes = {0};
        state.openingTargets.changed = () -> {
            state.openingTargets.copyInto(shown);
            changes[0]++;
        };
        state.signal(DOOR,"{-1,0,0,0,0,1}",NOW);
        state.signal(WINDOW,"{0,2,1,1}",NOW);
        state.signal(NativeSceneState.Signal.MIRROR_FOLD,"-1",NOW);
        assertEquals(0,changes[0]);
        state.setOpeningCommand(NativeSceneState.WINDOWS,0,NOW);
        state.signal(WINDOW,"{3,2,1,1}",NOW+1);
        assertEquals(0,shown[NativeSceneState.WINDOWS]);
        assertEquals(1,changes[0]);
        state.applyExpiredOpeningEchoes(NOW+4_000_000_000L);
        assertEquals(45,shown[NativeSceneState.WINDOWS]);
        assertEquals(2,changes[0]);
        state.openingTargets.changed = null;
        state.signal(NativeSceneState.Signal.MIRROR_FOLD,"1",NOW+5_000_000_000L);
        assertEquals(2,changes[0]);
        state.openingTargets.copyInto(shown);
        assertEquals(0,shown[NativeSceneState.MIRRORS]);
    }

    @Test public void smallSpeedChangesStillCrossTheCameraThresholdInBothDirections() {
        for (float direction : new float[]{1f,-1f}) {
            NativeSceneState state = new NativeSceneState();
            state.signal(SPEED,Float.toString(direction * 2f),NOW);
            assertFalse(state.drivingForCamera());
            assertTrue(state.signal(SPEED,Float.toString(direction * 2.01f),NOW + 1));
            assertTrue(state.drivingForCamera());
            assertFalse(state.setSpeed(direction * 2.02f));
            state.signal(SPEED,"unknown",NOW + 2);
            assertTrue(state.drivingForCamera());
            assertTrue(state.signal(SPEED,Float.toString(direction * 2f),NOW + 3));
            assertFalse(state.drivingForCamera());
        }
    }

    @Test public void motionPanelFollowsAcceptedTargetsIncludingHeldPreview() {
        NativeSceneState state = new NativeSceneState();
        String steering = "car.basic.steering_wheel_angle";
        state.signal(SPEED,"42.8",NOW);
        state.signal(steering,"143",NOW);
        assertEquals(42.8f,state.motionSpeedKmh(),0f);
        assertEquals(-100,state.steeringTenths());
        state.setSpeedPreview(80);
        state.setSteeringPreview(12.3f);
        state.signal(SPEED,"43",NOW);
        state.signal(steering,"143",NOW);
        assertEquals(80f,state.motionSpeedKmh(),0f);
        assertEquals(123,state.steeringTenths());
        state.signal(SPEED,"0",NOW);
        assertEquals(0f,state.motionSpeedKmh(),0f);
        assertEquals(123,state.steeringTenths());
        state.signal(steering,"-143",NOW);
        assertEquals(100,state.steeringTenths());
        state.signal(SPEED,"300",NOW);
        assertEquals(300f,state.motionSpeedKmh(),0f);
        assertEquals(300f,state.speed,0f);
        state.signal(SPEED,"5",NOW);
        assertTrue(state.signal(SPEED,"-5",NOW));
        assertEquals(-5f,state.motionSpeedKmh(),0f);
        assertEquals(5f,state.speed,0f);
    }

    @Test public void doorVectorKeepsUnknownSlotsAndUsesPoweredTailgateSlot() {
        NativeSceneState state = new NativeSceneState();
        assertTrue(state.signal(DOOR, "{1,0,0,1,0,5}", NOW));
        assertTrue(state.signal(DOOR, "{-1,1,0,0,1,-1}", NOW));
        assertEquals(1f, state.target[0], 0);
        assertEquals(1f, state.target[1], 0);
        assertEquals(0f, state.target[3], 0);
        assertEquals(1f, state.target[NativeSceneState.TRUNK], 0);
        assertFalse(state.signal(DOOR, "{0,bad,0,0,0,0}", NOW));
        assertEquals("top", state.eventCamera());
        assertTrue(state.signal(DOOR, "32", NOW));
        assertEquals("rear", state.eventCamera());
    }

    @Test public void windowTelemetryKeepsLastTargetDuringTravel() {
        NativeSceneState state = new NativeSceneState();
        assertTrue(state.signal(WINDOW, "{2,3,1,1}", NOW));
        assertFalse(state.signal(WINDOW, "{0,0,1,1}", NOW));
        assertFalse(state.signal(WINDOW, "{1,3}", NOW));
        assertEquals(1f, state.target[NativeSceneState.WINDOWS], 0);
        assertEquals(0.45f, state.target[NativeSceneState.WINDOWS + 1], 0);
        state.tick(1.6f);
        assertEquals(0.48f, state.opening[NativeSceneState.WINDOWS], 0.0001f);
        assertEquals(0.45f, state.opening[NativeSceneState.WINDOWS + 1], 0.0001f);
        assertNull(state.eventCamera());
    }

    @Test public void movingPaneRecoversItsOwnLastReadingAfterLocalPreview() {
        NativeSceneState state = new NativeSceneState();
        int first = NativeSceneState.WINDOWS;
        state.signal(WINDOW, "{3,1,2,3}", NOW);
        for (int i = 0; i < 4; i++) state.setOpening(first + i, 1);
        state.tick(4);
        assertTrue(state.signal(WINDOW, "{0,0,1,2}", NOW + 1));
        state.tick(1);
        assertEquals(.70f, state.opening[first], .00001f);
        state.tick(3);
        assertEquals(.45f, state.opening[first], 0);
        assertEquals(0, state.opening[first + 1], 0);
        assertEquals(0, state.opening[first + 2], 0);
        assertEquals(1, state.opening[first + 3], 0);
        state.setOpeningCommand(first, 1, NOW + 2);
        state.signal(WINDOW, "{0,0,0,0}", NOW + 3);
        assertEquals(1, state.target[first], 0);
        state.applyExpiredOpeningEchoes(NOW + 4_000_000_000L);
        assertEquals(.45f, state.target[first], 0);
        state.resetOpeningSession();
        state.setOpening(first, 1);
        state.signal(WINDOW, "{0,0,0,0}", NOW + 5_000_000_000L);
        assertEquals(1, state.target[first], 0);
    }

    @Test public void pendingWindowEchoCannotInterruptACommandInTravel() {
        NativeSceneState state = new NativeSceneState();
        assertTrue(state.setOpeningCommand(NativeSceneState.WINDOWS, 1, NOW));
        state.signal(WINDOW, "{3,2,1,1}", NOW + 1_000_000_000L);
        assertEquals(1f, state.target[NativeSceneState.WINDOWS], 0);
        assertEquals(1f, state.target[NativeSceneState.WINDOWS + 1], 0);
        assertEquals(2_600_000_000L, state.nextOpeningEchoNanos(NOW + 1_000_000_000L), 1024);
        state.signal(WINDOW, "{2,2,1,1}", NOW + 2_000_000_000L);
        state.applyExpiredOpeningEchoes(NOW + 4_000_000_000L);
        assertEquals(1f, state.target[NativeSceneState.WINDOWS], 0);
    }

    @Test public void unresolvedTailgateEchoIsAppliedAfterTheMeasuredTravelWindow() {
        NativeSceneState state = new NativeSceneState();
        state.signal(DOOR, "{0,0,0,0,0,1}", NOW);
        state.tick(6);
        assertTrue(state.setOpeningCommand(NativeSceneState.TRUNK, 0, NOW));
        state.signal(DOOR, "{0,0,0,0,0,4}", NOW + 200_000_000L);
        state.applyExpiredOpeningEchoes(NOW + 6_000_000_000L);
        assertEquals(0, state.target[NativeSceneState.TRUNK], 0);
        state.applyExpiredOpeningEchoes(NOW + 6_500_000_000L);
        assertEquals(1, state.target[NativeSceneState.TRUNK], 0);
    }

    @Test public void missingWindowAndHatchAcksSettleOnLastConfirmedHardwareState() {
        NativeSceneState state = new NativeSceneState();
        state.signal(WINDOW, "{1,1,1,1}", NOW);
        state.signal(DOOR, "{0,0,0,0,0,0}", NOW);
        state.setOpeningCommand(NativeSceneState.WINDOWS, 1, NOW);
        state.setOpeningCommand(NativeSceneState.TRUNK, 1, NOW);
        assertEquals(3_600_000_000L, state.nextOpeningEchoNanos(NOW));
        state.applyExpiredOpeningEchoes(NOW + 3_599_000_000L);
        assertEquals(1, state.target[NativeSceneState.WINDOWS], 0);
        state.applyExpiredOpeningEchoes(NOW + 3_600_000_000L);
        assertEquals(0, state.target[NativeSceneState.WINDOWS], 0);
        assertEquals(1, state.target[NativeSceneState.TRUNK], 0);
        state.applyExpiredOpeningEchoes(NOW + 6_400_000_000L);
        assertEquals(0, state.target[NativeSceneState.TRUNK], 0);
    }

    @Test public void roofEchoDeadlineTracksTheBusEvenWhileTheMeshIsCatchingUp() {
        for (int panel : new int[]{NativeSceneState.ROOF, NativeSceneState.SHADE}) {
            checkLaggingRoof(panel, false);
            checkLaggingRoof(panel, true);
        }
    }

    private static void checkLaggingRoof(int panel, boolean manual) {
        boolean glass = panel == NativeSceneState.ROOF;
        String signal = glass ? ROOF : "car.basic.sunshade_status";
        String key = glass ? "sunroof" : "curtain";
        NativeSceneState scene = new NativeSceneState();
        NativeSceneOpeningStatus controls = new NativeSceneOpeningStatus();
        // A fresh 80% report means 85% visual opening for the glass and 80% for the shade.
        scene.signal(signal, "80", NOW - 2);
        assertEquals(0f, scene.opening[panel], 0f);
        long start = NOW / 1_000_000L;
        controls.begin(panel, 1, 100, glass ? 85 : 80, start);
        if (manual) scene.setOpeningCommand(panel, 1f, true, NOW - 1);
        scene.setOpeningCommand(panel, 1f, manual, NOW);
        scene.signal(signal, "80", NOW + 1); // hardware refuses to move
        long end = start + (glass ? 2050 : 2600);
        scene.applyExpiredOpeningEchoes(end * 1_000_000L - 1);
        assertEquals(100, controls.target(key, end - 1));
        assertEquals(1f, scene.target[panel], 0f);
        scene.applyExpiredOpeningEchoes(end * 1_000_000L);
        assertEquals(-1, controls.target(key, end));
        assertEquals(glass ? .85f : .8f, scene.target[panel], 0f);
    }

    @Test public void aRoofReversalHoldsItsGoalAgainstDelayedTelemetryFromOpening() {
        NativeSceneState state = new NativeSceneState();
        state.signal(ROOF, "0", NOW);
        state.setOpeningCommand(NativeSceneState.ROOF, 1f, NOW);
        state.tick(.1f);
        float reached = state.opening[NativeSceneState.ROOF];
        long reversal = NOW + 100_000_000L;
        state.setOpeningCommand(NativeSceneState.ROOF, 0f, reversal);
        assertEquals(reached, state.opening[NativeSceneState.ROOF], 0);
        state.signal(ROOF, "50", reversal + 500_000_000L);
        state.tick(.1f);
        state.applyExpiredOpeningEchoes(reversal + 9_000_000_000L);
        assertEquals(0, state.target[NativeSceneState.ROOF], 0);
        assertEquals(0, state.opening[NativeSceneState.ROOF], 1e-6f);
        state.signal(ROOF, "0", reversal + 10_000_000_000L);
        state.applyExpiredOpeningEchoes(reversal + 11_500_000_000L);
        assertEquals(0, state.target[NativeSceneState.ROOF], 0);
    }

    @Test public void roofSliderCommitKeepsThePanelReversalDeadlineBeforeAck() {
        for (int panel : new int[]{NativeSceneState.ROOF, NativeSceneState.SHADE}) {
            String key = panel == NativeSceneState.ROOF ? "sunroof" : "curtain";
            String signal = panel == NativeSceneState.ROOF ? ROOF : "car.basic.sunshade_status";
            NativeSceneState state = new NativeSceneState();
            NativeSceneOpeningStatus status = new NativeSceneOpeningStatus();
            state.signal(signal, "0", NOW);
            state.setOpeningCommand(panel, 1f, NOW);
            status.begin(panel, 1, 100, 0, NOW / 1_000_000L);
            state.beginRoofGesture(panel);
            state.setOpeningCommand(panel, 0f, true, NOW + 100_000_000L);
            long commit = NOW + 240_000_000L;
            state.setOpeningCommand(panel, 0f, true, commit);
            status.begin(panel, 1, 0, 0, commit / 1_000_000L);
            state.signal(signal, "100", commit + 1_000_000_000L);
            long end = commit + 11_400_000_000L;
            state.applyExpiredOpeningEchoes(end - 1);
            assertEquals(0, status.target(key, end / 1_000_000L - 1));
            assertEquals(0f, state.target[panel], 0f);
            state.applyExpiredOpeningEchoes(end);
            assertEquals(-1, status.target(key, end / 1_000_000L));
            assertEquals(1f, state.target[panel], 0f);
        }
    }

    @Test public void intermediateRoofEchoMustNotReleaseSliderBeforeScene() {
        for (int panel : new int[]{NativeSceneState.ROOF, NativeSceneState.SHADE}) {
            boolean glass = panel == NativeSceneState.ROOF;
            String key = glass ? "sunroof" : "curtain";
            String signal = glass ? ROOF : "car.basic.sunshade_status";
            int start = glass ? 25 : 20;
            NativeSceneState scene = new NativeSceneState();
            NativeSceneOpeningStatus status = new NativeSceneOpeningStatus();
            NativePanelRoofGesture drag = new NativePanelRoofGesture();
            long now = NOW / 1_000_000L, commit = now + 140;
            scene.signal(signal, glass ? "200" : "20", NOW);
            scene.tick(4);
            drag.begin(start);
            drag.previewLevel(panel, 80, start, now);
            scene.beginRoofGesture(panel);
            scene.setOpeningCommand(panel, .8f, true, NOW);
            scene.signal(signal, glass ? "40" : "60", NOW + 90_000_000L);
            int intermediate = glass ? 55 : 60;
            scene.setOpeningCommand(panel, .8f, true, commit * 1_000_000L);
            status.begin(panel, 1, 80, drag.travelReference(80, intermediate, commit), commit);
            long end = commit + (glass ? 6450 : 7000);
            scene.applyExpiredOpeningEchoes((end - 1) * 1_000_000L);
            assertEquals(.8f, scene.target[panel], 0);
            assertEquals(80, status.target(key, end - 1));
            scene.applyExpiredOpeningEchoes(end * 1_000_000L);
            assertEquals(intermediate / 100f, scene.target[panel], 0);
            assertEquals(-1, status.target(key, end));
            assertEquals(100, drag.travelReference(30, 100, commit), 0);
            assertEquals(intermediate, drag.travelReference(80, intermediate, end), 0);
            drag.begin(intermediate);
            assertEquals(intermediate, drag.travelReference(80, intermediate, commit), 0);
        }
    }

    @Test public void shadeCommitAccountsForTelemetryReceivedDuringDebounce() {
        NativeSceneState state = new NativeSceneState();
        int panel = NativeSceneState.SHADE;
        String signal = "car.basic.sunshade_status";
        state.signal(signal, "0", NOW);
        state.beginRoofGesture(panel);
        state.setOpeningCommand(panel, .2f, true, NOW);
        state.signal(signal, "100", NOW + 100_000_000L);
        long commit = NOW + 140_000_000L;
        state.setOpeningCommand(panel, .2f, true, commit);
        state.signal(signal, "60", commit + 100_000_000L);
        assertEquals(9_200_000_000L, state.nextOpeningEchoNanos(commit + 100_000_000L) + 100_000_000L);
    }

    @Test public void aSecondRoofGestureStartsFromTelemetryDuringAnEarlierEchoWindow() {
        NativeSceneState state = new NativeSceneState();
        int shade = NativeSceneState.SHADE;
        String signal = "car.basic.sunshade_status";
        state.signal(signal, "0", NOW);
        state.beginRoofGesture(shade);
        state.setOpeningCommand(shade, .8f, true, NOW);
        state.tick(1f);
        long next = NOW + 1_000_000_000L;
        state.signal(signal, "40", next);
        state.beginRoofGesture(shade);
        state.setOpeningCommand(shade, .6f, true, next);
        state.signal(signal, "45", next + 1_000_000L);
        assertEquals(2_600_000_000L, state.nextOpeningEchoNanos(next));
        state.applyExpiredOpeningEchoes(next + 2_600_000_000L);
        assertEquals(.45f, state.target[shade], 1e-6f);
    }

    @Test public void aRoofSliderKeepsTheConfirmedOriginAcrossIntermediateReports() {
        NativeSceneState state = new NativeSceneState();
        String shade = "car.basic.sunshade_status";
        state.signal(shade, "20", NOW);
        state.tick(3f);
        state.setOpeningCommand(NativeSceneState.SHADE, .6f, true, NOW);
        state.tick(.09f);
        state.signal(shade, "35", NOW + 90_000_000L);
        long secondDrag = NOW + 140_000_000L;
        state.setOpeningCommand(NativeSceneState.SHADE, .8f, true, secondDrag);
        state.signal(shade, "55", secondDrag + 700_000_000L);
        state.tick(.5f);
        assertEquals(.8f, state.opening[NativeSceneState.SHADE], 1e-6f);
        state.applyExpiredOpeningEchoes(secondDrag + 6_900_000_000L);
        assertEquals(.8f, state.target[NativeSceneState.SHADE], 1e-6f);
        state.applyExpiredOpeningEchoes(secondDrag + 7_000_000_000L);
        assertEquals(.55f, state.target[NativeSceneState.SHADE], 1e-6f);
    }

    @Test public void manualSunroofCommandKeepsTheLongerHardwareEchoWindow() {
        NativeSceneState state = new NativeSceneState();
        state.signal(ROOF, "0", NOW);
        state.setOpening(NativeSceneState.ROOF, 1, true);
        state.tick(1f);
        state.setOpeningCommand(NativeSceneState.ROOF, 1f, true, NOW);
        state.tick(1f);
        assertEquals(1f, state.opening[NativeSceneState.ROOF], 0);
        state.signal(ROOF, "200", NOW + 2_000_000_000L);
        state.applyExpiredOpeningEchoes(NOW + 10_000_000_000L);
        assertEquals(1f, state.target[NativeSceneState.ROOF], 0);
        state.applyExpiredOpeningEchoes(NOW + 12_000_000_000L);
        assertEquals(0.25f, state.target[NativeSceneState.ROOF], 0);
    }

    @Test public void partialRoofEchoUsesWholePercentPoseAndUnroundedTravelDeadline() {
        NativeSceneState state = new NativeSceneState();
        int roof = NativeSceneState.ROOF;
        state.signal(ROOF, "{50,0}", NOW);
        state.tick(8);
        long command = NOW + 8_000_000_000L;
        state.setOpeningCommand(roof, 0, command);
        long end = command + 7_275_000_000L; // 62.5% of 11 s + 400 ms
        state.signal(ROOF, "70", command + 1);
        state.signal(ROOF, "30", end - 1);
        state.applyExpiredOpeningEchoes(end - 1);
        assertEquals(0f, state.target[roof], 0f);
        state.applyExpiredOpeningEchoes(end);
        assertEquals(.48f, state.target[roof], 0f);
        state.signal(ROOF, "10", end + 1);
        assertEquals(.33f, state.target[roof], 0f);
        state.signal(NativeSceneState.Signal.SUNSHADE, "42.5", end + 2);
        assertEquals(.43f, state.target[NativeSceneState.SHADE], 0f);
    }

    @Test public void serviceResetResolvesTheSamePartialRoofPoseAsExpiry() {
        NativeSceneState state = new NativeSceneState();
        state.setOpeningCommand(NativeSceneState.ROOF, 1f, NOW);
        state.signal(ROOF, "6", NOW + 1);
        state.resetOpeningSession();
        assertEquals(.30f, state.target[NativeSceneState.ROOF], 0f);
    }

    @Test public void roofTiltAndSlideRemainDistinctAndRestoreAfterClosing() {
        NativeSceneState state = new NativeSceneState();
        assertTrue(state.signal(ROOF, "{200,0}", NOW));
        assertEquals(0.25f, state.target[NativeSceneState.ROOF], 0);
        assertTrue(state.signal(ROOF, "50", NOW));
        // A 50% slide maps to 62.5% travel and the Web setter displays 63%.
        assertEquals(.63f, state.target[NativeSceneState.ROOF], 0);
        assertEquals("topSide", state.eventCamera());
        state.tick(5);
        assertTrue(state.signal(ROOF, "0", NOW));
        assertEquals("topSide", state.eventCamera());
        state.tick(5);
        assertNull(state.eventCamera());
    }

    @Test public void manuallyPositioningTheRoofAndShadeRespondsFasterThanFullTravel() {
        NativeSceneState state = new NativeSceneState();
        assertTrue(state.setOpening(NativeSceneState.ROOF, 1));
        assertTrue(state.setOpening(NativeSceneState.SHADE, 1, true));
        state.tick(0.5f);
        assertEquals(0.045f, state.opening[NativeSceneState.ROOF], 0.0001f);
        assertEquals(0.6f, state.opening[NativeSceneState.SHADE], 0.001f);
        assertTrue(state.setOpening(NativeSceneState.ROOF, 1, true));
        state.tick(0.5f);
        assertEquals(0.645f, state.opening[NativeSceneState.ROOF], 0.0001f);
        assertEquals(1, state.opening[NativeSceneState.SHADE], 0.001f);
    }

    @Test public void rollAndBlurSampleOnlyMovingFramesIncludingTheCurrentOne() {
        NativeSceneState state = new NativeSceneState();
        state.advanceFrame(.1f);
        state.setSpeed(10);
        state.advanceFrame(.02f);
        float radiansPerSecond = 10f * 15.2f / 40;
        assertEquals(.02f * radiansPerSecond, state.wheelRoll, 1e-6f);
        state.setSpeed(0);
        for (int i = 0; i < 50; i++) state.advanceFrame(.09f);
        assertEquals(.02f * radiansPerSecond, state.wheelRoll, 1e-6f);
        assertEquals(0f, state.wheelBlurOpacity, 0f);
        state.setSpeed(10);
        state.advanceFrame(.3f);
        float average = .92f * .02f + .08f * .1f;
        assertEquals((.02f + average) * radiansPerSecond, state.wheelRoll, 1e-6f);
        assertEquals(.1f * radiansPerSecond * .6f, state.wheelShutterArc, 1e-6f);
    }

    @Test public void steeringMapsWheelDegreesAndRollFollowsReverse() {
        NativeSceneState state = new NativeSceneState();
        assertTrue(state.signal("car.basic.steering_wheel_angle", "{600,0}", NOW));
        assertEquals(-35f, state.steerTarget, 0);
        state.tick(1);
        assertEquals(-35f, state.steer, 0);
        assertTrue(state.signal(GEAR, "R", NOW));
        assertTrue(state.signal(SPEED, "7", NOW));
        state.tick(1 / 60f);
        assertTrue(state.wheelRoll < 0);
        assertTrue((state.visibleLights(NOW) & NativeSceneState.REVERSE) != 0);
        state.signal(GEAR, "P", NOW);
        assertEquals(0, state.visibleLights(NOW) & NativeSceneState.REVERSE);
    }

    @Test public void positiveSliderTakesOverReverseRollWithoutChangingGearOrLamps() {
        NativeSceneState state = new NativeSceneState();
        state.signal(GEAR, "R", NOW);
        state.signal(SPEED, "8", NOW);
        assertTrue(state.reverse);
        // Same numeric speed, different direction. The renderer still needs a frame.
        assertTrue(state.setSpeedPreview(8));
        state.tick(1f / 60);
        assertTrue(state.wheelRoll > 0);
        state.signal(GEAR, "R", NOW + 1);
        state.signal(SPEED, "8.4", NOW + 2);
        assertFalse(state.reverse);
        assertEquals(8f, state.motionSpeedKmh(), 0f);
        assertTrue((state.visibleLights(NOW + 2) & NativeSceneState.REVERSE) != 0);
        float before = state.wheelRoll;
        state.signal(SPEED, "8.5", NOW + 3);
        state.tick(1f / 60);
        assertTrue(state.reverse);
        assertTrue(state.wheelRoll < before);
    }

    @Test public void repeatedNegativeSpeedCannotReverseAForwardPreview() {
        NativeSceneState state = new NativeSceneState();
        state.signal(SPEED, "-12", NOW);
        state.setSpeedPreview(20);
        state.signal(SPEED, "-12", NOW + 1);
        state.tick(1f / 60);
        assertTrue(state.wheelRoll > 0);
        assertFalse(state.reverse);
        state.setSpeedPreview(0);
        state.signal(SPEED, "-12", NOW + 2);
        assertEquals(0f, state.speed, 0f);
        state.signal(SPEED, "-14", NOW + 3);
        assertTrue(state.reverse);
        assertEquals(-14f, state.motionSpeedKmh(), 0f);
    }

    @Test public void parkedTelemetryDoesNotCancelTheManualMotionPreview() {
        NativeSceneState state = new NativeSceneState();
        state.signal(SPEED, "0", NOW);
        state.signal("car.basic.steering_wheel_angle", "0", NOW);
        state.setSpeedPreview(50);
        state.setSteeringPreview(30);
        state.signal(SPEED, "0.2", NOW);
        state.signal("car.basic.steering_wheel_angle", "5", NOW);
        assertEquals(50f, state.speed, 0f);
        assertEquals(30f, state.steerTarget, 0f);
        state.signal(SPEED, "5", NOW);
        state.signal("car.basic.steering_wheel_angle", "14.3", NOW);
        assertEquals(5f, state.speed, 0f);
        assertEquals(-1f, state.steerTarget, 0.001f);
    }

    @Test public void headlampsKeepFrontRunningLightsAndASeparateRedTailBar() {
        NativeSceneState state = new NativeSceneState();
        state.setLight(NativeSceneState.LOW, true, NOW);
        int lamps = state.visibleLights(NOW);
        assertEquals(NativeSceneState.LOW | NativeSceneState.POSITION | NativeSceneState.POSITION_REAR, lamps);
        state.setLight(NativeSceneState.LOW, false, NOW);
        assertEquals(0, state.visibleLights(NOW));
    }

    @Test public void highBeamTelemetryRequiresLowAndDoesNotLatchAcrossItsRelease() {
        NativeSceneState state = new NativeSceneState();
        String low = NativeSceneState.Signal.LOW_BEAM.key;
        String high = NativeSceneState.Signal.HIGH_BEAM.key;
        int lowWithPosition = NativeSceneState.LOW | NativeSceneState.POSITION | NativeSceneState.POSITION_REAR;

        assertFalse(state.signal(high, "1", NOW));
        assertEquals(0, state.visibleLights(NOW));
        assertTrue(state.signal(low, "1", NOW));
        assertEquals(lowWithPosition, state.visibleLights(NOW));
        assertTrue(state.signal(high, "1", NOW));
        assertEquals(lowWithPosition | NativeSceneState.HIGH, state.visibleLights(NOW));
        assertTrue(state.signal(low, "0", NOW));
        assertEquals(0, state.visibleLights(NOW));
        assertTrue(state.signal(low, "1", NOW));
        assertEquals(lowWithPosition, state.visibleLights(NOW));
        assertTrue(state.signal(high, "1", NOW));
        assertEquals(lowWithPosition | NativeSceneState.HIGH, state.visibleLights(NOW));
    }

    @Test public void previewBeamRulePreservesPositionAndReadyAndThemeCanFollowRawBeam() {
        NativeSceneState state = new NativeSceneState();
        assertTrue(state.setLight(NativeSceneState.POSITION, true, NOW));
        assertTrue(state.setLight(NativeSceneState.READY, true, NOW));
        assertFalse(state.setLight(NativeSceneState.HIGH, true, NOW));
        int positions = NativeSceneState.POSITION | NativeSceneState.READY;
        assertEquals(positions, state.visibleLights(NOW));
        assertTrue(NativeSceneState.autoNightForBeams(positions, "0", "1"));
        assertTrue(NativeSceneState.autoNightForBeams(positions, "true", "0"));
        assertFalse(NativeSceneState.autoNightForBeams(positions, "0", "false"));

        assertTrue(state.setLight(NativeSceneState.LOW, true, NOW));
        assertTrue(state.setLight(NativeSceneState.HIGH, true, NOW));
        assertTrue(NativeSceneState.autoNightForBeams(state.visibleLights(NOW), "0", "0"));
        assertTrue(state.setLight(NativeSceneState.LOW, false, NOW));
        assertEquals(positions, state.visibleLights(NOW));
        assertTrue(state.setLight(NativeSceneState.POSITION, false, NOW));
        assertEquals(positions, state.visibleLights(NOW));
        assertTrue(state.setLight(NativeSceneState.READY, false, NOW));
        assertEquals(0, state.visibleLights(NOW));
    }

    @Test public void gearAloneCannotConfirmStandstillBeforeFirstSpeed() {
        NativeSceneState state = new NativeSceneState();
        state.signal(GEAR, "0", NOW);
        int rear = NativeSceneState.BRAKE | NativeSceneState.POSITION_REAR;
        assertEquals(0, state.visibleLights(NOW) & rear);
        state.signal(SPEED, "0", NOW + 1);
        assertEquals(rear, state.visibleLights(NOW + 1) & rear);
    }

    @Test public void stoppedLampsFollowSpeedEvenWhileWheelPreviewIsHeld() {
        NativeSceneState state = new NativeSceneState();
        state.signal(SPEED, "0", NOW);
        state.signal(GEAR, "0", NOW);
        state.setSpeedPreview(40);
        int rear = NativeSceneState.BRAKE | NativeSceneState.POSITION_REAR;
        assertEquals(rear, state.visibleLights(NOW) & rear);
        assertTrue(state.signal(SPEED, "0.3", NOW + 1));
        assertEquals(0, state.visibleLights(NOW + 1) & rear);
        assertEquals(40, state.motionSpeedKmh(), 0);
        assertFalse(state.signal(SPEED, "0.3", NOW + 2));
        assertTrue(state.signal(SPEED, "0", NOW + 3));
        assertEquals(rear, state.visibleLights(NOW + 3) & rear);
        assertEquals(40, state.motionSpeedKmh(), 0);
    }

    @Test public void measuredDecelerationAndStandstillHoldDriveBrakeLamps() {
        NativeSceneState state = new NativeSceneState();
        state.signal(SPEED, "20", NOW);
        state.signal(SPEED, "19", NOW + 400_000_000L);
        assertEquals(0, state.visibleLights(NOW + 400_000_000L) & NativeSceneState.BRAKE);
        state.signal(SPEED, "16", NOW + 800_000_000L);
        assertTrue((state.visibleLights(NOW + 800_000_000L) & NativeSceneState.BRAKE) != 0);
        assertEquals(600_000_000L, state.nextLightChangeNanos(NOW + 800_000_000L));
        assertEquals(0, state.visibleLights(NOW + 1_500_000_000L) & NativeSceneState.BRAKE);

        state.signal(SPEED, "0", NOW + 3_000_000_000L);
        state.signal(GEAR, "0", NOW + 3_000_000_000L);
        assertTrue((state.visibleLights(NOW + 3_000_000_000L) & NativeSceneState.BRAKE) != 0);
        state.signal("car.basic.epb_state", "1", NOW + 3_000_000_000L);
        assertEquals(0, state.visibleLights(NOW + 3_000_000_000L) & NativeSceneState.BRAKE);
    }

    @Test public void switchingBetweenTurnAndHazardsStartsWithAFullLitPulse() {
        NativeSceneState state = new NativeSceneState();
        int both = NativeSceneState.LEFT | NativeSceneState.RIGHT;
        long phase = NativeSceneState.BLINK_NANOS;
        long hazard = NOW + 500_000_000L;
        state.signal(NativeSceneState.Signal.LEFT_TURN, "1", NOW);
        assertEquals(0, state.visibleLights(hazard) & both);
        state.signal(NativeSceneState.Signal.HAZARDS, "1", hazard);
        assertEquals(both, state.visibleLights(hazard) & both);
        assertEquals(phase, state.nextLightChangeNanos(hazard));
        assertFalse(state.signal(NativeSceneState.Signal.HAZARDS, "1", hazard + phase / 2));
        assertEquals(both, state.visibleLights(hazard + phase - 1) & both);
        assertEquals(0, state.visibleLights(hazard + phase) & both);
        long right = hazard + 500_000_000L;
        state.signal(NativeSceneState.Signal.RIGHT_TURN, "1", right);
        assertEquals(NativeSceneState.RIGHT, state.visibleLights(right));
        assertEquals(phase, state.nextLightChangeNanos(right));
        assertEquals(0, state.visibleLights(right + phase));
    }

    @Test public void separateTurnControlsKeepTheirOwnPhaseAndWakeAtTheEarlierEdge() {
        NativeSceneState state = new NativeSceneState();
        state.setLight(NativeSceneState.LEFT, true, NOW);
        state.setLight(NativeSceneState.RIGHT, true, NOW + 500_000_000L);
        assertEquals(NativeSceneState.RIGHT, state.visibleLights(NOW + 500_000_000L));
        assertEquals(340_000_000L, state.nextLightChangeNanos(NOW + 500_000_000L));
        assertEquals(NativeSceneState.LEFT | NativeSceneState.RIGHT, state.visibleLights(NOW + 840_000_000L));
        assertEquals(80_000_000L, state.nextLightChangeNanos(NOW + 840_000_000L));
        assertEquals(NativeSceneState.LEFT, state.visibleLights(NOW + 920_000_000L));
        state.setLight(NativeSceneState.LEFT, false, NOW + 920_000_000L);
        assertEquals(420_000_000L, state.nextLightChangeNanos(NOW + 920_000_000L));
        state.setLight(NativeSceneState.RIGHT, false, NOW + 930_000_000L);
        assertEquals(Long.MAX_VALUE, state.nextLightChangeNanos(NOW + 930_000_000L));
    }

    @Test public void hazardsBlinkBothSidesAndReadyKeepsRunningLampsOn() {
        NativeSceneState state = new NativeSceneState();
        assertTrue(state.signal("car.basic.hazard_light_status", "1", NOW));
        assertTrue(state.signal("car.basic.driving_ready_state", "2", NOW));
        int lamps = state.visibleLights(NOW);
        assertTrue((lamps & NativeSceneState.LEFT) != 0);
        assertTrue((lamps & NativeSceneState.RIGHT) != 0);
        assertTrue((lamps & NativeSceneState.POSITION) != 0);
        assertEquals(NativeSceneState.POSITION | NativeSceneState.HAZARD | NativeSceneState.READY,
                state.visibleLights(NOW + NativeSceneState.BLINK_NANOS));
        assertTrue(state.signal("car.basic.driving_ready_state", "-1", NOW));
        assertEquals(0, state.visibleLights(NOW + NativeSceneState.BLINK_NANOS) & NativeSceneState.POSITION);
    }

    @Test public void packedPowerFlowPreservesRegenerationWithLegacySuffixAndRejectsUnknownVersions() {
        NativeSceneState state = new NativeSceneState();
        assertTrue(state.signal("haval.power.flow", "v1|hybrid|1|-12|17|legacy|unused", NOW));
        assertEquals(-1, state.powerFront);
        assertEquals(1, state.powerRear);
        assertFalse(state.signal("haval.power.flow", "v2|idle|0|0|0", NOW));
        assertFalse(state.signal("haval.power.flow", "v1|run|0|0|0", NOW));
        assertEquals(1, state.powerIce);
    }

    @Test public void recoveryWithoutAnAxleMovesOnlyTheBatteryAndExpires() {
        NativeSceneState s = new NativeSceneState();
        String key = "haval.power.flow";
        assertTrue(s.signal(key, "v1|idle|0|0|0", NOW));
        assertTrue(s.signal(key, "v1|regen|0|0|0", NOW + 1));
        assertFalse(s.signal(key, "v1|regen|0|0|0", NOW + 2));
        assertFalse(s.showPlugFlow());
        assertEquals(0, s.powerFront);
        assertEquals(0, s.powerRear);
        assertEquals(-1, NativeScenePowerMotion.xrayPackDirection(s.powerFront, s.powerRear, s.powerRegen));
        assertEquals(0f, NativeScenePowerMotion.xrayWireEmission(0, false), 0f);
        long expiry = NOW + 2 + NativeSceneState.POWER_FRESH_NANOS;
        assertFalse(s.readPowerFlow(expiry));
        assertTrue(s.signal(key, "v1|regen|0|0|0", expiry + 1));
        assertTrue(s.signal(key, "v1|idle|0|0|0", expiry + 2));
        assertFalse(s.powerRegen);
    }

    @Test public void rearRecoveryStillReachesThePackOnFrontDriveWithoutShowingARearMotor() {
        NativeSceneState s = new NativeSceneState();
        assertTrue(s.signal("car.ev_info.energy_drive_state", "39", NOW));
        assertTrue(s.powerRegen);
        assertEquals(-1, NativeScenePowerMotion.xrayPackDirection(s.powerFront, 0, s.powerRegen));
        assertFalse(s.showPlugFlow());
        assertTrue(s.signal("car.ev_info.charging_state", "1", NOW));
        assertFalse(s.powerRegen);
        assertTrue(s.showPlugFlow());
        assertTrue(s.signal("haval.power.flow", "v1|idle|1|0|0", NOW));
        assertFalse(s.powerRegen);
        assertFalse(s.showPlugFlow());
        assertEquals(0, NativeScenePowerMotion.xrayPackDirection(s.powerFront, s.powerRear, s.powerRegen));
    }

    @Test public void inferredPowerFlowUsesLegacyDriveStateUntilAValidPacketArrives() {
        NativeSceneState state = new NativeSceneState();
        assertTrue(state.signal("car.ev_info.energy_drive_state", "39", NOW));
        assertTrue(state.hasPowerData());
        assertEquals(0, state.powerFront);
        assertEquals(-1, state.powerRear);
        assertTrue(state.signal("car.basic.engine_speed", "{0,740}", NOW));
        assertEquals(1, state.powerIce);
        assertTrue(state.signal("car.ev_info.charging_state", "1", NOW));
        assertTrue(state.showPlugFlow());
        assertEquals(0, state.powerRear);
        assertTrue(state.signal("haval.power.flow", "v1|ev|0|1|0", NOW));
        assertFalse(state.showPlugFlow());
        assertFalse(state.signal("car.ev_info.energy_drive_state", "38", NOW));
        assertEquals(1, state.powerFront);
        assertEquals(0, state.powerRear);
    }

    @Test public void currentDoesNotImplyAxleDirectionWhenTheCarMoves() {
        NativeSceneState state = new NativeSceneState();
        state.signal("car.ev_info.energy_drive_state", "0", NOW);
        state.signal("car.ev_info.power_battery_voltage", "350", NOW);
        state.signal("car.ev_info.cur_charge_current", "-2", NOW);
        assertEquals(0, state.powerFront);
        state.setSpeed(10);
        assertEquals(0, state.powerFront);
        assertEquals(0, state.powerRear);
        state.signal("car.ev_info.cur_charge_current", "3", NOW);
        assertEquals(0, state.powerFront);
        assertEquals(1.05f, state.packKw(NOW), .0001f);
    }

    @Test public void flowExpiresWithoutFallingBackToFreshOemStateOrClearingSoc() {
        NativeSceneState state = new NativeSceneState();
        long expiry = NOW + NativeSceneState.POWER_FRESH_NANOS;
        state.signal("haval.power.flow", "v1|regen|0|-1|0", NOW);
        state.signal("car.ev_info.energy_drive_state", "40", expiry - 10);
        state.signal("car.ev_info.cur_battery_power_percentage", "64.5", expiry - 10);
        assertTrue(state.readPowerFlow(expiry - 1));
        assertEquals(1, state.nextPowerChangeNanos(expiry - 1));
        assertFalse(state.readPowerFlow(expiry));
        assertEquals(64.5f, state.powerSoc(expiry), 0);
        assertTrue(state.hasPowerData());
        assertTrue(state.signal("haval.power.flow", "v1|regen|0|-1|0", expiry + 1));
        assertTrue(state.readPowerFlow(expiry + 1));
    }

    @Test public void unchangedValidPacketsExtendFreshnessButMalformedOnesDoNot() {
        NativeSceneState state = new NativeSceneState();
        long life = NativeSceneState.POWER_FRESH_NANOS;
        String regen = "v1|regen|0|0|-1";
        assertTrue(state.signal("haval.power.flow", regen, NOW));
        assertFalse(state.signal("haval.power.flow", regen, NOW + life / 2));
        assertFalse(state.signal("haval.power.flow", "v1|ev|0|+1|0|legacy", NOW + life));
        assertTrue(state.readPowerFlow(NOW + life));
        assertFalse(state.readPowerFlow(NOW + life + life / 2));
    }

    @Test public void rawChargeDoesNotNeedDriveStateAndEachElectricalReadingExpiresSeparately() {
        NativeSceneState state = new NativeSceneState();
        long expiry = NOW + NativeSceneState.POWER_FRESH_NANOS;
        assertTrue(state.signal("car.ev_info.charging_state", "1", NOW));
        state.signal("car.ev_info.power_battery_voltage", "350", NOW);
        state.signal("car.ev_info.cur_charge_current", "-20", expiry - 1);
        assertTrue(state.readPowerFlow(expiry - 1));
        assertTrue(state.showPlugFlow());
        assertEquals(-7, state.packKw(expiry - 1), 0);
        assertTrue(state.readPowerFlow(expiry));
        assertFalse(state.showPlugFlow());
        assertTrue(Float.isNaN(state.packKw(expiry)));
    }

    @Test public void aFlashingSideStaysDarkBetweenAmberPulsesAndReturnsToDrl() {
        NativeSceneState state = new NativeSceneState();
        state.setLight(NativeSceneState.POSITION, true, NOW);
        state.setLight(NativeSceneState.LEFT, true, NOW);
        int paused = state.visibleLights(NOW + NativeSceneState.BLINK_NANOS);
        assertEquals(0, paused & NativeSceneState.LEFT);
        int sides = state.blinkingSides();
        assertFalse(NativeSceneState.showRunningLamp(paused, sides, NativeSceneState.LEFT));
        assertTrue(NativeSceneState.showRunningLamp(paused, sides, NativeSceneState.RIGHT));
        state.setLight(NativeSceneState.LEFT, false, NOW);
        assertTrue(NativeSceneState.showRunningLamp(paused, state.blinkingSides(), NativeSceneState.LEFT));
    }

    @Test public void powerReadingsKeepLiveUnitsAndPlugStateAtIdle() {
        NativeSceneState state = new NativeSceneState();
        assertTrue(Float.isNaN(state.packKw()));
        assertTrue(state.signal("haval.power.flow", "v1|charge|0|0|0", NOW));
        assertTrue(state.powerPlugged);
        assertTrue(state.hasPowerData());
        assertTrue(state.signal("car.ev_info.cur_battery_power_percentage", "{1,64}", NOW));
        assertTrue(state.signal("car.ev_info.power_battery_voltage", "{1,350}", NOW));
        assertTrue(state.signal("car.ev_info.cur_charge_current", "{1,-20}", NOW));
        assertEquals(64, state.batterySoc, 0);
        assertEquals(-7, state.packKw(), 0);
        assertFalse(state.signal("car.ev_info.cur_battery_power_percentage", "65535", NOW));
        assertTrue(state.signal("haval.power.flow", "v1|idle|0|0|0", NOW));
        assertFalse(state.powerPlugged);
    }

    @Test public void denseRimPatternHandsOffToTheBakedBlurEarlier() {
        NativeSceneState state = new NativeSceneState();
        state.setSpeed(20);
        state.updateWheelBlur(1f / 30, 1f / 30);
        assertEquals(1, state.wheelShutterMix, 0);
        state.wheelRepeatRadians = (float) Math.toRadians(12);
        state.updateWheelBlur(1f / 30, 1f / 30);
        assertEquals(0, state.wheelShutterMix, 0);
        assertEquals(1, state.wheelBlurOpacity, 0);
        state.tick(1f / 30);
        assertTrue(state.wheelRoll < 0.10f);
    }

    @Test public void stockRimFollowsTheLegacyRollAndCrossfadesToBakedBetween27And30Kmh() {
        NativeSceneState state = new NativeSceneState();
        state.setSpeed(20f);
        state.tick(0.10f, 1f / 60);
        assertEquals(20f * 15.2f / 40 / 60, state.wheelRoll, 0.0001f);
        state.updateWheelBlur(1f / 20, 1f / 20);
        assertEquals(1, state.wheelShutterMix, 0);
        state.setSpeed(28.5f);
        state.updateWheelBlur(1f / 20, 1f / 20);
        assertEquals(0.5f, state.wheelShutterMix, 0.001f);
        state.setSpeed(30f);
        state.updateWheelBlur(1f / 20, 1f / 20);
        assertEquals(0, state.wheelShutterMix, 0);
        assertEquals(1, state.wheelBlurOpacity, 0);
    }

    @Test public void shutterTakesOverFromSixToNineWithoutWaitingForTheBakedBlur() {
        NativeSceneState state = new NativeSceneState();
        state.setSpeed(6f);
        state.updateWheelBlur(1f / 60, 1f / 60);
        assertEquals(0, state.wheelBlurOpacity, 0);
        assertEquals(0, state.wheelShutterMix, 0);
        state.setSpeed(7.5f);
        state.updateWheelBlur(1f / 60, 1f / 60);
        assertEquals(0.5f, state.wheelBlurOpacity, 0);
        assertEquals(1, state.wheelShutterMix, 0);
        state.setSpeed(-9f);
        state.updateWheelBlur(1f / 60, 1f / 60);
        assertEquals(1, state.wheelBlurOpacity, 0);
        assertEquals(1, state.wheelShutterMix, 0);
    }

    @Test public void shutterUsesRawFrameDurationWithSpeedFloorAndSpokePitchCap() {
        NativeSceneState state = new NativeSceneState();
        state.setSpeed(15);
        state.updateWheelBlur(0.01f, 1f / 60);
        assertEquals(Math.toRadians(9), state.wheelShutterArc, 0.0001);
        state.updateWheelBlur(0.08f, 1f / 60);
        assertEquals(0.08 * 15 * 15.2 / 40 * 0.6, state.wheelShutterArc, 0.0001);
        state.wheelRepeatRadians = (float) Math.toRadians(12);
        state.updateWheelBlur(0.08f, 1f / 60);
        assertEquals(state.wheelRepeatRadians * 0.8, state.wheelShutterArc, 0.0001);
    }

    @Test public void shutterCapsLongFramesAtTheWebFrameLimitBeforeApplyingSpokePitch() {
        NativeSceneState state = new NativeSceneState();
        state.setSpeed(10f);
        state.updateWheelBlur(0.10f, 1f / 60);
        float cappedArc = state.wheelShutterArc;
        assertEquals(0.10 * 10 * 15.2 / 40 * 0.6, cappedArc, 0.0001);
        state.updateWheelBlur(0.25f, 1f / 60);
        assertEquals(cappedArc, state.wheelShutterArc, 0f);
        state.updateWheelBlur(0.50f, 1f / 60);
        assertEquals(cappedArc, state.wheelShutterArc, 0f);
    }

    @Test public void inferredLampsAreVisibleWithoutBecomingPersistentSwitches() {
        NativeSceneState scene = new NativeSceneState();
        scene.signal(NativeSceneState.Signal.DRIVING_READY, "1", NOW);
        scene.signal(NativeSceneState.Signal.AUTO_HOLD, "1", NOW);
        scene.signal(NativeSceneState.Signal.HAZARDS, "1", NOW);
        int inferred = NativeSceneState.POSITION | NativeSceneState.BRAKE;
        assertEquals(inferred, scene.automaticLamps(scene.visibleLights(NOW)));
        assertEquals(inferred, scene.automaticLamps(scene.visibleLights(NOW + NativeSceneState.BLINK_NANOS)));
        assertEquals(0, scene.lights & inferred);
        scene.signal(NativeSceneState.Signal.BRAKE_LIGHT, "0", NOW);
        assertEquals(NativeSceneState.POSITION, scene.automaticLamps(scene.visibleLights(NOW)));
        scene.signal(NativeSceneState.Signal.POSITION_LAMPS, "1", NOW);
        assertEquals(0, scene.automaticLamps(scene.visibleLights(NOW)));
        assertTrue(scene.previewLightOn(2));
    }

    @Test public void previewFollowsSignalsBeforeTheFirstClickAndOnEcho() {
        NativeSceneState.Signal[] keys = {NativeSceneState.Signal.LOW_BEAM, NativeSceneState.Signal.HIGH_BEAM,
                NativeSceneState.Signal.POSITION_LAMPS, NativeSceneState.Signal.FRONT_FOG, NativeSceneState.Signal.REAR_FOG,
                NativeSceneState.Signal.LEFT_TURN, NativeSceneState.Signal.RIGHT_TURN, NativeSceneState.Signal.HAZARDS,
                NativeSceneState.Signal.BRAKE_LIGHT, NativeSceneState.Signal.REVERSE_LIGHT, NativeSceneState.Signal.DRIVING_READY};
        for (int i=0;i<keys.length;i++) {
            NativeSceneState ui = new NativeSceneState();
            NativeSceneState scene = new NativeSceneState();
            if (i==1) {
                ui.previewLightSignal(keys[0].key,"1");
                scene.signal(keys[0],"1",NOW);
            }
            assertEquals(1 << i, ui.previewLightSignal(keys[i].key,"1"));
            scene.signal(keys[i],"1",NOW);
            assertEquals(scene.lights, ui.lights);
            assertTrue(ui.previewLightOn(i));
            assertEquals(0,ui.previewLightSignal(keys[i].key,""));
            boolean on = !ui.previewLightOn(i);
            assertFalse(on);
            ui.setLight(1 << i,on,0);
            scene.setLight(1 << i,on,NOW);
            assertEquals(0,ui.previewLightSignal(keys[i].key,"0"));
            assertEquals(scene.lights,ui.lights);
        }
    }

    @Test public void hazardAndTurnsOnlyCancelOnTransitions() {
        NativeSceneState ui = new NativeSceneState();
        ui.previewLightSignal(NativeSceneState.Signal.LEFT_TURN.key,"1");
        ui.previewLightSignal(NativeSceneState.Signal.HAZARDS.key,"0");
        assertEquals(NativeSceneState.LEFT,ui.lights);
        ui.previewLightSignal(NativeSceneState.Signal.HAZARDS.key,"1");
        ui.previewLightSignal(NativeSceneState.Signal.LEFT_TURN.key,"0");
        assertEquals(NativeSceneState.HAZARD,ui.lights);
        ui.previewLightSignal(NativeSceneState.Signal.RIGHT_TURN.key,"1");
        assertEquals(NativeSceneState.RIGHT,ui.lights);
        ui.previewLightSignal(GEAR,"R");
        assertTrue(ui.previewLightOn(9));
        ui.previewLightSignal(GEAR,"P");
        assertFalse(ui.previewLightOn(9));
        assertEquals(0,ui.previewLightSignal(SPEED,"80"));
        assertEquals(0,ui.speed,0);
    }

    @Test public void steeringFollowsTheLatestAcceptedAngleOnTheFirstFrame() {
        NativeSceneState state = new NativeSceneState();
        state.signal(NativeSceneState.Signal.STEERING, "{600,0}", NOW);
        state.advanceFrame(1f / 60);
        assertEquals(-35f, state.steer, 0);
        state.signal(NativeSceneState.Signal.STEERING, "-600", NOW);
        state.advanceFrame(1f / 60);
        assertEquals(35f, state.steer, 0);
        assertFalse(state.moving());
    }

    @Test public void steeringFiltersBusJitterWithoutDroppingSliderTenths() {
        NativeSceneState state = new NativeSceneState();
        state.signal(NativeSceneState.Signal.STEERING, "143", NOW);
        assertFalse(state.signal(NativeSceneState.Signal.STEERING, "147", NOW));
        assertTrue(state.signal(NativeSceneState.Signal.STEERING, "151", NOW));
        assertEquals(-106, state.steeringTenths());
        state.setSteeringPreview(12.3f);
        assertTrue(state.setSteeringPreview(12.4f));
        assertFalse(state.signal(NativeSceneState.Signal.STEERING, "155", NOW));
        state.advanceFrame(.02f);
        assertEquals(12.4f, state.steer, 0);
        assertTrue(state.signal(NativeSceneState.Signal.STEERING, "159", NOW));
        state.advanceFrame(.02f);
        assertEquals(-11.1f, state.steer, 0);
    }

    @Test public void idleBlinkDeadlineIncludesTimeAlreadySpentRendering() {
        NativeSceneState state = new NativeSceneState();
        long ms = 1_000_000L;
        assertEquals(Long.MAX_VALUE, state.nextLightChangeNanos(NOW, 80 * ms));
        state.setLight(NativeSceneState.HAZARD, true, NOW);
        assertEquals(340 * ms, state.nextLightChangeNanos(NOW, 80 * ms));
        assertEquals(0, state.nextLightChangeNanos(NOW + 410 * ms, 30 * ms));
        assertEquals(0, state.visibleLights(NOW + 440 * ms) & NativeSceneState.LEFT);
        assertEquals(380 * ms, state.nextLightChangeNanos(NOW + 440 * ms, 20 * ms));
        state.setLight(NativeSceneState.HAZARD, false, NOW + 470 * ms);
        assertEquals(Long.MAX_VALUE, state.nextLightChangeNanos(NOW + 470 * ms, 35 * ms));
    }

    @Test public void expiredBrakeHoldStillRequestsOneFinalIdleFrame() {
        NativeSceneState state = new NativeSceneState();
        long ms = 1_000_000L;
        state.signal(SPEED, "20", NOW);
        state.signal(SPEED, "0", NOW + 400 * ms);
        long sample = NOW + 980 * ms;
        assertTrue((state.visibleLights(sample) & NativeSceneState.BRAKE) != 0);
        assertEquals(0, state.nextLightChangeNanos(sample, 60 * ms));
        assertEquals(0, state.visibleLights(sample + 61 * ms) & NativeSceneState.BRAKE);
        assertEquals(Long.MAX_VALUE, state.nextLightChangeNanos(sample + 61 * ms, 60 * ms));
    }

    @Test public void firstWindowCommandWithoutConfirmationHasABoundedVisualFallback() {
        for (int panel = NativeSceneState.WINDOWS; panel < NativeSceneState.ROOF; panel++) {
            NativeSceneState state = new NativeSceneState();
            state.setOpeningCommand(panel, 1f, NOW);
            state.tick(3.4f);
            assertEquals(1f, state.opening[panel], 0);
            state.signal(WINDOW, "{0,0,0,0}", NOW + 3_500_000_000L);
            assertEquals(100_000_000L, state.nextOpeningEchoNanos(NOW + 3_500_000_000L));
            state.applyExpiredOpeningEchoes(NOW + 3_599_999_999L);
            assertEquals(1f, state.target[panel], 0);
            state.applyExpiredOpeningEchoes(NOW + 3_600_000_000L);
            assertEquals(0f, state.target[panel], 0);
            assertEquals(1f, state.opening[panel], 0);
            int[] readout = new int[state.opening.length];
            state.openingTargets.copyInto(readout);
            assertEquals(0, readout[panel]);
            state.tick(1f);
            assertEquals(.70f, state.opening[panel], .00001f);
            state.tick(3f);
            assertFalse(state.openingsMoving());
            assertEquals(Long.MAX_VALUE, state.nextOpeningEchoNanos(NOW + 4_000_000_000L));
        }
    }

    @Test public void aFirstWindowEchoReplacesOnlyItsOwnFallback() {
        NativeSceneState state = new NativeSceneState();
        int first = NativeSceneState.WINDOWS;
        for (int i = 0; i < 4; i++) state.setOpeningCommand(first + i, 1f, NOW);
        state.signal(WINDOW, "{2,3,0,1}", NOW + 500_000_000L);
        state.signal(WINDOW, "{0,0,0,0}", NOW + 900_000_000L);
        state.applyExpiredOpeningEchoes(NOW + 3_600_000_000L);
        assertEquals(1f, state.target[first], 0);
        assertEquals(.45f, state.target[first + 1], 0);
        assertEquals(0f, state.target[first + 2], 0);
        assertEquals(0f, state.target[first + 3], 0);
        state.signal(WINDOW, "{0,0,2,0}", NOW + 3_700_000_000L);
        assertEquals(1f, state.target[first + 2], 0);
        state.setOpeningCommand(first + 2, 0f, NOW + 4_000_000_000L);
        state.signal(WINDOW, "{0,0,0,0}", NOW + 5_000_000_000L);
        state.applyExpiredOpeningEchoes(NOW + 7_600_000_000L);
        assertEquals(1f, state.target[first + 2], 0);
    }

    @Test public void missingFirstHatchReportRestoresThePrecommandPoseAtTimeout() {
        int hatch = NativeSceneState.TRUNK;
        for (float original : new float[]{0f, 1f}) {
            NativeSceneState state = new NativeSceneState();
            state.setOpening(hatch, original);
            state.tick(6f);
            state.setOpeningCommand(hatch, 1f - original, NOW);
            state.signal(DOOR, "{0,0,0,0,0,-1}", NOW + 100_000_000L);
            assertEquals(6_300_000_000L, state.nextOpeningEchoNanos(NOW + 100_000_000L));
            state.tick(6f);
            state.applyExpiredOpeningEchoes(NOW + 6_399_999_999L);
            assertEquals(1f - original, state.target[hatch], 0f);
            state.applyExpiredOpeningEchoes(NOW + 6_400_000_000L);
            assertEquals(original, state.target[hatch], 0f);
            assertEquals(1f - original, state.opening[hatch], 0f);
            state.tick(6f);
            assertEquals(original, state.opening[hatch], 0f);
            assertEquals(Long.MAX_VALUE, state.nextOpeningEchoNanos(NOW + 12_400_000_000L));
        }
    }

    @Test public void repeatedHatchTravelCodesDoNotExtendTheDeadlineOrOverrideTheLastReport() {
        int hatch = NativeSceneState.TRUNK;
        NativeSceneState state = new NativeSceneState();
        state.setOpeningCommand(hatch, 1, NOW);
        for (int code : new int[]{3, 1, 5, 4, 4}) {
            state.signal(DOOR, "{0,0,0,0,0," + code + "}", NOW + 500_000_000L);
        }
        assertEquals(5_900_000_000L, state.nextOpeningEchoNanos(NOW + 500_000_000L));
        state.applyExpiredOpeningEchoes(NOW + 6_400_000_000L);
        assertEquals(1f, state.target[hatch], 0f);
        state.signal(DOOR, "{0,0,0,0,0,0}", NOW + 6_500_000_000L);
        assertEquals(0f, state.target[hatch], 0f);
    }
}
