package com.havalh6.viewer;

import android.content.res.ColorStateList;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/** Autonomia focused: the board widget's instruments at popup scale, the forecast beside them when expanded. */
final class NativePanelRangePopup {
    private NativePanelRangePopup() {}

    static void build(NativePanels.Panel p) {
        NativePanels ui = p.ui;
        LinearLayout instruments = column(ui);
        instruments.setTag("range:instruments");
        int padding = ui.dp(18);
        instruments.setPadding(padding, padding, padding, padding);
        LinearLayout forecastRoot = column(ui);
        forecastRoot.setTag("range:forecast");
        forecastRoot.setVisibility(View.GONE);
        Workspace workspace = new Workspace(ui, instruments, forecastRoot);
        p.body.addView(workspace, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout head = row(ui, instruments, 0);
        head.setBaselineAligned(false);
        head.setGravity(Gravity.BOTTOM);
        LinearLayout total = column(ui);
        head.addView(total, new LinearLayout.LayoutParams(0, -2, 1));
        TextView totalLabel = p.text("AUTONOMIA TOTAL", 15, true);
        totalLabel.setLetterSpacing(.09f);
        total.addView(totalLabel);
        LinearLayout main = row(ui, total, 0);
        main.setGravity(Gravity.BOTTOM);
        TextView distance = p.text("", 60, false);
        distance.setTag("range:total");
        distance.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        distance.setLetterSpacing(-.045f);
        main.addView(distance);
        TextView unit = p.text("", 17, false);
        unit.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams unitSize = new LinearLayout.LayoutParams(-2, -2);
        unitSize.leftMargin = ui.dp(8);
        main.addView(unit, unitSize);

        // The pill, the split bar and the blocks are the board widget's, at the popup's scale.
        NativePanelRangeWidget.Spec spec = NativePanelRangeWidget.Spec.popup();
        NativePanelRangeWidget.Aux aux = new NativePanelRangeWidget.Aux(p, spec);
        aux.root.setTag("range:aux");
        LinearLayout.LayoutParams auxSize = new LinearLayout.LayoutParams(-2, -2);
        auxSize.bottomMargin = ui.dp(8);
        head.addView(aux.root, auxSize);
        View firstRule = divider(ui, instruments, 7);

        NativePanelRangeWidget.SplitBar split = new NativePanelRangeWidget.SplitBar(ui);
        split.setTag("range:split");
        add(instruments, split, 10, 12, ui);
        LinearLayout plates = new LinearLayout(ui.context);
        plates.setBaselineAligned(false);
        add(instruments, plates, 160, 12, ui);
        NativePanelRangeWidget.Plate battery = new NativePanelRangeWidget.Plate(p, plates, spec, true,
                NativePanelRangeWidgetLayout.TALL, "range:battery");
        NativePanelRangeWidget.Plate fuel = new NativePanelRangeWidget.Plate(p, plates, spec, false,
                NativePanelRangeWidgetLayout.TALL, "range:fuel");
        View secondRule = divider(ui, instruments, 16);

        LinearLayout footer = row(ui, instruments, 5);
        footer.setBaselineAligned(false);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.addView(new View(ui.context), new LinearLayout.LayoutParams(0, 1, 1));
        Switch history = new Switch(ui.context);
        history.setText("Histórico de consumo");
        history.setTextSize(11);
        history.setSwitchPadding(ui.dp(7));
        history.setMinHeight(ui.dp(33));
        history.setContentDescription("Usar estimativa média por histórico");
        history.setOnClickListener(view -> ui.preferenceSet(NativePanelRange.SOURCE, history.isChecked() ? "hist" : "oem"));
        footer.addView(history, new LinearLayout.LayoutParams(-2, -2));
        LinearLayout settings = column(ui);
        settings.setTag("range:settings");
        settings.setVisibility(View.GONE);
        TextView settingsButton = p.button("Ajustes", () -> {
            boolean opening = settings.getVisibility() != View.VISIBLE;
            if (opening && settings.getChildCount() == 0) buildSettings(p, settings);
            NativePanelGlance.show(settings, opening);
            if (!opening) return;
            p.paint(false);
            settings.post(() -> settings.requestRectangleOnScreen(new Rect(0, 0, settings.getWidth(), settings.getHeight())));
        });
        settingsButton.setTextSize(11);
        settingsButton.setMinHeight(ui.dp(33));
        settingsButton.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        LinearLayout.LayoutParams settingsSize = new LinearLayout.LayoutParams(-2, -2);
        settingsSize.leftMargin = ui.dp(12);
        footer.addView(settingsButton, settingsSize);
        p.body.addView(settings, new LinearLayout.LayoutParams(-1, -2));

        p.bind(new Runnable() {
            private int outline, accent;
            private NativePanelRange.ForecastSection forecast;
            @Override public void run() {
                boolean expanded = workspace.syncExpanded();
                if (!ui.demo()) ui.rangeData.load(ui, expanded);
                NativePanelRange.Snapshot s = new NativePanelRange.Snapshot(ui);
                if (outline != ui.outline()) {
                    outline = ui.outline();
                    instruments.setBackground(surface(ui));
                    firstRule.setBackgroundColor(outline);
                    secondRule.setBackgroundColor(outline);
                    history.setTrackTintList(ColorStateList.valueOf(outline));
                }
                if (accent != ui.accent()) {
                    accent = ui.accent();
                    history.setThumbTintList(new ColorStateList(new int[][]{{android.R.attr.state_checked}, {}}, new int[]{accent, ui.ink()}));
                }
                if (unit.getCurrentTextColor() != accent) unit.setTextColor(accent);
                history.setTextColor(ui.muted());
                history.setChecked("hist".equals(ui.preference(NativePanelRange.SOURCE, "oem")));
                ui.text(totalLabel, s.source.startsWith("PARCIAL") ? "AUTONOMIA TOTAL · PARCIAL"
                        : "AUTONOMIA TOTAL");
                ui.text(distance, s.distance(s.total));
                ui.text(unit, Double.isFinite(s.total) ? s.unit : "");
                aux.update(s);
                split.update(s);
                battery.update(s);
                fuel.update(s);
                badge(p, s);
                if (expanded) {
                    if (forecast == null) forecast = new NativePanelRange.ForecastSection(p, forecastRoot);
                    forecast.update(s);
                    workspace.needsForecast = false;
                }
            }
        });
        p.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            // A resize can reveal the forecast between data updates. Initial binding already populated it.
            if (workspace.needsForecast) p.paint(false);
        });
    }

    private static void badge(NativePanels.Panel p, NativePanelRange.Snapshot state) {
        NativePanels ui = p.ui;
        String label = state.demo ? "DEMO" : state.alternate ? state.history ? "ALT · HISTÓRICO" : "ALT · VEÍCULO"
                : state.source.startsWith("ESTIMATIVA") ? "ESTIMATIVA" : state.source.startsWith("PARCIAL") ? "PARCIAL"
                : state.source.startsWith("DESATUALIZADO") ? "DESATUALIZADO" : state.source.endsWith("AO VIVO") ? "AO VIVO" : "INDISPONÍVEL";
        TextView badge = p.badge;
        ui.text(badge, label);
        NativePanelGlance.show(badge, true);
        String description = state.alternate ? label + " · " + state.source : state.source;
        if (badge.getContentDescription() == null || !description.contentEquals(badge.getContentDescription())) {
            badge.setContentDescription(description);
        }
        int color = state.demo ? ui.night() ? 0xfff1be64 : 0xff7b531b : ui.accent();
        if (badge.getCurrentTextColor() != color) {
            badge.setTextColor(color);
            badge.setBackground(ui.box((color & 0x00ffffff) | 0x17000000, color, 12));
        }
    }

    static int auxiliaryColor(NativePanels ui, String state) {
        switch (state) {
            case "charging": return ui.accent();
            case "low": return ui.night() ? 0xfff2994a : 0xff9b4a17;
            case "critical": return ui.night() ? 0xffff8391 : 0xffa72831;
            default: return ui.muted();
        }
    }

    static GradientDrawable surface(NativePanels ui) {
        GradientDrawable surface = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                ui.night() ? new int[]{0x1affffff, 0x08ffffff} : new int[]{0xccffffff, 0x77ffffff});
        surface.setCornerRadius(ui.dp(18));
        surface.setStroke(ui.dp(1), ui.outline());
        return surface;
    }

    private static LinearLayout column(NativePanels ui) {
        LinearLayout layout = new LinearLayout(ui.context);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private static LinearLayout row(NativePanels ui, LinearLayout parent, int top) {
        LinearLayout layout = new LinearLayout(ui.context);
        add(parent, layout, -2, top, ui);
        return layout;
    }

    private static void add(LinearLayout parent, View child, int height, int top, NativePanels ui) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, height < 0 ? height : ui.dp(height));
        params.topMargin = ui.dp(top);
        parent.addView(child, params);
    }

    private static View divider(NativePanels ui, LinearLayout parent, int top) {
        View divider = new View(ui.context);
        add(parent, divider, 1, top, ui);
        return divider;
    }

    private static void buildSettings(NativePanels.Panel p, LinearLayout settings) {
        choices(p, settings, "ORIGEM DA ESTIMATIVA", NativePanelRange.SOURCE, "oem",
                new String[]{"Veículo", "Histórico", "Alternar"}, new String[]{"oem", "hist", "alt"});
        choices(p, settings, "UNIDADE DE DISTÂNCIA", NativePanelRange.DISTANCE, "km",
                new String[]{"Quilômetros", "Milhas"}, new String[]{"km", "mi"});
        choices(p, settings, "FORMATO DO CARTÃO", NativePanelRange.STYLE, "linear",
                new String[]{"Barras", "Medidor"}, new String[]{"linear", "gauge"});
    }

    private static void choices(NativePanels.Panel p, LinearLayout settings, String name, String key, String fallback,
                                String[] labels, String[] values) {
        NativePanels ui = p.ui;
        add(settings, p.text(name, 11, true), -2, 7, ui);
        LinearLayout buttons = row(ui, settings, 3);
        for (int i = 0; i < labels.length; i++) {
            String value = values[i];
            TextView pick = p.button(labels[i], () -> ui.preferenceSet(key, value));
            p.cell(buttons, pick);
            p.bind(() -> {
                if (settings.getVisibility() == View.VISIBLE) ui.styleButton(pick, value.equals(ui.preference(key, fallback)), true);
            });
        }
    }

    private static final class Workspace extends LinearLayout {
        private final NativePanels ui;
        private final View forecast;
        private final LayoutParams instrumentLayout = new LayoutParams(-1, -2);
        private final LayoutParams forecastLayout = new LayoutParams(-1, -2);
        private boolean expanded, sideBySide, needsForecast;

        Workspace(NativePanels ui, View instruments, View forecast) {
            super(ui.context);
            this.ui = ui;
            this.forecast = forecast;
            setOrientation(VERTICAL);
            setBaselineAligned(false);
            addView(instruments, instrumentLayout);
            forecastLayout.topMargin = ui.dp(12);
            addView(forecast, forecastLayout);
        }

        boolean syncExpanded() {
            boolean next = "1".equals(ui.host.legacyPreference(NativePanelRange.WIDE, "0"));
            if (expanded != next) {
                expanded = next;
                needsForecast = next;
                showForecast();
            }
            return expanded;
        }

        private void showForecast() { NativePanelGlance.show(forecast, expanded); }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            syncExpanded();
            boolean beside = expanded && MeasureSpec.getSize(widthSpec) >= ui.dp(1080);
            if (sideBySide != beside) {
                sideBySide = beside;
                setOrientation(beside ? HORIZONTAL : VERTICAL);
                instrumentLayout.width = forecastLayout.width = beside ? 0 : -1;
                instrumentLayout.weight = forecastLayout.weight = beside ? 1 : 0;
                forecastLayout.leftMargin = beside ? ui.dp(16) : 0;
                forecastLayout.topMargin = beside ? 0 : ui.dp(12);
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }
}
