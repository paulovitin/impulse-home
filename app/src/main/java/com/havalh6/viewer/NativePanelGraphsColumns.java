package com.havalh6.viewer;

import android.view.View;
import android.widget.LinearLayout;

/** Keeps the preview or the second axis beside the first while both can still be read. */
final class NativePanelGraphsColumns extends LinearLayout {
    private final LayoutParams leading, trailing;
    private final int cutoff, gap, leadingHeight;
    private final float leadingWeight, trailingWeight;
    private boolean side;

    NativePanelGraphsColumns(NativePanels ui, View first, View second, int cutoff, int gap, int firstHeight, float firstWeight) {
        super(ui.context);
        this.cutoff = ui.dp(cutoff);
        this.gap = ui.dp(gap);
        leadingHeight = firstHeight < 0 ? firstHeight : ui.dp(firstHeight);
        leadingWeight = firstWeight;
        trailingWeight = 1 - firstWeight;
        setOrientation(VERTICAL);
        setBaselineAligned(false);
        leading = new LayoutParams(-1, leadingHeight);
        trailing = new LayoutParams(-1, -2);
        trailing.topMargin = this.gap;
        addView(first, leading);
        addView(second, trailing);
    }

    @Override protected void onMeasure(int width, int height) {
        boolean beside = MeasureSpec.getSize(width) >= cutoff;
        if (side != beside) {
            side = beside;
            setOrientation(side ? HORIZONTAL : VERTICAL);
            leading.width = trailing.width = side ? 0 : -1;
            leading.weight = side ? leadingWeight : 0;
            trailing.weight = side ? trailingWeight : 0;
            trailing.leftMargin = side ? gap : 0;
            trailing.topMargin = side ? 0 : gap;
        }
        super.onMeasure(width, height);
    }
}
