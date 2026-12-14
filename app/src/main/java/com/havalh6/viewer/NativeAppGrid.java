package com.havalh6.viewer;

import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.DrawableWrapper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.GridView;
import android.widget.TextView;

import java.util.Collections;
import java.util.List;
import java.util.function.Consumer;

/** A shared installed-app catalog with independent scroll positions in each window. */
final class NativeAppGrid extends BaseAdapter {
    private final NativeHome home;
    private final String selectedPackage;
    private boolean light;
    private int accent;
    private List<MainActivity.CatalogApp> items = Collections.emptyList();

    NativeAppGrid(NativeHome home, String selectedPackage) {
        this.home = home;
        this.selectedPackage = selectedPackage;
        light = home.desktop.isLightTheme();
        accent = selectedPackage == null ? 0 : home.desktop.accentColor();
    }

    void theme(boolean light, int accent) {
        if (this.light == light && this.accent == accent) return;
        this.light = light;
        this.accent = accent;
        notifyDataSetChanged();
    }

    GridView create(String description, Consumer<MainActivity.CatalogApp> choose) {
        GridView grid = new GridView(home.activity);
        grid.setContentDescription(description);
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setColumnWidth(home.dp(84));
        grid.setHorizontalSpacing(home.dp(8));
        grid.setVerticalSpacing(home.dp(10));
        grid.setPadding(home.dp(2), home.dp(2), home.dp(2), home.dp(8));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setAdapter(this);
        grid.setOnItemClickListener((parent, view, position, id) -> choose.accept(getItem(position)));
        return grid;
    }

    void update(List<MainActivity.CatalogApp> apps) {
        items = apps;
        notifyDataSetChanged();
    }

    @Override public int getCount() { return items.size(); }
    @Override public MainActivity.CatalogApp getItem(int index) { return items.get(index); }
    @Override public long getItemId(int index) { return index; }

    @Override public View getView(int index, View recycled, ViewGroup parent) {
        GridView grid = (GridView) parent;
        TextView label = (TextView) recycled;
        if (label == null) {
            label = home.text("", 9);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setCompoundDrawablePadding(home.dp(6));
            label.setMaxLines(2);
            label.setIncludeFontPadding(false);
            label.setLetterSpacing(.04f);
            label.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
            label.setClipToOutline(true);
        }
        MainActivity.CatalogApp app = getItem(index);
        label.setText(app.label.isEmpty() ? app.packageName : app.label);
        Drawable icon = app.icon;
        if (icon != null && icon.getConstantState() != null)
            icon = icon.getConstantState().newDrawable(parent.getResources());
        if (icon == null) icon = parent.getContext().getPackageManager().getDefaultActivityIcon();
        int size = home.dp(52);
        icon = new PickerIcon(icon, size, home.dp(12));
        icon.setBounds(0, 0, size, size);
        label.setCompoundDrawables(null, icon, null, null);
        // GridView uses the final child's height for the whole row. Reserve a
        // second line for every cell if any label in this row wraps.
        int columns = Math.max(1, grid.getNumColumns());
        int row = index - index % columns;
        int pad = Math.max(home.dp(4), (grid.getColumnWidth() - home.dp(76) + 1) / 2);
        label.setPadding(pad, home.dp(8), pad, home.dp(8));
        int width = grid.getColumnWidth() - 2 * pad;
        int height = 85;
        for (int i = row; i < Math.min(items.size(), row + columns); i++) {
            MainActivity.CatalogApp entry = items.get(i);
            if (label.getPaint().measureText(entry.label.isEmpty() ? entry.packageName : entry.label) > width) {
                height = 96;
                break;
            }
        }
        label.setMinHeight(home.dp(height));
        boolean active = selectedPackage != null && selectedPackage.equals(app.packageName);
        int ink = light ? 0xe6172533 : 0xe6edf5fa;
        if (label.getBackground() == null || label.isActivated() != active
                || label.getCurrentTextColor() != ink) {
            label.setActivated(active);
            label.setTextColor(ink);
            NativeFrostSurface tile = new NativeFrostSurface(light, false, home.dp(10), 0,
                    light ? 0xebf7fafc : 0x9e0e141b);
            label.setBackground(tile);
        }
        // The selected app can keep the same label and theme while Sport/Eco changes its outline.
        if (active) ((NativeFrostSurface) label.getBackground()).setStroke(home.dp(2), accent);
        return label;
    }

    /** Clip the existing icon so the picker never needs a second bitmap per app. */
    private static final class PickerIcon extends DrawableWrapper {
        private final Path outline = new Path();

        PickerIcon(Drawable icon, int size, int radius) {
            super(icon);
            outline.addRoundRect(0, 0, size, size, radius, radius, Path.Direction.CW);
        }

        @Override public void draw(Canvas canvas) {
            int save = canvas.save();
            canvas.clipPath(outline);
            super.draw(canvas);
            canvas.restoreToCount(save);
        }
    }
}
