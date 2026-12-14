package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativePanelPowerPackTest {
    @Test public void standardPackReservesItsTopForTheLabelAndFillsTenModulesBottomUp() {
        NativePanelPowerPack pack = new NativePanelPowerPack(new float[]{100, 300, 128, 160});
        assertFalse(pack.labelPlate);
        assertEquals(10, pack.cellY.length);
        for (int i = 0; i < 10; i += 2) {
            assertEquals(pack.cellY[i], pack.cellY[i + 1], .001);
            assertTrue(pack.cellX[i] + pack.cellWidth < pack.cellX[i + 1]);
            if (i > 0) assertTrue(pack.cellY[i] + pack.cellHeight < pack.cellY[i - 2]);
        }
        assertTrue(pack.cellY[8] > pack.captionY);
        assertEquals(164, pack.cx, .001);
    }

    @Test public void compactPackCarriesTheLabelOnAnExternalPlate() {
        NativePanelPowerPack pack = new NativePanelPowerPack(new float[]{150, 454, 61, 65});
        assertTrue(pack.labelPlate);
        assertEquals(429, pack.labelY, .001);
        assertEquals(443, pack.captionY, .001);
        assertTrue(pack.cellY[8] > 454);
        assertTrue(pack.cellHeight > 0);
    }

    @Test public void onlyAFullPluggedPackReceivesTheFullChargeCaption() {
        assertEquals("CARREGADA", NativePanelPowerPack.caption(true, false, 100));
        assertEquals("CARREGANDO", NativePanelPowerPack.caption(true, false, Double.NaN));
        assertEquals("CARREGANDO", NativePanelPowerPack.caption(false, true, 56));
        assertEquals("BATERIA DE ALTA TENSÃO", NativePanelPowerPack.caption(false, false, 100));
    }

    @Test public void bandCrossesAllCellsInSixteenEvenSteps() {
        NativePanelPowerPack pack = new NativePanelPowerPack(new float[]{100, 300, 128, 160});
        assertEquals(pack.cellY[8], pack.top, .001);
        assertEquals(pack.cellY[0] + pack.cellHeight, pack.bottom, .001);
        assertEquals(pack.bottom, pack.sweepTop(149), .001);
        assertEquals(pack.bottom - (pack.bottom - pack.top + pack.band) / 16, pack.sweepTop(150), .001);
        assertEquals(pack.bottom, pack.sweepTop(2400), .001);
        assertEquals(pack.sweepTop(1200), pack.sweepTop(1349), .001);
    }

    @Test public void highlightUsesStepsBetweenEachPairOfKeyframes() {
        assertEquals(0, NativePanelPowerPack.wave(9, -1, 0, 4), .0001);
        assertEquals(.5 / 16, NativePanelPowerPack.wave(10, -1, 0, 4), .0001);
        assertEquals(.5, NativePanelPowerPack.wave(181 + 110, -1, 1, 4), .0001);
        assertEquals(.5 * 15 / 16, NativePanelPowerPack.wave(182 + 110, -1, 1, 4), .0001);
        assertEquals(0, NativePanelPowerPack.wave(512 + 110, -1, 1, 4), .0001);
        assertEquals(1, NativePanelPowerPack.boundaryGain(849), .0001);
    }
}
