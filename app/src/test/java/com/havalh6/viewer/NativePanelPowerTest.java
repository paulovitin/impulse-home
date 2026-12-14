package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.*;

public class NativePanelPowerTest {
    @Test public void diagramKeepsTheSecondRefreshEvenWhenDrawingTimeVaries() {
        long start = 4_294_967_300L;
        for (int elapsed = 0; elapsed < 25; elapsed++) {
            long wait = new NativePanelPower.DiagramClock().delay(start, start + elapsed);
            assertTrue(wait > 0);
            assertEquals(25, elapsed + wait);
        }
        assertEquals(1, new NativePanelPower.DiagramClock().delay(start, start + 40));
        assertEquals(25, new NativePanelPower.DiagramClock().delay(start, start - 2));
    }

    @Test public void diagramDoesNotAccumulateRefreshRoundingAtVariableVsync() {
        for (int[] refresh : new int[][]{{18}, {20}, {22}, {18, 21, 19, 22, 20}}) {
            NativePanelPower.DiagramClock clock = new NativePanelPower.DiagramClock();
            long frame = 0;
            int sync = 0;
            for (int i = 0; i < 300; i++) {
                long now = frame + i % 7;
                long wake = now + clock.delay(frame, now);
                assertTrue(wake > now);
                do { frame += refresh[sync++ % refresh.length]; } while (frame < wake);
                assertTrue(Math.abs(frame * 3 - (i + 1) * 100L) <= 45);
            }
            assertEquals(10_000, frame, 15);
        }
    }

    @Test public void diagramReanchorsAfterHidingOrMissingAWholePeriod() {
        NativePanelPower.DiagramClock clock = new NativePanelPower.DiagramClock();
        assertEquals(25, clock.delay(1000, 1000));
        assertEquals(18, clock.delay(1040, 1040));
        clock.reset();
        assertEquals(25, clock.delay(1080, 1080));
        assertEquals(25, clock.delay(3000, 3000));
    }

    @Test public void repeatedPopupUpdatesReuseOnlyUnchangedFormattedReadings() {
        for (boolean signed : new boolean[]{true, false}) {
            NativePanelPower.DecimalReading reading = new NativePanelPower.DecimalReading(signed);
            for (double value : new double[]{Double.NaN, 0.0, -0.0, .05, 75.64, -75.64,
                    Double.POSITIVE_INFINITY, 12.3, Double.NaN, 12.3}) {
                String text = reading.format(value);
                assertEquals(NativePanelPower.popupNumber(value, 1, signed), text);
                assertSame(text, reading.format(value));
            }
        }
    }

    @Test public void flowTracksAndHubRingsHoldEachOfTwelveStepsUntilItsBoundary() {
        for (int period : new int[]{1500, 1000, 600, 1400}) {
            long start = 100_000_000L * period;
            for (int i = 0; i < 12; i++) {
                long first = start + (i * period + 11) / 12;
                long last = start + ((i + 1) * period + 11) / 12 - 1;
                assertEquals(i / 12f, NativePanelPower.flowPhase(first, period), 0);
                assertEquals(i / 12f, NativePanelPower.flowPhase(last, period), 0);
            }
            assertEquals(0, NativePanelPower.flowPhase(start + period, period), 0);
        }
        float phase = NativePanelPower.flowPhase(350, 1400);
        assertEquals(.70f, NativeScenePowerMotion.hubScale(phase, 1), .0001);
        assertEquals(1.20f, NativeScenePowerMotion.hubScale(phase, -1), .0001);
    }

    @Test public void motorWheelAndBatteryHighlightsUseFourteenStepsPerHalfCycle() {
        for (int period : new int[]{1100, 1600, 1800, 2200}) {
            int firstStep = (period + 27) / 28;
            assertEquals(0, NativePanelPower.highlightPulse(firstStep - 1, period), 0);
            assertEquals(1f / 14, NativePanelPower.highlightPulse(firstStep, period), .0001);
            assertEquals(1, NativePanelPower.highlightPulse(period / 2, period), 0);
            assertEquals(13f / 14, NativePanelPower.highlightPulse(period / 2 + firstStep, period), .0001);
            assertEquals(0, NativePanelPower.highlightPulse(period, period), 0);
        }
    }

