package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.*;

public class NativeScenePowerMotionTest {
    @Test public void partHaloUsesTheOriginalRadialStopsAndVanishesAtTheSpriteEdge() {
        assertEquals(1f, NativeScenePowerMotion.xrayHaloFalloff(0f), 1e-6f);
        assertEquals(.66f, NativeScenePowerMotion.xrayHaloFalloff(.15f), 1e-6f);
        assertEquals(.32f, NativeScenePowerMotion.xrayHaloFalloff(.30f), 1e-6f);
        assertEquals(.16f, NativeScenePowerMotion.xrayHaloFalloff(.65f), 1e-6f);
        assertEquals(0f, NativeScenePowerMotion.xrayHaloFalloff(1f), 0f);
        assertEquals(0f, NativeScenePowerMotion.xrayHaloFalloff(1.2f), 0f);
    }

    @Test public void threeDimensionalPackShowsTheRecoveryWaveInMixedFlow() {
        assertEquals(0, NativeScenePowerMotion.packDirection(1, -1, false));
        assertEquals(-1, NativeScenePowerMotion.xrayPackDirection(1, -1, false));
        assertEquals(1, NativeScenePowerMotion.xrayPackDirection(1, 0, false));
        assertEquals(0, NativeScenePowerMotion.xrayPackDirection(0, 0, false));
        assertEquals(-1, NativeScenePowerMotion.xrayPackDirection(0, 0, true));
    }

    @Test public void threeDimensionalCellsStayDarkUntilTheLevelCrossesTheFirstVisibleFraction() {
        assertEquals(0, NativeScenePowerMotion.xrayLitModules(6, Float.NaN));
        assertEquals(0, NativeScenePowerMotion.xrayLitModules(1, 1));
        assertEquals(1, NativeScenePowerMotion.xrayLitModules(6, 1));
        assertEquals(3, NativeScenePowerMotion.xrayLitModules(6, 50));
        assertEquals(3, NativeScenePowerMotion.xrayCellEdge(6, 50));
        assertEquals(4, NativeScenePowerMotion.xrayLitModules(6, 64));
        assertEquals(3, NativeScenePowerMotion.xrayCellEdge(6, 64));
        assertEquals(5, NativeScenePowerMotion.xrayCellEdge(6, 100));
    }

    @Test public void eachCableStripeReversesItsBrightHeadWithRecovery() {
        float nearStart = 1f - 12.03f / 36f;
        float nearEnd = 1f - 12.97f / 36f;
        int driveHead = NativeScenePowerMotion.xrayTubePixel(nearStart, 1);
        int driveTail = NativeScenePowerMotion.xrayTubePixel(nearEnd, 1);
        int regenHead = NativeScenePowerMotion.xrayTubePixel(nearEnd, -1);
        int regenTail = NativeScenePowerMotion.xrayTubePixel(nearStart, -1);
        assertTrue((driveHead >>> 24) > (driveTail >>> 24) + 90);
        assertTrue((regenHead >>> 24) > (regenTail >>> 24) + 90);
        assertEquals(0x2b7fc4, driveTail & 0xffffff);
        assertEquals(0x16a86f, regenTail & 0xffffff);
    }

    @Test public void inactiveAxleKeepsOnlyItsFaintPhysicalCableWhenThePackIsActive() {
        assertEquals(.95f, NativeScenePowerMotion.xrayWireEmission(1, true), 1e-6f);
        assertEquals(.95f, NativeScenePowerMotion.xrayWireEmission(-1, true), 1e-6f);
        assertEquals(.1425f, NativeScenePowerMotion.xrayWireEmission(0, true), 1e-6f);
        assertEquals(0f, NativeScenePowerMotion.xrayWireEmission(0, false), 0f);
    }

    @Test public void opposingAxlesDoNotImplyNetPower() {
        assertEquals(0, NativeScenePowerMotion.packDirection(1, -1, false));
        assertEquals(0, NativeScenePowerMotion.packDirection(-1, 1, false));
        assertEquals(1, NativeScenePowerMotion.packDirection(0, 1, false));
        assertEquals(-1, NativeScenePowerMotion.packDirection(-1, 0, false));
        assertEquals(-1, NativeScenePowerMotion.packDirection(0, 0, true));
    }

    @Test public void floorChargingRequiresAPlugCapableCarAndNoDrivetrainActivity() {
        assertTrue(NativeScenePowerMotion.plugAllowed(true, true, false, 0, 0));
        assertFalse(NativeScenePowerMotion.plugAllowed(false, true, false, 0, 0));
        assertFalse(NativeScenePowerMotion.plugAllowed(true, true, true, 0, 0));
        assertFalse(NativeScenePowerMotion.plugAllowed(true, true, false, 0, -1));
        assertFalse(NativeScenePowerMotion.plugAllowed(true, false, false, 0, 0));
    }

