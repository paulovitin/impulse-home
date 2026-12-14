package com.havalh6.viewer;

import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.Button;
import android.widget.TextView;

/** A compact choice in an energy segmented control. */
final class NativePanelEnergySegment extends TextView {
    private final NativePanels ui;
    private int color, fill;
    private boolean headerTab;

    NativePanelEnergySegment(NativePanels ui, String label, Runnable click) {
        super(ui.context);
        this.ui = ui;
        setText(label);
        setTextSize(12);
        setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        setGravity(Gravity.CENTER);
        setLetterSpacing(.04f);
        setSingleLine(true);
        setAllCaps(true);
        setEllipsize(TextUtils.TruncateAt.END);
        setPaddingRelative(ui.dp(12), 0, ui.dp(12), 0);
        setMinHeight(ui.dp(36));
        setFocusable(true);
        setOnClickListener(v -> { if (isEnabled()) click.run(); });
    }

    void setHeaderTab(boolean headerTab) { this.headerTab = headerTab; }

    void display(boolean selected) {
        if (isSelected() != selected) setSelected(selected);
        int nextColor = selected ? ui.accent() : ui.ink();
        int nextFill = selected ? (ui.night() ? 0x26ffffff : 0x202e485c)
                : headerTab ? (ui.night() ? 0x0dffffff : 0x0c2e485c) : 0;
        if (color != nextColor) {
            color = nextColor;
            setTextColor(color);
        }
        if (getBackground() == null || fill != nextFill) {
            fill = nextFill;
            RippleDrawable background = new RippleDrawable(ColorStateList.valueOf(0x50718b9d),
                    ui.box(fill, 0, 11), ui.box(0xffffffff, 0, 11));
            setBackground(background);
        }
    }

    @Override public CharSequence getAccessibilityClassName() { return Button.class.getName(); }
}
