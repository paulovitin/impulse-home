package com.havalh6.viewer;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class NativeDesktopStoreTest {
    @Test public void boardRejectsCollisionsButAllowsMovingThroughOwnFootprint() {
        NativeDesktopStore.Widget large = widget("range", 0, 0, 3, 2);
        NativeDesktopStore.Widget wide = widget("media", 4, 1, 2, 1);
        List<NativeDesktopStore.Widget> placed = Arrays.asList(large, wide);

        assertFalse(NativeDesktopStore.fits(placed, 1, 0, large.size, null));
        assertTrue(NativeDesktopStore.fits(placed, 1, 0, large.size, large));
        assertFalse(NativeDesktopStore.fits(placed, 2, 0, large.size, large));
        assertFalse(NativeDesktopStore.fits(placed, 6, 0, wide.size, wide));
        assertFalse(NativeDesktopStore.fits(placed, 4, -1, wide.size, wide));
    }

    @Test public void firstFreeSpotPacksFromTheLeftAndTestsBothRows() {
        NativeDesktopStore.Widget top = widget("clock", 0, 0, 2, 1);
        NativeDesktopStore.Widget bottom = widget("media", 1, 1, 2, 1);
        List<NativeDesktopStore.Widget> placed = Arrays.asList(top, bottom);

        assertArrayEquals(new int[]{0, 1}, NativeDesktopStore.freeSpot(placed, new NativeDesktopStore.Size(1, 1)));
        assertArrayEquals(new int[]{3, 0}, NativeDesktopStore.freeSpot(placed, new NativeDesktopStore.Size(2, 2)));
        assertNull(NativeDesktopStore.freeSpot(placed, new NativeDesktopStore.Size(5, 1)));
    }

    @Test public void carFramesInRightmostFreeRunRegardlessOfWidgetRow() {
        NativeDesktopStore.Widget left = widget("range", 0, 1, 2, 1);
        NativeDesktopStore.Widget right = widget("media", 5, 0, 1, 1);
        assertArrayEquals(new int[]{2, 5}, NativeDesktopStore.carColumns(Arrays.asList(left, right)));
        assertArrayEquals(new int[]{2, 6}, NativeDesktopStore.carColumns(Collections.singletonList(left)));
        assertArrayEquals(new int[]{0, 6}, NativeDesktopStore.carColumns(Collections.emptyList()));

        NativeDesktopStore.Widget centre = widget("status", 2, 0, 3, 2);
        assertArrayEquals(new int[]{0, 6}, NativeDesktopStore.carColumns(Arrays.asList(left, centre, right)));
    }

    @Test public void catalogConstrainsRestoredFootprintAndSharesDrivingDestination() {
        List<NativeDesktopStore.Size> sizes = NativeDesktopStore.WIDGETS.get("navigation").sizes;
        assertSame(sizes.get(1), NativeDesktopStore.closestSize(sizes, 3, 2));
        assertSame(sizes.get(0), NativeDesktopStore.closestSize(sizes, 1, 2));
        assertEquals(11, NativeDesktopStore.WIDGETS.size());
        assertEquals("driving", NativeDesktopStore.CARDS.get("regen").workspace);
        assertEquals(NativeDesktopStore.CARDS.get("driveMode").workspace, NativeDesktopStore.CARDS.get("powerMode").workspace);
        assertEquals("toggleCenterFill", NativeDesktopStore.CARDS.get("wallpaper").iconAction);
    }

    @Test public void theConsumptionWorkspaceUsesFourColumnsAndBothRows() {
        List<NativeDesktopStore.Size> allowed = NativeDesktopStore.WIDGETS.get("consumption").sizes;
        NativeDesktopStore.Size workspace = NativeDesktopStore.closestSize(allowed, 4, 2);
        assertEquals("4 × 2", workspace.label());
        NativeDesktopStore.Widget clock = widget("clock", 4, 0, 2, 1);
        assertArrayEquals(new int[]{0, 0}, NativeDesktopStore.freeSpot(Collections.singletonList(clock), workspace));
        assertFalse(NativeDesktopStore.fits(Collections.singletonList(clock), 1, 0, workspace, null));
        assertFalse(NativeDesktopStore.fits(Collections.emptyList(), 0, 1, workspace, null));
        assertFalse(NativeDesktopStore.fits(Collections.emptyList(), 3, 0, workspace, null));
        NativeDesktopStore.Widget trip = widget("consumption", 0, 0, 4, 2);
        assertTrue(NativeDesktopStore.fits(Collections.singletonList(trip), 2, 0, workspace, trip));
        assertArrayEquals(new int[]{4, 6}, NativeDesktopStore.carColumns(Collections.singletonList(trip)));
        for (NativeDesktopStore.Kind kind : NativeDesktopStore.WIDGETS.values()) {
            if (!"consumption".equals(kind.id)) assertTrue(NativeDesktopStore.closestSize(kind.sizes, 4, 2).w <= 3);
        }
    }

    @Test public void automaticThemeUsesContrastAndKeepsMixedOnSceneLighting() {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        NativeDesktopStore.put(store.options, "dayBg", "#111111");
        NativeDesktopStore.put(store.options, "nightBg", "#eeeeee");
        assertFalse(store.lightTheme("auto", "mixed", false, false));
        assertTrue(store.lightTheme("auto", "car", true, null));
        assertFalse(store.lightTheme("dark", "wallpaper", false, false));
        assertTrue(store.lightTheme("light", "wallpaper", true, true));
    }

    @Test public void wallpaperAutoThemeUsesConfiguredBackdropUntilImageIsSampled() {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        assertFalse(store.lightTheme("auto", "wallpaper", false, null));
        assertTrue(store.lightTheme("auto", "wallpaper", true, null));

        NativeDesktopStore.put(store.options, "dayBg", "#111111");
        NativeDesktopStore.put(store.options, "nightBg", "#eeeeee");
        assertTrue(store.lightTheme("auto", "wallpaper", false, null));
        assertFalse(store.lightTheme("auto", "wallpaper", true, null));
        assertFalse(store.lightTheme("auto", "wallpaper", false, true));
        assertTrue(store.lightTheme("auto", "wallpaper", true, false));
    }

    @Test public void wallpaperBackdropUsesWebLuminanceThreshold() {
        NativeDesktopStore store = new NativeDesktopStore("", "", "");
        NativeDesktopStore.put(store.options, "dayBg", "#727272");
        assertTrue(store.lightTheme("auto", "wallpaper", false, null));
        NativeDesktopStore.put(store.options, "dayBg", "#737373");
        assertFalse(store.lightTheme("auto", "wallpaper", false, null));
    }

    @Test public void aDarkThemeLiftsBlackAccentsWithoutChangingReadablePresets() {
        assertEquals(0xffb3b3b3, NativeDesktopStore.readableAccent(0xff000000));
        assertEquals(0xff2aa7b7, NativeDesktopStore.readableAccent(0xff2aa7b7));
        String[] pair = NativeDesktopStore.accentPair("#808080");
        assertTrue(NativeDesktopStore.validColor(pair[0]));
        assertTrue(NativeDesktopStore.validColor(pair[1]));
        assertTrue(Integer.parseInt(pair[0].substring(1), 16) > Integer.parseInt(pair[1].substring(1), 16));
    }

    private static NativeDesktopStore.Widget widget(String type, int x, int y, int w, int h) {
        return new NativeDesktopStore.Widget("w-" + type, type, x, y, new NativeDesktopStore.Size(w, h), null);
    }
}
