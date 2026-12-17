package com.havalh6.viewer;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashMap;
import java.util.Map;

import static com.havalh6.viewer.NativePanelDrivingData.Group;
import static com.havalh6.viewer.NativePanelDrivingData.ESP_KEY;
import static com.havalh6.viewer.NativePanelDrivingData.PEDAL_KEY;

final class NativePanelDriving {
    static final String DRIVE = NativePanelDrivingData.DRIVE_KEY;
    static final String POWER = NativePanelDrivingData.POWER_KEY;
    static final String REGEN = NativePanelDrivingData.REGEN_KEY;

    private static final Group[] PRIMARY = {Group.DRIVE, Group.ENERGY, Group.RECOVERY};
    private static final Map<String, Path> GLYPHS = new HashMap<>();
    private static final String UNAVAILABLE_NOTE = "Os controles ficam disponíveis quando o veículo informar PRONTO.";

    private NativePanelDriving() {}

    static void build(NativePanels.Panel panel) {
        NativePanels ui = panel.ui;
        panel.watch("car.drive_setting.", "car.ev_setting.", PEDAL_KEY, NativePanels.READY);
        panel.timed = true;
        TextView source = header(panel);
        LinearLayout sections = new LinearLayout(ui.context);
        sections.setOrientation(LinearLayout.VERTICAL);
        if (panel.popup) {
            sections.setPadding(ui.dp(18), ui.dp(22), ui.dp(18), ui.dp(18));
            panel.bind(new Runnable() {
                private boolean dark;

                @Override public void run() {
                    if (sections.getBackground()!=null && dark==ui.night()) return;
                    dark = ui.night();
                    sections.setBackground(ui.box(dark ? 0x13ffffff : 0x94ffffff, 0, 16));
                }
            });
        }
        panel.body.addView(sections, vertical(panel.popup));
        panel.bind(() -> {
            String provenance = source(ui);
            ui.text(source, provenance);
            int color = provenance.startsWith("PENDENTE") ? ui.accent() : ui.muted();
            if (panel.popup && ui.demo()) color = ui.night() ? 0xfff0bd65 : 0xff935000;
            if (source.getCurrentTextColor() != color) {
                if (panel.popup) source.setBackground(ui.box(Color.TRANSPARENT, color, 12));
                source.setTextColor(color);
            }
        });

        Group[][] layout = NativePanelDrivingData.layout(panel.popup, panel.columns, panel.rows);
        for (int i = 0; i < layout.length; i++) {
            Group[] groups = layout[i];
            LinearLayout band = new LinearLayout(ui.context);
            LinearLayout.LayoutParams bandSize = vertical(panel.popup);
            if (!panel.popup) for (Group group : groups) {
                bandSize.weight = Math.max(bandSize.weight, chipRows(panel, group));
            }
            if (i > 0) bandSize.topMargin = ui.dp(panel.popup ? 16 : 4);
            sections.addView(band, bandSize);
            for (int j = 0; j < groups.length; j++) {
                Group group = groups[j];
                LinearLayout.LayoutParams groupSize = new LinearLayout.LayoutParams(0, -1, 1);
                if (!panel.popup && panel.columns >= 3 && panel.rows == 1 && group == Group.DRIVE) groupSize.weight = 2;
                if (j > 0) groupSize.setMarginStart(ui.dp(panel.popup ? 18 : 6));
                band.addView(groupView(panel, group), groupSize);
            }
        }
        if (panel.popup) {
            TextView note = panel.label(UNAVAILABLE_NOTE, 11, true);
            note.setPadding(0, ui.dp(8), 0, 0);
            panel.bind(() -> NativePanelGlance.show(note, !enabled(ui)));
        } else {
            // A control surface consumes background taps. The existing widget menu owns the long press.
            panel.setOnClickListener(view -> {});
            panel.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            panel.setOnLongClickListener(view -> panel.getParent() instanceof View
                    && ((View) panel.getParent()).performLongClick());
        }
    }

