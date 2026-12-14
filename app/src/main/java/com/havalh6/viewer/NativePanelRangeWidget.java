package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/** Board layouts for Autonomia, backed by the same readings used in the popup and rail. */
final class NativePanelRangeWidget {
    private static final int[] CHECKED = {android.R.attr.state_checked};
    private static final int[][] SWITCH_STATES = {CHECKED, {}};

    private NativePanelRangeWidget() {}

    static void build(NativePanels.Panel panel) {
        NativePanels ui = panel.ui;
        NativePanelRangeWidgetLayout layout = NativePanelRangeWidgetLayout.of(panel.columns, panel.rows);
        int pad = ui.dp(layout == NativePanelRangeWidgetLayout.COMPACT ? 10 : layout.tall() ? 17 : 14);
        panel.setPadding(pad, pad, pad, pad);
        TextView source = single(panel, "", 10, true);
        source.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        source.setTag("range-widget:source");
        panel.body.addView(source, new LinearLayout.LayoutParams(-1, ui.dp(19)));
        LinearLayout content = column(ui);
        panel.body.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        Total total = new Total(panel, layout);
        Readings readings = new Readings();
        panel.bind(() -> {
            if (!ui.demo()) ui.rangeData.load(ui, false);
            NativePanelRange.Snapshot state = new NativePanelRange.Snapshot(ui);
            readings.current = state;
            String display = state.demo ? NativePanels.DEMO : state.source;
            if (state.alternate) display = (state.demo ? "DEMO · " : "ALTERNANDO · ") + (state.history ? "HISTÓRICO" : "VEÍCULO");
            ui.text(source, display);
            total.update(state);
            String label = description(state, layout);
            if (!label.contentEquals(panel.getContentDescription() == null ? "" : panel.getContentDescription())) panel.setContentDescription(label);
        });
        if (layout.tall()) tall(panel, content, total, layout, readings);
        else low(panel, content, total, layout, readings);
        if (!layout.historyShortcut()) panel.openOnTap("range");
    }

