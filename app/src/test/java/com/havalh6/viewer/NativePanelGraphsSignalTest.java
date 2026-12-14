package com.havalh6.viewer;

import org.junit.Test;
import static org.junit.Assert.*;

public class NativePanelGraphsSignalTest {
    @Test public void spectrumPreviewMatchesTheBrowserAcrossBandsFramesAndPanes() {
        // _stepVizBars at 40 kW, with the native 66 ms frame interval.
        NativePanelGraphsViz.PreviewSpectrum first = new NativePanelGraphsViz.PreviewSpectrum();
        NativePanelGraphsViz.PreviewSpectrum second = new NativePanelGraphsViz.PreviewSpectrum();
        first.update(1200, 0, true, 40);
        second.update(1200, 1, true, -40);
        assertEquals(72, first.bars.length);
        assertEquals(.14721619f, first.bars[0], .000001f);
        assertEquals(.15925744f, first.bars[24], .000001f);
        assertEquals(.10472366f, first.bars[55], .000001f);
        assertEquals(.02563527f, first.bars[71], .000001f);
        assertEquals(.10795013f, second.bars[24], .000001f);
        for (int i = 1; i <= 3; i++) first.update(1200 + 66L * i, 0, true, 40);
        assertEquals(.32245823f, first.bars[0], .000001f);
        assertEquals(.26231616f, first.bars[24], .000001f);
        assertEquals(.20551829f, first.bars[55], .000001f);
        assertEquals(.04850899f, first.bars[71], .000001f);
        assertEquals(.04868959f * .972f, first.peaks[71], .000001f);
        first.reset();
        first.update(1200, 0, true, 40);
        assertEquals(.14721619f, first.bars[0], .000001f);
        assertEquals(first.bars[0], first.peaks[0], 0);
    }

    @Test public void liveCaptureAndOtherPresetsKeepTheirNativeBands() {
        assertTrue(NativePanelGraphsViz.PreviewSpectrum.active(0, false, true));
        assertTrue(NativePanelGraphsViz.PreviewSpectrum.active(1, false, true));
        assertFalse(NativePanelGraphsViz.PreviewSpectrum.active(0, true, true));
        assertFalse(NativePanelGraphsViz.PreviewSpectrum.active(1, false, false));
        assertFalse(NativePanelGraphsViz.PreviewSpectrum.active(2, false, true));
    }

    @Test public void matchesBrowserTrackColorsAndBarGradients() {
        // _hashHue operates on UTF-16 code units, including both halves of a surrogate pair.
        assertEquals(56, NativePanelGraphsViz.trackHue("Faixa A\u0001Artista"));
        assertEquals(69, NativePanelGraphsViz.trackHue("Faixa B\u0001Artista"));
        assertEquals(124, NativePanelGraphsViz.trackHue("Canção \ud83c\udfb5\u0001Banda"));
        assertEquals(70f, NativePanelGraphsViz.barHueShift(23, 24, false), 0);
        assertEquals(45f, NativePanelGraphsViz.barHueShift(12, 24, true), 0);
        assertEquals(0f, NativePanelGraphsViz.barHueShift(0, 1, false), 0);
    }

    @Test public void playbackPreviewRespondsToPackPowerInBothDirections() {
        float idle = NativePanelGraphsViz.preview(1, 100, true, 0);
        float half = NativePanelGraphsViz.preview(1, 100, true, 40);
        float full = NativePanelGraphsViz.preview(1, 100, true, 80);
        assertTrue(idle < half && half < full);
        assertEquals(half, NativePanelGraphsViz.preview(1, 100, true, -40), 0);
        assertEquals(full, NativePanelGraphsViz.preview(1, 100, true, 120), 0);
        assertEquals(idle, NativePanelGraphsViz.preview(1, 100, true, Double.NaN), 0);
    }

    @Test public void lastIdleFrameSettlesBarsAndPeaksBeforePlaybackResumes() {
        float[] bars = {0}, peaks = {0};
        float quiet = .035f;
        NativePanelGraphsViz.stepBar(bars, peaks, 0, 1, true);
        assertEquals(.62f, bars[0], .0001f);
        NativePanelGraphsViz.stepBar(bars, peaks, 0, quiet, false);
        assertEquals(quiet, bars[0], 0);
        assertEquals(quiet, peaks[0], 0);
        NativePanelGraphsViz.stepBar(bars, peaks, 0, 1, true);
        assertTrue(bars[0] > quiet && bars[0] < 1f);
        assertEquals(bars[0], peaks[0], 0);
    }