    private static TextView header(NativePanels.Panel panel) {
        if (panel.popup) {
            panel.badge.setVisibility(View.VISIBLE);
            panel.badge.setTextSize(8);
            return panel.badge;
        }
        TextView badge = panel.text("", panel.compact ? 8 : 10, true);
        badge.setMaxLines(2);
        badge.setEllipsize(TextUtils.TruncateAt.END);
        badge.setGravity(Gravity.CENTER_VERTICAL);
        badge.setPadding(0, 0, 0, panel.ui.dp(3));
        panel.body.addView(badge, new LinearLayout.LayoutParams(-1, -2));
        return badge;
    }

    private static LinearLayout groupView(NativePanels.Panel panel, Group group) {
        NativePanels ui = panel.ui;
        LinearLayout section = new LinearLayout(ui.context);
        section.setOrientation(LinearLayout.VERTICAL);
        TextView heading = panel.text(panel.popup ? group.heading : group.shortHeading, panel.popup ? 7 : 8, true);
        heading.setSingleLine();
        heading.setEllipsize(TextUtils.TruncateAt.END);
        heading.setLetterSpacing(panel.popup ? .12f : panel.compact ? .035f : .07f);
        heading.setPadding(0, 0, 0, ui.dp(panel.popup ? 9 : 2));
        section.addView(heading, new LinearLayout.LayoutParams(-1, -2));
        int count = NativePanelDrivingData.optionCount(group, panel.popup, panel.columns, panel.rows);
        int columns = NativePanelDrivingData.optionColumns(group, panel.popup, panel.columns, panel.rows);
        int gap = ui.dp(panel.popup ? 8 : panel.compact ? 2 : 4);
        for (int i = 0; i < count; i += columns) {
            LinearLayout row = new LinearLayout(ui.context);
            LinearLayout.LayoutParams size = panel.popup ? new LinearLayout.LayoutParams(-1, ui.dp(56)) : vertical(false);
            if (i > 0) size.topMargin = gap;
            section.addView(row, size);
            for (int column = 0; column < columns; column++) {
                int option = i + column;
                View tile;
                if (option >= count) tile = new View(ui.context);
                else if (group == Group.ASSIST) tile = toggle(panel, option == 0);
                else tile = option(panel, group, option);
                LinearLayout.LayoutParams tileSize = new LinearLayout.LayoutParams(0, -1, 1);
                if (column > 0) tileSize.setMarginStart(gap);
                row.addView(tile, tileSize);
            }
        }
        return section;
    }

    private static int chipRows(NativePanels.Panel panel, Group group) {
        int count = NativePanelDrivingData.optionCount(group, panel.popup, panel.columns, panel.rows);
        int columns = NativePanelDrivingData.optionColumns(group, panel.popup, panel.columns, panel.rows);
        return (count + columns - 1) / columns;
    }

    private static LinearLayout.LayoutParams vertical(boolean popup) {
        return popup ? new LinearLayout.LayoutParams(-1, -2) : new LinearLayout.LayoutParams(-1, 0, 1);
    }

    private static View option(NativePanels.Panel panel, Group group, int index) {
        NativePanels ui = panel.ui;
        String value = group.values[index];
        Tile tile = new Tile(panel, group.labels[index], group == Group.DRIVE && "11".equals(value) ? "4×4" : "",
                group == Group.STEERING, NativePanelDrivingGlyphs.forOption(group, value));
        tile.setOnClickListener(view -> { if (tile.acceptsClick()) write(ui, group.key, value); });
        panel.bind(() -> tile.state(value.equals(confirmed(ui, group)), pending(ui, group.key, value), enabled(ui), ""));
        return tile;
    }

    private static View toggle(NativePanels.Panel panel, boolean pedal) {
        NativePanels ui = panel.ui;
        String key = pedal ? PEDAL_KEY : ESP_KEY;
        String name = pedal ? "Pedal único" : "ESP";
        Tile tile = new Tile(panel, name, "", false, "");
        tile.setOnClickListener(view -> {
            if (!tile.acceptsClick()) return;
            String next = NativePanelDrivingData.nextToggle(ui.value(key, ESP_KEY.equals(key) ? "1" : "0"));
            if (pedal) setOnePedal(ui, "1".equals(next));
            else write(ui, key, next);
        });
        panel.bind(() -> {
            String value = toggleValue(ui, key);
            tile.state("1".equals(value), ui.awaiting(key), enabled(ui), NativePanelDrivingData.toggleLabel(value, panel.popup));
        });
        return tile;
    }

