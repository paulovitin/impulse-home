package com.havalh6.viewer;

/** The widget shape determines how artwork, transport and lyrics fit together. */
final class NativePanelMediaViewLayout {
    final boolean compact;
    final boolean split;
    final int padding;
    final int button;
    final int title;
    final int lyric;
    final int currentLyric;
    final int lyricGap;
    final int bannerHeight;

    NativePanelMediaViewLayout(int columns, int rows) {
        compact = columns == 1 && rows == 1;
        split = columns >= 2 && rows == 1;
        boolean large = columns >= 3;
        padding = compact ? 9 : columns == 1 ? 10 : split && !large ? 11 : 12;
        button = compact ? 42 : columns == 1 ? 38 : split ? (large ? 44 : 40) : (large ? 52 : 48);
        title = compact ? 13 : columns == 1 ? (rows >= 3 ? 17 : 14) : split ? (large ? 17 : 16) : (large ? 21 : 18);
        lyric = rows == 1 ? (large ? 13 : 11) : columns == 1 ? 15 : large ? 21 : 18;
        currentLyric = rows == 1 ? (large ? 18 : 15) : columns == 1 ? 20 : large ? 31 : 26;
        lyricGap = rows == 1 ? 3 : columns == 1 ? 6 : large ? 9 : 8;
        bannerHeight = rows >= 3 ? 170 : 140;
    }

    int artWidth(int width, int height, int minControls) {
        // Retain a square cover when the transport row still fits beside it.
        return split ? Math.min(height, Math.max(Math.round(width * .36f), width - minControls)) : width;
    }

    int artHeight(int height, int desiredBanner, boolean lyrics) {
        return !split && lyrics ? Math.min(desiredBanner, height / 2) : height;
    }

    boolean showLyrics(boolean open) { return !compact && open; }

    boolean showProgress(boolean track, long duration, boolean lyrics) {
        return track && duration > 0 && !lyrics;
    }

    int buttonWidth(int available, int desired, int playExtra, int lyricsWidth, int gap) {
        if (compact) return Math.max(1, Math.min(desired, available - playExtra));
        return Math.max(1, Math.min(desired, (available - playExtra - lyricsWidth - 3 * gap) / 3));
    }
}