    @Test public void popupKeepsTheDirectionNamesAndRespectsAwdTopology() {
        NativePanelPower.Flow drive = NativePanelPower.Flow.parse("v1|ev|0|1|1");
        assertEquals("Bateria → 2 motores → Rodas", NativePanelPower.flowRoute(drive.forVariant("phev34")));
        assertEquals("Bateria → Motor → Rodas", NativePanelPower.flowRoute(drive.forVariant("phev19")));
        assertEquals("Rodas → Motor → Bateria", NativePanelPower.flowRoute(
                NativePanelPower.Flow.parse("v1|regen|0|-1|0")));
        assertEquals("Carregador → Bateria", NativePanelPower.flowRoute(
                NativePanelPower.Flow.parse("v1|charge|0|0|0")));
        assertEquals("Sem fluxo de energia", NativePanelPower.flowRoute(null));
    }

    @Test public void popupFormatsSignedCurrentButLeavesPowerAndMissingReadingsPlain() {
        assertEquals("+75.6", NativePanelPower.popupNumber(75.6, 1, true));
        assertEquals("-75.6", NativePanelPower.popupNumber(-75.6, 1, true));
        assertEquals("27.2", NativePanelPower.popupNumber(27.2, 1, false));
        assertEquals("65", NativePanelPower.popupNumber(64.5, 0, false));
        assertEquals("—", NativePanelPower.popupNumber(Double.NaN, 1, true));
    }

    @Test public void rearAxleActivityIsOnlyVisibleWithAwdTopology() {
        NativePanelPower.Flow received = NativePanelPower.Flow.parse("v1|hybrid|1|4|2");
        assertNotNull(received);
        assertEquals(1, received.forVariant("phev34").rear);
        assertEquals("Híbrido 4x4", received.forVariant("phev34").label(50));
        for (String variant : new String[] {"", "phev19", "hev2"}) {
            NativePanelPower.Flow restricted = received.forVariant(variant);
            assertEquals(0, restricted.rear);
            assertEquals("Híbrido", restricted.label(50));
        }
    }

    @Test public void noPlugGraphicIsReportedByThePanelForHevOrActiveDrivetrain() {
        NativePanelPower.Flow plugged = NativePanelPower.Flow.parse("v1|charge|0|0|0");
        assertEquals("Carregando", plugged.forVariant("phev19").label(99.5));
        assertEquals("Carregado", plugged.forVariant("phev34").label(100));
        assertEquals("Parado", plugged.forVariant("hev2").label(50));
        NativePanelPower.Flow ice = NativePanelPower.Flow.parse("v1|charge|1|0|0");
        assertEquals("Marcha lenta", ice.forVariant("phev34").label(50));
    }

    @Test public void aFreshChargePacketDoesNotKeepTheDiagramChargingAfterSocExpires() {
        NativePanelPower.Flow packet = NativePanelPower.Flow.parse("v1|charge|0|0|0");
        for (String variant : new String[]{"phev19", "phev34"}) {
            NativePanelPower.Flow flow = packet.forVariant(variant);
            assertTrue(flow.showChargeMark(0));
            assertTrue(flow.showChargeMark(99.9));
            assertFalse(flow.showChargeMark(Double.NaN));
            assertEquals("Carregando", flow.label(Double.NaN));
            assertEquals(0, flow.packDirection(Double.NaN));
            assertTrue(flow.showChargeMark(100));
            assertEquals("Carregado", flow.label(100));
        }
        assertFalse(packet.forVariant("hev2").showChargeMark(47));
        assertFalse(packet.forVariant("").showChargeMark(47));
    }

    @Test public void generatorPathAndRecoveryRemainIndependentOfTheChargeMark() {
        NativePanelPower.Flow idle = NativePanelPower.Flow.parse("v1|idle|1|0|0");
        assertTrue(idle.engineCharging());
        assertTrue(idle.showChargeMark(40));
        assertFalse(idle.showChargeMark(Double.NaN));
        NativePanelPower.Flow regen = NativePanelPower.Flow.parse("v1|regen|0|-1|0");
        assertEquals(-1, regen.packDirection(40));
        assertFalse(regen.showChargeMark(40));
        assertFalse(NativePanelPower.Flow.parse("v1|regen|0|0|0").showChargeMark(40));
        assertFalse(NativePanelPower.Flow.parse("v1|ev|0|1|0").showChargeMark(40));
    }

