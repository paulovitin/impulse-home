package com.havalh6.viewer;

/** The five size presets in the original widget catalogue. */
enum NativePanelRangeWidgetLayout {
    COMPACT, INLINE, STACKED, TALL, FULL;

    static NativePanelRangeWidgetLayout of(int columns, int rows) {
        if (rows >= 2 && columns >= 2) return columns >= 3 ? FULL : TALL;
        if (columns == 2 && rows == 1) return INLINE;
        return columns == 1 && rows == 1 ? COMPACT : STACKED;
    }

    boolean tall() { return this == TALL || this == FULL; }
    boolean historyShortcut() { return this == FULL; }
    boolean showsCapacity() { return this == FULL; }
}
