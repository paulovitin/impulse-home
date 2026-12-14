package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.ColorFilter;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Locale;
import java.util.Random;
import java.util.WeakHashMap;

/** Editable graph tiles driven by the same telemetry as the recorder and power panel. */
final class NativePanelGraphs {
    private static final String PREF = "h6_native_graph_layout";
    private static final String[] STYLES = {"line", "area", "bars", "dots"};
    private static final String[] STYLE_NAMES = {"Linha", "Área", "Barras", "Pontos"};
    private static final String[] VISUALIZERS = {"spectrum", "bars", "radial", "circular", "scope", "dots", "tunnel", "neon",
            "aurora", "particles", "plasma", "matrix", "flame", "hex", "vu", "random"};
    private static final String[] VIZ_NAMES = {"Spectrum", "Barras", "Radial", "Circular", "Scope", "Pontos", "Tunnel", "Neon",
            "Aurora", "Particles", "Plasma", "Matrix", "Flame", "Hex", "VU", "Aleatório"};
    private static final long FRAME_MS = 66;
    private static final String[] PLOT_NAMES = {"POTÊNCIA EV", "EV INST", "GAS INST.", "EV VIAGEM", "GAS VIAGEM", "GAS MÉDIA", "EV CICLO", "GAS CICLO"};
    private static final Metric[] METRICS = {
            new Metric("evPowerKw", "Potência EV", "kW", -40, 80, ""),
            new Metric("evInst", "Elétrico instantâneo", "kWh/100 km", -8, 40, ""),
            new Metric("fuelInst", "Combustível instantâneo", "km/L", 0, 30, NativePanelEnergy.FUEL_INSTANT),
            new Metric("evTrip", "Elétrico da viagem", "kWh/100 km", 0, 40, "car.ev_info.avg_energy_consume_info_since_startup"),
            new Metric("fuelTrip", "Combustível da viagem", "km/L", 0, 30, "car.basic.cur_journey_avg_fuel_consume"),
            new Metric("fuelAvg", "Média de combustível", "km/L", 0, 30, "car.basic.avg_fuel_consumption"),
            new Metric("evCycle", "Elétrico do ciclo", "kWh/100 km", 0, 40, "car.ev_info.cycle_energy_consume_info"),
            new Metric("fuelCycle", "Combustível do ciclo", "km/L", 0, 30, "car.ev_info.cycle_fuel_consume_info")
    };

    private NativePanelGraphs() {}

    static void build(NativePanels.Panel p, NativeDesktopStore.Widget widget) {
        p.watch("car.ev_info.", "car.basic.instant_fuel_consumption", "car.basic.cur_journey_avg_fuel_consume",
                "car.basic.avg_fuel_consumption", NativePanels.SPEED, NativePanels.MEDIA_KEY);
        p.timed = true;
        GraphBoard board = new GraphBoard(p, widget);
        board.setTag("graphs:board");
        if (p.popup) {
            board.editor = new Editor(p, board);
            NativePanelGraphsColumns workspace = new NativePanelGraphsColumns(p.ui, board, board.editor.body, 605, 14, 214, .38f);
            workspace.setTag("graphs:editor-workspace");
            p.body.addView(workspace, new LinearLayout.LayoutParams(-1, -2));
        } else {
            int side = p.ui.dp(p.compact ? 8 : 10);
            p.setPadding(side, p.ui.dp(7), side, p.ui.dp(6));
            p.body.addView(board, new LinearLayout.LayoutParams(-1, 0, 1));
            p.openOnTap("graphs");
        }
        p.bind(board::update);
    }

    private static int index(String[] choices, String value, int fallback) {
        for (int i = 0; i < choices.length; i++) if (choices[i].equals(value)) return i;
        return fallback;
    }

    private static int metricIdx(String key, int fallback) {
        for (int i = 0; i < METRICS.length; i++) if (METRICS[i].key.equals(key)) return i;
        return fallback;
    }

    private static final class Metric {
        final String key, label, unit, signal;
        final float low, high;
        Metric(String key, String label, String unit, float low, float high, String signal) {
            this.key = key; this.label = label; this.unit = unit; this.low = low; this.high = high; this.signal = signal;
        }
    }

    static final class Data extends NativePanelGraphsSeries.History {
        Data() { super(METRICS.length); }

        final float[] lastValue = new float[METRICS.length];
        final boolean[] estimated = new boolean[METRICS.length];
        private final WeakHashMap<JSONObject, NativePanelGraphsViz.Preset[]> visualizerPresets = new WeakHashMap<>();
        boolean hasTelemetry;
        private long fuelTripAt, electricTripAt, meanAt;
        private double electricEma = Double.NaN;

