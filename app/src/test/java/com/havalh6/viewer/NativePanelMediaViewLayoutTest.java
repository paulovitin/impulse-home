package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativePanelMediaViewLayoutTest {
    @Test public void shortWideWidgetsKeepASquareOrCappedArtworkAndRoomForFourControls() {
        NativePanelMediaViewLayout split = new NativePanelMediaViewLayout(2, 1);
        assertTrue(split.split);
        assertEquals(144, split.artWidth(400, 180, 256));
        assertEquals(230, split.artWidth(552, 230, 256));
        assertEquals(460, split.artWidth(1104, 460, 512));
        assertEquals(180, split.artWidth(600, 180, 256));
        assertEquals(180, split.artHeight(180, 140, true));
        int available = 400 - split.artWidth(400, 180, 256) - 2 * split.padding;
        int button = split.buttonWidth(available, split.button, 8, 48, 10);
        assertEquals(40, button);
        assertTrue(3 * button + 8 + 48 + 3 * 10 <= available);
    }

    @Test public void theCoverBecomesABannerOnlyWhenDisplayingLyrics() {
        NativePanelMediaViewLayout tall = new NativePanelMediaViewLayout(1, 2);
        assertFalse(tall.split);
        assertEquals(198, tall.artWidth(198, 356, 256));
        assertEquals(356, tall.artHeight(356, 140, false));
        assertEquals(140, tall.artHeight(356, 140, true));
        assertEquals(120, tall.artHeight(240, 140, true));
        assertEquals(20, tall.currentLyric);
        assertEquals(26, new NativePanelMediaViewLayout(2, 2).currentLyric);
        assertEquals(31, new NativePanelMediaViewLayout(3, 2).currentLyric);
        int available = 198 - 2 * tall.padding;
        int button = tall.buttonWidth(available, tall.button, 8, 48, 6);
        assertTrue(button < tall.button);
        assertTrue(3 * button + 8 + 48 + 3 * 6 <= available);
    }

    @Test public void onlyLargerWidgetsOpenLyricsAndReadoutsRequireAKnownDuration() {
        NativePanelMediaViewLayout compact = new NativePanelMediaViewLayout(1, 1);
        NativePanelMediaViewLayout wide = new NativePanelMediaViewLayout(2, 1);
        assertFalse(compact.showLyrics(true));
        assertTrue(wide.showLyrics(true));
        assertFalse(wide.showLyrics(false));
        assertFalse(wide.showProgress(false, 90_000, false));
        assertFalse(wide.showProgress(true, 0, false));
        assertFalse(wide.showProgress(true, 90_000, true));
        assertTrue(wide.showProgress(true, 90_000, false));
        assertTrue(compact.showProgress(true, 90_000, false));
    }
}
