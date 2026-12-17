package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Autonomia on the board and in its popup: the total beside the 12 V pill (voltage inside the
 * battery, level beside it), the split bar, and one block per energy with its range, its average
 * and a thick level bar with the percentage inside. The layout follows the 1.0.3 card
 * (snapshot-readability.mjs --boxes; 1 px there is 1 dp on the car); the thick bar and the pill
 * are the native 1.0.4 design. The popup builds its blocks from the same classes.
 */
final class NativePanelRangeWidget {
    private static final int FUEL = 0xfff2994a;

    private NativePanelRangeWidget() {}

    /** One size's measurements, in dp. */
    static final class Spec {
        int padX, padY, total, totalUnit, aux, km, kmUnit, head, icon, use, useUnit, bar, pct, boxX, boxY;
        final boolean tall, split, usage, remaining;

        /** The popup's blocks: the tall layout at the popup's scale, with the energy left in each. */
        static Spec popup() { return new Spec(NativePanelRangeWidgetLayout.TALL, true); }

        Spec(NativePanelRangeWidgetLayout layout) { this(layout, false); }

        private Spec(NativePanelRangeWidgetLayout layout, boolean popup) {
            remaining = popup;
            tall = layout.tall();
            boolean compact = layout == NativePanelRangeWidgetLayout.COMPACT;
            boolean inline = layout == NativePanelRangeWidgetLayout.INLINE;
            padX = tall ? 16 : compact ? 10 : 14;
            padY = tall ? 14 : compact ? 10 : inline ? 12 : 14;
            total = tall ? 66 : compact ? 32 : inline ? 40 : 38;
            totalUnit = tall ? 18 : compact ? 18 : 20;
            aux = tall ? 22 : inline ? 18 : 16;
            km = tall ? 68 : compact ? 30 : inline ? 40 : 36;
            kmUnit = tall ? 24 : compact ? 14 : 18;
            head = compact ? 0 : tall ? 23 : 17;
            icon = tall ? 26 : 20;
            use = tall ? 32 : 22;
            useUnit = tall ? 23 : 16;
            bar = popup ? 30 : tall ? 52 : compact ? 28 : 32;
            pct = popup ? 20 : tall ? 30 : compact ? 18 : 20;
            boxX = tall ? 15 : 11;
            boxY = tall ? 15 : 9;
            split = !compact;
            usage = !compact;
            if (popup) {
                // The popup's blocks share the panel with the forecast and the settings: smaller figures.
                // Together they keep the old bands' height, so Ajustes still fits without scrolling.
                km = 40;
                kmUnit = 17;
                head = 17;
                icon = 19;
                use = 18;
                useUnit = 14;
                boxX = 12;
                boxY = 10;
            }
        }
    }