        void signal(NativePanels ui, String key, long now) {
            if (key.equals(NativePanels.VOLTS) || key.equals(NativePanels.AMPS) || key.equals(NativePanels.SPEED)) {
                long voltageAt = ui.stamp(NativePanels.VOLTS);
                long currentAt = ui.stamp(NativePanels.AMPS);
                if (voltageAt == 0 || currentAt == 0 || now - voltageAt > 2000 || now - currentAt > 2000) return;
                double kw = NativePanelData.packPower(NativePanelData.number(ui.read(NativePanels.VOLTS)), NativePanelData.number(ui.read(NativePanels.AMPS)));
                if (!key.equals(NativePanels.SPEED)) push(0, now, kw);
                if (now - ui.stamp(NativePanels.SPEED) <= 2000) {
                    double next = NativePanelGraphsSignal.electric(kw, TripSignals.parseNumber(ui.read(NativePanels.SPEED)),
                            now - lastAt[1] > 2000 ? Double.NaN : electricEma);
                    if (NativePanelData.finite(next)) {
                        electricEma = next;
                        push(1, now, next);
                    }
                }
                deriveTrip(now);
                return;
            }
            for (int i = 1; i < METRICS.length; i++) {
                if (!METRICS[i].signal.equals(key)) continue;
                String raw = ui.read(key);
                boolean fuel = i == 2 || i == 4 || i == 5 || i == 7;
                double value = fuel ? NativePanelGraphsSignal.fuel(raw, i != 2) : TripSignals.parseNumber(raw);
                if (TripSignals.inRange(value, 0, fuel ? 40 : 80)) {
                    if (i == 3 && value > .05) electricTripAt = now;
                    if (i == 4 && value > .05) fuelTripAt = now;
                    if (!(value == 0 && estimated[i])) {
                        estimated[i] = false;
                        push(i, now, value);
                    }
                    if (i == 2) deriveTrip(now);
                }
                return;
            }
        }

        private void deriveTrip(long now) {
            if (now - meanAt < 1000) return;
            meanAt = now;
            if (electricTripAt == 0 || now - electricTripAt > NativePanels.FRESH_MS) estimate(1, 3, now);
            if (fuelTripAt == 0 || now - fuelTripAt > NativePanels.FRESH_MS) estimate(2, 4, now);
        }

        private void estimate(int source, int destination, long now) {
            if (lastAt[source] == 0 || now - lastAt[source] > 5000) return;
            double sum = 0;
            int samples = 0;
            for (int i = count[source] - 1; i >= 0; i--) {
                int at = index(source, i);
                if (now - times[source][at] > NativePanelGraphsSeries.KPI_WINDOW) break;
                sum += values[source][at];
                samples++;
            }
            if (samples < 4) return;
            estimated[destination] = true;
            push(destination, now, sum / samples);
        }

        private void push(int metric, long now, double value) {
            if (!NativePanelData.finite(value) || Math.abs(value) >= 1000) return;
            hasTelemetry = true;
            lastValue[metric] = (float) value;
            record(metric, now, (float) value);
        }

        NativePanelGraphsViz.Preset visualizerPreset(NativeDesktopStore.Widget widget, int pane) {
            // The widget and its editor share the same settings, even after a move or resize.
            JSONObject settings = widget == null ? null : widget.extra;
            // Avoid the desugared Map.computeIfAbsent bridge across the two minified APKs.
            NativePanelGraphsViz.Preset[] presets = visualizerPresets.get(settings);
            if (presets == null) {
                presets = new NativePanelGraphsViz.Preset[4];
                visualizerPresets.put(settings, presets);
            }
            if (presets[pane] == null) presets[pane] = new NativePanelGraphsViz.Preset(new Random());
            return presets[pane];
        }
    }

    private static final class Config {
        int columns = 1, rows = 1;
        final Pane[] panes = {new Pane(), new Pane(), new Pane(), new Pane()};

        static Config read(Object raw, int maxColumns, int maxRows) {
            Config result = new Config();
            JSONObject o = raw instanceof JSONObject ? (JSONObject) raw : NativePanelRange.parse(String.valueOf(raw));
            if (o == null) return result;
            result.columns = Math.max(1, Math.min(Math.min(2, maxColumns), o.optInt("cols", 1)));
            result.rows = Math.max(1, Math.min(Math.min(2, maxRows), o.optInt("rows", 1)));
            JSONArray list = o.optJSONArray("panes");
            if (list != null) for (int i = 0; i < Math.min(list.length(), result.panes.length); i++) {
                JSONObject p = list.optJSONObject(i);
                if (p != null) result.panes[i] = new Pane(p);
            }
            return result;
        }

        JSONObject json() {
            try {
                JSONArray array = new JSONArray();
                for (Pane pane : panes) array.put(pane.json());
                return new JSONObject().put("cols", columns).put("rows", rows).put("panes", array);
            } catch (JSONException e) {
                return new JSONObject();
            }
        }
    }

    private static final class Pane {
        int first = 0, second = -1, style, viz;
        boolean visual, leftRulers, rightRulers;
        Pane() {}
        Pane(JSONObject o) {
            visual = "viz".equals(o.optString("kind"));
            JSONArray list = o.optJSONArray("vars");
            if (list != null) {
                int primary = -1;
                for (int i = 0; i < list.length() && second < 0; i++) {
                    int valid = metricIdx(list.optString(i), -1);
                    if (valid < 0 || valid == primary) continue;
                    if (primary < 0) primary = valid;
                    else second = valid;
                }
                if (primary >= 0) first = primary;
            }
            leftRulers = o.optBoolean("y1Rulers");
            rightRulers = o.optBoolean("y2Rulers");
            style = index(STYLES, o.optString("graphStyle"), 0);
            String v = o.optString("vizStyle");
            viz = index(VISUALIZERS, v.equals("mirror") ? "scope" : v, 0);
        }
        JSONObject json() throws JSONException {
            JSONArray list = new JSONArray().put(METRICS[first].key);
            if (second >= 0) list.put(METRICS[second].key);
            return new JSONObject().put("kind", visual ? "viz" : "series").put("vars", list)
                    .put("y1Rulers", leftRulers).put("y2Rulers", rightRulers)
                    .put("graphStyle", STYLES[style]).put("vizStyle", VISUALIZERS[viz]);
        }
    }