    @Test public void randomVisualizerChangesWithTheTrackAndBoundsPreviewLevels() {
        NativePanelGraphsViz.Preset preset = new NativePanelGraphsViz.Preset(new java.util.Random(42));
        int first = preset.resolve(15, "Faixa A");
        assertEquals(first, preset.resolve(15, "Faixa A"));
        assertEquals(first, preset.resolve(15, ""));
        assertNotEquals(first, preset.resolve(15, "Faixa B"));
        assertEquals(7, preset.resolve(7, "Faixa B"));
        assertTrue(NativePanelGraphsViz.trackHue("Faixa A") >= 0);
        assertEquals(-1, NativePanelGraphsViz.trackHue(""));
        assertEquals(0, NativePanelGraphsViz.level(Float.NaN), 0);
        assertEquals(1, NativePanelGraphsViz.level(Float.POSITIVE_INFINITY), 0);
        assertEquals(.035f, NativePanelGraphsViz.preview(3, 0, false, Double.NaN), 0);
        for (int i = 0; i < 72; i++) assertTrue(NativePanelGraphsViz.preview(i, 10_000, true, 120) <= 1);
    }

    @Test public void boundsTrailBuffersAndRejectsIdleOrStalePackMotion() {
        assertEquals(1f, NativePanelGraphsViz.trailScale(120, 60), .0001f);
        assertEquals(0f, NativePanelGraphsViz.trailScale(0, 120), 0);
        for (int[] bounds : new int[][]{{1920, 720}, {400, 180}, {256, 256}, {1000, 40}, {7, 1400}}) {
            float scale = NativePanelGraphsViz.trailScale(bounds[0], bounds[1]);
            int w = (int) (bounds[0] * scale), h = (int) (bounds[1] * scale);
            assertTrue(w <= 256 && h <= 256);
            assertTrue(w * h <= 24_576);
        }
        assertFalse(NativePanelGraphsViz.hasPowerPreview(0, .1f));
        assertFalse(NativePanelGraphsViz.hasPowerPreview(2500, 20));
        assertFalse(NativePanelGraphsViz.hasPowerPreview(1, Float.NaN));
        assertTrue(NativePanelGraphsViz.hasPowerPreview(2400, -3));
    }

    @Test public void appliesTheOriginalFeedbackFamilies() {
        assertEquals(.93f, NativePanelGraphsViz.fade(10), .0001f);
        assertEquals(.82f, NativePanelGraphsViz.fade(6), .0001f);
        assertEquals(.82f, NativePanelGraphsViz.fade(13), .0001f);
        assertEquals(.84f, NativePanelGraphsViz.fade(8), .0001f);
        assertEquals(.80f, NativePanelGraphsViz.fade(9), .0001f);
        assertEquals(.72f, NativePanelGraphsViz.fade(11), .0001f);
        assertEquals(.55f, NativePanelGraphsViz.fade(0), .0001f);
        assertEquals(1.05f, NativePanelGraphsViz.zoom(6, 1), .0001f);
        assertTrue(NativePanelGraphsViz.rotation(10, 1) > NativePanelGraphsViz.rotation(10, 0));
        assertEquals(0f, NativePanelGraphsViz.rotation(0, 1), 0);
    }

    @Test public void convertsRunningFuelRatesWithoutTreatingIdleAsDriving() {
        assertEquals(12.5, NativePanelGraphsSignal.fuel("{1,8}", false), .0001);
        assertEquals(12.5, NativePanelGraphsSignal.fuel("{1,8}", true), .0001);
        assertEquals(8, NativePanelGraphsSignal.fuel("8", true), .0001);
        assertEquals(0, NativePanelGraphsSignal.fuel("{4,2}", false), .0001);
        assertTrue(Double.isNaN(NativePanelGraphsSignal.fuel("{2,8}", false)));
        assertTrue(Double.isNaN(NativePanelGraphsSignal.fuel("1023", true)));
        assertTrue(Double.isNaN(NativePanelGraphsSignal.fuel("{1,65535}", false)));
    }

    @Test public void derivesSignedPackEnergyWithLowSpeedFadeAndSmoothing() {
        assertEquals(20, NativePanelGraphsSignal.electric(12, 60, Double.NaN), .0001);
        assertEquals(-10, NativePanelGraphsSignal.electric(-6, 60, Double.NaN), .0001);
        assertEquals(17, NativePanelGraphsSignal.electric(-6, 60, 200d / 7), .0001);
        assertEquals(6.25, NativePanelGraphsSignal.electric(1, 5, Double.NaN), .0001);
        assertEquals(0, NativePanelGraphsSignal.electric(2, 0, Double.NaN), .0001);
        assertTrue(Double.isNaN(NativePanelGraphsSignal.electric(1, Double.NaN, 12)));
    }
}