    static void build(NativePanels.Panel panel) {
        NativePanels ui = panel.ui;
        NativePanelRangeWidgetLayout layout = NativePanelRangeWidgetLayout.of(panel.columns, panel.rows);
        Spec spec = new Spec(layout);
        panel.setPadding(ui.dp(spec.padX), ui.dp(spec.padY), ui.dp(spec.padX), ui.dp(spec.padY));
        LinearLayout content = column(ui);
        panel.body.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        Total total = new Total(panel, spec);
        Aux aux = new Aux(panel, spec);
        SplitBar split = spec.split ? new SplitBar(ui) : null;
        if (split != null) split.setTag("range-widget:split");
        LinearLayout plates = row(ui);
        plates.setBaselineAligned(false);
        Plate electric = new Plate(panel, plates, spec, true, layout, "range-widget:electric-plate");
        Plate fuel = new Plate(panel, plates, spec, false, layout, "range-widget:fuel-plate");

        if (layout == NativePanelRangeWidgetLayout.INLINE) {
            // The total and the pill in a column of their own, the blocks beside it.
            content.setOrientation(LinearLayout.HORIZONTAL);
            content.setBaselineAligned(false);
            LinearLayout lead = column(ui);
            lead.setGravity(Gravity.CENTER_VERTICAL);
            lead.addView(total.root);
            LinearLayout.LayoutParams pill = new LinearLayout.LayoutParams(-2, -2);
            pill.topMargin = ui.dp(8);
            lead.addView(aux.root, pill);
            content.addView(lead, new LinearLayout.LayoutParams(ui.dp(138), -1));
            View rule = rule(panel);
            LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(ui.dp(1), -1);
            line.rightMargin = ui.dp(12);
            content.addView(rule, line);
            LinearLayout detail = column(ui);
            content.addView(detail, new LinearLayout.LayoutParams(0, -1, 1));
            detail.addView(split, margins(ui, -1, 10, 6, 14));
            detail.addView(plates, new LinearLayout.LayoutParams(-1, 0, 1));
        } else {
            LinearLayout top = row(ui);
            top.setGravity(spec.tall ? Gravity.BOTTOM : Gravity.CENTER_VERTICAL);
            top.setBaselineAligned(false);
            top.addView(total.root, new LinearLayout.LayoutParams(0, -2, 1));
            top.addView(aux.root);
            content.addView(top, new LinearLayout.LayoutParams(-1, -2));
            if (spec.tall) content.addView(rule(panel), margins(ui, -1, 1, 12, 0));
            if (split != null) content.addView(split, margins(ui, -1, 10, spec.tall ? 22 : 14, spec.tall ? 22 : 14));
            LinearLayout.LayoutParams blocks = new LinearLayout.LayoutParams(-1, 0, 1);
            if (split == null) blocks.topMargin = ui.dp(8);
            content.addView(plates, blocks);
        }
        panel.bind(() -> {
            if (!ui.demo()) ui.rangeData.load(ui, false);
            NativePanelRange.Snapshot state = new NativePanelRange.Snapshot(ui);
            total.update(state);
            aux.update(state);
            if (split != null) split.update(state);
            electric.update(state);
            fuel.update(state);
            String label = description(state);
            if (!label.contentEquals(panel.getContentDescription() == null ? "" : panel.getContentDescription())) panel.setContentDescription(label);
        });
        panel.openOnTap("range");
    }

    private static String description(NativePanelRange.Snapshot state) {
        return "Autonomia total " + state.distanceWithUnit(state.total, "") + ". Elétrico " + state.distanceWithUnit(state.ev, "")
                + ". Bateria " + state.soc() + ". Combustão " + state.distanceWithUnit(state.fuel, "")
                + ". Tanque " + state.level() + ". 12 V " + state.auxText() + ". " + state.source + ". Toque para abrir Autonomia";
    }

    static int electricInk(NativePanels ui) { return ui.night() ? 0xffa4e9ef : 0xff126071; }

    /** Green while the 12 V battery holds, the warning colours below it, muted without a reading. */
    static int auxInk(NativePanels ui, String state) {
        if ("healthy".equals(state) || "charging".equals(state)) return ui.night() ? 0xff3dbe6a : 0xff178a3d;
        return NativePanelRangePopup.auxiliaryColor(ui, state);
    }

    private static LinearLayout row(NativePanels ui) { return new LinearLayout(ui.context); }

    private static LinearLayout column(NativePanels ui) {
        LinearLayout view = row(ui);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    private static LinearLayout.LayoutParams margins(NativePanels ui, int width, int height, int top, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, ui.dp(height));
        params.topMargin = ui.dp(top);
        params.bottomMargin = ui.dp(bottom);
        return params;
    }

    private static View rule(NativePanels.Panel panel) {
        NativePanels ui = panel.ui;
        View rule = new View(ui.context);
        panel.bind(() -> rule.setBackgroundColor(ui.outline()));
        return rule;
    }

    private static TextView bold(NativePanels.Panel panel, int size, boolean muted) {
        TextView text = panel.text("", size, muted);
        text.setTypeface(NativeFonts.bold());
        // DM Sans' line box is taller than Roboto's: the stacked figures fit by their glyphs.
        text.setIncludeFontPadding(false);
        text.setSingleLine(true);
        text.setEllipsize(TextUtils.TruncateAt.END);
        return text;
    }

    private static View spacer(NativePanels ui) { return new View(ui.context); }

    /** The total range, in the card's largest figure. */
    private static final class Total {
        private final NativePanels ui;
        final LinearLayout root;
        private final TextView distance, unit;

