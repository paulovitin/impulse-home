package com.havalh6.viewer;

import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.function.Consumer;

/** The two idle cards use the same grid as the side-by-side application windows. */
final class NativeDefaultAppPicker extends LinearLayout {
    private final NativeAppGrid catalog;
    private final GridView grid;
    private final TextView close, title, empty;
    private TextView clear;

    NativeDefaultAppPicker(NativeHome home, boolean navigation, String selected, Consumer<MainActivity.CatalogApp> choose) {
        super(home.activity);
        setOrientation(VERTICAL);
        setPadding(home.dp(17), home.dp(13), home.dp(17), home.dp(17));
        LinearLayout head = new LinearLayout(home.activity);
        head.setGravity(Gravity.CENTER_VERTICAL);
        addView(head, new LayoutParams(-1, home.dp(48)));
        close = home.text("×", 22);
        close.setContentDescription("Fechar");
        close.setBackground(home.box(0x12ffffff, 14));
        close.setOnClickListener(v -> home.closePopup());
        head.addView(close, new LayoutParams(home.dp(44), home.dp(44)));

        title = home.text(navigation ? "APP PADRÃO · NAVEGAÇÃO" : "APP PADRÃO · MÍDIA", 16);
        title.setLetterSpacing(.02f);
        title.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setSingleLine();
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setPadding(home.dp(12), 0, home.dp(12), 0);
        head.addView(title, new LayoutParams(0, -1, 1));
        if (!selected.isEmpty()) {
            clear = home.text("LIMPAR", 13);
            clear.setTypeface(Typeface.DEFAULT_BOLD);
            clear.setBackground(home.box(0x12ffffff, 14));
            clear.setPadding(home.dp(14), 0, home.dp(14), 0);
            clear.setOnClickListener(v -> choose.accept(null));
            head.addView(clear, new LayoutParams(-2, home.dp(44)));
        }
        empty = home.text("Nenhum app para escolher.", 14);
        empty.setAlpha(.7f);
        empty.setGravity(Gravity.START);
        empty.setPadding(home.dp(8), home.dp(24), home.dp(8), home.dp(24));
        empty.setVisibility(GONE);
        addView(empty, new LayoutParams(-1, -2));
        catalog = new NativeAppGrid(home, selected);
        grid = catalog.create(navigation ? "App de navegação" : "App de mídia", choose);
        addView(grid, new LayoutParams(-1, 0, 1));
        theme(home.desktop.isLightTheme(), home.desktop.accentColor());
    }

    void theme(boolean light, int accent) {
        int ink = light ? 0xff172533 : 0xffedf5fa;
        if (title.getCurrentTextColor() != ink) {
            title.setTextColor(ink);
            close.setTextColor(ink);
            empty.setTextColor(ink);
            if (clear != null) clear.setTextColor(ink);
        }
        catalog.theme(light, accent);
    }

    void loaded(List<MainActivity.CatalogApp> apps) {
        grid.setEmptyView(empty);
        catalog.update(apps);
    }
}