    private static void low(NativePanels.Panel panel, LinearLayout body, Total total, NativePanelRangeWidgetLayout layout, Readings readings) {
        NativePanels ui = panel.ui;
        LinearLayout detail = column(ui);
        if (layout == NativePanelRangeWidgetLayout.INLINE) {
            body.setOrientation(LinearLayout.HORIZONTAL);
            body.setGravity(Gravity.CENTER_VERTICAL);
            body.setBaselineAligned(false);
            body.addView(total.root, new LinearLayout.LayoutParams(ui.dp(118), -2));
            View divider = new View(ui.context);
            LinearLayout.LayoutParams separator = new LinearLayout.LayoutParams(ui.dp(1), ui.dp(76));
            separator.rightMargin = ui.dp(13);
            body.addView(divider, separator);
            panel.bind(() -> divider.setBackgroundColor(ui.outline()));
            body.addView(detail, new LinearLayout.LayoutParams(0, -2, 1));
        } else {
            body.setGravity(Gravity.CENTER_VERTICAL);
            body.addView(total.root, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams details = new LinearLayout.LayoutParams(-1, -2);
            details.topMargin = ui.dp(8);
            body.addView(detail, details);
        }
        SplitBar split = new SplitBar(ui);
        split.setTag("range-widget:split");
        detail.addView(split, new LinearLayout.LayoutParams(-1, ui.dp(10)));
        LinearLayout legend = row(ui);
        LinearLayout.LayoutParams legendSize = new LinearLayout.LayoutParams(-1, -2);
        legendSize.topMargin = ui.dp(layout == NativePanelRangeWidgetLayout.INLINE ? 8 : 6);
        detail.addView(legend, legendSize);
        Plate electric = new Plate(panel, legend, true, layout == NativePanelRangeWidgetLayout.COMPACT);
        Plate fuel = new Plate(panel, legend, false, layout == NativePanelRangeWidgetLayout.COMPACT);
        panel.bind(() -> {
            NativePanelRange.Snapshot s = readings.current;
            split.update(s);
            electric.update(s);
            fuel.update(s);
        });
    }

    private static void tall(NativePanels.Panel panel, LinearLayout body, Total total, NativePanelRangeWidgetLayout layout, Readings readings) {
        NativePanels ui = panel.ui;
        LinearLayout top = row(ui);
        top.setGravity(Gravity.BOTTOM);
        top.addView(total.root, new LinearLayout.LayoutParams(0, -2, 1));
        body.addView(top);
        LinearLayout aux = row(ui);
        aux.setTag("range-widget:aux");
        aux.setGravity(Gravity.CENTER_VERTICAL);
        aux.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        top.addView(aux, new LinearLayout.LayoutParams(-2, ui.dp(24)));
        NativePanelRangePopup.BatteryIcon glyph = new NativePanelRangePopup.BatteryIcon(ui);
        aux.addView(glyph, new LinearLayout.LayoutParams(ui.dp(21), ui.dp(13)));
        TextView volts = single(panel, "", 11, false);
        volts.setPadding(ui.dp(6), 0, 0, 0);
        aux.addView(volts);
        divider(panel, body, 10);

        NativePanelRangePopup.Band electric = new NativePanelRangePopup.Band(ui, true, false, layout.showsCapacity());
        NativePanelRangePopup.Band fuel = new NativePanelRangePopup.Band(ui, false, false, layout.showsCapacity());
        electric.setTag("range-widget:battery");
        fuel.setTag("range-widget:fuel");
        LinearLayout trackers = column(ui);
        trackers.setGravity(Gravity.CENTER_VERTICAL);
        body.addView(trackers, new LinearLayout.LayoutParams(-1, 0, 1));
        trackers.addView(electric, new LinearLayout.LayoutParams(-1, ui.dp(76)));
        LinearLayout.LayoutParams fuelSize = new LinearLayout.LayoutParams(-1, ui.dp(76));
        fuelSize.topMargin = ui.dp(12);
        trackers.addView(fuel, fuelSize);
        divider(panel, body, 0);
        LinearLayout footer = row(ui);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setMinimumHeight(ui.dp(26));
        body.addView(footer, new LinearLayout.LayoutParams(-1, -2));
        NativePanelRangePopup.Distribution distribution = new NativePanelRangePopup.Distribution(ui);
        distribution.setSingleLine(true);
        distribution.setEllipsize(TextUtils.TruncateAt.END);
        distribution.setTag("range-widget:distribution");
        footer.addView(distribution, new LinearLayout.LayoutParams(0, -2, 1));
        if (layout.historyShortcut()) addHistoryShortcut(panel, footer);

        panel.bind(new Runnable() {
            private int auxColor;
            @Override public void run() {
                NativePanelRange.Snapshot s = readings.current;
                ui.text(volts, "12 V  " + s.auxText());
                int color = s.auxState().equals("charging") ? electricInk(ui) : NativePanelRangePopup.auxiliaryColor(ui, s.auxState());
                if (auxColor != color) {
                    auxColor = color;
                    aux.setBackground(ui.box((color & 0x00ffffff) | 0x14000000, color, 12));
                }
                if (volts.getCurrentTextColor() != color) volts.setTextColor(color);
                glyph.update(s.auxSoc, color, "charging".equals(s.auxState()));
                electric.update(s);
                fuel.update(s);
                distribution.update(s);
            }
        });
    }

    private static void addHistoryShortcut(NativePanels.Panel panel, LinearLayout footer) {
        NativePanels ui = panel.ui;
        Switch history = new Switch(ui.context);
        history.setTag("range-widget:history");
        history.setContentDescription("Usar estimativa média por histórico");
        history.setText("Histórico de consumo");
        history.setTextSize(11);
        history.setSwitchPadding(ui.dp(7));
        history.setVisibility(View.GONE);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, ui.dp(36));
        params.leftMargin = ui.dp(9);
        footer.addView(history, params);
        Runnable hide = () -> history.setVisibility(View.GONE);
        Runnable reveal = () -> {
            history.removeCallbacks(hide);
            history.setVisibility(View.VISIBLE);
            history.postDelayed(hide, 5000L);
        };
        panel.setOnClickListener(view -> reveal.run());
        history.setOnClickListener(view -> {
            ui.preferenceSet(NativePanelRange.SOURCE, history.isChecked() ? "hist" : "oem");
            reveal.run();
        });
        panel.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}
            @Override public void onViewDetachedFromWindow(View view) {
                history.removeCallbacks(hide);
                hide.run();
            }
        });
        panel.bind(() -> {
            boolean active = "hist".equals(ui.preference(NativePanelRange.SOURCE, "oem"));
            if (history.isChecked() != active) history.setChecked(active);
            if (history.getCurrentTextColor() != ui.muted()) history.setTextColor(ui.muted());
            ColorStateList thumb = history.getThumbTintList();
            if (thumb == null || thumb.getDefaultColor() != ui.outline()
                    || thumb.getColorForState(CHECKED, 0) != ui.accent()) {
                history.setThumbTintList(new ColorStateList(SWITCH_STATES, new int[]{ui.accent(), ui.outline()}));
            }
        });
    }

    private static String description(NativePanelRange.Snapshot state, NativePanelRangeWidgetLayout layout) {
        String action = layout.historyShortcut() ? "Toque para mostrar o controle de histórico" : "Toque para abrir Autonomia";
        return "Autonomia total " + state.distanceWithUnit(state.total, "") + ". Elétrico " + state.distanceWithUnit(state.ev, "")
                + ". Bateria " + state.soc() + ". Combustão " + state.distanceWithUnit(state.fuel, "")
                + ". Tanque " + state.level() + ". " + state.source + ". " + action;
    }

    private static LinearLayout row(NativePanels ui) { return new LinearLayout(ui.context); }

    static int electricInk(NativePanels ui) { return ui.night() ? 0xffa4e9ef : 0xff126071; }

    private static LinearLayout column(NativePanels ui) {
        LinearLayout view = row(ui);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private static TextView single(NativePanels.Panel panel, String label, int size, boolean muted) {
        TextView text = panel.text(label, size, muted);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        return text;
    }

    private static void divider(NativePanels.Panel panel, LinearLayout row, int margin) {
        NativePanels ui = panel.ui;
        View divider = new View(ui.context);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, ui.dp(1));
        size.topMargin = ui.dp(margin);
        row.addView(divider, size);
        panel.bind(() -> divider.setBackgroundColor(ui.outline()));
    }

    private static final class Readings {
        NativePanelRange.Snapshot current;
    }

    private static final class Total {
        private final NativePanels ui;
        final LinearLayout root;
        private final TextView header, distance, unit;

        Total(NativePanels.Panel panel, NativePanelRangeWidgetLayout layout) {
            ui = panel.ui;
            root = column(ui);
            root.setTag("range-widget:total");
            boolean tall = layout.tall();
            header = single(panel, "AUTONOMIA TOTAL", tall ? 15 : 10, !tall);
            header.setLetterSpacing(tall ? .10f : .08f);
            if (tall) {
                header.setTypeface(Typeface.DEFAULT_BOLD);
                header.setAlpha(.95f);
            }
            if (layout == NativePanelRangeWidgetLayout.INLINE) {
                header.setSingleLine(false);
                header.setMaxLines(2);
                header.setMaxWidth(ui.dp(82));
            }
            root.addView(header);
            LinearLayout figure = row(ui);
            root.addView(figure);
            int size = tall ? 66 : layout == NativePanelRangeWidgetLayout.INLINE ? 43 : 38;
            distance = single(panel, "", size, false);
            distance.setTypeface(tall ? Typeface.DEFAULT_BOLD : Typeface.create("sans-serif-medium", Typeface.NORMAL));
            distance.setLetterSpacing(tall ? -.06f : -.045f);
            figure.addView(distance);
            unit = single(panel, "", tall ? 18 : 12, false);
            unit.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams suffix = new LinearLayout.LayoutParams(-2, -2);
            suffix.leftMargin = ui.dp(5);
            figure.addView(unit, suffix);
        }

        void update(NativePanelRange.Snapshot state) {
            ui.text(header, state.source.startsWith("PARCIAL") ? "AUTONOMIA TOTAL · PARCIAL" : "AUTONOMIA TOTAL");
            ui.text(distance, state.distance(state.total));
            ui.text(unit, Double.isFinite(state.total) ? state.unit : "");
            if (unit.getCurrentTextColor() != electricInk(ui)) unit.setTextColor(electricInk(ui));
        }
    }

    private static final class Plate {
        private final NativePanels ui;
        private final boolean electric;
        private final LinearLayout root;
        private final TextView title, level, amount, unit;
        private int outline;

        Plate(NativePanels.Panel panel, LinearLayout owner, boolean electric, boolean compact) {
            ui = panel.ui;
            this.electric = electric;
            root = column(ui);
            root.setTag(electric ? "range-widget:electric-plate" : "range-widget:fuel-plate");
            int pad = ui.dp(compact ? 6 : 9);
            root.setPadding(pad, ui.dp(7), pad, ui.dp(7));
            LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(0, -2, 1);
            if (!electric) cell.leftMargin = ui.dp(8);
            owner.addView(root, cell);
            LinearLayout header = row(ui);
            root.addView(header, new LinearLayout.LayoutParams(-1, -2));
            title = single(panel, electric ? "ELÉTRICO" : "COMBUSTÃO", compact ? 8 : 10, true);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
            level = single(panel, "", compact ? 8 : 10, true);
            header.addView(level);
            LinearLayout reading = row(ui);
            root.addView(reading, new LinearLayout.LayoutParams(-1, -2));
            amount = single(panel, "", compact ? 15 : 17, false);
            amount.setTypeface(Typeface.DEFAULT_BOLD);
            reading.addView(amount);
            unit = single(panel, "", compact ? 8 : 10, true);
            LinearLayout.LayoutParams suffix = new LinearLayout.LayoutParams(-2, -2);
            suffix.leftMargin = ui.dp(3);
            reading.addView(unit, suffix);
            root.addView(single(panel, electric ? "SOC DA BATERIA" : "TANQUE", compact ? 8 : 9, true));
        }

        void update(NativePanelRange.Snapshot state) {
            double distance = electric ? state.ev : state.fuel;
            ui.text(amount, state.distance(distance));
            ui.text(unit, Double.isFinite(distance) ? state.unit : "");
            ui.text(level, electric ? state.soc() : state.level());
            int color = electric ? electricInk(ui) : ui.night() ? 0xfff2994a : 0xffa34515;
            if (title.getCurrentTextColor() != color) title.setTextColor(color);
            if (level.getCurrentTextColor() != color) level.setTextColor(color);
            if (outline != ui.outline()) {
                outline = ui.outline();
                root.setBackground(ui.box(ui.night() ? 0x0cffffff : 0x090f2130, outline, 10));
            }
        }
    }

    private static final class SplitBar extends View {
        private final NativePanels ui;
        private final RectF bounds = new RectF();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final boolean animations = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
        private ValueAnimator animator;
        private float ev = -1, fuel = -1, shownEv, shownFuel;
        private int accent, outline;

        SplitBar(NativePanels ui) {
            super(ui.context);
            this.ui = ui;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void update(NativePanelRange.Snapshot state) {
            float nextEv = fraction(NativePanelRangeModel.share(state.ev, state.total));
            float nextFuel = fraction(NativePanelRangeModel.share(state.fuel, state.total));
            int nextAccent = electricInk(ui), nextOutline = ui.outline();
            boolean changed = ev != nextEv || fuel != nextFuel;
            if (!changed && accent == nextAccent && outline == nextOutline) return;
            accent = nextAccent;
            outline = nextOutline;
            if (changed) {
                if (animator != null) animator.cancel();
                boolean animate = ev >= 0 && animations && isAttachedToWindow() && isShown() && hasWindowFocus();
                ev = nextEv;
                fuel = nextFuel;
                if (animate) {
                    float fromEv = shownEv, fromFuel = shownFuel;
                    animator = ValueAnimator.ofFloat(0, 1);
                    animator.setDuration(350);
                    animator.addUpdateListener(frame -> {
                        float phase = frame.getAnimatedFraction();
                        shownEv = fromEv + (ev - fromEv) * phase;
                        shownFuel = fromFuel + (fuel - fromFuel) * phase;
                        invalidate();
                    });
                    animator.start();
                } else {
                    shownEv = ev;
                    shownFuel = fuel;
                }
            }
            invalidate();
        }

        private static float fraction(double value) { return Double.isFinite(value) ? (float) (value / 100) : 0; }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            float line = ui.dp(1) / 2f;
            bounds.set(line, line, w - line, h - line);
            clip.rewind();
            clip.addRoundRect(bounds, h / 2f, h / 2f, Path.Direction.CW);
        }

        @Override protected void onDraw(Canvas canvas) {
            if (bounds.isEmpty()) return;
            float radius = bounds.height() / 2;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(ui.inset());
            canvas.drawRoundRect(bounds, radius, radius, paint);
            int saved = canvas.save();
            canvas.clipPath(clip);
            float split = bounds.left + bounds.width() * shownEv;
            paint.setColor(accent);
            canvas.drawRect(bounds.left, bounds.top, split, bounds.bottom, paint);
            paint.setColor(0xfff2994a);
            canvas.drawRect(split, bounds.top, split + bounds.width() * shownFuel, bounds.bottom, paint);
            canvas.restoreToCount(saved);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(ui.dp(1));
            paint.setColor(outline);
            canvas.drawRoundRect(bounds, radius, radius, paint);
        }

        @Override protected void onDetachedFromWindow() {
            if (animator != null) animator.cancel();
            shownEv = Math.max(0, ev);
            shownFuel = Math.max(0, fuel);
            super.onDetachedFromWindow();
        }
    }
}
