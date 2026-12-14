package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

public class NativeDesktopEditorWallpaperGridTest {
    @Test public void theDesktopPopupUsesAllAvailableColumnsAndKeepsWidePreviews() {
        NativeDesktopEditorWallpaperGrid grid = new NativeDesktopEditorWallpaperGrid(752, 130, 10);
        assertEquals(5, grid.columns);
        assertEquals(142, grid.tileWidth);
        assertEquals(80, grid.tileHeight);
        assertTrue(grid.columns * grid.tileWidth + (grid.columns - 1) * 10 <= 752);
    }

    @Test public void aNewColumnRequiresItsMinimumWidthPlusTheGap() {
        NativeDesktopEditorWallpaperGrid below = new NativeDesktopEditorWallpaperGrid(409, 130, 10);
        NativeDesktopEditorWallpaperGrid at = new NativeDesktopEditorWallpaperGrid(410, 130, 10);
        assertEquals(2, below.columns);
        assertEquals(3, at.columns);
        assertEquals(130, at.tileWidth);
    }

    @Test public void narrowPopupKeepsOneColumnWithoutHorizontalOverflow() {
        NativeDesktopEditorWallpaperGrid grid = new NativeDesktopEditorWallpaperGrid(90, 130, 10);
        assertEquals(1, grid.columns);
        assertEquals(90, grid.tileWidth);
        assertEquals(51, grid.tileHeight);
    }
}