    private static final class GraphBoard extends LinearLayout {
        final NativePanels.Panel panel;
        final NativeDesktopStore.Widget widget;
        final int maxColumns, maxRows;
        final ArrayList<Plot> plots = new ArrayList<>(4);
        Config config;
        Editor editor;
        Object raw;
        int editorPalette;

        GraphBoard(NativePanels.Panel panel, NativeDesktopStore.Widget widget) {
            super(panel.ui.context);
            this.panel = panel;
            this.widget = widget;
            maxColumns = widget == null ? 2 : widget.size.w;
            maxRows = widget == null ? 2 : widget.size.h;
            setOrientation(VERTICAL);
        }

        void update() {
            NativePanels ui = panel.ui;
            // Adjacent pages can be mounted before a swipe commits. Keep each graph on its own page.
            Object incoming = widget == null ? null : widget.extra.opt("graph");
            if (incoming == null || incoming == JSONObject.NULL) incoming = ui.preference(PREF, "{}");
            boolean changed = !incoming.equals(raw);
            if (changed) {
                raw = incoming;
                config = Config.read(incoming, maxColumns, maxRows);
                populate();
            }
            int palette = ui.outline() ^ ui.accent();
            if (editor != null && (changed || editorPalette != palette)) {
                editorPalette = palette;
                editor.draw();
            }
            for (Plot plot : plots) plot.update();
        }

        void populate() {
            removeAllViews();
            plots.clear();
            for (int y = 0; y < config.rows; y++) {
                LinearLayout row = new LinearLayout(panel.ui.context);
                LayoutParams band = new LayoutParams(-1, 0, 1);
                if (y > 0) band.topMargin = panel.ui.dp(6);
                addView(row, band);
                for (int x = 0; x < config.columns; x++) {
                    int index = y * config.columns + x;
                    Pane pane = config.panes[index];
                    Plot plot = new Plot(panel.ui, pane, index, pane.visual ? panel.ui.graphData.visualizerPreset(widget, index) : null);
                    FrameLayout slot = new FrameLayout(panel.ui.context);
                    LayoutParams size = new LayoutParams(0, -1, 1);
                    if (x > 0) size.leftMargin = panel.ui.dp(6);
                    row.addView(slot, size);
                    slot.addView(plot, new FrameLayout.LayoutParams(-1, -1));
                    plots.add(plot);
                    if (plot.pane.visual) {
                        TextView cycle = new TextView(panel.ui.context);
                        cycle.setTextSize(10);
                        cycle.setIncludeFontPadding(false);
                        cycle.setTag("graphs:cycle:" + index);
                        cycle.setSingleLine(true);
                        cycle.setEllipsize(TextUtils.TruncateAt.END);
                        cycle.setPadding(panel.ui.dp(8), 0, panel.ui.dp(7), 0);
                        cycle.setGravity(Gravity.CENTER_VERTICAL);
                        slot.addView(cycle, new FrameLayout.LayoutParams(-2, panel.ui.dp(30), Gravity.TOP | Gravity.START));
                        plot.cycle = cycle;
                        plot.setTag("graphs:plot:" + index);
                        cycle.setOnClickListener(v -> setVisualizer(index, (pane.viz + 1) % VISUALIZERS.length));
                        plot.updateCycleLabel();
                    } else plot.setTag("graphs:plot:" + index);
                }
            }
        }

        void setVisualizer(int index, int style) {
            Pane pane = config.panes[index];
            if (style == VISUALIZERS.length - 1) {
                panel.ui.graphData.visualizerPreset(widget, index).reshuffle(panel.ui.mediaSnapshot().trackKey);
            } else if (pane.viz == style) return;
            pane.viz = style;
            save();
        }

        void save() {
            JSONObject next = config.json();
            if (widget == null) panel.ui.preferenceSet(PREF, next.toString());
            else {
                NativeDesktopStore.put(widget.extra, "graph", next);
                panel.ui.host.onGraphLayoutChanged();
            }
            panel.ui.invalidatePanels();
            update();
        }
    }

    private static final class Editor {
        final NativePanels ui;
        final GraphBoard board;
        final LinearLayout body;
        private int selected;

        Editor(NativePanels.Panel panel, GraphBoard board) {
            ui = panel.ui;
            this.board = board;
            body = group();
            body.setTag("graphs:editor");
        }