        Total(NativePanels.Panel panel, Spec spec) {
            ui = panel.ui;
            root = row(ui);
            root.setTag("range-widget:total");
            root.setGravity(Gravity.BOTTOM);
            distance = bold(panel, spec.total, false);
            distance.setLetterSpacing(spec.tall ? -.06f : -.05f);
            root.addView(distance);
            unit = bold(panel, spec.totalUnit, false);
            LinearLayout.LayoutParams suffix = new LinearLayout.LayoutParams(-2, -2);
            suffix.leftMargin = ui.dp(6);
            suffix.bottomMargin = ui.dp(spec.tall ? 4 : 2);
            root.addView(unit, suffix);
        }

        void update(NativePanelRange.Snapshot state) {
            ui.text(distance, state.distance(state.total));
            ui.text(unit, Double.isFinite(state.total) ? state.unit : "");
            if (unit.getCurrentTextColor() != electricInk(ui)) unit.setTextColor(electricInk(ui));
        }
    }

    /** The 12 V battery: a glyph with its level drawn in and its voltage written on it, the level beside it. */
    static final class Aux {
        private final NativePanels ui;
        final LinearLayout root;
        private final AuxGlyph glyph;
        private final TextView value;

        Aux(NativePanels.Panel panel, Spec spec) {
            ui = panel.ui;
            root = row(ui);
            root.setTag("range-widget:aux");
            root.setGravity(Gravity.CENTER_VERTICAL);
            glyph = new AuxGlyph(ui);
            root.addView(glyph, new LinearLayout.LayoutParams(ui.dp(spec.tall ? 62 : 52), ui.dp(spec.tall ? 34 : 28)));
            value = bold(panel, spec.aux, false);
            value.setLetterSpacing(-.04f);
            LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(-2, -2);
            side.leftMargin = ui.dp(6);
            root.addView(value, side);
        }

        void update(NativePanelRange.Snapshot state) {
            boolean level = NativePanelData.finite(state.auxSoc);
            boolean volts = NativePanelData.finite(state.auxV);
            // Without a level the voltage on the glyph says it all; without either, a dash.
            ui.text(value, level ? NativePanelData.limit(state.auxSoc, 0, "%") : volts ? "" : "—");
            NativePanelGlance.show(value, value.length() > 0);
            int color = auxInk(ui, state.auxState());
            if (value.getCurrentTextColor() != color) value.setTextColor(color);
            boolean charging = "charging".equals(state.auxState());
            glyph.update(level || charging ? NativePanelRangeModel.auxiliaryFill(state.auxSoc, charging) : volts ? 1 : 0,
                    volts ? NativePanelData.limit(state.auxV, 1, "V") : "12V", color);
        }
    }

    /** The 12 V glyph (viewBox 48×26, the web card's widened to hold the voltage): case, terminals, fill and voltage. */
    private static final class AuxGlyph extends View {
        private final NativePanels ui;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float fill;
        private int color;
        private String label = "12V";

        AuxGlyph(NativePanels ui) {
            super(ui.context);
            this.ui = ui;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(NativeFonts.bold());
        }

