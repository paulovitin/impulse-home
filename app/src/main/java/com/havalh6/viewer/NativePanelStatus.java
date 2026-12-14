package com.havalh6.viewer;

import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.TextView;

import java.util.Locale;

final class NativePanelStatus {
    static final String DOORS = "car.basic.door_status";
    static final String WINDOWS = "car.basic.window_status";
    static final String BELTS = "car.basic.seat_belt_warning";
    static final String TIRES = "car.basic.tpms_status";
    static final String SUN = "car.basic.sunroof_status";
    static final String SHADE = "car.basic.sunshade_status";
    private static final String PRESS = "car.basic.tirepress_warning";
    private static final String TEMP = "car.basic.tiretemp_warning";
    private static final String TPMS = "car.basic.tpms_warning";
    private static final String TPMS_LAMP = "car.ipk_light.tpms_warning";
    private static final String[] CORNERS = {"fl", "fr", "rl", "rr"};
    private static final String[] CORNER_LABELS = {"Dianteiro esq.", "Dianteiro dir.", "Traseiro esq.", "Traseiro dir."};
    private static final String[] GLASS_DIRECTIONS = {"↖", "↗", "↙", "↘"};
    private static final String[] DOOR_LABELS = {"Porta dianteira esquerda", "Porta dianteira direita", "Porta traseira esquerda", "Porta traseira direita", "Porta-malas"};
    private static final String[] BELT_LABELS = {"Dianteiro esq.", "Dianteiro dir.", "Traseiro esq.", "Traseiro central", "Traseiro dir."};
    private static final String PRESSURE_PREF = "h6_tire_pressure_unit";
    private static final String TEMP_PREF = "h6_tire_temperature_unit";
    private static final String PREVIEW_ROOF = "app.viewer.body.preview.";
    private static final int ALERT = 0xffdf7964;
    private static final double PSI_PER_BAR = 14.5037738;

    private NativePanelStatus() {}