    @Test public void onlyTheFilledModulesParticipateAndWaveDirectionReverses() {
        assertEquals(-1, NativeScenePowerMotion.boundary(10, Float.NaN));
        assertEquals(-1, NativeScenePowerMotion.boundary(10, 0));
        assertEquals(0, NativeScenePowerMotion.boundary(10, 10));
        assertEquals(1, NativeScenePowerMotion.boundary(10, 12.5f));
        assertEquals(9, NativeScenePowerMotion.boundary(10, 100));
        assertEquals(.25f, NativeScenePowerPath.moduleFill(12.5f, 10, 1), .0001f);
        assertEquals(.3f, NativePanelPowerPack.boundaryGain(0), .0001f);
        assertEquals(1f, NativePanelPowerPack.boundaryGain(800), .0001f);
        assertEquals(.5f, NativePanelPowerPack.wave(160, -1, 0, 4), .0001f);
        assertEquals(.5f, NativePanelPowerPack.wave(160, 1, 4, 4), .0001f);
        assertEquals(0f, NativePanelPowerPack.wave(160, 1, 0, 4), .0001f);
        assertEquals(0f, NativePanelPowerPack.wave(160, -1, 5, 4), .0001f);
        assertEquals(0f, NativePanelPowerPack.wave(160, 0, 0, 4), .0001f);
    }

    @Test public void hubPulsesGrowForDriveAndContractForRecovery() {
        assertTrue(NativeScenePowerMotion.hubScale(.75f, 1) > NativeScenePowerMotion.hubScale(.25f, 1));
        assertTrue(NativeScenePowerMotion.hubScale(.75f, -1) < NativeScenePowerMotion.hubScale(.25f, -1));
        assertEquals(NativeScenePowerMotion.hubScale(.75f, 1), NativeScenePowerMotion.hubScale(.25f, -1), 0f);
    }
    @Test public void xrayChaseStartsAtTheLeadingCellAndMovesDownThePackAtFixedSpeed() {
        assertEquals(1f, NativeScenePowerMotion.xraySupplyChase(0, 5, 6), .0001f);
        assertEquals(.08f, NativeScenePowerMotion.xraySupplyChase(0, 2, 6), .0001f);
        float moduleTime = 1f / 2.2f;
        assertEquals(1f, NativeScenePowerMotion.xraySupplyChase(moduleTime, 4, 6), .0001f);
        assertEquals(1f, NativeScenePowerMotion.xraySupplyChase(moduleTime, 1, 3), .0001f);
        assertEquals(1f, NativeScenePowerMotion.xraySupplyChase(moduleTime * 6, 5, 6), .0001f);
    }

    @Test public void xrayChargeWaveMovesUpThePackWithoutDimmingOtherCells() {
        assertEquals(2.35f, NativeScenePowerMotion.xrayChargeWave(0, 0, 6), .0001f);
        assertEquals(1f, NativeScenePowerMotion.xrayChargeWave(0, 3, 6), .0001f);
        assertEquals(2.35f, NativeScenePowerMotion.xrayChargeWave(1f / 3, 1, 6), .0001f);
        assertEquals(2.10f, NativeScenePowerMotion.xrayEdgeBlink((float) Math.PI / 14), .0001f);
        assertEquals(.08f, NativeScenePowerMotion.xrayEdgeBlink((float) Math.PI * 3 / 14), .0001f);
    }

    @Test public void xrayCircularRingUsesIndependentTimingForSizeAndOpacity() {
        float sizePeak = 1 / (4 * .26f);
        float opacityPeak = 1 / (4 * .48f);
        assertEquals(2 * 2.85f * 1.12f, NativeScenePowerMotion.xrayRingDiameter(sizePeak), .0001f);
        assertTrue(NativeScenePowerMotion.xrayRingDiameter(opacityPeak) < NativeScenePowerMotion.xrayRingDiameter(sizePeak));
        assertEquals(.5f, NativeScenePowerMotion.xrayRingOpacity(opacityPeak), .0001f);
        assertEquals(.36f, NativeScenePowerMotion.xrayRingOpacity(opacityPeak * 3), .0001f);
    }

    @Test public void tireBandScrollWrapsWithoutRotatingTheFade() {
        assertEquals(.75f, NativeScenePowerMotion.xrayTirePhase(-1.25f), 0);
        assertEquals(.125f, NativeScenePowerMotion.xrayTirePhase(2.125f), 0);
        assertEquals(0, NativeScenePowerMotion.xrayTirePhase(99f), 0);
        assertEquals(0, NativeScenePowerMotion.xrayTireBandContact(-1), 0);
        assertEquals(1, NativeScenePowerMotion.xrayTireBandContact(1), 0);
    }
}