    private static boolean ready(NativePanels ui) {
        // Driving commands follow the Web boolean flag, not the trip recorder's broader set of states.
        return NativePanelDrivingData.ready(ui.read(NativePanels.READY));
    }

    private static boolean enabled(NativePanels ui) {
        // READY may be sent only once per trip. Recheck the bus at tap time, including dock actions.
        return ui.demo() || ui.latchedLive(NativePanels.READY) && ready(ui);
    }

    private static String confirmed(NativePanels ui, Group group) {
        return group.parse(ui.demo() ? ui.value(group.key, "0") : ui.read(group.key));
    }

    private static String toggleValue(NativePanels ui, String key) {
        return NativePanelDrivingData.toggleState(ui.demo() ? ui.value(key, ESP_KEY.equals(key) ? "1" : "0") : ui.read(key));
    }

    private static boolean pending(NativePanels ui, String key, String value) {
        return ui.awaiting(key) && value.equals(ui.value(key, ""));
    }

    private static void write(NativePanels ui, String key, String value) {
        if (!pending(ui, key, value)) ui.write(key, value);
    }

    static String source(NativePanels ui) {
        boolean ready = ready(ui);
        if (!ui.demo() && ready && !ui.latchedLive(NativePanels.READY)) return "DESATUALIZADO · ESTADO DO VEÍCULO";
        int fresh = 0, known = 0;
        boolean pending = ui.awaiting(NativePanelDrivingData.STEER_KEY) || ui.awaiting(ESP_KEY) || ui.awaiting(PEDAL_KEY);
        for (Group group : PRIMARY) {
            pending |= ui.awaiting(group.key);
            if (group.index(ui.read(group.key)) >= 0) {
                known++;
                if (ui.latchedLive(group.key)) fresh++;
            }
        }
        return NativePanelDrivingData.source(ui.demo(), ready, pending, fresh, known);
    }

    static void fillRail(NativePanels ui, JSONObject card) throws JSONException {
        String type = card.optString("id");
        Group group = NativePanelDrivingData.railGroup(type);
        boolean pedal = "1".equals(toggleValue(ui, PEDAL_KEY));
        NativePanelDrivingData.Rail model = new NativePanelDrivingData.Rail(group, confirmed(ui, group), pedal);
        String hint = group.railHint(ui.awaiting(group.key), ui.awaiting(PEDAL_KEY));
        card.put("value", model.label + " · " + hint);
        card.put("primary", model.label);
        card.put("secondary", hint);
        card.put("metricA", group.railMetric(enabled(ui), pedal));
        card.put("metricB", "");
        card.put("progress", model.progress);
        card.put("state", model.state);
        card.put("demo", ui.demo());
        card.put("glyph", model.glyph);
        card.put("glyphText", model.code);
    }

    static void cycle(NativePanels ui, String rail) {
        if (!enabled(ui)) return;
        Group group = NativePanelDrivingData.railGroup(rail);
        if (group == Group.RECOVERY) {
            if (ui.awaiting(PEDAL_KEY)) return;
            if ("1".equals(toggleValue(ui, PEDAL_KEY))) {
                setOnePedal(ui, false);
                return;
            }
        }
        String selected = group.parse(ui.value(group.key, group.demoCycleFallback()));
        write(ui, group.key, NativePanelDrivingData.next(group, selected));
    }

