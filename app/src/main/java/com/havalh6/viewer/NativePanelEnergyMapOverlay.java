package com.havalh6.viewer;

import android.os.Build;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.Consumer;

/** Expanded map inside the existing workspace window. */
final class NativePanelEnergyMapOverlay extends FrameLayout implements NativeDesktopView.ScrollContainer {
    private final View workspace;
    private final NativeRouteMap map;
    private final View placeholder;
    private final ViewGroup.LayoutParams slot;
    private final int accessibility;
    private final Runnable dismiss;
    private boolean showHalts;

    NativePanelEnergyMapOverlay(NativePanels ui, View workspace, NativeRouteMap map, boolean showHalts,
                                Consumer<Boolean> onHaltsChanged, Runnable dismiss) {
        super(ui.context);
        this.workspace = workspace;
        this.map = map;
        this.showHalts = showHalts;
        this.dismiss = dismiss;
        setContentDescription("Mapa expandido");
        if (Build.VERSION.SDK_INT >= 28) setAccessibilityPaneTitle("Mapa expandido");
        setBackgroundColor(ui.fill() | 0xff000000);
        setClickable(true);
        setFocusableInTouchMode(true);

        ViewGroup previous = (ViewGroup) map.getParent();
        slot = map.getLayoutParams();
        int index = previous.indexOfChild(map);
        placeholder = new View(ui.context);
        placeholder.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        previous.removeViewAt(index);
        previous.addView(placeholder, index, slot);
        accessibility = workspace.getImportantForAccessibility();
        workspace.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);

        LinearLayout content = new LinearLayout(ui.context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(ui.dp(8), ui.dp(4), ui.dp(8), ui.dp(8));
        LinearLayout header = new LinearLayout(ui.context);
        header.setGravity(Gravity.END);
        TextView halts = button(ui, "Paradas");
        halts.setContentDescription("Mostrar paradas no mapa");
        ui.styleButton(halts, showHalts, true);
        halts.setOnClickListener(v -> {
            this.showHalts = !this.showHalts;
            onHaltsChanged.accept(this.showHalts);
            ui.styleButton(halts, this.showHalts, true);
        });
        TextView collapse = button(ui, "Recolher mapa");
        collapse.setOnClickListener(v -> dismiss.run());
        ui.styleButton(collapse, false, true);
        header.addView(halts, new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams close = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        close.setMarginStart(ui.dp(6));
        header.addView(collapse, close);
        content.addView(header, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        map.setExpanded(true);
        content.addView(map, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
        addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    private static TextView button(NativePanels ui, String title) {
        TextView button = new TextView(ui.context);
        button.setText(title);
        button.setTextSize(13);
        button.setGravity(Gravity.CENTER);
        button.setMinHeight(ui.dp(44));
        button.setPadding(ui.dp(12), 0, ui.dp(12), 0);
        button.setFocusable(true);
        return button;
    }

    void close() {
        map.setExpanded(false);
        ViewGroup now = (ViewGroup) map.getParent();
        if (now != null) now.removeView(map);
        ViewGroup previous = (ViewGroup) placeholder.getParent();
        if (previous != null) {
            int index = previous.indexOfChild(placeholder);
            previous.removeViewAt(index);
            previous.addView(map, index, slot);
        }
        workspace.setImportantForAccessibility(accessibility);
        ViewGroup parent = (ViewGroup) getParent();
        if (parent != null) parent.removeView(this);
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP && !event.isCanceled()) dismiss.run();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
}
