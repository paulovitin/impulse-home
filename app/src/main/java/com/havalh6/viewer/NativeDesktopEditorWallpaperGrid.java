package com.havalh6.viewer;

/** Geometry for the wallpaper picker's independently scrolling thumbnail grid. */
final class NativeDesktopEditorWallpaperGrid {
    static final int VIEWPORT_HEIGHT_DP = 236;
    static final int MIN_TILE_WIDTH_DP = 130;
    static final int GAP_DP = 10;

    final int columns;
    final int tileWidth;
    final int tileHeight;

    NativeDesktopEditorWallpaperGrid(int availableWidth, int minimumTileWidth, int gap) {
        columns = Math.max(1, (availableWidth + gap) / (minimumTileWidth + gap));
        tileWidth = Math.max(1, (availableWidth - (columns - 1) * gap) / columns);
        tileHeight = Math.max(1, Math.round(tileWidth * 9f / 16f));
    }
}