    @Test public void historyUsesTheNewestInputTimestampAndRejectsStaleMismatchedOrRepeatedPairs() {
        NativePanelPower.History history = new NativePanelPower.History();
        assertFalse(history.accept(10_000, 7_999, 10_000, "350", "-20"));
        assertFalse(history.accept(10_000, 8_499, 10_000, "350", "-20"));
        assertFalse(history.accept(10_000, 9_000, 10_000, "49", "-20"));
        assertTrue(history.accept(10_000, 8_500, 10_000, "350", "-20"));
        assertFalse(history.accept(10_500, 8_500, 10_000, "350", "-20"));
        assertFalse(history.accept(10_500, 9_000, 10_249, "350", "-20"));
        assertTrue(history.accept(10_500, 9_000, 10_250, "350", "0"));
        assertEquals(10_000, history.times[history.index(0)]);
        assertEquals(10_250, history.times[history.index(1)]);
        assertEquals(7f, history.peak(70_000), 0);
        assertEquals(0, history.peak(70_001), 0);
        assertTrue(Double.isNaN(history.peak(70_251)));
    }

    @Test public void historyKeepsAtMostSixtySecondsAtFourSamplesPerSecond() {
        NativePanelPower.History history = new NativePanelPower.History();
        for (int i = 1; i <= 300; i++) {
            long time = i * 250;
            assertTrue(history.accept(time, time, time, "350", Integer.toString(i)));
        }
        assertEquals(241, history.count);
        assertEquals(15_000, history.times[history.index(0)]);
        assertEquals(75_000, history.times[history.index(240)]);
    }

    @Test public void packedFlowRejectsMalformedFieldsAndIgnoresLegacyLabels() {
        assertNull(NativePanelPower.Flow.parse("v1|drive|0|1|0"));
        assertEquals(1, NativePanelPower.Flow.parse("v1|ev|0|1|0|extra|unused").front);
        assertNull(NativePanelPower.Flow.parse("v1|ev|0|+1|0"));
        assertNull(NativePanelPower.Flow.parse("v1|ev|0||0"));
        assertNull(NativePanelPower.Flow.parse("v1|ev|0|1|?|legacy"));
        assertNull(NativePanelPower.Flow.parse("v1|ev|0|1|٩|legacy"));
        assertNull(NativePanelPower.Flow.parse("v1|ev|0|1|-|legacy"));
        assertNull(NativePanelPower.Flow.parse("v1|ev|0|1|9223372036854775808|legacy"));
        assertEquals(-1, NativePanelPower.Flow.parse("v1|regen|0|-15|0").front);
    }

    @Test public void routeSpeedUsesThreeMagnitudeTiersWithAnUnknownMidpoint() {
        assertEquals(1500, NativePanelPower.routePeriodMillis(0));
        assertEquals(1500, NativePanelPower.routePeriodMillis(-7.99));
        assertEquals(1000, NativePanelPower.routePeriodMillis(8));
        assertEquals(1000, NativePanelPower.routePeriodMillis(29.99));
        assertEquals(600, NativePanelPower.routePeriodMillis(-30));
        assertEquals(1000, NativePanelPower.routePeriodMillis(Double.NaN));
        assertEquals(1000, NativePanelPower.routePeriodMillis(Double.POSITIVE_INFINITY));
    }

    @Test public void demoVisitsEachReferenceStepWithSeparateAxleRecoveryAndIdleGeneration() {
        String[] sequence = {"ev|0|1|0", "ev|0|1|1", "idle|1|0|0", "hybrid|1|1|0", "hybrid|1|1|1",
                "regen|0|-1|0", "regen|0|0|-1", "regen|0|-1|-1", "idle|0|0|0", "charge|0|0|0"};
        for (int step = 0; step < sequence.length; step++) {
            long start = step * 4200L;
            NativePanelPower.Flow flow = NativePanelPower.demoFlow(start);
            assertEquals(sequence[step], flow.state + "|" + (flow.ice ? 1 : 0) + "|" + flow.front + "|" + flow.rear);
            assertSame(flow, NativePanelPower.demoFlow(start + 4199));
        }
        assertSame(NativePanelPower.demoFlow(0), NativePanelPower.demoFlow(42_000));
    }