    static void build(NativePanels.Panel p) {
        NativePanels ui = p.ui;
        p.timed = true;
        p.watch(DOORS, WINDOWS, BELTS, TIRES, SUN, SHADE, PRESS, TEMP, TPMS, TPMS_LAMP, "app.viewer.body.");
        boolean tires = "tires".equals(p.type);
        boolean solar = "roof".equals(p.type);
        if (p.popup && !solar && !tires) {
            console(p);
            return;
        }
        boolean strip = !p.popup && p.rows == 1 && p.columns >= 2;
        if ((p.compact || strip) && "status".equals(p.type)) {
            int padding = ui.dp(14);
            p.setPadding(padding, padding, padding, padding);
            Diagram stage = new Diagram(ui, true, false, true);
            stage.setTag("status:diagram");
            VisibleStatus data = new VisibleStatus();
            p.bind(() -> {
                Snapshot s = data.current = new Snapshot(ui);
                stage.snapshot(s);
                String description = s.illustrationDescription(s.summary(), s.source(false));
                if (!description.contentEquals(stage.getContentDescription())) stage.setContentDescription(description);
            });
            if (strip) statusStrip(p, stage, data);
            else p.body.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));
            p.openOnTap("status");
            return;
        }
        if (loungeBoard(p)) {
            squareWidget(p);
            return;
        }
        if (!p.popup) p.title(tires ? "Pneus" : "Status do veículo");
        TextView state = p.label("", p.compact ? 10 : 13, false);
        TextView source = p.label("", p.compact ? 8 : 10, true);
        Diagram diagram = tires ? null : new Diagram(ui, p.compact);
        VisibleStatus data = new VisibleStatus();
        p.bind(() -> data.current = new Snapshot(ui));
        boolean wideWidget = !p.popup && "status".equals(p.type) && p.columns == 3 && p.rows == 2;
        if (diagram != null) {
            diagram.setTag("status:diagram");
            if (wideWidget) {
                wideWindows(p, diagram, data);
            } else p.graphic(diagram, p.popup ? 116 : p.rows > 1 ? 112 : p.compact ? 50 : 56);
        }
        p.bind(() -> {
            Snapshot s = data.current;
            ui.text(state, tires ? s.tireSummary() : s.summary());
            ui.text(source, s.source(tires));
            if (diagram != null) diagram.snapshot(s);
        });
        if (!wideWidget && (p.popup || p.rows > 1 || !p.compact)) {
            if (!tires) bodyActions(p, data);
        }
        if (!wideWidget && !tires && (p.popup || p.columns >= 3)) {
            opening(p, "sunroof", "TETO SOLAR", SUN);
            opening(p, "curtain", "CORTINA", SHADE);
        }
        if (p.popup && tires) {
            p.section("PRESSÃO E TEMPERATURA DOS PNEUS");
            LinearLayout readingRow = p.row();
            for (int i = 0; i < 4; i++) tireReading(p, readingRow, i, data);
            p.space(6);
            LinearLayout pressure = p.row();
            for (String unit : new String[]{"bar", "kPa", "PSI"}) unit(p, pressure, PRESSURE_PREF, "bar", unit);
            LinearLayout temperature = p.row();
            p.space(4);
            for (String unit : new String[]{"°C", "°F"}) unit(p, temperature, TEMP_PREF, "c", unit);
        }
        p.openOnTap("status");
    }

    // Like statusControlClick, consume gaps and labels without adding an accessibility action.
    private static void controlArea(LinearLayout area, String tag) {
        area.setTag(tag);
        area.setClickable(true);
        area.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    // Both single-row layouts lead with actions. Only 3×1 adds roof controls.
    private static void statusStrip(NativePanels.Panel p, Diagram stage, VisibleStatus data) {
        NativePanels ui = p.ui;
        p.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout actions = new LinearLayout(ui.context);
        controlArea(actions, "status-widget:actions");
        actions.setOrientation(LinearLayout.VERTICAL);
        p.addView(actions, new LinearLayout.LayoutParams(ui.dp(108), -1));
        windows(p, actions, data);
        roofGroup(p, actions, data);
        trunk(p, actions, data);
        for (int i = 0; i < actions.getChildCount(); i++) {
            TextView action = (TextView) actions.getChildAt(i);
            action.setTextSize(11);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, 0, 1);
            if (i > 0) size.topMargin = ui.dp(6);
            action.setLayoutParams(size);
        }
        LinearLayout.LayoutParams figure = new LinearLayout.LayoutParams(0, -1, 1);
        figure.setMargins(ui.dp(8), 0, p.columns == 3 ? ui.dp(8) : 0, 0);
        p.addView(stage, figure);
        if (p.columns == 3) p.addView(widgetSliders(p, stage), new LinearLayout.LayoutParams(0, -1, .9f));
    }

    private static LinearLayout widgetSliders(NativePanels.Panel p, Diagram stage) {
        LinearLayout sliders = new LinearLayout(p.ui.context);
        controlArea(sliders, "status-widget:sliders");
        sliders.setOrientation(LinearLayout.VERTICAL);
        sliders.setGravity(Gravity.CENTER_VERTICAL);
        opening(p, sliders, "sunroof", "TETO SOLAR", SUN, stage);
        opening(p, sliders, "curtain", "CORTINA", SHADE, stage);
        return sliders;
    }

    private static void wideWindows(NativePanels.Panel p, Diagram diagram, VisibleStatus data) {
        NativePanels ui = p.ui;
        LinearLayout controls = new LinearLayout(ui.context);
        controlArea(controls, "status-widget:windows");
        LinearLayout sliders = widgetSliders(p, diagram);
        controls.setOrientation(LinearLayout.VERTICAL);
        // Match _statusWidgetFit using the available width after widget padding.
        LinearLayout stage = new LinearLayout(ui.context) {
            @Override protected void onMeasure(int width, int height) {
                int visibility = MeasureSpec.getSize(width) >= ui.dp(560) ? VISIBLE : GONE;
                if (controls.getVisibility() != visibility) controls.setVisibility(visibility);
                if (sliders.getVisibility() != visibility) sliders.setVisibility(visibility);
                super.onMeasure(width, height);
            }
        };
        stage.setGravity(Gravity.CENTER_VERTICAL);
        stage.setBaselineAligned(false);
        stage.addView(controls, new LinearLayout.LayoutParams(0, -2, 3));
        stage.addView(diagram, new LinearLayout.LayoutParams(0, ui.dp(112), 2));
        p.body.addView(stage, new LinearLayout.LayoutParams(-1, -2));
        for (int i = 0; i < CORNERS.length; i += 2) {
            LinearLayout line = row(ui, controls, i == 0 ? 0 : 6);
            window(p, line, i, data);
            window(p, line, i + 1, data);
            allWindows(p, line, data, i != 0);
        }
        p.body.addView(sliders, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout actions = p.row();
        controlArea(actions, "status-widget:actions");
        roofGroup(p, actions, data);
        trunk(p, actions, data);
    }

    private static boolean loungeBoard(NativePanels.Panel p) {
        return !p.popup && "status".equals(p.type) && p.columns == 2 && p.rows == 2;
    }

    private static void squareWidget(NativePanels.Panel p) {
        NativePanels ui = p.ui;
        int padding = ui.dp(14);
        p.setPadding(padding, padding, padding, padding);
        TextView summary = p.label("", 24, false);
        summary.setTag("status-widget:summary");
        summary.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        summary.setGravity(Gravity.CENTER);
        summary.setMaxLines(2);
        TextView subtitle = p.label("", 11, true);
        subtitle.setGravity(Gravity.CENTER);

        Diagram stage = new Diagram(ui, false, false, true);
        stage.setTag("status-widget:diagram");
        LinearLayout.LayoutParams figure = new LinearLayout.LayoutParams(-1, 0, 1);
        figure.topMargin = ui.dp(4);
        p.body.addView(stage, figure);
        VisibleStatus data = new VisibleStatus();
        p.bind(() -> {
            Snapshot s = new Snapshot(ui);
            data.current = s;
            String status = s.summary();
            String from = s.source(false);
            ui.text(summary, status);
            boolean alert = s.openDoorCount() > 0 || s.warningCount() > 0 || s.aggregateWarning() || s.beltCount() > 0;
            if (summary.getCurrentTextColor() != (alert ? alertColor(ui) : ui.ink())) summary.setTextColor(alert ? alertColor(ui) : ui.ink());
            NativePanelGlance.show(subtitle, !s.demo);
            ui.text(subtitle, s.demo ? "" : from);
            stage.snapshot(s);
            String description = s.illustrationDescription(status, from);
            if (!description.contentEquals(stage.getContentDescription())) stage.setContentDescription(description);
        });

        LinearLayout actions = p.row();
        controlArea(actions, "status-widget:actions");
        actions.setPadding(0, ui.dp(6), 0, 0);
        windows(p, actions, data);
        roofGroup(p, actions, data);
        trunk(p, actions, data);
        p.openOnTap("status");
    }

    private static void console(NativePanels.Panel p) {
        NativePanels ui = p.ui;
        VisibleStatus data = new VisibleStatus();
        p.bind(() -> data.current = new Snapshot(ui));
        p.body.setPadding(ui.dp(12), ui.dp(12), ui.dp(12), ui.dp(12));
        LinearLayout content = p.row();
        content.setBaselineAligned(false);
        content.setGravity(Gravity.TOP);
        LinearLayout glass = column(ui, content, .92f, 0);
        LinearLayout roof = column(ui, content, 1.34f, 10);
        LinearLayout vehicle = column(ui, content, 1.04f, 10);
        glass.setTag("status:windows");
        roof.setTag("status:roof");
        vehicle.setTag("status:vehicle");
        field(p, glass);
        glass.setPadding(ui.dp(11), ui.dp(11), ui.dp(11), ui.dp(11));
        TextView windowsTitle = section(p, glass, "VIDROS");
        windowsTitle.setTypeface(Typeface.DEFAULT_BOLD);
        p.bind(() -> ui.text(windowsTitle, data.current.windowHeading()));
        for (int i = 0; i < CORNERS.length; i += 2) {
            LinearLayout row = row(ui, glass, i == 0 ? 10 : 7);
            window(p, row, i, data, true);
            window(p, row, i + 1, data, true);
        }
        LinearLayout all = row(ui, glass, 16);
        allWindows(p, all, data, false);
        allWindows(p, all, data, true);

        TextView summary = p.text("", 15, false);
        summary.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        summary.setGravity(Gravity.CENTER);
        vehicle.addView(summary, new LinearLayout.LayoutParams(-1, -2));
        TextView source = p.text("", 9, true);
        source.setGravity(Gravity.CENTER);
        vehicle.addView(source, new LinearLayout.LayoutParams(-1, -2));
        Diagram diagram = new Diagram(ui, false, true);
        diagram.setTag("status:diagram");
        vehicle.addView(diagram, new LinearLayout.LayoutParams(-1, ui.dp(91)));
        diagram.setOnClickListener(v -> ui.open("roof"));
        opening(p, roof, "sunroof", "TETO SOLAR", SUN, diagram);
        opening(p, roof, "curtain", "CORTINA", SHADE, diagram);
        LinearLayout stats = row(ui, vehicle, 2);
        VehicleStat openings = new VehicleStat(p, stats, "ABERTURAS");
        VehicleStat windows = new VehicleStat(p, stats, "VIDROS");
        VehicleStat belts = new VehicleStat(p, stats, "CINTOS");
        VehicleStat tires = new VehicleStat(p, stats, "PNEUS");
        TextView beltDetails = p.text("", 10, true);
        beltDetails.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams beltSize = new LinearLayout.LayoutParams(-1, -2);
        beltSize.topMargin = ui.dp(5);
        vehicle.addView(beltDetails, beltSize);

        LinearLayout units = row(ui, vehicle, 7);
        for (String key : new String[]{"bar", "kPa", "PSI"}) unit(p, units, PRESSURE_PREF, "bar", key, 30);
        for (String key : new String[]{"°C", "°F"}) unit(p, units, TEMP_PREF, "c", key, 30);
        LinearLayout footer = p.row();
        footer.setPadding(0, ui.dp(8), 0, 0);
        LinearLayout quick = new LinearLayout(ui.context);
        quick.setPadding(0, 0, ui.dp(6), 0);
        footer.addView(quick, new LinearLayout.LayoutParams(0, -2, 2));
        footer.addView(new View(ui.context), new LinearLayout.LayoutParams(0, 1, 1));
        windows(p, quick, data);
        roofGroup(p, quick, data);
        trunk(p, quick, data);
        for (int i = 0; i < quick.getChildCount(); i++) {
            TextView action = (TextView) quick.getChildAt(i);
            consoleButton(action, 8, ui.dp(38));
        }

        p.bind(() -> {
            Snapshot s = data.current;
            String status = s.summary(), from = s.source(false);
            ui.text(summary, status);
            boolean alert = s.openDoorCount() > 0 || s.warningCount() > 0 || s.aggregateWarning();
            summary.setTextColor(alert ? alertColor(ui) : ui.ink());
            ui.text(source, s.demo ? "" : from);
            NativePanelGlance.show(source, !s.demo);
            String badge = s.demo ? "DEMO" : s.knownOpenings() == 0 ? "INDISPONÍVEL"
                    : !ui.latchedLive(DOORS) ? "DESATUALIZADO" : s.knownOpenings() == 5 ? "AO VIVO" : "PARCIAL";
            NativePanelGlance.show(p.badge, true);
            ui.text(p.badge, badge);
            if (!from.contentEquals(p.badge.getContentDescription() == null ? "" : p.badge.getContentDescription())) {
                p.badge.setContentDescription(from);
            }
            int badgeColor = s.demo ? ui.night() ? 0xfff1be64 : 0xff7b531b : ui.accent();
            if (p.badge.getCurrentTextColor() != badgeColor) {
                p.badge.setTextColor(badgeColor);
                p.badge.setBackground(ui.box((badgeColor & 0x00ffffff) | 0x17000000, badgeColor, 12));
            }
            diagram.snapshot(s);
            String descriptive = s.illustrationDescription(status, from);
            if (!descriptive.contentEquals(diagram.getContentDescription())) diagram.setContentDescription(descriptive);
            openings.update(s.knownOpenings() > 0 ? Integer.toString(s.openDoorCount()) : NativePanelData.DASH, s.openDoorCount() > 0);
            windows.update(s.hasWindowState() ? Integer.toString(s.openWindowCount()) : NativePanelData.DASH, false);
            belts.update(s.hasBeltState() ? s.beltCount() + (s.beltCount() > 0 ? " !" : "") : NativePanelData.DASH, s.beltCount() > 0);
            tires.update(s.warningCount() > 0 || s.aggregateWarning() ? "!" : s.tiresKnown() ? "OK" : NativePanelData.DASH,
                    s.warningCount() > 0 || s.aggregateWarning());
            ui.text(beltDetails, "Cintos desafivelados · " + s.beltSummary());
        });
    }

    private static LinearLayout column(NativePanels ui, LinearLayout parent, float weight, int gap) {
        LinearLayout column = new LinearLayout(ui.context);
        column.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, weight);
        size.leftMargin = ui.dp(gap);
        parent.addView(column, size);
        return column;
    }

    private static LinearLayout row(NativePanels ui, LinearLayout column, int gap) {
        LinearLayout row = new LinearLayout(ui.context);
        row.setBaselineAligned(false);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.topMargin = ui.dp(gap);
        column.addView(row, size);
        return row;
    }

    private static void field(NativePanels.Panel p, View field) {
        NativePanels ui = p.ui;
        int pad = ui.dp(8);
        field.setPadding(pad, pad, pad, pad);
        p.bind(new Runnable() {
            private int outline;
            @Override public void run() {
                int next = ui.outline();
                if (outline == next) return;
                outline = next;
                field.setBackground(ui.box(ui.night() ? 0x0dfafcff : 0x0d263e51, next, 10));
            }
        });
    }

    private static TextView section(NativePanels.Panel p, LinearLayout parent, String title) {
        TextView headline = p.text(title, 10, true);
        headline.setLetterSpacing(.09f);
        parent.addView(headline);
        return headline;
    }

    private static int alertColor(NativePanels ui) { return ui.night() ? 0xffff6671 : 0xffaf2436; }

    static float squareWidgetArtScale(float width, float height, float reserve) {
        return Math.min(Math.max(0, width) / 143f, Math.max(0, height - reserve) / 106f);
    }

    private static void consoleButton(TextView button, int textSize, int height) {
        button.setMinHeight(height);
        button.setTextSize(textSize);
        button.setAllCaps(true);
        button.setTypeface(Typeface.DEFAULT_BOLD);
        button.setLetterSpacing(.07f);
    }

    private static final class VehicleStat {
        private final NativePanels ui;
        private final TextView label, value;

        VehicleStat(NativePanels.Panel p, LinearLayout row, String title) {
            ui = p.ui;
            LinearLayout card = column(ui, row, 1, 3);
            card.setGravity(Gravity.CENTER);
            field(p, card);
            card.setPadding(ui.dp(2), ui.dp(4), ui.dp(2), ui.dp(4));
            label = p.text(title, 8, true);
            value = p.text("", 13, false);
            value.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            label.setGravity(Gravity.CENTER);
            value.setGravity(Gravity.CENTER);
            card.addView(label);
            card.addView(value);
        }

        void update(String reading, boolean alert) {
            ui.text(value, reading);
            label.setTextColor(alert ? alertColor(ui) : ui.muted());
            value.setTextColor(alert ? alertColor(ui) : ui.ink());
        }
    }

    static void hotspot(NativePanels.Panel p) {
        p.timed = true;
        if ("hotspotRoof".equals(p.type)) {
            p.watch(SUN, SHADE, "app.viewer.body.");
            opening(p, "sunroof", "TETO SOLAR", SUN);
            opening(p, "curtain", "CORTINA", SHADE);
            return;
        }
        VisibleStatus data = new VisibleStatus();
        p.bind(() -> data.current = new Snapshot(p.ui));
        if ("hotspotWindows".equals(p.type)) {
            p.watch(WINDOWS, "app.viewer.body.");
            for (int i = 0; i < CORNERS.length; i += 2) {
                LinearLayout row = p.row();
                window(p, row, i, data);
                window(p, row, i + 1, data);
                if (i == 0) p.space(6);
            }
        } else {
            p.watch(DOORS, "app.viewer.body.");
            trunk(p, p.row(), data);
        }
    }

    static NativePanels.Panel vehicleOpenings(NativePanels ui) {
        NativePanels.Panel panel = new NativePanels.Panel(ui, "vehicleOpenings", false, 2, 1);
        panel.timed = true;
        panel.watch(WINDOWS, SUN, SHADE, "app.viewer.body.");
        TextView source = panel.label("", 10, true);
        VisibleStatus status = new VisibleStatus();
        panel.bind(() -> {
            status.current = new Snapshot(ui);
            ui.text(source, ui.demo() ? NativePanels.DEMO : "CONTROLES DO VEÍCULO");
        });
        LinearLayout collective = panel.row();
        windows(panel, collective, status);
        roofGroup(panel, collective, status);
        opening(panel, "sunroof", "TETO SOLAR", SUN);
        opening(panel, "curtain", "CORTINA", SHADE);
        panel.paint(true);
        return panel;
    }

    private static void bodyActions(NativePanels.Panel p, VisibleStatus data) {
        LinearLayout row = p.row();
        windows(p, row, data);
        roofGroup(p, row, data);
        trunk(p, row, data);
    }

    // A toggle must still mean the action the user pressed. Dispatch CANCEL to
    // clear both pressed and pre-pressed states when a repaint changed the action.
    private abstract static class OpeningPress<T> implements View.OnTouchListener, Runnable {
        private T down, released;
        private boolean clickQueued;

        abstract T shown();
        abstract boolean same(T first, T second);

        @Override public boolean onTouch(View button, MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) down = !clickQueued && released == null ? shown() : null;
            if (action == MotionEvent.ACTION_CANCEL) down = null;
            if (action != MotionEvent.ACTION_UP) return false;
            T pressed = down;
            down = null;
            if (same(pressed, shown())) {
                // View may post performClick. Keep the intended direction until that
                // callback has run, even if a telemetry repaint gets there first.
                released = pressed;
                button.onTouchEvent(event);
                if (released != null) clickQueued = button.post(this) && button.isAttachedToWindow();
                return true;
            }
            MotionEvent cancel = MotionEvent.obtain(event);
            cancel.setAction(MotionEvent.ACTION_CANCEL);
            try { button.onTouchEvent(cancel); }
            finally { cancel.recycle(); }
            return true;
        }

        @Override public void run() { released = null; clickQueued = false; }

        boolean accepts(T live) {
            // A direct accessibility click may consume or reject the press before
            // View's posted click runs. Never reinterpret that second callback.
            if (clickQueued && released == null) return false;
            T intended = released;
            released = null;
            return same(shown(), live) && (intended == null || same(intended, live));
        }
    }

    private static final class WindowPress extends OpeningPress<Snapshot> {
        static final int TOGGLE_ALL = -1, FIXED = -2;
        final VisibleStatus data;
        final int corner;

        WindowPress(VisibleStatus data, int corner) {
            this.data = data;
            this.corner = corner;
        }

        @Override Snapshot shown() { return data.current; }

        @Override boolean same(Snapshot shown, Snapshot live) {
            return shown != null && live != null && shown.session == live.session && shown.demo == live.demo
                    && sameWindowAction(shown.windows, live.windows, corner);
        }
    }

    // A change from 20% to 30% still means close. Retain the displayed target across such updates.
    private static final class Target {
        final int session, percent;
        final boolean demo;

        Target(NativePanels ui, int percent) {
            session = ui.vehicleSession();
            demo = ui.demo();
            this.percent = percent;
        }

        boolean matches(NativePanels ui, int value) {
            return session == ui.vehicleSession() && demo == ui.demo() && percent == value;
        }
    }

    static final class TargetPress extends OpeningPress<Target> {
        private Target displayed;

        void bind(NativePanels ui, int percent) {
            if (percent < 0) displayed = null;
            else if (displayed == null || !displayed.matches(ui, percent)) displayed = new Target(ui, percent);
        }

        boolean accepts(NativePanels ui, int percent) {
            return accepts(displayed != null && displayed.matches(ui, percent) ? displayed : null);
        }

        @Override Target shown() { return displayed; }

        @Override boolean same(Target first, Target second) {
            return first != null && second != null && first.session == second.session
                    && first.demo == second.demo && first.percent == second.percent;
        }
    }

    static boolean sameWindowAction(double[] shown, double[] live, int corner) {
        if (corner >= 0) return windowConfirmed(shown, corner) && windowConfirmed(live, corner)
                && (shown[corner] == 1) == (live[corner] == 1);
        return windowsConfirmed(shown) && windowsConfirmed(live) && (corner == WindowPress.FIXED
                || (reportedWindows(shown, true) > 0) == (reportedWindows(live, true) > 0));
    }

    private static void windows(NativePanels.Panel p, LinearLayout row, VisibleStatus data) {
        NativePanels ui = p.ui;
        WindowPress press = new WindowPress(data, WindowPress.TOGGLE_ALL);
        TextView windows = p.boundButton("Vidros", () -> {
            Snapshot s = new Snapshot(ui);
            if (press.accepts(s)) setWindows(ui, s, !s.windowsOpen());
        });
        windows.setOnTouchListener(press);
        if (loungeBoard(p)) initWidgetButton(p, windows);
        p.cell(row, windows);
        p.bind(() -> {
            Snapshot s = data.current;
            boolean moving = s.windowsMoving() && (s.demo || ui.latchedLive(WINDOWS));
            boolean available = s.canControlWindows();
            if (loungeBoard(p)) {
                widgetButton(ui, windows, "VIDROS", "vidros", s.windowsOpen(), moving, available, false);
                return;
            }
            ui.text(windows, moving ? "Vidros · movendo…" : !available ? "Vidros · sem confirmação"
                    : s.windowsOpen() ? "Fechar vidros" : "Abrir vidros");
            boolean enabled = available && !moving;
            ui.styleButton(windows, enabled && s.windowsOpen(), enabled);
        });
    }

    private static void allWindows(NativePanels.Panel p, LinearLayout row, VisibleStatus data, boolean open) {
        NativePanels ui = p.ui;
        WindowPress press = new WindowPress(data, WindowPress.FIXED);
        TextView button = p.button(open ? "ABRIR TODAS" : "FECHAR TODAS", () -> {
            Snapshot s = new Snapshot(ui);
            if (press.accepts(s)) setWindows(ui, s, open);
        });
        button.setOnTouchListener(press);
        consoleButton(button, 8, ui.dp(34));
        button.setPadding(ui.dp(3), 0, ui.dp(3), 0);
        button.setContentDescription(open ? "Abrir todos os vidros" : "Fechar todos os vidros");
        p.cell(row, button);
        p.bind(() -> {
            boolean enabled = data.current.canControlWindows() && !data.current.windowsMoving();
            ui.styleButton(button, enabled && open, enabled);
        });
    }

    private static void setWindows(NativePanels ui, Snapshot s, boolean open) {
        if (!s.canControlWindows() || s.windowsMoving()) return;
        if (ui.demo()) ui.preview(WINDOWS, open ? "{2,2,2,2}" : "{1,1,1,1}");
        else ui.bodyCommand(open ? "open_windows" : "close_windows", "", "windows", NativeSceneState.WINDOWS, open ? 100 : 0);
    }

    private static void roofGroup(NativePanels.Panel p, LinearLayout row, VisibleStatus data) {
        NativePanels ui = p.ui;
        int closedThrough = NativePanelRoofGesture.closedThrough(p.type);
        TargetPress press = new TargetPress();
        TextView roof = p.boundButton("Teto + cortina", () -> {
            Snapshot s = new Snapshot(ui);
            int target = roofGroupOpen(ui, s, closedThrough) ? 0 : 100;
            if (!press.accepts(ui, target) || !roofGroupAvailable(ui)) return;
            // The settings shortcut and the status controls use opposite command orders.
            if ("vehicleOpenings".equals(p.type)) {
                preset(ui, "sunroof", SUN, target, true);
                preset(ui, "curtain", SHADE, target, true);
            } else {
                preset(ui, "curtain", SHADE, target, true);
                preset(ui, "sunroof", SUN, target, true);
            }
        });
        roof.setOnTouchListener(press);
        if (loungeBoard(p)) initWidgetButton(p, roof);
        p.cell(row, roof);
        p.bind(() -> {
            Snapshot s = data.current;
            boolean roofOpen = roofGroupOpen(ui, s, closedThrough);
            boolean moving = roofGroupMoving(ui);
            boolean available = roofGroupAvailable(ui);
            press.bind(ui, !available ? -1 : roofOpen ? 0 : 100);
            if (loungeBoard(p)) {
                widgetButton(ui, roof, "TETO", "teto e cortina", roofOpen, roofGroupMoving(ui), available, true);
                return;
            }
            ui.text(roof, moving ? "Teto e cortina · movendo…" : !available ? "Teto e cortina · sem confirmação"
                    : (roofOpen ? "Fechar" : "Abrir") + " teto e cortina");
            ui.styleButton(roof, roofOpen, available);
        });
    }

    private static boolean roofGroupOpen(NativePanels ui, Snapshot s, int closedThrough) {
        int sunroof = ui.bodyTarget("sunroof");
        int curtain = ui.bodyTarget("curtain");
        return ui.glassDrag.open(sunroof, s.roof, closedThrough)
                || ui.shadeDrag.open(curtain, s.shade, closedThrough);
    }

    private static boolean roofGroupAvailable(NativePanels ui) {
        boolean roof = roofAvailable(ui, SUN, true);
        boolean curtain = roofAvailable(ui, SHADE, false);
        return NativePanelRoofGesture.groupAvailable(roof, curtain);
    }

    private static boolean roofGroupMoving(NativePanels ui) {
        return ui.bodyMoving("sunroof") || ui.bodyMoving("curtain");
    }

    private static void trunk(NativePanels.Panel p, LinearLayout row, VisibleStatus data) {
        NativePanels ui = p.ui;
        TargetPress press = new TargetPress();
        TextView trunk = p.boundButton("Porta-malas", () -> {
            Snapshot s = new Snapshot(ui);
            if (!press.accepts(ui, s.trunkOpen() ? 0 : 100) || ui.bodyMoving("trunk")) return;
            if (ui.demo()) {
                ui.preview(DOORS, "{0,0,0,0,0," + (s.trunkOpen() ? "0" : "1") + "}");
            } else if (s.hasTrunkReport() && ui.latchedLive(DOORS)) {
                ui.bodyCommand("toggle_trunk", "", "trunk", NativeSceneState.TRUNK, s.trunkOpen() ? 0 : 100);
            }
        });
        trunk.setOnTouchListener(press);
        if (loungeBoard(p)) initWidgetButton(p, trunk);
        p.cell(row, trunk);
        p.bind(() -> {
            Snapshot s = data.current;
            boolean moving = ui.bodyMoving("trunk");
            boolean available = s.demo || s.hasTrunkReport() && ui.latchedLive(DOORS);
            boolean open = s.trunkOpen();
            press.bind(ui, moving || !available ? -1 : open ? 0 : 100);
            if (loungeBoard(p)) {
                widgetButton(ui, trunk, "PORTA-MALAS", "porta-malas", open, moving, available, false);
                return;
            }
            ui.text(trunk, moving ? "Porta-malas · movendo…" : open ? "Fechar porta-malas" : "Abrir porta-malas");
            ui.styleButton(trunk, open, available && !moving);
        });
    }

    private static void initWidgetButton(NativePanels.Panel p, TextView button) {
        button.setMinHeight(p.ui.dp(58));
        button.setTextSize(15);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setLetterSpacing(.04f);
        button.setLineSpacing(p.ui.dp(4), 1);
    }

    private static void widgetButton(NativePanels ui, TextView button, String name, String description,
                                     boolean open, boolean moving, boolean available, boolean reversible) {
        boolean enabled = available && (!moving || reversible);
        String action = moving ? "MOVENDO…" : !available ? "SEM CONFIRMAÇÃO" : open ? "FECHAR" : "ABRIR";
        String text = action + '\n' + name;
        if (!text.contentEquals(button.getText())) {
            SpannableString span = new SpannableString(text);
            span.setSpan(new RelativeSizeSpan(11f / 15f), 0, action.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            button.setText(span);
            button.setContentDescription(action.toLowerCase(Locale.ROOT) + " " + description);
        }
        int key = 32 | (ui.night() ? 2 : 0) | (enabled ? 1 : 0);
        if (Integer.valueOf(key).equals(button.getTag())) return;
        button.setTag(key);
        button.setEnabled(enabled);
        button.setAlpha(1);
        button.setTextColor(ui.night() ? enabled ? 0xffedf5fa : ui.muted() : enabled ? 0xff152435 : 0xff435366);
        button.setBackground(ui.box(ui.night() ? 0x14ffffff : enabled ? 0xffe2e9ef : 0xffe8edf2,
                ui.night() ? ui.outline() : 0xff9baaba, 9));
    }

    private static void window(NativePanels.Panel p, LinearLayout row, int index, VisibleStatus data) {
        window(p, row, index, data, false);
    }

    private static void window(NativePanels.Panel p, LinearLayout row, int index, VisibleStatus data, boolean console) {
        NativePanels ui = p.ui;
        String corner = CORNERS[index];
        WindowPress press = new WindowPress(data, index);
        Runnable toggle = () -> {
            Snapshot s = new Snapshot(ui);
            double v = NativePanelData.at(s.windows, index);
            if (!press.accepts(s) || !s.canToggleWindow(index)) return;
            if (ui.demo()) {
                StringBuilder raw = new StringBuilder("{");
                for (int i = 0; i < 4; i++) {
                    if (i > 0) raw.append(',');
                    raw.append(i == index ? v == 1 ? 2 : 1 : (int) NativePanelData.at(s.windows, i));
                }
                ui.preview(WINDOWS, raw.append('}').toString());
            } else {
                ui.bodyCommand("toggle_window_" + corner, "", corner, NativeSceneState.WINDOWS + index, v == 1 ? 100 : 0);
            }
        };
        NativePanelStatusWindowTile tile = console ? new NativePanelStatusWindowTile(ui, GLASS_DIRECTIONS[index]) : null;
        TextView button = console ? tile : p.button(CORNER_LABELS[index], toggle);
        button.setOnTouchListener(press);
        if (console) {
            button.setOnClickListener(v -> toggle.run());
            button.setFocusable(true);
            button.setTag("status:glass:" + index);
        }
        p.cell(row, button);
        p.bind(() -> {
            Snapshot s = data.current;
            double v = NativePanelData.at(s.windows, index);
            // A stale travel code must not keep the pending label alive after the timeout.
            boolean inTransit = v == 0 && (s.demo || ui.latchedLive(WINDOWS));
            boolean moving = ui.bodyMoving(corner) || inTransit && ui.reportedWindowTravel(index);
            boolean open = v == 2 || v == 3;
            boolean enabled = s.canToggleWindow(index);
            String state = moving ? "Movendo…" : !enabled ? "Indisponível" : open ? "Fechar" : "Abrir";
            if (tile != null) tile.update(v, state, "Vidro " + CORNER_LABELS[index] + " · " + state, enabled, moving || inTransit);
            else {
                ui.text(button, CORNER_LABELS[index] + "\n" + ("Indisponível".equals(state) ? "—" : state));
                ui.styleButton(button, enabled && open, enabled);
            }
        });
    }

    private static void opening(NativePanels.Panel p, String type, String title, String key) {
        opening(p, p.body, type, title, key, null);
    }

    private static void opening(NativePanels.Panel p, LinearLayout group, String type, String title, String key, Diagram diagram) {
        NativePanels ui = p.ui;
        boolean sunroof = type.equals("sunroof");
        boolean console = diagram != null && p.popup;
        LinearLayout container;
        LinearLayout header;
        TextView percent;
        if (console) {
            container = new LinearLayout(ui.context);
            container.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
            if (!sunroof) size.topMargin = ui.dp(7);
            group.addView(container, size);
            field(p, container);
            header = row(ui, container, 0);
            header.setGravity(Gravity.CENTER_VERTICAL);
            TextView heading = section(p, header, title);
            heading.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            percent = p.text("", 13, false);
            header.addView(percent);
        } else if (diagram != null) {
            container = group;
            header = row(ui, group, sunroof ? 0 : 6);
            section(p, header, title).setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            percent = p.text("", 11, false);
            header.addView(percent);
        } else {
            container = group;
            header = null;
            p.section(title);
            percent = p.label("", 13, false);
        }
        String detentLabel = sunroof ? "Ventilar" : "Metade";
        int closedThrough = NativePanelRoofGesture.closedThrough(p.type);
        NativePanelRoofGesture.Owner owner = sunroof ? ui.glassDrag : ui.shadeDrag;
        int detent = sunroof ? 25 : 50;
        TargetPress primaryPress = new TargetPress(), alternatePress = new TargetPress(), openPress = new TargetPress();
        class RoofSlider extends SeekBar implements SeekBar.OnSeekBarChangeListener, Runnable {
            final NativePanelRoofGesture gesture = new NativePanelRoofGesture();
            boolean cancelled, superseded, started;
            TextView primary, alternate;

            boolean closedAtClick() {
                if (!console) return false;
                if (gesture.tracking) return getProgress() <= 2;
                // The next paint may still be queued. Re-evaluate the two buttons
                // that exchange roles when the roof crosses the closed threshold.
                double reported = roof(ui, key, sunroof);
                return Math.round(NativePanelRoofGesture.displayLevel(
                        reported, ui.bodyTarget(type), roofAvailable(ui, key, reported))) <= 2;
            }

            void syncActions() {
                boolean closed = console && getProgress() <= 2;
                primaryPress.bind(ui, !isEnabled() ? -1 : closed ? detent : 0);
                alternatePress.bind(ui, !isEnabled() ? -1 : closed ? 0 : detent);
                openPress.bind(ui, isEnabled() ? 100 : -1);
                if (!console) return;
                ui.text(primary, closed ? detentLabel : "Fechar");
                ui.text(alternate, closed ? "Fechar" : detentLabel);
            }

            final Runnable supersede = () -> {
                superseded = true;
                finish(true);
            };
            final Paint mark = console && sunroof ? new Paint(Paint.ANTI_ALIAS_FLAG) : null;

            RoofSlider() {
                super(ui.context);
                setOnSeekBarChangeListener(this);
            }

            @Override protected synchronized void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if (mark == null || Math.abs(getProgress() - 25) < 6) return;
                float x = getPaddingLeft() + (getWidth() - getPaddingLeft() - getPaddingRight()) * .25f;
                float y = getHeight() / 2f;
                mark.setColor(ui.muted());
                mark.setStrokeWidth(ui.dp(2));
                canvas.drawLine(x, y - ui.dp(7), x, y + ui.dp(7), mark);
            }

            @Override public boolean onTouchEvent(MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) superseded = false;
                // SeekBar moves its thumb before notifying the listener. A stale UP
                // must end tracking without changing the next session's preset action.
                if (superseded && action == MotionEvent.ACTION_MOVE) return true;
                MotionEvent input = event;
                if (superseded && action == MotionEvent.ACTION_UP) {
                    input = MotionEvent.obtain(event);
                    input.setAction(MotionEvent.ACTION_CANCEL);
                }
                cancelled = input.getActionMasked() == MotionEvent.ACTION_CANCEL;
                try { return super.onTouchEvent(input); }
                finally {
                    cancelled = false;
                    if (input != event) input.recycle();
                }
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {
                owner.start(supersede, gesture);
                superseded = started = false;
                gesture.begin(getProgress());
            }

            @Override public void onProgressChanged(SeekBar bar, int value, boolean user) {
                if (!user || cancelled || superseded) return;
                if (!ui.demo() && !ui.host.requestVehicleControl()) {
                    // Restore the last confirmed value before a drag can move the diagram or the 3D roof.
                    setProgress(gesture.tracking ? gesture.lastCommanded() : (int) Math.round(roof(ui, key, sunroof)));
                    return;
                }
                int pending = snapLevel(sunroof, value, !gesture.tracking);
                if (pending != value) setProgress(pending);
                double reported = roof(ui, key, sunroof);
                if (!roofAvailable(ui, key, reported)) {
                    finish(true);
                    return;
                }
                ui.text(percent, pending + "%");
                if (!gesture.tracking) {
                    preset(ui, type, key, pending, false);
                    return;
                }
                if (gesture.preview == pending) return;
                if (!started) {
                    started = true;
                    ui.host.beginRoofGesture(sunroof ? NativeSceneState.ROOF : NativeSceneState.SHADE);
                }
                boolean crossed = (gesture.preview <= closedThrough) != (pending <= closedThrough);
                gesture.previewLevel(sunroof ? NativeSceneState.ROOF : NativeSceneState.SHADE,
                        pending, (float) reported, SystemClock.elapsedRealtime());
                if (crossed) {
                    syncActions();
                    ui.invalidatePanels();
                }
                if (diagram != null) diagram.previewRoof(sunroof, pending);
                ui.host.onOpening(sunroof ? NativeSceneState.ROOF : NativeSceneState.SHADE, pending, true);
                removeCallbacks(this);
                postDelayed(this, 140);
            }

            @Override public void run() {
                int pending = gesture.preview;
                if (gesture.tracking && !cancelled && hasWindowFocus() && isShown() && gesture.needsSend(pending)
                        && level(ui, type, key, pending, false, gesture)) gesture.sent(pending);
            }

            @Override public void onStopTrackingTouch(SeekBar bar) {
                finish(cancelled);
                superseded = false;
            }

            void finish(boolean cancel) {
                removeCallbacks(this);
                if (!gesture.tracking) return;
                owner.release(supersede);
                gesture.tracking = false;
                // A late MOVE or UP after focus loss must not become a discrete preset.
                boolean restorePreview = !superseded || !ui.foreground;
                if (cancel) superseded = true;
                int previous = gesture.lastCommanded();
                int value = cancel ? previous : gesture.settledLevel(sunroof);
                boolean available = roofAvailable(ui, key, sunroof);
                boolean committed = available && !cancel && gesture.needsSend(value)
                        && level(ui, type, key, value, false, gesture);
                int requested = !committed && available ? ui.bodyTarget(type) : -1;
                // Binding skips a held slider. On release without a new write, reconcile
                // the latest sample without overriding an in-flight target with a travel echo.
                if (!committed) {
                    value = available ? (int) Math.round(NativePanelRoofGesture.displayLevel(
                            roof(ui, key, sunroof), requested, true)) : previous;
                }
                setProgress(value);
                syncActions();
                if ((gesture.preview <= closedThrough) != (value <= closedThrough)) ui.invalidatePanels();
                ui.text(percent, available ? roofLabel(value, requested, ui.bodyMoving(type)) : "—");
                if (diagram != null) diagram.endRoofPreview(sunroof, value);
                if (restorePreview && started && !committed && value != gesture.preview) {
                    ui.host.onOpening(sunroof ? NativeSceneState.ROOF : NativeSceneState.SHADE, value, true);
                }
            }

            @Override public void onWindowFocusChanged(boolean focused) {
                super.onWindowFocusChanged(focused);
                if (!focused) finish(true);
            }

            @Override protected void onDetachedFromWindow() {
                finish(true);
                super.onDetachedFromWindow();
            }
        }
        RoofSlider seek = new RoofSlider();
        seek.setMax(100);
        seek.setMinimumHeight(ui.dp(console ? 42 : 34));
        seek.setContentDescription(title);
        if (console) {
            seek.setPadding(ui.dp(24), 0, ui.dp(24), 0);
            seek.setSplitTrack(false);
            GradientDrawable thumb = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                    new int[]{0xffffffff, 0xffd7e0e7});
            thumb.setShape(GradientDrawable.OVAL);
            thumb.setSize(ui.dp(32), ui.dp(32));
            thumb.setStroke(ui.dp(2), 0xeaffffff);
            seek.setThumb(thumb);
            seek.setThumbOffset(ui.dp(16));
            GradientDrawable well = ui.box(0x2effffff, 0, 3);
            GradientDrawable fill = ui.box(ui.accent(), 0, 3);
            LayerDrawable track = new LayerDrawable(new Drawable[]{well, new ClipDrawable(fill, Gravity.LEFT, ClipDrawable.HORIZONTAL)});
            track.setId(0, android.R.id.background);
            track.setId(1, android.R.id.progress);
            for (int i = 0; i < track.getNumberOfLayers(); i++) {
                track.setLayerHeight(i, ui.dp(6));
                track.setLayerGravity(i, Gravity.CENTER_VERTICAL | Gravity.FILL_HORIZONTAL);
            }
            seek.setProgressDrawable(track);
        }
        LinearLayout.LayoutParams seekSize = new LinearLayout.LayoutParams(-1, ui.dp(console ? 44 : 34));
        seekSize.topMargin = ui.dp(console ? 4 : 0);
        container.addView(seek, seekSize);
        LinearLayout row = row(ui, container, console ? 5 : 0);
        TextView close = p.button("Fechar", () -> {
            int target = seek.closedAtClick() ? detent : 0;
            if (primaryPress.accepts(ui, target)) preset(ui, type, key, target, target == 0);
        });
        TextView mid = p.button(detentLabel, () -> {
            int target = seek.closedAtClick() ? 0 : detent;
            if (alternatePress.accepts(ui, target)) preset(ui, type, key, target, target == 0);
        });
        TextView open = p.button("Abrir", () -> {
            if (openPress.accepts(ui, 100)) preset(ui, type, key, 100, true);
        });
        close.setOnTouchListener(primaryPress);
        mid.setOnTouchListener(alternatePress);
        open.setOnTouchListener(openPress);
        p.cell(row, close);
        if (console) {
            seek.primary = close;
            seek.alternate = mid;
            for (TextView preset : new TextView[]{close, mid, open}) {
                consoleButton(preset, 8, ui.dp(31));
                preset.setPadding(ui.dp(4), 0, ui.dp(4), 0);
            }
            LinearLayout.LayoutParams alt = new LinearLayout.LayoutParams(-2, ui.dp(24));
            alt.rightMargin = ui.dp(7);
            header.addView(mid, 1, alt);
        } else p.cell(row, mid);
        p.cell(row, open);
        p.bind(new Runnable() {
            private int lastAccent, lastOutline;
            @Override public void run() {
                double reported = roof(ui, key, sunroof);
                boolean known = roofAvailable(ui, key, reported);
                boolean moving = ui.bodyMoving(type);
                int requested = ui.bodyTarget(type);
                int at = (int) Math.round(NativePanelRoofGesture.displayLevel(reported, requested, known));
                if (!known) seek.finish(true);
                if (!seek.gesture.tracking) {
                    ui.text(percent, known ? roofLabel(at, requested, moving) : "—");
                    if (at != seek.getProgress()) seek.setProgress(at);
                }
                if (seek.isEnabled() != known) seek.setEnabled(known);
                seek.syncActions();
                if (console) {
                    ui.styleButton(close, false, known);
                    ui.styleButton(mid, false, known);
                    ui.styleButton(open, false, known);
                } else {
                    ui.styleButton(close, known && at == 0, known);
                    ui.styleButton(mid, known && at == detent, known);
                    ui.styleButton(open, known && at == 100, known);
                }
                int accent = ui.accent();
                if (accent != lastAccent) {
                    lastAccent = accent;
                    ColorStateList tint = ColorStateList.valueOf(accent);
                    seek.setProgressTintList(tint);
                    if (!console) seek.setThumbTintList(tint);
                }
                if (console && lastOutline != ui.outline()) {
                    lastOutline = ui.outline();
                    seek.setBackground(ui.box(ui.night() ? 0x47000000 : 0x19203040, lastOutline, 13));
                    seek.setPadding(ui.dp(24), 0, ui.dp(24), 0);
                }
            }
        });
    }

    private static String roofLabel(int value, int requested, boolean moving) {
        if (moving) return value + "% · MOVENDO…";
        return requested >= 0 ? "SEM CONFIRMAÇÃO" : value + "%";
    }

    static int snapLevel(boolean sunroof, int progress, boolean commit) {
        int detent = sunroof ? 25 : 50;
        return Math.abs(progress - detent) <= (commit ? 6 : 3) ? detent : progress;
    }

    private static void preset(NativePanels ui, String type, String key, int progress, boolean endpoint) {
        boolean glass = SUN.equals(key);
        if (!roofAvailable(ui, key, glass)) return;
        (glass ? ui.glassDrag : ui.shadeDrag).replace(null);
        if (!endpoint) ui.host.beginRoofGesture(glass ? NativeSceneState.ROOF : NativeSceneState.SHADE);
        level(ui, type, key, progress, endpoint, null);
    }

    private static boolean level(NativePanels ui, String type, String key, int progress, boolean endpoint,
                                 NativePanelRoofGesture gesture) {
        if (ui.demo()) {
            boolean sunroof = key.equals(SUN);
            ui.preview(PREVIEW_ROOF + key, Integer.toString(progress));
            ui.preview(key, Double.toString(previewRoofSignal(sunroof, progress)));
            if (!endpoint) ui.host.onOpening(sunroof ? NativeSceneState.ROOF : NativeSceneState.SHADE, progress, true);
        } else if (ui.foreground && roofAvailable(ui, key, key.equals(SUN))) {
            return ui.bodyCommand(endpoint ? (progress == 0 ? "close_" : "open_") + type : "set_" + type + "_level",
                    endpoint ? "" : Integer.toString(progress), type,
                    SUN.equals(key) ? NativeSceneState.ROOF : NativeSceneState.SHADE, progress, gesture);
        } else return false;
        return true;
    }

    static double previewRoofSignal(boolean sunroof, int progress) {
        if (!sunroof) return progress;
        if (progress == 25) return 200;
        return Math.max(0, (progress - 25) * 100d / 75);
    }

    private static boolean roofAvailable(NativePanels ui, String key, boolean sunroof) {
        return roofAvailable(ui, key, roof(ui, key, sunroof));
    }

    private static boolean roofAvailable(NativePanels ui, String key, double reported) {
        return ui.demo() || ui.latchedLive(key) && NativePanelData.finite(reported);
    }

    private static void unit(NativePanels.Panel p, LinearLayout row, String key, String fallback, String label) {
        unit(p, row, key, fallback, label, 40);
    }

    private static void unit(NativePanels.Panel p, LinearLayout row, String key, String fallback, String label, int height) {
        String value = label.toLowerCase(Locale.ROOT).replace("°", "");
        TextView b = p.button(label, () -> p.ui.preferenceSet(key, value));
        if (height != 40) {
            b.setMinHeight(p.ui.dp(height));
            b.setTextSize(10);
            b.setPadding(p.ui.dp(2), 0, p.ui.dp(2), 0);
        }
        p.cell(row, b);
        p.bind(() -> p.ui.styleButton(b, value.equals(p.ui.preference(key, fallback)), true));
    }

    private static void tireReading(NativePanels.Panel p, LinearLayout row, int index, VisibleStatus data) {
        TextView value = p.text("", 12, false);
        p.cell(row, value);
        p.bind(() -> {
            Snapshot s = data.current;
            String pressure = s.pressure(index);
            if (!NativePanelData.DASH.equals(pressure)) pressure += " " + s.unit();
            p.ui.text(value, CORNER_LABELS[index] + "\n" + pressure
                    + "\n" + s.temperature(index) + (s.warning(index) ? "  !" : ""));
            value.setTextColor(s.warning(index) ? ALERT : p.ui.ink());
        });
    }

    static float reportedRoof(NativePanels ui, int panel) {
        boolean sunroof = panel == NativeSceneState.ROOF;
        return (float) roof(ui, sunroof ? SUN : SHADE, sunroof);
    }

    private static double roof(NativePanels ui, String key, boolean sunroof) {
        String value = ui.value(key, "");
        if (ui.demo()) {
            double preview = NativePanelData.number(ui.value(PREVIEW_ROOF + key, ""));
            if (NativePanelData.finite(preview)) return preview;
            if (value.isEmpty()) value = ui.read(key);
            if (value.isEmpty()) return sunroof ? NativePanelStatusDemo.ROOF_PERCENT : NativePanelStatusDemo.SHADE_PERCENT;
        }
        double raw = NativePanelData.at(NativePanelData.vector(value), 0);
        if (raw < 0 || !NativePanelData.finite(raw)) return Double.NaN;
        if (sunroof && raw != 0) return raw > 100 ? 25 : 25 + raw * .75;
        return Math.min(100, raw);
    }

    static boolean windowsConfirmed(double[] windows) {
        return windows.length == CORNERS.length && reportedWindows(windows, false) == CORNERS.length;
    }

    static boolean windowConfirmed(double[] windows, int corner) {
        // The scene and command acknowledgements both require a four-corner report.
        if (windows.length != CORNERS.length) return false;
        double value = windows[corner];
        return value == 1 || value == 2 || value == 3;
    }

    static int reportedWindows(double[] windows, boolean onlyOpen) {
        int count = 0;
        for (int i = 0; i < CORNERS.length; i++) {
            double state = NativePanelData.at(windows, i);
            if (state == 2 || state == 3 || !onlyOpen && state == 1) count++;
        }
        return count;
    }

    private static final class VisibleStatus {
        Snapshot current;
    }

    static double pressureBar(double pressure) {
        if (pressure >= 1 && pressure <= 5) return pressure;
        if (pressure >= 15 && pressure <= 72) return pressure / PSI_PER_BAR;
        if (pressure >= 100 && pressure <= 500) return pressure / 100;
        return Double.NaN;
    }

    // These are two aggregate lamps. A braced payload uses the first slot only.
    static boolean tireLamp(String vehicle, String cluster) {
        return Boolean.TRUE.equals(TripSignals.parseBool(vehicle)) || Boolean.TRUE.equals(TripSignals.parseBool(cluster));
    }

    static boolean hasDoorVector(String raw) {
        return raw.indexOf(',') >= 0 || raw.startsWith("{") || raw.startsWith("[");
    }

    static double[] doorReadings(String raw) {
        return openingReadings(raw, true);
    }

    // Reject malformed reports as a whole, just like the scene and command acknowledgements.
    private static double[] openingReadings(String raw, boolean permitMask) {
        if (raw == null || raw.isEmpty()) return new double[0];
        int[] slots = NativeSceneState.slots(raw, permitMask);
        if (slots == null) return new double[0];
        double[] result = new double[slots.length];
        for (int i = 0; i < slots.length; i++) result[i] = slots[i];
        return result;
    }

    static int tireCornerFlags(String raw) {
        if (raw == null || raw.isEmpty()) return 0;
        String[] fields = raw.trim().replace("{", "").replace("}", "")
                .replace("[", "").replace("]", "").split(",", -1);
        if (fields.length < CORNERS.length) return 0;
        int flags = 0;
        for (int i = 0; i < CORNERS.length; i++) {
            String field = fields[i].trim();
            if ("1".equals(field) || "true".equalsIgnoreCase(field)) flags |= 1 << i;
        }
        return flags;
    }

    static final class Snapshot {
        final NativePanels ui;
        final double[] doors, windows, belts, tires;
        final int pressureWarnings, temperatureWarnings;
        final double roof, shade;
        final boolean demo;
        final int session;
        private final boolean tireObserved, tireAlert, explicitDoors;
        private final String pressureUnit;
        private final boolean fahrenheit;

        Snapshot(NativePanels ui) {
            this.ui = ui;
            demo = ui.demo();
            session = ui.vehicleSession();
            String doorVector = ui.value(DOORS, "");
            if (demo && doorVector.isEmpty()) doorVector = ui.read(DOORS);
            if (demo && doorVector.isEmpty()) doorVector = NativePanelStatusDemo.doors(ui.demoDoorPhase());
            explicitDoors = hasDoorVector(doorVector.trim());
            doors = doorReadings(doorVector);
            windows = openingReadings(ui.value(WINDOWS, "{3,2,1,1}"), false);
            belts = NativePanelData.vector(ui.value(BELTS, "{1,0,0,0,0}"));
            tireObserved = ui.stamp(TIRES) != 0 || ui.stamp(PRESS) != 0 || ui.stamp(TEMP) != 0
                    || ui.stamp(TPMS) != 0 || ui.stamp(TPMS_LAMP) != 0;
            // A warning by itself must suppress the demo pressures just like a complete reading.
            tires = NativePanelData.vector(demo && !tireObserved ? "{2.4,29,2.4,30,2.3,31,2.3,31}" : ui.read(TIRES));
            if (tires.length >= CORNERS.length * 2) {
                for (int i = 0; i < CORNERS.length * 2; i += 2) tires[i] = pressureBar(tires[i]);
            }
            tireAlert = tireLamp(ui.read(TPMS), ui.read(TPMS_LAMP));
            pressureWarnings = tireCornerFlags(ui.read(PRESS));
            temperatureWarnings = tireCornerFlags(ui.read(TEMP));
            roof = roof(ui, SUN, true);
            shade = roof(ui, SHADE, false);
            pressureUnit = ui.preference(PRESSURE_PREF, "bar");
            fahrenheit = "f".equals(ui.preference(TEMP_PREF, "c"));
        }
        boolean trunkOpen() { return door(4) > 0; }
        // The legacy bitmask is display-only. Commands require a live, explicit hatch slot.
        boolean hasTrunkReport() { return explicitDoors && NativePanelData.finite(door(4)); }
        double door(int index) {
            double state = NativePanelData.at(doors, index == 4 ? 5 : index);
            return state >= 0 && NativePanelData.finite(state) ? state : Double.NaN;
        }
        boolean windowsOpen() {
            return openWindowCount() > 0;
        }
        int openWindowCount() { return reportedWindows(windows, true); }
        boolean hasWindowState() { return reportedWindows(windows, false) > 0; }
        int beltCount() { return count(belts, BELT_LABELS.length, 1, Double.POSITIVE_INFINITY); }
        boolean hasBeltState() { return count(belts, BELT_LABELS.length, 0, Double.POSITIVE_INFINITY) > 0; }
        boolean tiresKnown() {
            for (int i = 0; i < 4; i++) if (NativePanelData.finite(bar(i))) return true;
            return false;
        }
        String windowHeading() {
            if (demo) return "VIDROS";
            if (windows.length == 0) return "VIDROS · SEM LEITURA";
            if (!ui.latchedLive(WINDOWS)) return "VIDROS · DADOS ANTIGOS";
            if (windowsMoving()) return "VIDROS · MOVENDO…";
            if (windowsConfirmed(windows)) return "VIDROS";
            return hasWindowState() ? "VIDROS · LEITURA PARCIAL" : "VIDROS · SEM LEITURA";
        }
        boolean canToggleWindow(int corner) {
            return windowConfirmed(windows, corner) && !ui.bodyMoving(CORNERS[corner])
                    && (demo || ui.latchedLive(WINDOWS));
        }
        boolean windowsMoving() {
            return ui.bodyMoving("windows") || ui.reportedWindowTravel(-1);
        }
        boolean canControlWindows() { return demo || ui.latchedLive(WINDOWS) && windowsConfirmed(windows); }
        String source(boolean tireOnly) {
            if (demo && (!tireOnly || !tireObserved)) return NativePanels.DEMO;
            boolean known = tireOnly ? tireObserved : knownOpenings() > 0;
            boolean fresh = ui.busLive(SystemClock.elapsedRealtime());
            if (!known) return tireOnly ? "INDISPONÍVEL · SEM SINAL DO TPMS" : "INDISPONÍVEL · SEM CONFIRMAÇÃO DO VEÍCULO";
            if (!fresh) return "VEÍCULO · DESATUALIZADO";
            return tireOnly || knownOpenings() == 5 ? "VEÍCULO · AO VIVO" : "PARCIAL · ESTADO DO VEÍCULO";
        }
        int knownOpenings() {
            int count = 0;
            for (int i = 0; i < 5; i++) if (NativePanelData.finite(door(i))) count++;
            return count;
        }
        int openDoorCount() {
            int count = 0;
            for (int i = 0; i < 5; i++) if (door(i) > 0) count++;
            return count;
        }
        String summary() {
            int last = -1;
            int open = 0;
            for (int i = 0; i < 5; i++) {
                if (door(i) > 0) { open++; last = i; }
            }
            if (open == 1) return DOOR_LABELS[last] + (last == 4 ? " aberto" : " aberta");
            if (open > 1) return open + " aberturas";
            if (warningCount() > 0 || aggregateWarning()) return tireSummary();
            int count = knownOpenings();
            return count == 5 ? "Tudo fechado" : count > 0 ? "Status parcial" : "Status indisponível";
        }
        String tireSummary() {
            int count = warningCount();
            if (count > 1) return count + " pneus precisam de atenção";
            if (count > 0) {
                for (int i = 0; i < 4; i++) if (warning(i)) {
                    String warning = pressureWarning(i) && temperatureWarning(i) ? "pressão e temperatura"
                            : pressureWarning(i) ? "verificar pressão" : "temperatura alta";
                    return CORNER_LABELS[i] + " · " + warning;
                }
            }
            if (aggregateWarning()) return "Alerta TPMS · posição não informada";
            return tiresKnown() ? "Pressão dos pneus" : "Pressão indisponível";
        }
        int warningCount() {
            int count = 0;
            for (int i = 0; i < 4; i++) if (warning(i)) count++;
            return count;
        }
        boolean aggregateWarning() { return tireAlert; }
        boolean warning(int index) { return pressureWarning(index) || temperatureWarning(index); }
        boolean pressureWarning(int index) {
            double pressure = bar(index);
            return (pressureWarnings & (1 << index)) != 0 || pressure < 1.9 || pressure > 3.2;
        }
        boolean temperatureWarning(int index) {
            return (temperatureWarnings & (1 << index)) != 0 || celsius(index) >= 80;
        }
        double bar(int index) {
            return tires.length >= CORNERS.length * 2 ? tires[index * 2] : Double.NaN;
        }
        double celsius(int index) {
            if (tires.length < CORNERS.length * 2) return Double.NaN;
            double t = tires[index * 2 + 1];
            return t >= -50 && t <= 150 ? t : Double.NaN;
        }
        String pressure(int i) {
            double bar = bar(i);
            if (pressureUnit.equals("kpa")) return NativePanelData.format(NativePanelData.truncate(bar * 100, 0), 0);
            if (pressureUnit.equals("psi")) return NativePanelData.format(NativePanelData.truncate(bar * PSI_PER_BAR, 1), 1);
            return NativePanelData.format(NativePanelData.truncate(bar, 1), 1);
        }
        String unit() { return pressureUnit.equals("kpa") ? "kPa" : pressureUnit.equals("psi") ? "PSI" : "BAR"; }
        String temperature(int i) {
            double n = celsius(i);
            return NativePanelData.limit(NativePanelData.truncate(fahrenheit ? n * 1.8 + 32 : n, 0), 0, fahrenheit ? "°F" : "°C");
        }
        String beltSummary() {
            StringBuilder open = new StringBuilder();
            for (int i = 0; i < BELT_LABELS.length; i++) {
                if (!(NativePanelData.at(belts, i) > 0)) continue;
                if (open.length() > 0) open.append(" · ");
                open.append(BELT_LABELS[i]);
            }
            return open.length() > 0 ? open.toString() : belts.length > 0 ? "Nenhum informado" : "—";
        }
        String illustrationDescription(String summary, String source) {
            StringBuilder label = new StringBuilder("Diagrama do veículo. ")
                    .append(summary).append(". ").append(source);
            for (int i = 0; i < 4; i++) {
                label.append(". Pneu ").append(CORNER_LABELS[i]).append(' ')
                        .append(NativePanelData.finite(bar(i)) ? pressure(i) + " " + unit() : NativePanelData.DASH)
                        .append(", ").append(temperature(i));
                if (warning(i)) label.append(", atenção");
            }
            return label.append(". Abrir controles do teto solar e da cortina").toString();
        }
    }

    static int count(double[] states, int slots, double min, double max) {
        int result = 0;
        for (int i = 0; i < slots; i++) {
            double state = NativePanelData.at(states, i);
            if (NativePanelData.finite(state) && state >= min && state <= max) result++;
        }
        return result;
    }

    private static final class Diagram extends android.view.View {
        final NativePanels ui;
        final boolean compact, console, board;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint boardText, boardShadow;
        private final RectF bounds = new RectF();
        private final RectF imageBounds = new RectF();
        private final android.graphics.Rect visible = new android.graphics.Rect();
        private final Typeface readoutFont = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        private final String[] readouts = new String[4];
        private final String[] temperatures = new String[4];
        private static final int FIXED = 14, GLASS = 15;
        private static final float[] BELT_X = { .39f,.61f,.365f,.5f,.635f };
        private final String[] requested = new String[16];
        private final Bitmap[] layers = new Bitmap[requested.length];
        private final java.util.List<NativePanelStatusLayerMotion<Bitmap>> overlays = java.util.Arrays.asList(
                new NativePanelStatusLayerMotion<>(), new NativePanelStatusLayerMotion<>(),
                new NativePanelStatusLayerMotion<>(), new NativePanelStatusLayerMotion<>(), new NativePanelStatusLayerMotion<>());
        private final NativeStatusMotion glass = new NativeStatusMotion(true);
        private final NativeStatusMotion shade = new NativeStatusMotion(false);
        private boolean animate;
        private int warnings;
        private boolean draggingGlass, draggingShade;
        private boolean frameQueued;
        private final Runnable frame = () -> {
            frameQueued = false;
            invalidate();
        };
        private long warningStart;
        private Snapshot snapshot;
        Diagram(NativePanels ui, boolean compact) {
            this(ui, compact, false);
        }
        Diagram(NativePanels ui, boolean compact, boolean console) {
            this(ui, compact, console, false);
        }
        Diagram(NativePanels ui, boolean compact, boolean console, boolean board) {
            super(ui.context);
            this.ui = ui;
            this.compact = compact;
            this.console = console;
            this.board = board;
            if (board) {
                boardText = new Paint(Paint.ANTI_ALIAS_FLAG);
                boardText.setTypeface(readoutFont);
                boardShadow = new Paint(Paint.ANTI_ALIAS_FLAG);
                boardShadow.setShader(new RadialGradient(0, 0, 1, new int[]{0x62000000, 0x41000000, 0},
                        new float[]{0f, .55f, 1f}, Shader.TileMode.CLAMP));
            } else boardText = boardShadow = null;
            setContentDescription("Diagrama do veículo");
        }
        void snapshot(Snapshot value) {
            snapshot = value;
            long now = SystemClock.elapsedRealtime();
            animate = android.os.Build.VERSION.SDK_INT < 26 || android.animation.ValueAnimator.areAnimatorsEnabled();
            if (!draggingGlass) glass.set(displayRoof(value.roof, "sunroof", SUN), now, animate);
            if (!draggingShade) shade.set(displayRoof(value.shade, "curtain", SHADE), now, animate);
            int next = 0;
            for (int i=0;i<BELT_X.length;i++) if (NativePanelData.at(value.belts,i)>0) next |= 1<<i;
            if (warnings==0 && next!=0) warningStart = now;
            warnings = next;
            layer(0, "base.png");
            layer(FIXED, "roof-glass-fixed-v3.png");
            layer(GLASS, "roof-glass-front-v3.png");
            for (int i = 0; i < 4; i++) {
                readouts[i] = value.pressure(i);
                temperatures[i] = value.temperature(i);
                String corner = CORNERS[i];
                doorLayers(i, value.door(i) > 0);
                double glass = NativePanelData.at(value.windows, i);
                if (glass != 0) layer(9 + i, glass == 2 ? "window-" + corner + "-open-v2.png"
                        : glass == 3 ? "window-" + corner + "-partial-v2.png" : null);
            }
            layer(13, value.trunkOpen() ? "tailgate-open-v2.png" : null);
            invalidate();
        }

        private double displayRoof(double reported, String target, String signal) {
            return NativePanelRoofGesture.displayLevel(reported, ui.bodyTarget(target), roofAvailable(ui, signal, reported));
        }

        void previewRoof(boolean sunroof, int level) {
            if (sunroof) draggingGlass = true;
            else draggingShade = true;
            NativeStatusMotion motion = sunroof ? glass : shade;
            motion.set(level, SystemClock.elapsedRealtime(), false);
            invalidate();
        }

        void endRoofPreview(boolean sunroof, int level) {
            previewRoof(sunroof, level);
            if (sunroof) draggingGlass = false;
            else draggingShade = false;
        }

        private void layer(int index, String filename) {
            if (java.util.Objects.equals(filename, requested[index])) return;
            requested[index] = filename;
            if (filename == null) {
                setLayer(index, null);
                return;
            }
            ui.art.load("ui/vehicle-status/" + filename, bitmap -> {
                if (!filename.equals(requested[index])) return;
                setLayer(index, bitmap);
            });
        }

        private void doorLayers(int corner, boolean open) {
            int panel = 1 + corner, wing = 5 + corner;
            String stem = "door-" + CORNERS[corner];
            String filename = stem + (open ? "-cavity-v1.png" : "-closed-v4.png");
            if (filename.equals(requested[panel])) return;
            requested[panel] = filename;
            ui.art.load("ui/vehicle-status/" + filename, bitmap -> {
                if (!filename.equals(requested[panel])) return;
                if (open) {
                    ui.art.load("ui/vehicle-status/" + stem + "-open-v3.png", door -> {
                        if (!filename.equals(requested[panel])) return;
                        layers[panel] = bitmap;
                        layers[wing] = door;
                        invalidate();
                    });
                } else {
                    layers[panel] = bitmap;
                    layers[wing] = null;
                    invalidate();
                }
            });
        }

        private void setLayer(int index, Bitmap bitmap) {
            if (index >= 9 && index < FIXED) {
                overlays.get(index - 9).set(bitmap, SystemClock.elapsedRealtime(), animate && visibleForMotion());
            } else {
                layers[index] = bitmap;
            }
            invalidate();
        }

        private boolean visibleForMotion() {
            return ui.foreground && isShown() && hasWindowFocus() && getWindowVisibility() == VISIBLE
                    && getGlobalVisibleRect(visible);
        }

        @Override public void onWindowFocusChanged(boolean focused) {
            super.onWindowFocusChanged(focused);
            if (focused) invalidate();
            else stopFrames();
        }

        @Override protected void onDetachedFromWindow() {
            stopFrames();
            super.onDetachedFromWindow();
        }

        private void stopFrames() {
            if (!frameQueued) return;
            removeCallbacks(frame);
            frameQueued = false;
        }

        @Override protected void onDraw(Canvas c) {
            if (snapshot == null) return;
            long now = SystemClock.elapsedRealtime();
            boolean animating = false;
            imageBounds.set(-39, -53, 39, 53);
            c.save();
            c.translate(getWidth() / 2f, getHeight() / 2f);
            // _statusWidgetFit: leave two 66dp columns for 1×1 readings, or stack in the corners.
            float sideHeight = board && compact ? Math.min(getHeight(), (getWidth() - ui.dp(132)) / .732f) : 0;
            boolean stacked = board && compact && sideHeight < getHeight() * .62f;
            float artHeight = stacked ? Math.max(0, getHeight() - ui.dp(76)) : (float) Math.floor(sideHeight);
            float scale = board && compact ? artHeight / 106f : board ? squareWidgetArtScale(getWidth(), getHeight(), ui.dp(37))
                    : Math.min(getWidth() / 205f, getHeight() / 104f);
            c.scale(scale, scale);
            if (board) {
                int shadow = c.save();
                c.translate(0, 5);
                c.scale(32, 52);
                c.drawCircle(0, 0, 1, boardShadow);
                c.restoreToCount(shadow);
            }
            if (layers[0] == null) {
                fill(c, -26, -48, 26, 48, 15, ui.inset());
                paint.setColor(ui.muted());
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1.5f);
                bounds.set(-26, -48, 26, 48);
                c.drawRoundRect(bounds, 15, 15, paint);
                fill(c, -18, -31, 18, 25, 7, ui.outline());
            } else {
                animating = drawArt(c, now);
            }
            drawRoof(c, now);
            animating |= glass.moving(now) || shade.moving(now);
            for (int i = 0; i < 4; i++) {
                int x = i % 2 == 0 ? -1 : 1;
                float y = i < 2 ? -24 : 24;
                int tireColor = snapshot.warning(i) ? console || board ? alertColor(ui) : ALERT : ui.muted();
                if (layers[0] == null || snapshot.warning(i)) fill(c, x * 33 - 3, y - 9, x * 33 + 3, y + 9, 3, tireColor);
                if (!board) drawSideTire(c, i, x, y);
                if (layers[0] == null && (snapshot.door(i) > 0 || NativePanelData.at(snapshot.windows, i) >= 2)) {
                    paint.setColor(snapshot.door(i) > 0 ? ALERT : ui.accent());
                    paint.setStrokeWidth(2);
                    c.drawLine(x * 26, y - 4, x * 36, y + 5, paint);
                }
            }
            if (layers[0] == null && snapshot.trunkOpen()) fill(c, -22, 42, 22, 47, 2, ALERT);
            if (warnings != 0) drawSeatBelts(c, now);
            c.restore();
            if (board) for (int i = 0; i < 4; i++) drawBoardTire(c, i, stacked, artHeight);
            if (!frameQueued && animate && (animating || warnings != 0) && visibleForMotion()) {
                frameQueued = true;
                postDelayed(frame, 33);
            }
        }

        private void drawBoardTire(Canvas canvas, int corner, boolean stacked, float artHeight) {
            boolean left = (corner & 1) == 0;
            boolean known = NativePanelData.finite(snapshot.bar(corner));
            float x = getWidth() * (left ? .12f : .74f);
            float y = getHeight() * (corner < 2 ? .25f : .75f) + ui.dp(compact ? 2 : 7);
            int gap = ui.dp(compact ? 3 : 4);
            int unitSize = ui.dp(stacked ? 7 : compact ? 8 : 11);
            boardText.setTextAlign(Paint.Align.LEFT);
            boardText.setTextSize(unitSize);
            String unit = snapshot.unit();
            float unitWidth = known ? boardText.measureText(unit) + gap : 0;
            boardText.setTextSize(ui.dp(stacked ? 20 : compact ? 26 : 34));
            boardText.setTextScaleX(1);
            if (stacked) {
                x = left ? 0 : getWidth();
                y = corner < 2 ? ui.dp(16) : getHeight() - ui.dp(22);
                boardText.setTextAlign(left ? Paint.Align.LEFT : Paint.Align.RIGHT);
            } else if (compact) {
                float inset = artHeight * .366f + ui.dp(8);
                float available = getWidth() / 2f - inset - unitWidth;
                float width = boardText.measureText(readouts[corner]);
                if (width > available && width > 0) boardText.setTextScaleX(available / width);
                x = getWidth() / 2f + (left ? -inset - unitWidth - boardText.measureText(readouts[corner]) : inset);
            }
            boardText.setColor(snapshot.pressureWarning(corner) ? alertColor(ui) : known ? ui.ink() : ui.muted());
            canvas.drawText(readouts[corner], x, y, boardText);
            float edge = x + boardText.measureText(readouts[corner]) + unitWidth;
            boardText.setTextScaleX(1);
            if (known) {
                boardText.setTextSize(unitSize);
                if (!snapshot.pressureWarning(corner)) boardText.setColor(ui.muted());
                canvas.drawText(unit, stacked ? x : edge - unitWidth + gap, stacked ? y + ui.dp(9) : y, boardText);
            }
            if (!stacked) boardText.setTextAlign(left ? Paint.Align.RIGHT : Paint.Align.LEFT);
            boardText.setTextSize(ui.dp(stacked ? 10 : compact ? 13 : 17));
            boardText.setColor(snapshot.temperatureWarning(corner) ? alertColor(ui)
                    : NativePanelData.finite(snapshot.celsius(corner)) ? ui.ink() : ui.muted());
            canvas.drawText(temperatures[corner], left && !stacked ? edge : x, y + ui.dp(stacked ? 20 : compact ? 16 : 23), boardText);
        }

        private void drawSideTire(Canvas canvas, int corner, int side, float axle) {
            boolean known = NativePanelData.finite(snapshot.bar(corner));
            float edge = side * 43;
            paint.setTypeface(readoutFont);
            paint.setTextAlign(side < 0 ? Paint.Align.RIGHT : Paint.Align.LEFT);
            paint.setTextSize(8);
            String unit = snapshot.unit();
            float unitWidth = known ? paint.measureText(unit) + 3 : 0;
            paint.setColor(snapshot.pressureWarning(corner) ? alertColor(ui) : ui.muted());
            if (known && side < 0) canvas.drawText(unit, edge, axle + 4, paint);
            paint.setTextSize(console ? 25 : compact ? 17 : 15);
            paint.setColor(snapshot.pressureWarning(corner) ? alertColor(ui) : known ? ui.ink() : ui.muted());
            canvas.drawText(readouts[corner], side < 0 ? edge - unitWidth : edge, axle + 4, paint);
            if (known && side > 0) {
                float next = edge + paint.measureText(readouts[corner]) + 3;
                paint.setTextSize(8);
                paint.setColor(snapshot.pressureWarning(corner) ? alertColor(ui) : ui.muted());
                canvas.drawText(unit, next, axle + 4, paint);
            }
            paint.setTextSize(console ? 14 : compact ? 9 : 10);
            paint.setColor(snapshot.temperatureWarning(corner) ? alertColor(ui) : ui.muted());
            canvas.drawText(temperatures[corner], edge, axle + (console ? 20 : 18), paint);
        }

        private void drawSeatBelts(Canvas c, long now) {
            int alpha = animate ? NativeStatusMotion.beltAlpha(now - warningStart) : 255;
            for (int i=0;i<BELT_X.length;i++) {
                if ((warnings & 1<<i)==0) continue;
                float x = 78 * (BELT_X[i]-.5f), y = i<2 ? -1.9f : 12.8f;
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xffe51f35);
                paint.setAlpha(alpha);
                c.drawCircle(x,y,3.75f,paint);
                paint.setColor(0xffffffff);
                paint.setAlpha(alpha);
                float side = i==1 || i==4 ? -1 : 1;
                c.drawCircle(x-side*1.25f,y-1.4f,.9f,paint);
                paint.setStrokeWidth(1.4f);
                c.drawLine(x-side*1.5f,y-2.1f,x+side*1.6f,y+2.1f,paint);
            }
            paint.setAlpha(255);
        }

        private boolean drawArt(Canvas c, long now) {
            boolean animating = false;
            for (int i = 0; i < 9; i++) drawLayer(c, layers[i], 1);
            for (int i = 0; i < overlays.size(); i++) {
                NativePanelStatusLayerMotion<Bitmap> overlay = overlays.get(i);
                animating |= overlay.sample(now);
                drawLayer(c, overlay.outgoing, overlay.outgoingAlpha);
                drawLayer(c, overlay.incoming, overlay.incomingAlpha);
            }
            paint.setAlpha(255);
            return animating;
        }

        private void drawLayer(Canvas canvas, Bitmap bitmap, float opacity) {
            if (bitmap == null || opacity <= 0) return;
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(Math.round(opacity * 255));
            canvas.drawBitmap(bitmap, null, imageBounds, paint);
        }

        private void drawRoof(Canvas c,long now) {
            float x = imageBounds.left + imageBounds.width()*.3866f;
            float y = imageBounds.top + imageBounds.height()*.4267f;
            float w = imageBounds.width()*.2308f, h = imageBounds.height()*.2608f;
            float lid = h*.5285f;
            float level = glass.at(now);
            float shift = lid*.92f*NativeStatusMotion.slide(level);
            float retreat = h*Math.min(1,shade.at(now)*.0172f);
            c.save();
            c.translate(x,y);
            c.clipRect(0,0,w,h);
            fill(c,0,0,w,h,2,0xff11181c);
            if (retreat<h) fill(c,.4f,retreat,w-.4f,h,1.5f,0xffbcc3bd);
            paint.setColor(0xffffffff);
            if (layers[FIXED]!=null) {
                bounds.set(0,h-lid,w,h);
                c.drawBitmap(layers[FIXED],null,bounds,paint);
            }
            float lift = NativeStatusMotion.lift(level);
            float top = shift + lift*lid*.055f;
            if (layers[GLASS]!=null) {
                bounds.set(0,top,w,shift+lid);
                c.drawBitmap(layers[GLASS],null,bounds,paint);
            } else fill(c,0,top,w,shift+lid,1.5f,0x96233345);
            if (lift>0) fill(c,.5f,shift+lid-1,w-.5f,shift+lid,0,0x8ac7e0ee);
            c.restore();
        }
        private void fill(Canvas c, float l, float t, float r, float b, float radius, int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            bounds.set(l, t, r, b);
            c.drawRoundRect(bounds, radius, radius, paint);
        }
    }
}