    private static void setOnePedal(NativePanels ui, boolean on) {
        // The driver can choose a level and enable One Pedal before the level echoes back.
        // Snapshot the same selection used by cycle(), leaving the displayed state confirmed.
        NativePanelDrivingData.PedalChange plan = new NativePanelDrivingData.PedalChange(on,
                ui.value(REGEN, Group.RECOVERY.demoCycleFallback()),
                ui.regenBeforeOnePedal);
        if (pending(ui, PEDAL_KEY, plan.value)) return;
        if (!ui.write(PEDAL_KEY, plan.value)) return;
        // A rejected OFF can be retried after expiry. Keep the level until the car reports OFF.
        if (on || ui.demo()) ui.regenBeforeOnePedal = plan.remember;
        // A matching request sent before One Pedal cannot replace the restore after OFF.
        if (!plan.restore.isEmpty()) ui.write(REGEN, plan.restore);
    }

    private static final class Tile extends LinearLayout {
        private final NativePanels ui;
        private final NativePanelStatus.TargetPress press = new NativePanelStatus.TargetPress();
        private final String name;
        private final String badge;
        private final TextView label, state;
        private final Glyph glyph;
        private final boolean selectedGlyph;
        private final boolean popup;
        private int baseColor, borderColor, fillColor, inkColor;
        private String currentStatus;
        private boolean currentPending;

        Tile(NativePanels.Panel panel, String name, String badge, boolean selectedGlyph, String path) {
            super(panel.ui.context);
            ui = panel.ui;
            setOnTouchListener(press);
            this.name = name;
            this.badge = badge;
            this.selectedGlyph = selectedGlyph;
            popup = panel.popup;
            setGravity(Gravity.CENTER_VERTICAL);
            setOrientation(HORIZONTAL);
            int pad = ui.dp(popup ? 12 : panel.compact ? 3 : 4);
            setPadding(pad, 0, pad, 0);
            setFocusable(true);
            label = new TextView(ui.context);
            label.setText(popup && name.equals("Pedal único") ? name.toUpperCase(java.util.Locale.ROOT) : name);
            label.setTextSize(popup ? 14 : panel.compact ? 9 : 11);
            label.setIncludeFontPadding(false);
            // One line without setSingleLine: its horizontal scrolling draws a centred, autosized label off the tile.
            label.setMaxLines(1);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setGravity(popup ? Gravity.CENTER_VERTICAL | Gravity.START : Gravity.CENTER);
            label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            label.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            if (android.os.Build.VERSION.SDK_INT >= 26)
                label.setAutoSizeTextTypeUniformWithConfiguration(popup ? 12 : 8, popup ? 14 : panel.compact ? 9 : 11, 1,
                        android.util.TypedValue.COMPLEX_UNIT_SP);
            glyph = path.isEmpty() ? null : new Glyph(ui, path);
            int iconSize = ui.dp(popup ? 16 : panel.compact ? 11 : panel.rows > 1 ? 15 : 12);
            if (glyph != null && !popup) addView(glyph, new LayoutParams(iconSize, iconSize));
            addView(label, new LayoutParams(0, -1, 1));
            state = new TextView(ui.context);
            state.setGravity(Gravity.CENTER);
            state.setMaxLines(1);
            state.setIncludeFontPadding(false);
            state.setTextSize(popup ? 12 : panel.compact ? 8 : 9);
            state.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            state.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(state, new LayoutParams(-2, -1));
            if (glyph != null && popup) addView(glyph, new LayoutParams(iconSize, iconSize));
        }

        @Override public CharSequence getAccessibilityClassName() {
            return android.widget.Button.class.getName();
        }

        boolean acceptsClick() {
            // A new READY can arrive before this tile repaints. A held or posted tap
            // belongs to the session in which the driver saw this control.
            return press.accepts(ui, 0) && enabled(ui);
        }