        void draw() {
            View focused = body.findFocus();
            Object focus = focused == null ? null : focused.getTag();
            body.removeAllViews();
            Config cfg = board.config;
            selected = Math.min(selected, cfg.columns * cfg.rows - 1);
            label(body, "LAYOUT", ui.muted());
            NativePanelGraphsChips layouts = grid(body, 66, 4);
            for (int height = 1; height <= Math.min(2, board.maxRows); height++) for (int width = 1; width <= Math.min(2, board.maxColumns); width++) {
                int x = width, y = height;
                boolean chosen = cfg.columns == x && cfg.rows == y;
                TextView tile = chip(layouts, x + " × " + y, "graphs:layout:" + x + ':' + y, chosen, () -> {
                    if (cfg.columns == x && cfg.rows == y) return;
                    cfg.columns = x;
                    cfg.rows = y;
                    board.save();
                });
                tile.setCompoundDrawablePadding(ui.dp(4));
                tile.setCompoundDrawablesRelative(new LayoutGlyph(ui.dp(14), x, y, tile.getCurrentTextColor()), null, null, null);
            }
            if (cfg.columns * cfg.rows > 1) {
                NativePanelGraphsChips panes = grid(body, 56, 4);
                for (int i = 0; i < cfg.columns * cfg.rows; i++) {
                    int pane = i;
                    chip(panes, "Painel " + (i + 1), "graphs:pane:" + i, selected == i, () -> {
                        if (selected == pane) return;
                        selected = pane;
                        draw();
                    });
                }
            }
            Pane pane = cfg.panes[selected];
            NativePanelGraphsChips kinds = grid(body, 86, 2);
            chip(kinds, "Gráfico", "graphs:kind:series", !pane.visual, () -> kind(pane, false));
            chip(kinds, "Visualizador", "graphs:kind:viz", pane.visual, () -> kind(pane, true));
            if (pane.visual) {
                label(body, "ESTILO", ui.muted());
                NativePanelGraphsChips presets = grid(body, 69, 4);
                for (int i = 0; i < VIZ_NAMES.length; i++) {
                    int preset = i;
                    chip(presets, VIZ_NAMES[i], "graphs:viz:" + VISUALIZERS[i], pane.viz == i,
                            () -> board.setVisualizer(selected, preset));
                }
            } else {
                NativePanelGraphsColumns axes = new NativePanelGraphsColumns(ui, axis(pane, true), axis(pane, false), 330, 8, -2, .5f);
                body.addView(axes, new LinearLayout.LayoutParams(-1, -2));
                NativePanelGraphsChips rulers = grid(body, 95, 2);
                chip(rulers, "Réguas Y1", "graphs:ruler:y1", pane.leftRulers, () -> {
                    pane.leftRulers = !pane.leftRulers;
                    board.save();
                });
                chip(rulers, "Réguas Y2", "graphs:ruler:y2", pane.rightRulers, () -> {
                    pane.rightRulers = !pane.rightRulers;
                    board.save();
                });
                label(body, "ESTILO", ui.muted());
                NativePanelGraphsChips styles = grid(body, 69, 4);
                for (int i = 0; i < STYLES.length; i++) {
                    int style = i;
                    chip(styles, STYLE_NAMES[i], "graphs:style:" + STYLES[i], pane.style == i, () -> {
                        if (pane.style == style) return;
                        pane.style = style;
                        board.save();
                    });
                }
            }
            View target = focus == null ? null : body.findViewWithTag(focus);
            if (target != null) target.requestFocus();
        }

        private void kind(Pane pane, boolean visual) {
            if (pane.visual == visual) return;
            pane.visual = visual;
            board.save();
        }

        private LinearLayout axis(Pane pane, boolean first) {
            LinearLayout axis = group();
            String key = first ? "y1" : "y2";
            axis.setTag("graphs:axis:" + key);
            label(axis, first ? "Y1" : "Y2", first ? ui.ink() : ui.night() ? 0xff4fd6e8 : 0xff0a6f7c);
            NativePanelGraphsChips choices = grid(axis, 68, 3);
            if (!first) chip(choices, "Nenhum", "graphs:y2:none", pane.second < 0, () -> axisChanged(pane, false, -1));
            for (int i = 0; i < PLOT_NAMES.length; i++) {
                int measurement = i;
                TextView choice = chip(choices, PLOT_NAMES[i], "graphs:" + key + ':' + METRICS[i].key,
                        (first ? pane.first : pane.second) == i, () -> axisChanged(pane, first, measurement));
                choice.setContentDescription((first ? "Y1" : "Y2") + " · " + METRICS[i].label);
            }
            return axis;
        }

        private void axisChanged(Pane pane, boolean first, int metric) {
            if (first) {
                if (pane.first == metric) return;
                pane.first = metric;
                if (pane.second == metric) pane.second = -1;
            } else {
                int target = metric == pane.first ? -1 : metric;
                if (target == pane.second) return;
                pane.second = target;
            }
            board.save();
        }

        private LinearLayout group() {
            LinearLayout row = new LinearLayout(ui.context);
            row.setOrientation(LinearLayout.VERTICAL);
            return row;
        }

        private void label(LinearLayout container, String name, int color) {
            TextView label = new TextView(ui.context);
            label.setText(name);
            label.setTextSize(10);
            label.setTextColor(color);
            label.setIncludeFontPadding(false);
            label.setLetterSpacing(.12f);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
            size.topMargin = ui.dp(7);
            container.addView(label, size);
        }

        private NativePanelGraphsChips grid(LinearLayout container, int min, int limit) {
            NativePanelGraphsChips grid = new NativePanelGraphsChips(ui, min, limit);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
            size.topMargin = ui.dp(4);
            container.addView(grid, size);
            return grid;
        }

        private TextView chip(NativePanelGraphsChips owner, String label, String tag, boolean selected, Runnable action) {
            TextView chip = new TextView(ui.context) {
                @Override public CharSequence getAccessibilityClassName() { return android.widget.Button.class.getName(); }
            };
            chip.setTag(tag);
            chip.setText(label);
            chip.setTextSize(11);
            chip.setLetterSpacing(.035f);
            chip.setGravity(Gravity.CENTER);
            chip.setMinHeight(ui.dp(34));
            chip.setMaxLines(2);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setPadding(ui.dp(4), ui.dp(4), ui.dp(4), ui.dp(4));
            chip.setFocusable(true);
            chip.setSelected(selected);
            chip.setOnClickListener(v -> action.run());
            int accent = ui.accent();
            int ink = selected ? ui.night() ? 0xff0b1016 : 0xfff2f5f8 : ui.ink();
            int fill = selected ? ui.night() ? 0xfff2f5f8 : 0xff334754 : 0x04ffffff;
            chip.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            chip.setTextColor(ink);
            chip.setBackground(new RippleDrawable(ColorStateList.valueOf((accent & 0xffffff) | 0x40000000),
                    ui.box(fill, selected ? accent : ui.outline(), 7),
                    ui.box(0xffffffff, 0, 7)));
            owner.addView(chip);
            return chip;
        }
    }

