package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.Switch;
import android.widget.TextView;

/** The range instruments shared by the compact and expanded focused surfaces. */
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

        LinearLayout aux = new LinearLayout(ui.context);
        aux.setGravity(Gravity.CENTER_VERTICAL);
        aux.setPadding(ui.dp(10), 0, ui.dp(10), 0);
        LinearLayout.LayoutParams auxSize = new LinearLayout.LayoutParams(-2, ui.dp(24));
        auxSize.bottomMargin = ui.dp(6);
        head.addView(aux, auxSize);
        BatteryIcon icon = new BatteryIcon(ui);
        aux.addView(icon, new LinearLayout.LayoutParams(ui.dp(21), ui.dp(13)));
        TextView auxiliary = p.text("", 11, false);
        auxiliary.setPadding(ui.dp(6), 0, 0, 0);
        aux.addView(auxiliary);
        View firstRule = divider(ui, instruments, 7);

        Band battery = new Band(ui, true);
        battery.setTag("range:battery");
        add(instruments, battery, 76, 16, ui);
        Band fuel = new Band(ui, false);
        fuel.setTag("range:fuel");
        add(instruments, fuel, 76, 29, ui);
        View secondRule = divider(ui, instruments, 16);

        LinearLayout footer = row(ui, instruments, 5);
        footer.setBaselineAligned(false);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        Distribution distribution = new Distribution(ui);
        footer.addView(distribution, new LinearLayout.LayoutParams(0, -2, 1));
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
            private int outline, accent, auxColor;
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
                ui.text(auxiliary, "12 V  " + s.auxText());
                int color = auxiliaryColor(ui, s.auxState());
                if (auxColor != color) {
                    auxColor = color;
                    aux.setBackground(ui.box((color & 0x00ffffff) | 0x15000000, color, 12));
                }
                if (auxiliary.getCurrentTextColor() != color) auxiliary.setTextColor(color);
                icon.update(s.auxSoc, color, "charging".equals(s.auxState()));
                battery.update(s);
                fuel.update(s);
                distribution.update(s);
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

    /** Styled percentages shared by the tall dashboard widget and the focused card. */
    static final class Distribution extends TextView {
        private final NativePanels ui;
        private double lastElectric, lastFuel;

        Distribution(NativePanels ui) {
            super(ui.context);
            this.ui = ui;
            setTextSize(13.5f);
            setTypeface(Typeface.DEFAULT_BOLD);
            setIncludeFontPadding(false);
            setLetterSpacing(.05f);
            setAlpha(.92f);
        }

        void update(NativePanelRange.Snapshot s) {
            double electric = NativePanelRangeModel.round(NativePanelRangeModel.share(s.ev, s.total));
            double fuel = Double.isFinite(electric) && Double.isFinite(s.fuel) ? 100 - electric
                    : NativePanelRangeModel.round(NativePanelRangeModel.share(s.fuel, s.total));
            if (length() > 0 && Double.compare(lastElectric, electric) == 0 && Double.compare(lastFuel, fuel) == 0
                    && getCurrentTextColor() == ui.ink()) return;
            lastElectric = electric;
            lastFuel = fuel;
            setTextColor(ui.ink());
            SpannableStringBuilder line = new SpannableStringBuilder("DISTRIBUIÇÃO: ");
            line.append(NativePanelData.limit(electric, 0, "%"),
                    new ForegroundColorSpan(NativePanelRangeWidget.electricInk(ui)), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            line.append(" BATERIA · ");
            line.append(NativePanelData.limit(fuel, 0, "%"),
                    new ForegroundColorSpan(ui.night() ? 0xfff2994a : 0xffc2410c), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            setText(line.append(" COMBUSTÍVEL"));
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

    static final class BatteryIcon extends View {
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF shell = new RectF(1, 2, 19, 12);
        private float fill;
        private int color;

        BatteryIcon(NativePanels ui) {
            super(ui.context);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void update(double value, int tint, boolean charging) {
            float next = NativePanelRangeModel.auxiliaryFill(value, charging);
            if (color == tint && fill == next) return;
            color = tint;
            fill = next;
            invalidate();
        }

        @Override protected void onDraw(Canvas canvas) {
            int save = canvas.save();
            canvas.scale(getWidth() / 22f, getHeight() / 13f);
            ink.setColor(color);
            ink.setStyle(Paint.Style.STROKE);
            ink.setStrokeWidth(1.3f);
            canvas.drawRoundRect(shell, 2, 2, ink);
            ink.setStyle(Paint.Style.FILL);
            canvas.drawRoundRect(3.5f, .5f, 7, 2, .5f, .5f, ink);
            canvas.drawRoundRect(13, .5f, 16.5f, 2, .5f, .5f, ink);
            ink.setAlpha(204);
            if (fill > 0) canvas.drawRoundRect(3, 4, 3 + 13 * fill, 10, 1, 1, ink);
            canvas.restoreToCount(save);
        }
    }

    static final class Band extends View {
        private final NativePanels ui;
        private final boolean electric, popup, showsCapacity;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final RectF arc = new RectF();
        private final Path clip = new Path();
        private final Matrix gradient = new Matrix();
        private final Typeface bold = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        private final float titleSize, detailSize, percentSize, unitSize, amountSize;
        private final String name;
        private String percent = "", capacity = "", average = "", distance = "", unit = "";
        private Shader tint;
        private int text, focusColor, outline;
        private float fill, target = -1;
        private boolean gauge;
        private ValueAnimator animator;

        Band(NativePanels ui, boolean electric) {
            this(ui, electric, true, true);
        }

        Band(NativePanels ui, boolean electric, boolean popup, boolean showsCapacity) {
            super(ui.context);
            this.ui = ui;
            this.electric = electric;
            this.popup = popup;
            this.showsCapacity = showsCapacity;
            name = electric ? "BATERIA" : "COMBUSTÍVEL";
            titleSize = sp(popup || showsCapacity ? 16 : 14);
            detailSize = sp(popup || showsCapacity ? 13 : 11);
            percentSize = sp(popup || showsCapacity ? 32 : 26);
            unitSize = sp(popup || showsCapacity ? 14 : 11);
            amountSize = sp(popup || showsCapacity ? 36 : 29);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        }

        private float sp(int size) { return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, getResources().getDisplayMetrics()); }

        void update(NativePanelRange.Snapshot s) {
            double level = electric ? s.soc : s.level;
            double range = electric ? s.ev : s.fuel;
            float next = Double.isFinite(level) ? (float) level / 100 : 0;
            String nextPercent = NativePanelData.limit(level, 0, "%"), nextCapacity = showsCapacity ? s.resource(electric) : "";
            String nextAverage = popup || showsCapacity && s.history ? "MÉDIA: " + s.efficiency(ui, electric) : "";
            String nextDistance = s.distance(range);
            String nextUnit = Double.isFinite(range) ? s.unit : "";
            int nextText = ui.ink(), nextOutline = ui.outline();
            int nextFocus = electric ? popup ? ui.accent() : NativePanelRangeWidget.electricInk(ui)
                    : ui.night() ? 0xfff2994a : 0xffa34515;
            boolean nextGauge = !popup && s.gauge;
            boolean changed = !nextPercent.equals(percent) || !nextCapacity.equals(capacity) || !nextAverage.equals(average)
                    || !nextDistance.equals(distance) || !nextUnit.equals(unit);
            if (!changed && target == next && text == nextText && outline == nextOutline
                    && focusColor == nextFocus && gauge == nextGauge) return;
            percent = nextPercent;
            capacity = nextCapacity;
            average = nextAverage;
            distance = nextDistance;
            unit = nextUnit;
            text = nextText;
            outline = nextOutline;
            focusColor = nextFocus;
            gauge = nextGauge;
            String description = NativePanelGlance.joined(name, percent, capacity, average, s.distanceWithUnit(range, ""), gauge ? "Medidor" : "");
            if (!description.contentEquals(getContentDescription() == null ? "" : getContentDescription())) setContentDescription(description);
            if (target != next) setFill(next);
            invalidate();
        }

        private void setFill(float next) {
            if (animator != null) animator.cancel();
            boolean animate = target >= 0 && isAttachedToWindow() && isShown() && hasWindowFocus()
                    && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled());
            target = next;
            if (!animate) {
                fill = next;
                return;
            }
            animator = ValueAnimator.ofFloat(fill, target);
            animator.setDuration(350);
            animator.addUpdateListener(frame -> {
                fill = (float) frame.getAnimatedValue();
                invalidate();
            });
            animator.start();
        }

        @Override protected void onDetachedFromWindow() {
            if (animator != null) {
                animator.cancel();
                animator = null;
            }
            fill = Math.max(0, target);
            super.onDetachedFromWindow();
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            float halfStroke = ui.dp(1) / 2f;
            rect.set(halfStroke, halfStroke, w - halfStroke, h - halfStroke);
            clip.rewind();
            clip.addRoundRect(rect, ui.dp(14), ui.dp(14), Path.Direction.CW);
            tint = new LinearGradient(0, 0, Math.max(1, w), 0, electric ? 0xff016b77 : 0xffb85210,
                    electric ? 0xff00b4d8 : 0xfff2994a, Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(Canvas canvas) {
            if (rect.isEmpty()) return;
            float endOfFill = rect.left + (gauge ? 0 : rect.width() * fill);
            float right = rect.right - ui.dp(18);
            float baseline = rect.centerY() + ui.dp(11);
            paint.setTypeface(bold);
            paint.setTextSize(unitSize);
            float unitWidth = paint.measureText(unit);
            paint.setTextSize(amountSize);
            float readoutLeft = right - unitWidth - ui.dp(3) - paint.measureText(distance);
            boolean overlaps = endOfFill > readoutLeft - ui.dp(3) && endOfFill < right + ui.dp(3);
            float readoutTop = baseline + paint.ascent() - ui.dp(2);
            float readoutBottom = baseline + paint.descent() + ui.dp(2);
            int clipped = canvas.save();
            canvas.clipPath(clip);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(ui.night() ? 0x0cffffff : 0x070d2536);
            canvas.drawRect(rect, paint);
            if (gauge) drawArc(canvas);
            else if (fill > 0) {
                paint.setColor(0xffffffff);
                gradient.setScale(fill, 1);
                gradient.postTranslate(rect.left, 0);
                tint.setLocalMatrix(gradient);
                paint.setShader(tint);
                canvas.drawRect(rect.left, rect.top, endOfFill, rect.bottom, paint);
                paint.setShader(null);
                if (fill < 1) {
                    paint.setColor(0xe6ffffff);
                    float mark = endOfFill - ui.dp(2);
                    if (overlaps) {
                        canvas.drawRect(mark, rect.top, endOfFill, readoutTop, paint);
                        canvas.drawRect(mark, readoutBottom, endOfFill, rect.bottom, paint);
                    } else canvas.drawRect(mark, rect.top, endOfFill, rect.bottom, paint);
                }
            }
            int textClip = canvas.save();
            canvas.clipRect(endOfFill, rect.top, rect.right, rect.bottom);
            labels(canvas, false);
            canvas.restoreToCount(textClip);
            if (!gauge && fill > 0) {
                int fillLabels = canvas.save();
                canvas.clipRect(rect.left, rect.top, endOfFill, rect.bottom);
                labels(canvas, true);
                canvas.restoreToCount(fillLabels);
            }
            drawDistance(canvas, right, baseline, unitWidth, readoutLeft, readoutTop, readoutBottom, endOfFill, overlaps);
            canvas.restoreToCount(clipped);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(ui.dp(1));
            paint.setColor(outline);
            canvas.drawRoundRect(rect, ui.dp(14), ui.dp(14), paint);
        }

        private void drawArc(Canvas canvas) {
            float x = rect.left + rect.width() * .55f;
            float y = rect.centerY() + ui.dp(10);
            float radius = ui.dp(32);
            arc.set(x - radius, y - radius, x + radius, y + radius);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(ui.dp(3));
            paint.setColor(outline);
            canvas.drawArc(arc, 180, 180, false, paint);
            if (fill > 0) {
                paint.setColor(focusColor);
                canvas.drawArc(arc, 180, 180 * fill, false, paint);
            }
            paint.setStyle(Paint.Style.FILL);
        }

        private void labels(Canvas canvas, boolean onFill) {
            int ink = onFill ? 0xffffffff : text;
            int highlighted = onFill ? 0xffffffff : focusColor;
            float middle = rect.centerY(), left = rect.left + ui.dp(18);
            float center = rect.left + rect.width() * .55f;
            paint.setTypeface(bold);
            if (onFill) paint.setShadowLayer(ui.dp(3), 0, ui.dp(1), 0x82000000);
            paint.setTextAlign(Paint.Align.LEFT);
            paint.setColor(highlighted);
            paint.setTextSize(titleSize);
            canvas.drawText(name, left, middle + ui.dp(average.isEmpty() ? 5 : -4), paint);
            paint.setColor(ink);
            paint.setTextSize(detailSize);
            int end = paint.breakText(average, true, Math.max(0, rect.width() * .38f - ui.dp(18)), null);
            canvas.drawText(average, 0, end, left, middle + ui.dp(14), paint);

            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(percentSize);
            paint.setColor(highlighted);
            if (gauge) paint.setTextSize(percentSize * .72f);
            canvas.drawText(percent, center, middle + ui.dp(!popup && capacity.isEmpty() ? 10 : 2), paint);
            paint.setColor(ink);
            paint.setTextSize(detailSize);
            canvas.drawText(capacity, center, middle + ui.dp(20), paint);
            if (onFill) paint.clearShadowLayer();
        }

        private void drawDistance(Canvas canvas, float right, float baseline, float unitWidth, float left,
                                  float top, float bottom, float endOfFill, boolean overlaps) {
            if (overlaps && !ui.night()) {
                paint.setColor(0xeef6f9fc);
                canvas.drawRoundRect(left - ui.dp(5), top, right + ui.dp(5), bottom, ui.dp(8), ui.dp(8), paint);
            }
            boolean onFill = left < endOfFill && (ui.night() || !overlaps);
            paint.setColor(onFill ? 0xffffffff : text);
            if (onFill) paint.setShadowLayer(ui.dp(3), 0, ui.dp(1), 0x82000000);
            paint.setTextAlign(Paint.Align.RIGHT);
            paint.setTextSize(unitSize);
            canvas.drawText(unit, right, baseline, paint);
            paint.setTextSize(amountSize);
            canvas.drawText(distance, right - unitWidth - ui.dp(3), baseline, paint);
            if (onFill) paint.clearShadowLayer();
        }
    }
}