        void state(boolean selected, boolean pending, boolean enabled, String value) {
            press.bind(ui, enabled ? 0 : -1);
            String status = badge.isEmpty() ? value : badge;
            boolean textChanged = !status.equals(currentStatus) || isSelected() != selected || currentPending != pending;
            boolean enabledChanged = isEnabled() != enabled;
            if (enabledChanged) {
                setEnabled(enabled);
                setAlpha(enabled ? 1 : .32f);
            }
            setSelected(selected);
            if (!status.equals(currentStatus)) {
                String display = popup && "LIGADO".equals(status) ? "LIG." :
                        popup && "DESLIGADO".equals(status) ? "DESL." : status;
                ui.text(state, display);
                NativePanelGlance.show(state, !status.isEmpty());
            }
            currentStatus = status;
            currentPending = pending;
            if (textChanged) {
                if (popup && glyph != null) glyph.setAlpha(selected ? 1f : .7f);
                if (!status.isEmpty()) state.setAlpha(!popup ? .9f : selected || badge.isEmpty() ? 1f : .85f);
                setContentDescription(pending ? name + ", aguardando o veículo" : value.isEmpty() ? name : name + ", " + value);
            }
            int accent = ui.accent();
            int ink = selected ? accent : popup ? ui.ink() : ui.muted();
            // Keep the confirmed state lit, but show the pending request even when switching it off.
            int border = pending ? 0xffd69846 : selected ? accent : ui.outline();
            int pressedFill = NativePanelDrivingData.strongFill(popup, ui.night());
            int fill = selected ? pressedFill : pending ? tint(ui.inset(), border, .11f) : ui.inset();
            if (popup && !selected && !pending) fill = ui.night() ? 0x13ffffff : 0x94ffffff;
            if (baseColor != accent || borderColor != border || fillColor != fill || getBackground() == null
                    || (enabledChanged && selected && !popup)) {
                baseColor = accent;
                borderColor = border;
                fillColor = fill;
                GradientDrawable tile = ui.box(fill, border, popup ? 13 : 8);
                if (selected && (popup || enabled)) tile.setStroke(ui.dp(2), border);
                if (popup || fill == pressedFill) setBackground(tile);
                else {
                    StateListDrawable states = new StateListDrawable();
                    states.addState(new int[]{android.R.attr.state_enabled, android.R.attr.state_pressed},
                            ui.box(pressedFill, border, 8));
                    states.addState(new int[0], tile);
                    setBackground(states);
                }
            }
            if (inkColor != ink) {
                inkColor = ink;
                label.setTextColor(ink);
                state.setTextColor(ink);
            }
            if (glyph != null) {
                NativePanelGlance.show(glyph, !selectedGlyph || selected);
                glyph.color(ink);
            }
        }

        private static int tint(int color, int wash, float amount) {
            return Color.rgb(Math.round(Color.red(color) * (1 - amount) + Color.red(wash) * amount),
                    Math.round(Color.green(color) * (1 - amount) + Color.green(wash) * amount),
                    Math.round(Color.blue(color) * (1 - amount) + Color.blue(wash) * amount));
        }
    }

    private static final class Glyph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path;

        Glyph(NativePanels ui, String asset) {
            super(ui.context);
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            Path cached = GLYPHS.get(asset);
            if (cached == null) {
                cached = path(asset);
                GLYPHS.put(asset, cached);
            }
            path = cached;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeJoin(Paint.Join.ROUND);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(1.9f);
        }

        void color(int next) {
            if (paint.getColor() == next) return;
            paint.setColor(next);
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float size = Math.min(getWidth(), getHeight());
            canvas.save();
            canvas.translate((getWidth() - size) / 2, (getHeight() - size) / 2);
            canvas.scale(size / 24, size / 24);
            canvas.drawPath(path, paint);
            canvas.restore();
        }

        private static Path path(String asset) {
            Path path = new Path();
            String[] tokens = asset.split(" ");
            int i = 0;
            while (i < tokens.length) {
                switch (tokens[i++]) {
                    case "M": path.moveTo(Float.parseFloat(tokens[i++]), Float.parseFloat(tokens[i++])); break;
                    case "L": path.lineTo(Float.parseFloat(tokens[i++]), Float.parseFloat(tokens[i++])); break;
                    case "C": path.cubicTo(Float.parseFloat(tokens[i++]), Float.parseFloat(tokens[i++]),
                            Float.parseFloat(tokens[i++]), Float.parseFloat(tokens[i++]),
                            Float.parseFloat(tokens[i++]), Float.parseFloat(tokens[i++])); break;
                    case "Z": path.close(); break;
                    default: throw new IllegalArgumentException("Invalid driving glyph");
                }
            }
            return path;
        }
    }
}