    private static final class LayoutGlyph extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int columns, rows;

        LayoutGlyph(int size, int columns, int rows, int color) {
            this.columns = columns;
            this.rows = rows;
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1, size / 10f));
            setBounds(0, 0, size, size);
        }

        @Override public void draw(Canvas canvas) {
            android.graphics.Rect box = getBounds();
            float stroke = paint.getStrokeWidth() / 2;
            canvas.drawRoundRect(box.left + stroke, box.top + stroke, box.right - stroke, box.bottom - stroke, 2, 2, paint);
            if (columns > 1) canvas.drawLine(box.exactCenterX(), box.top, box.exactCenterX(), box.bottom, paint);
            if (rows > 1) canvas.drawLine(box.left, box.exactCenterY(), box.right, box.exactCenterY(), paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class Plot extends View {
        final NativePanels ui;
        final Pane pane;
        TextView cycle;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Path path = new Path();
        final Path area = new Path();
        final Path negative = new Path();
        final Path positive = new Path();
        final float[] sampleX, sampleY;
        final boolean[] breaks;
        final NativePanelGraphsSeries.Bins bins;
        final DashPathEffect zeroLine;
        final float[] audio;
        final NativePanelGraphsViz visualizer;
        final int paneIndex;
        NativePanelGraphsViz.PreviewSpectrum spectrum;
        boolean showingSpectrumPreview;
        final NativePanelGraphsViz.Preset preset;
        final boolean animate = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
        final Typeface type = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        String headline = "", source = "", primary = "", secondary = "";
        boolean playing, capturedAudio, visualAnimating, visualFrameQueued;
        String hueTrack = "";
        int selectedPreset, trackHue = 186, visualColor, visualBackground;
        int lastOutline;
        boolean populated;
        long lastUi;
        private final Runnable visualFrame = () -> {
            visualFrameQueued = false;
            if (motionAllowed()) invalidate();
            else stopVisualizer();
        };

        Plot(NativePanels ui, Pane pane, int paneIndex, NativePanelGraphsViz.Preset preset) {
            super(ui.context);
            this.ui = ui; this.pane = pane;
            this.preset = preset;
            this.paneIndex = paneIndex;
            zeroLine = new DashPathEffect(new float[]{ui.dp(3), ui.dp(4)}, 0);
            audio = pane.visual ? new float[MediaAudioVisualizer.BARS] : null;
            visualizer = pane.visual ? new NativePanelGraphsViz(audio.length) : null;
            int slots = NativePanelGraphsSeries.plotSlots(pane.first, pane.second);
            sampleX = pane.visual ? null : new float[slots];
            sampleY = pane.visual ? null : new float[slots];
            breaks = pane.visual ? null : new boolean[slots];
            bins = pane.style == 2 && !pane.visual ? new NativePanelGraphsSeries.Bins() : null;
            if (!pane.visual) headline = PLOT_NAMES[pane.first] + (pane.second >= 0 ? " · " + PLOT_NAMES[pane.second] : "");
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
            update();
        }

        void update() {
            long now = SystemClock.elapsedRealtime();
            if (now - lastUi < 120) return;
            lastUi = now;
            if (pane.visual) {
                updateVisualizer(now);
                return;
            }
            updateReadout(now);
            String a11y = NativePanelGlance.joined(headline, primary, secondary, source);
            boolean changed = !a11y.contentEquals(getContentDescription() == null ? "" : getContentDescription());
            if (changed) setContentDescription(a11y);
            long window = NativePanelGraphsSeries.window(pane.first);
            boolean samples = simulated() || recent(pane.first, now, window) || pane.second >= 0 && recent(pane.second, now, window);
            int outline = ui.outline();
            if (samples || populated || changed || lastOutline != outline) invalidate();
            populated = samples;
            lastOutline = outline;
        }

        private void updateReadout(long now) {
            lastUi = now;
            Data data = ui.graphData;
            Metric first = METRICS[pane.first];
            long at = data.lastAt[pane.first];
            String origin = at == 0 ? simulated() ? NativePanels.DEMO : "SEM SINAL"
                    : now - at > NativePanels.FRESH_MS ? "DESATUALIZADO" : data.estimated[pane.first] ? "ESTIMATIVA" : "AO VIVO";
            float level = reading(pane.first, now);
            String mode = first.low < 0 && level < -.05f ? pane.first == 0 ? "REGEN" : "NEG"
                    : pane.first == 0 && Float.isFinite(level) ? "EV" : "";
            source = NativePanelGlance.joined(mode, origin);
            primary = NativePanelData.limit(level, 1, " " + first.unit);
            secondary = pane.second >= 0 ? value(pane.second, now) : "";
        }

        private int seriesColor(boolean first) {
            return first ? ui.night() ? 0xfff2f5f8 : 0xff1c2430 : ui.night() ? 0xff4fd6e8 : 0xff0a6f7c;
        }

        private int regenColor() { return ui.night() ? 0xff3ee08a : 0xff1a7a4c; }

        private void updateVisualizer(long now) {
            NativePanelGlance.Media media = ui.mediaSnapshot();
            playing = media.playing;
            int style = preset.resolve(pane.viz, media.trackKey);
            int hue = trackHue;
            if (!media.trackKey.isEmpty() && !media.trackKey.equals(hueTrack)) {
                hueTrack = media.trackKey;
                hue = NativePanelGraphsViz.trackHue(hueTrack);
            }
            boolean canMove = motionAllowed();
            capturedAudio = canMove && ui.host.copyAudioLevels(audio);
            boolean willMove = canMove && (capturedAudio || previewActive(now));
            String label = capturedAudio ? "ÁUDIO · AO VIVO" : ui.demo() ? NativePanels.DEMO : "VISUALIZADOR · PRÉVIA";
            int accent = ui.accent(), background = ui.inset();
            if (!headline.isEmpty() && style == selectedPreset && hue == trackHue && label.equals(source)
                    && willMove == visualAnimating && accent == visualColor && background == visualBackground) return;
            if (!willMove) stopVisualizer();
            selectedPreset = style;
            trackHue = hue;
            visualColor = accent;
            visualBackground = background;
            headline = VIZ_NAMES[style].toUpperCase(Locale.ROOT);
            source = label;
            updateCycleLabel();
            setContentDescription(NativePanelGlance.joined(headline, source));
            invalidate();
        }

        void updateCycleLabel() {
            if (cycle == null) return;
            ui.text(cycle, headline + " ›");
            int muted = ui.muted();
            if (!cycle.getTextColors().isStateful() || cycle.getTextColors().getDefaultColor() != muted) {
                cycle.setTextColor(new ColorStateList(
                        new int[][]{{android.R.attr.state_enabled, android.R.attr.state_pressed}, {}},
                        new int[]{0xff4fd6e8, muted}));
            }
            cycle.setContentDescription("Próximo visualizador · " + headline);
        }

        private boolean motionAllowed() {
            return animate && ui.foreground && isShown() && hasWindowFocus();
        }

        private boolean previewActive(long now) {
            Data data = ui.graphData;
            return playing || ui.demo() || data.lastAt[0] > 0
                    && NativePanelGraphsViz.hasPowerPreview(now - data.lastAt[0], data.lastValue[0]);
        }

        private void stopVisualizer() {
            if (visualizer == null) return;
            if (visualFrameQueued) removeCallbacks(visualFrame);
            visualFrameQueued = false;
            visualAnimating = false;
            visualizer.releaseTrail();
        }

        @Override protected void onDetachedFromWindow() {
            stopVisualizer();
            super.onDetachedFromWindow();
        }

        @Override public void onWindowFocusChanged(boolean focused) {
            super.onWindowFocusChanged(focused);
            if (visualizer == null) return;
            if (focused) updateVisualizer(SystemClock.elapsedRealtime());
            else stopVisualizer();
        }

        @Override protected void onVisibilityChanged(View changed, int visibility) {
            super.onVisibilityChanged(changed, visibility);
            if (visualizer == null) return;
            if (visibility == VISIBLE) updateVisualizer(SystemClock.elapsedRealtime());
            else stopVisualizer();
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visualizer == null) return;
            if (visibility == VISIBLE) updateVisualizer(SystemClock.elapsedRealtime());
            else stopVisualizer();
        }

        private String value(int metric, long now) {
            return NativePanelData.limit(reading(metric, now), 1, " " + METRICS[metric].unit);
        }

        private float reading(int metric, long now) {
            Data data = ui.graphData;
            return data.lastAt[metric] > 0 ? data.lastValue[metric] : simulated() ? NativePanelGraphsSeries.demo(metric, now) : Float.NaN;
        }

        private boolean simulated() { return NativePanelGraphsSeries.simulated(ui.demo(), ui.graphData.hasTelemetry); }

        private boolean recent(int metric, long now, long span) {
            long stamp = ui.graphData.lastAt[metric];
            return stamp > 0 && now - stamp <= span;
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            long now = SystemClock.elapsedRealtime();
            paint.setTypeface(type);
            paint.setColor(ui.night() ? 0x0bffffff : 0x070f2533);
            paint.setStyle(Paint.Style.FILL);
            float inset = ui.dp(3);
            c.drawRoundRect(inset, inset, w - inset, h - inset, ui.dp(8), ui.dp(8), paint);
            paint.setTextSize(ui.dp(10));
            paint.setColor(ui.muted());
            paint.setTextAlign(Paint.Align.LEFT);
            c.save(); c.clipRect(ui.dp(8), 0, w - ui.dp(8), h);
            if (pane.visual) drawVisualizer(c, w, h, now);
            else {
                if (simulated() && now - lastUi >= 160) updateReadout(now);
                paint.setTextSize(ui.dp(w < ui.dp(135) ? 12 : 15));
                float latest = reading(pane.first, now);
                boolean regen = METRICS[pane.first].low < 0 && latest < -.05f;
                float labelWidth = paint.measureText(primary);
                paint.setColor(regen ? regenColor() : seriesColor(true));
                paint.setTextAlign(Paint.Align.RIGHT);
                c.drawText(primary, w - ui.dp(9), ui.dp(17), paint);
                paint.setTextAlign(Paint.Align.LEFT);
                paint.setTextSize(ui.dp(10));
                paint.setColor(ui.muted());
                int end = paint.breakText(headline, true, Math.max(0, w - labelWidth - ui.dp(26)), null);
                c.drawText(headline, 0, end, ui.dp(9), ui.dp(17), paint);
                if (!secondary.isEmpty()) {
                    paint.setTextSize(ui.dp(12));
                    paint.setTextAlign(Paint.Align.RIGHT);
                    paint.setColor(seriesColor(false));
                    c.drawText(secondary, w - ui.dp(9), ui.dp(33), paint);
                }
                float top = ui.dp(secondary.isEmpty() ? 24 : 39), bottom = h - ui.dp(17);
                if (bottom > top) {
                    float left = ui.dp(pane.leftRulers ? 27 : 8);
                    float right = w - ui.dp(pane.rightRulers && pane.second >= 0 ? 27 : 8);
                    long window = NativePanelGraphsSeries.window(pane.first);
                    if (right > left) {
                        drawSeries(c, pane.first, pane.leftRulers, true, seriesColor(true), left, right, top, bottom, now, window);
                        if (pane.second >= 0) drawSeries(c, pane.second, pane.rightRulers, false, seriesColor(false),
                                left, right, top, bottom, now, window);
                    }
                }
            }
            paint.setColor(ui.muted()); paint.setTextAlign(Paint.Align.LEFT); paint.setStyle(Paint.Style.FILL); paint.setTextSize(ui.dp(8));
            c.drawText(source, ui.dp(9), h - ui.dp(7), paint);
            c.restore();
            if (pane.visual) return;
            if (!animate || !ui.foreground || !isShown() || !hasWindowFocus()) return;
            Data data = ui.graphData;
            if (simulated()
                    || data.lastAt[pane.first] > 0 && now - data.lastAt[pane.first] < 2500
                    || pane.second >= 0 && data.lastAt[pane.second] > 0 && now - data.lastAt[pane.second] < 2500) {
                postInvalidateDelayed(FRAME_MS);
            }
        }

        private void drawSeries(Canvas c, int metric, boolean rulers, boolean first, int color,
                                float left, float right, float top, float bottom, long now, long window) {
            Metric spec = METRICS[metric];
            boolean signed = spec.low < 0;
            float zero = y(0, spec, top, bottom);
            float middle = signed ? zero : (top + bottom) / 2;
            // Y1 supplies the three horizontal guides. Y2 adds labels only.
            if (first && rulers) {
                paint.setColor(ui.outline());
                paint.setStrokeWidth(1);
                c.drawLine(left, top, right, top, paint);
                c.drawLine(left, middle, right, middle, paint);
                c.drawLine(left, bottom, right, bottom, paint);
            }
            if (signed) {
                paint.setColor(ui.outline());
                paint.setStrokeWidth(ui.dp(1));
                paint.setPathEffect(zeroLine);
                c.drawLine(left, zero, right, zero, paint);
                paint.setPathEffect(null);
            }
            if (rulers) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(ui.muted());
                paint.setTextSize(ui.dp(8));
                paint.setTextAlign(first ? Paint.Align.RIGHT : Paint.Align.LEFT);
                float rulerX = first ? left - ui.dp(4) : right + ui.dp(4);
                c.drawText(NativePanelData.format(spec.high, 0), rulerX, top + ui.dp(4), paint);
                c.drawText(NativePanelData.format(signed ? 0 : (spec.high + spec.low) / 2, 0), rulerX,
                        middle + ui.dp(3), paint);
                c.drawText(NativePanelData.format(spec.low, 0), rulerX, bottom, paint);
            }
            path.rewind();
            area.rewind();
            positive.rewind();
            negative.rewind();
            if (pane.style == 2) {
                drawBins(c, metric, spec, left, right, top, bottom, zero, now, window, color, first);
                return;
            }
            int count = collect(metric, spec, left, right, top, bottom, now, window);
            if (count == 0) return;
            if (pane.style == 3) drawDots(count, zero);
            else drawCurve(count, zero);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            c.drawPath(positive, paint);
            paint.setColor(regenColor());
            c.drawPath(negative, paint);
            if (pane.style < 2) {
                drawBand(c, color, left, right, top, zero);
                if (signed) drawBand(c, regenColor(), left, right, zero, bottom);
            }
        }

        private void drawBins(Canvas canvas, int metric, Metric spec, float left, float right, float top, float bottom,
                              float zero, long now, long window, int color, boolean first) {
            float width = right - left;
            bins.reset(Math.max(16, (int) (width / ui.dp(8))));
            Data data = ui.graphData;
            boolean demo = simulated();
            int count = demo ? 121 : data.count[metric];
            long start = now - window;
            for (int i = 0; i < count; i++) {
                int at = demo ? 0 : data.index(metric, i);
                long time = demo ? start + window * i / (count - 1) : data.times[metric][at];
                float value = demo ? NativePanelGraphsSeries.demo(metric, time) : data.values[metric][at];
                bins.add((time - start) / (float) window, value);
            }
            float step = width / bins.count;
            float bar = Math.max(1, step - ui.dp(1.5f));
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < bins.count; i++) {
                float average = bins.mean(i);
                if (!Float.isFinite(average)) continue;
                float x = left + step * i, y = y(average, spec, top, bottom);
                float y0 = Math.min(y, zero);
                boolean regenerative = y > zero;
                paint.setColor(regenerative ? regenColor() : color);
                paint.setAlpha(regenerative ? 204 : first ? 199 : 191);
                canvas.drawRect(x, y0, Math.min(right, x + bar), Math.max(y0 + 1, Math.max(y, zero)), paint);
            }
            paint.setAlpha(255);
        }

        private int collect(int metric, Metric spec, float left, float right, float top, float bottom, long now, long window) {
            Data data = ui.graphData;
            boolean demo = simulated();
            int count = demo ? 121 : data.count[metric], size = 0;
            long previous = Long.MIN_VALUE, gap = metric <= 2 ? 3500 : 15_000;
            long start = now - window;
            for (int i = 0; i < count; i++) {
                int at = demo ? 0 : data.index(metric, i);
                long time = demo ? start + window * i / (count - 1) : data.times[metric][at];
                if (time < start || time > now) continue;
                float value = demo ? NativePanelGraphsSeries.demo(metric, time) : data.values[metric][at];
                sampleX[size] = left + (right - left) * (time - start) / window;
                sampleY[size] = y(value, spec, top, bottom);
                breaks[size++] = previous == Long.MIN_VALUE || time - previous > gap;
                previous = time;
            }
            if (size > 0 && previous < now && now - previous <= gap) {
                sampleX[size] = right;
                sampleY[size] = sampleY[size - 1];
                breaks[size++] = false;
            }
            return size;
        }

        private float firstControl(int to) {
            float before = to > 1 && !breaks[to - 1] ? sampleY[to - 2] : sampleY[to - 1];
            return NativePanelGraphsSeries.endpoint(sampleY[to - 1], sampleY[to], (sampleY[to] - before) / 6);
        }

        private float secondControl(int to, int count) {
            float next = to + 1 < count && !breaks[to + 1] ? sampleY[to + 1] : sampleY[to];
            return NativePanelGraphsSeries.endpoint(sampleY[to], sampleY[to - 1], (sampleY[to - 1] - next) / 6);
        }

        private void drawCurve(int count, float zero) {
            for (int i = 0; i < count; i++) {
                float x = sampleX[i], y = sampleY[i];
                if (breaks[i]) {
                    if (i > 0) { area.lineTo(sampleX[i - 1], zero); area.close(); }
                    path.moveTo(x, y);
                    area.moveTo(x, zero);
                    area.lineTo(x, y);
                    (y > zero ? negative : positive).addCircle(x, y, ui.dp(1), Path.Direction.CW);
                } else {
                    float lastX = sampleX[i - 1], dx = (x - lastX) / 3;
                    float c1 = firstControl(i), c2 = secondControl(i, count);
                    path.cubicTo(lastX + dx, c1, x - dx, c2, x, y);
                    area.cubicTo(lastX + dx, c1, x - dx, c2, x, y);
                }
            }
            area.lineTo(sampleX[count - 1], zero);
            area.close();
        }

        private void drawDots(int count, float zero) {
            float gap = ui.dp(5), radius = ui.dp(1.7f), nextDot = 0;
            for (int i = 0; i < count; i++) {
                float x = sampleX[i], y = sampleY[i];
                if (breaks[i]) {
                    nextDot = (float) Math.ceil(x / gap) * gap;
                    if (i + 1 == count || breaks[i + 1]) (y > zero ? negative : positive).addCircle(x, y, radius, Path.Direction.CW);
                    continue;
                }
                float lastX = sampleX[i - 1], dx = x - lastX;
                if (dx <= 0) continue;
                float c1 = firstControl(i), c2 = secondControl(i, count);
                for (; nextDot <= x; nextDot += gap) {
                    float sample = NativePanelGraphsSeries.curveY(sampleY[i - 1], c1, c2, y, (nextDot - lastX) / dx);
                    (sample > zero ? negative : positive).addCircle(nextDot, sample, radius, Path.Direction.CW);
                }
            }
        }

        private void drawBand(Canvas c, int color, float left, float right, float top, float bottom) {
            c.save();
            c.clipRect(left, top, right, bottom);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            paint.setAlpha(pane.style == 1 ? 58 : 25);
            c.drawPath(area, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(ui.dp(pane.style == 1 ? 1.35f : 1.65f));
            paint.setAlpha(255);
            c.drawPath(path, paint);
            c.restore();
            paint.setStyle(Paint.Style.FILL);
        }

        private float y(float value, Metric spec, float top, float bottom) {
            return bottom - (bottom - top) * (float) NativePanelData.clamp((value - spec.low) / (spec.high - spec.low), 0, 1);
        }

        private void drawVisualizer(Canvas c, float w, float h, long now) {
            float top = ui.dp(25), bottom = h - ui.dp(15);
            if (bottom <= top || w <= ui.dp(20)) { stopVisualizer(); return; }
            boolean canMove = motionAllowed();
            capturedAudio = canMove && ui.host.copyAudioLevels(audio);
            Data data = ui.graphData;
            boolean powerLive = data.lastAt[0] > 0 && NativePanelGraphsViz.hasPowerPreview(now - data.lastAt[0], data.lastValue[0]);
            visualAnimating = canMove && (capturedAudio || playing || ui.demo() || powerLive);
            double kw = powerLive ? data.lastValue[0] : Double.NaN;
            boolean synthetic = NativePanelGraphsViz.PreviewSpectrum.active(selectedPreset, capturedAudio, visualAnimating);
            if (!synthetic && showingSpectrumPreview) spectrum.reset();
            showingSpectrumPreview = synthetic;
            if (synthetic) {
                if (spectrum == null) spectrum = new NativePanelGraphsViz.PreviewSpectrum();
                spectrum.update(now, paneIndex, playing || ui.demo(), kw);
            } else if (!capturedAudio) {
                long previewAt = visualAnimating ? now : 0;
                for (int i = 0; i < audio.length; i++) {
                    audio[i] = NativePanelGraphsViz.preview(i, previewAt, playing || ui.demo(), kw);
                }
            }
            float pad = ui.dp(8);
            visualizer.draw(c, selectedPreset, pad, top, w - pad, bottom,
                    ui.context.getResources().getDisplayMetrics().density, now, audio, ui.accent(), trackHue,
                    visualAnimating, synthetic ? spectrum : null);
            if (visualAnimating && !visualFrameQueued) {
                visualFrameQueued = true;
                postDelayed(visualFrame, FRAME_MS);
            }
        }

    }
}
