package com.havalh6.viewer;

import android.view.View;
import android.view.ViewGroup;

/** Lays out direct choices at readable widths without rebuilding during resize or scrolling. */
final class NativePanelGraphsChips extends ViewGroup {
    private final int minimum, limit, gap;
    private final int[] rowHeights = new int[16];
    private int columns;

    NativePanelGraphsChips(NativePanels ui, int minimum, int limit) {
        super(ui.context);
        this.minimum = ui.dp(minimum);
        this.limit = limit;
        gap = ui.dp(4);
    }

    static int columns(int width, int minimum, int gap, int limit) {
        return Math.max(1, Math.min(limit, (width + gap) / Math.max(1, minimum + gap)));
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int count = getChildCount();
        columns = columns(width, minimum, gap, Math.min(limit, count));
        int rows = (count + columns - 1) / columns;
        int height = gap * Math.max(0, rows - 1);
        for (int r = 0; r < rows; r++) {
            int first = r * columns, end = Math.min(count, first + columns);
            int rowHeight = 0;
            for (int i = first; i < end; i++) {
                View cell = getChildAt(i);
                int index = i - first;
                int cellWidth = edge(width, index + 1) - edge(width, index) - gap;
                cell.measure(MeasureSpec.makeMeasureSpec(Math.max(0, cellWidth), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                rowHeight = Math.max(rowHeight, cell.getMeasuredHeight());
            }
            rowHeights[r] = rowHeight;
            height += rowHeight;
        }
        setMeasuredDimension(resolveSize(width, widthSpec), resolveSize(height, heightSpec));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int width = r - l, y = 0, count = getChildCount();
        for (int i = 0; i < count; i++) {
            int column = i % columns, row = i / columns;
            int x = edge(width, column);
            View cell = getChildAt(i);
            cell.layout(x, y, x + cell.getMeasuredWidth(), y + rowHeights[row]);
            if (column == columns - 1) y += rowHeights[row] + gap;
        }
    }

    private int edge(int width, int column) { return (width + gap) * column / columns; }
}