    @Test public void regenWithEngineAddsTheGeneratorPathWithoutChangingTheFlowSummary() {
        for (String variant : new String[]{"phev19", "phev34", "hev2"}) {
            NativePanelPower.Flow regen = NativePanelPower.Flow.parse("v1|regen|1|-1|0").forVariant(variant);
            assertTrue(regen.showGeneratorRoute());
            assertFalse(regen.engineDriving());
            assertFalse(regen.engineCharging());
            assertEquals("Regenerando", regen.label(50));
            assertEquals("Rodas → Motor → Bateria", NativePanelPower.flowRoute(regen));
            assertEquals(-1, regen.packDirection(50));
            assertTrue(regen.showChargeMark(0));
            assertTrue(regen.showChargeMark(50));
            assertTrue(regen.showChargeMark(100));
            assertFalse(regen.showChargeMark(Double.NaN));
            NativePanelPower.Flow rear = NativePanelPower.Flow.parse("v1|regen|1|0|-1").forVariant(variant);
            assertTrue(rear.showGeneratorRoute());
            assertEquals("phev34".equals(variant), rear.showChargeMark(50));
        }
    }

    @Test public void generatorRouteAndPackChargeMarkHaveSeparatePrerequisites() {
        for (String raw : new String[]{"v1|regen|1|0|0", "v1|regen|1|-1|1"}) {
            NativePanelPower.Flow flow = NativePanelPower.Flow.parse(raw).forVariant("phev34");
            assertTrue(flow.showGeneratorRoute());
            assertFalse(flow.showChargeMark(50));
        }
        for (String raw : new String[]{"v1|regen|0|-1|0", "v1|hybrid|1|1|0", "v1|ice|1|0|0"}) {
            NativePanelPower.Flow flow = NativePanelPower.Flow.parse(raw);
            assertFalse(flow.showGeneratorRoute());
            assertFalse(flow.showChargeMark(50));
        }
        assertTrue(NativePanelPower.Flow.parse("v1|idle|1|0|0").showGeneratorRoute());
        assertFalse(NativePanelPower.Flow.parse("v1|charge|0|0|0").showGeneratorRoute());
    }

    @Test public void onlyTheIdleRunningEngineUsesTheGeneratorSummary() {
        for (String trim : new String[] {"phev19", "phev34", "hev2"}) {
            NativePanelPower.Flow charging = NativePanelPower.Flow.parse("v1|idle|1|0|0").forVariant(trim);
            assertTrue(charging.engineCharging());
            assertFalse(charging.engineDriving());
            assertEquals("Combustão → Gerador → Bateria", NativePanelPower.flowRoute(charging));
            assertEquals(-1, charging.packDirection(44.5));
            assertEquals(0, charging.packDirection(Double.NaN));
        }
        NativePanelPower.Flow driving = NativePanelPower.Flow.parse("v1|ice|1|0|0");
        assertTrue(driving.engineDriving());
        assertFalse(driving.engineCharging());
        assertEquals(0, driving.packDirection(44.5));
        assertFalse(NativePanelPower.Flow.parse("v1|idle|0|0|0").engineCharging());
        assertFalse(NativePanelPower.Flow.parse("v1|regen|1|-1|0").engineCharging());
    }

    @Test public void packDirectionIgnoresOpposingAxlesAndNonPropulsionStates() {
        assertEquals(0, NativePanelPower.Flow.parse("v1|hybrid|1|1|-1").forVariant("phev34").packDirection(12));
        assertEquals(1, NativePanelPower.Flow.parse("v1|hybrid|1|1|-1").forVariant("phev19").packDirection(12));
        assertEquals(0, NativePanelPower.Flow.parse("v1|idle|0|1|0").packDirection(12));
        assertEquals(-1, NativePanelPower.Flow.parse("v1|regen|0|0|-1").forVariant("phev34").packDirection(12));
        assertEquals(0, NativePanelPower.Flow.parse("v1|regen|0|0|-1").forVariant("phev19").packDirection(12));
        assertEquals(0, NativePanelPower.Flow.parse("v1|ev|0|1|0").packDirection(Double.NaN));
    }

    @Test public void historyParsesTheReferenceBracedMeasurementsWithoutApplyingPolarity() {
        NativePanelPower.History history = new NativePanelPower.History();
        assertTrue(history.accept(5000, 4800, 5000, "{0,360}", "{0,-50}"));
        assertEquals(18, history.peak(5000), 0);
        assertFalse(history.accept(5250, 4800, 5250, "{0,49}", "{0,-50}"));
        assertEquals(1, history.count);
    }
}