        void update(float level, String text, int tint) {
            float next = Math.max(0, Math.min(1, level));
            if (fill == next && color == tint && label.equals(text)) return;
            fill = next;
            color = tint;
            label = text;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            int save = canvas.save();
            canvas.scale(getWidth() / 48f, getHeight() / 26f);
            paint.setColor(color);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.6f);
            canvas.drawRoundRect(1, 8, 47, 25, 3, 3, paint);
            paint.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(7, 5, 12, 8.2f, .8f, .8f, paint);
            canvas.drawRoundRect(36, 5, 41, 8.2f, .8f, .8f, paint);
            if (fill > 0) canvas.drawRoundRect(3, 10, 3 + 42 * fill, 23, 1.6f, 1.6f, paint);
            paint.setColor(fill > .5f ? 0xffffffff : color);
            paint.setTextSize(12);
            canvas.drawText(label, 24, 20.8f, paint);
            canvas.restoreToCount(save);
        }
    }

    /** One energy's block: icon and name, range, average, in the popup the energy left, and the level. */
    static final class Plate {
        private final NativePanels ui;
        private final boolean electric;
        private final LinearLayout root;
        private final ImageView icon;
        private final TextView distance, use, useUnit, remaining;
        private final Level level;
        private TextView units;
        private int outline;

        Plate(NativePanels.Panel panel, LinearLayout owner, Spec spec, boolean electric, NativePanelRangeWidgetLayout layout, String tag) {
            ui = panel.ui;
            this.electric = electric;
            root = column(ui);
            root.setTag(tag);
            root.setPadding(ui.dp(spec.boxX), ui.dp(spec.boxY), ui.dp(spec.boxX), ui.dp(spec.boxY));
            LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(0, -1, 1);
            if (!electric) cell.leftMargin = ui.dp(8);
            owner.addView(root, cell);

            LinearLayout head = row(ui);
            head.setGravity(Gravity.CENTER_VERTICAL);
            icon = new ImageView(ui.context);
            Drawable glyph = ui.context.getDrawable(electric ? R.drawable.ic_range_ev : R.drawable.ic_range_fuel).mutate();
            icon.setImageDrawable(glyph);
            icon.setAlpha(.95f);
            head.addView(icon, new LinearLayout.LayoutParams(ui.dp(spec.icon), ui.dp(spec.icon)));
            if (spec.head > 0) {
                String name = electric ? "ELÉTRICO" : layout.tall() ? "COMBUSTÍVEL" : "COMB.";
                TextView title = bold(panel, spec.head, false);
                title.setText(name);
                title.setLetterSpacing(.02f);
                LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(0, -2, 1);
                gap.leftMargin = ui.dp(spec.tall ? 8 : 6);
                head.addView(title, gap);
            }
            root.addView(head, new LinearLayout.LayoutParams(-1, -2));
            root.addView(spacer(ui), new LinearLayout.LayoutParams(-1, 0, 1));

            // The 3x1 keeps the average on the range's line; the others stack it below.
            boolean beside = layout == NativePanelRangeWidgetLayout.STACKED;
            LinearLayout reading = row(ui);
            reading.setGravity(Gravity.BOTTOM);
            distance = figure(panel, reading, spec.km, spec.kmUnit, 2);
            root.addView(reading, new LinearLayout.LayoutParams(-1, -2));
            if (spec.usage) {
                LinearLayout average = beside ? reading : row(ui);
                if (beside) average.addView(spacer(ui), new LinearLayout.LayoutParams(0, 1, 1));
                else average.setGravity(Gravity.BOTTOM);
                use = bold(panel, spec.use, false);
                average.addView(use);
                useUnit = bold(panel, spec.useUnit, true);
                LinearLayout.LayoutParams suffix = new LinearLayout.LayoutParams(-2, -2);
                suffix.leftMargin = ui.dp(spec.tall ? 6 : 4);
                suffix.bottomMargin = ui.dp(2);
                average.addView(useUnit, suffix);
                if (!beside) {
                    root.addView(spacer(ui), new LinearLayout.LayoutParams(-1, 0, 1));
                    root.addView(average, new LinearLayout.LayoutParams(-1, -2));
                }
            } else {
                use = null;
                useUnit = null;
            }
            if (spec.remaining) {
                remaining = bold(panel, spec.useUnit, true);
                LinearLayout.LayoutParams line = new LinearLayout.LayoutParams(-1, -2);
                line.topMargin = ui.dp(4);
                root.addView(remaining, line);
            } else remaining = null;
            root.addView(spacer(ui), new LinearLayout.LayoutParams(-1, 0, 1));

            // The percentage is drawn inside the bar, at the size a TextView of spec.pct would use.
            TextView sample = panel.text("", spec.pct, false);
            level = new Level(ui, electric, sample.getTextSize());
            root.addView(level, new LinearLayout.LayoutParams(-1, ui.dp(spec.bar)));
        }

        private TextView figure(NativePanels.Panel panel, LinearLayout row, int size, int unitSize, int gap) {
            TextView value = bold(panel, size, false);
            row.addView(value);
            TextView unit = bold(panel, unitSize, true);
            unit.setTag(electric ? "range-widget:electric-unit" : "range-widget:fuel-unit");
            LinearLayout.LayoutParams suffix = new LinearLayout.LayoutParams(-2, -2);
            suffix.leftMargin = ui.dp(gap);
            suffix.bottomMargin = ui.dp(size >= 60 ? 6 : 3);
            row.addView(unit, suffix);
            units = unit;
            return value;
        }

        void update(NativePanelRange.Snapshot state) {
            double range = electric ? state.ev : state.fuel;
            ui.text(distance, state.distance(range));
            ui.text(units, Double.isFinite(range) ? state.unit : "");
            if (use != null) {
                String average = state.efficiency(ui, electric);
                int space = average.indexOf(' ');
                ui.text(use, space > 0 ? average.substring(0, space) : average);
                ui.text(useUnit, space > 0 ? average.substring(space + 1) : "");
            }
            if (remaining != null) {
                String left = state.resource(electric);
                ui.text(remaining, left.isEmpty() ? "" : "resta " + left);
            }
            String percent = electric ? state.soc() : state.level();
            level.update(electric ? state.soc : state.level, percent);
            int ink = electric ? electricInk(ui) : FUEL;
            icon.setColorFilter(electric ? ink : ui.ink());
            String description = NativePanelGlance.joined(electric ? "Elétrico" : "Combustível",
                    state.distanceWithUnit(range, ""), percent, use != null ? state.efficiency(ui, electric) : "");
            if (!description.contentEquals(root.getContentDescription() == null ? "" : root.getContentDescription())) {
                root.setContentDescription(description);
            }
            if (outline != ui.outline()) {
                outline = ui.outline();
                root.setBackground(ui.box(0x0affffff, outline, 10));
            }
        }
    }

    /**
     * A block's level: a thick rounded track with a gradient fill and the percentage written inside.
     * The text is white where it lies on the fill and the energy's ink where it lies on the track.
     */
    private static final class Level extends View {
        private final NativePanels ui;
        private final boolean electric;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF track = new RectF(), filled = new RectF();
        private float fill = -1, gradientEnd;
        private boolean night;
        private Shader gradient;
        private String percent = "";

        Level(NativePanels ui, boolean electric, float textSize) {
            super(ui.context);
            this.ui = ui;
            this.electric = electric;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            label.setTypeface(NativeFonts.bold());
            label.setTextSize(textSize);
            label.setLetterSpacing(.01f);
        }

        void update(double value, String text) {
            float next = NativePanelData.finite(value) ? (float) Math.max(0, Math.min(1, value / 100)) : 0;
            if (next == fill && night == ui.night() && percent.equals(text)) return;
            fill = next;
            night = ui.night();
            percent = text;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            float line = ui.dp(1);
            track.set(line / 2, line / 2, getWidth() - line / 2, getHeight() - line / 2);
            float radius = Math.min(track.height() / 2, ui.dp(9));
            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(night ? 0x1affffff : 0x140f1720);
            canvas.drawRoundRect(track, radius, radius, paint);
            if (fill > 0) {
                filled.set(line, line, line + (getWidth() - 2 * line) * fill, getHeight() - line);
                if (gradient == null || gradientEnd != filled.right) {
                    gradientEnd = filled.right;
                    gradient = new LinearGradient(filled.left, 0, Math.max(filled.left + 1, filled.right), 0,
                            electric ? 0xd9016b77 : 0xd9a65a1e, electric ? 0xff00b4d8 : FUEL, Shader.TileMode.CLAMP);
                }
                paint.setColor(0xff000000); // A shader is drawn at the paint's alpha; the track's would hide it.
                paint.setShader(gradient);
                float inner = Math.max(0, radius - line);
                canvas.drawRoundRect(filled, inner, inner, paint);
                paint.setShader(null);
            }
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(line);
            paint.setColor(night ? 0x2effffff : 0x240f1720);
            canvas.drawRoundRect(track, radius, radius, paint);
            if (percent.isEmpty()) return;
            float x = track.left + Math.max(ui.dp(8), track.height() * .3f);
            float y = track.centerY() - (label.ascent() + label.descent()) / 2;
            float edge = fill > 0 ? filled.right : track.left;
            int save = canvas.save();
            canvas.clipRect(edge, 0, getWidth(), getHeight());
            label.clearShadowLayer();
            label.setColor(electric ? electricInk(ui) : night ? FUEL : 0xffa34515);
            canvas.drawText(percent, x, y, label);
            canvas.restoreToCount(save);
            if (fill > 0) {
                save = canvas.save();
                canvas.clipRect(0, 0, edge, getHeight());
                label.setShadowLayer(ui.dp(2), 0, ui.dp(1), 0x73000000);
                label.setColor(0xffffffff);
                canvas.drawText(percent, x, y, label);
                canvas.restoreToCount(save);
            }
        }
    }

    /** The total's split between electric and fuel range, in one thin bar. */
    static final class SplitBar extends View {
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
