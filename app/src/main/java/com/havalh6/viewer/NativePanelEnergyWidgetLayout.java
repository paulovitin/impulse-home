package com.havalh6.viewer;

/** The positions and contents of the original Consumo widget sizes. */
enum NativePanelEnergyWidgetLayout {
    COMPACT(false, false, false, false, false),
    TALL(true, true, false, false, false),
    WIDE(true, false, false, false, false),
    THREE_COLUMNS(true, true, true, false, true),
    SQUARE(true, true, true, false, true),
    LARGE(true, true, true, true, true);

    final boolean chart, levels, tripTotals, levelsTogether, chartHeading;

    NativePanelEnergyWidgetLayout(boolean chart, boolean levels, boolean tripTotals,
                                 boolean levelsTogether, boolean chartHeading) {
        this.chart = chart;
        this.levels = levels;
        this.tripTotals = tripTotals;
        this.levelsTogether = levelsTogether;
        this.chartHeading = chartHeading;
    }

    static NativePanelEnergyWidgetLayout of(int columns, int rows) {
        if (columns == 1) return rows == 1 ? COMPACT : TALL;
        if (rows == 1) return columns == 2 ? WIDE : THREE_COLUMNS;
        return columns == 2 ? SQUARE : LARGE;
    }
}
