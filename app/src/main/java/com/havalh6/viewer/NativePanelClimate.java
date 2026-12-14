package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.SystemClock;
import android.os.Build;
import android.os.Bundle;
import android.animation.ValueAnimator;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextUtils;
import android.text.style.MetricAffectingSpan;
import android.text.style.RelativeSizeSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.havalh6.viewer.NativePanelClimatePending.Phase;

import java.util.Locale;

final class NativePanelClimate {
    private static final String HVAC = "car.hvac.";
    private static final String COMFORT = "car.comfort_setting.";
    static final String POWER = HVAC + "power_mode";
    static final String DRIVER = HVAC + "driver_temperature";
    static final String FAN = HVAC + "fan_speed";
    static final String AUTO = HVAC + "auto_enable";
    static final String ANION = HVAC + "anion_enable";
    static final String INSIDE = "car.basic.inside_temp";
    static final String OUTSIDE = "car.basic.outside_temp";
    static final String PASS = HVAC + "pass_temperature";
    static final String SYNC = HVAC + "sync_enable";
    private static final String AC = HVAC + "ac_enable";
    private static final String CYCLE = HVAC + "cycle_mode";
    private static final String BLOWER = HVAC + "blower_mode";

    private NativePanelClimate() {}

    static void build(NativePanels.Panel p) {
        Climate climate = new Climate(p.ui);
        NativePanelClimateHalo.bind(p, climate);
        p.watch(HVAC, COMFORT, "app.impulse.", INSIDE, OUTSIDE, "app.viewer.weather");
        p.timed = true;
        if (p.popup) {
            popup(p, climate);
            return;
        }
        buildWidget(p, climate);
    }

    private static void buildWidget(NativePanels.Panel p, Climate climate) {
        NativePanels ui = p.ui;
        p.setPadding(ui.dp(13), ui.dp(11), ui.dp(13), ui.dp(11));
        LinearLayout heading = p.row();
        heading.setTag("climate:widget-header");
        heading.setGravity(Gravity.CENTER_VERTICAL);
        heading.getLayoutParams().height = ui.dp(20);
        TextView title = p.text("CLIMA", 11, false);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setLetterSpacing(.14f);
        title.setSingleLine(true);
        heading.addView(title, new LinearLayout.LayoutParams(-2, -2));
        TextView sensors = p.text("", 10, true);
        sensors.setSingleLine(true);
        sensors.setEllipsize(TextUtils.TruncateAt.END);
        sensors.setGravity(Gravity.END);
        sensors.setPaddingRelative(ui.dp(9), 0, 0, 0);
        heading.addView(sensors, new LinearLayout.LayoutParams(0, -2, 1));
        p.bind(() -> {
            boolean demo = ui.demo();
            ui.text(title, demo ? "CLIMA · DEMO" : "CLIMA");
            String description = demo ? "Clima · " + NativePanels.DEMO
                    : climate.enabled() ? null : "Clima · Sem sinal do carro";
            if (!TextUtils.equals(title.getContentDescription(), description)) title.setContentDescription(description);
            ui.text(sensors, "INTERNA " + sensor(ui, INSIDE, "26") + " · FORA " + sensor(ui, OUTSIDE, "27"));
        });
        p.space(6);
        boolean showCabin = NativePanelClimateData.widgetHasCabin(p.columns, p.rows);
        if (showCabin) {
            LinearLayout airflow = p.row();
            airflow.setTag("climate:airflow");
            airflow.setGravity(Gravity.CENTER);
            choices(p, airflow, climate, BLOWER, "0", 0, "Rosto", "Rosto e pés", "Pés", "Pés e para-brisa");
            p.space(6);
        }
        p.body.addView(new WidgetRow(p, climate, showCabin), new LinearLayout.LayoutParams(-1, 0, 1));
        p.space(6);
        if (!p.compact) {
            fan(p, climate);
            p.space(6);
        }
        toolbar(p, climate);
        p.openOnTap("climate");
    }

    private static final class WidgetRow extends LinearLayout {
        private final NativePanels ui;
        private final Wheel driver, passenger;
        private final View leftSeat, rightSeat;
        private final boolean showCabin;

        WidgetRow(NativePanels.Panel p, Climate climate, boolean showCabin) {
            super(p.getContext());
            ui = p.ui;
            this.showCabin = showCabin;
            setTag("climate:widget-zones");
            setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            setGravity(Gravity.CENTER);
            driver = widgetWheel(p, climate, DRIVER, "MOTORISTA");
            if (p.compact) {
                addView(driver, new LinearLayout.LayoutParams(ui.dp(132), ui.dp(104)));
                passenger = null;
                leftSeat = rightSeat = null;
                return;
            }
            leftSeat = widgetSeat(p, climate, true);
            addView(leftSeat, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(52)));
            addView(new View(ui.context), new LinearLayout.LayoutParams(0, 1, 1));
            addView(driver, new LinearLayout.LayoutParams(ui.dp(132), ui.dp(104)));
            if (showCabin) {
                Cabin cabin = new Cabin(climate);
                cabin.setTag("climate:cabin");
                addView(cabin, new LinearLayout.LayoutParams(0, -1, 4));
                p.bind(cabin::update);
            } else addView(new View(ui.context), new LinearLayout.LayoutParams(0, 1, 1));
            passenger = widgetWheel(p, climate, PASS, "PASSAGEIRO");
            addView(passenger, new LinearLayout.LayoutParams(ui.dp(132), ui.dp(104)));
            addView(new View(ui.context), new LinearLayout.LayoutParams(0, 1, 1));
            rightSeat = widgetSeat(p, climate, false);
            addView(rightSeat, new LinearLayout.LayoutParams(ui.dp(44), ui.dp(52)));
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            int height = Math.min(ui.dp(104), MeasureSpec.getSize(heightSpec));
            int wheelWidth;
            if (passenger == null) wheelWidth = Math.min(ui.dp(132), width);
            else {
                int seats = (leftSeat.getVisibility() == GONE ? 0 : ui.dp(44))
                        + (rightSeat.getVisibility() == GONE ? 0 : ui.dp(44));
                int cabin = showCabin ? Math.min(ui.dp(105), width / 4) : 0;
                wheelWidth = NativePanelClimateData.widgetWheelWidth(width - ui.dp(12), ui.dp(132), seats, cabin);
                passenger.getLayoutParams().width = wheelWidth;
                passenger.getLayoutParams().height = height;
            }
            driver.getLayoutParams().width = wheelWidth;
            driver.getLayoutParams().height = height;
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    private static Wheel widgetWheel(NativePanels.Panel p, Climate climate, String key, String name) {
        Wheel wheel = new Wheel(p, climate, key, name);
        bindTemperature(p, climate, key, wheel);
        pulse(p, wheel, climate, key);
        return wheel;
    }

    private static View widgetSeat(NativePanels.Panel p, Climate climate, boolean driver) {
        String name = driver ? "Motorista" : "Passageiro";
        String key = driver ? NativePanelClimatePending.DRIVER_SEAT : NativePanelClimatePending.PASSENGER_SEAT;
        String example = driver ? "1" : "0";
        NativePanelClimateIcon icon = new NativePanelClimateIcon(p.ui, NativePanelClimateGlyph.Kind.SEAT, 25, false,
                name, () -> climate.cycleSeat(key, example));
        icon.suppressAutomaticPopupOnTouch();
        p.bind(() -> {
            int max = climate.maxSeat();
            int value = climate.seat(key, example, max);
            if (icon.getVisibility() != (max > 0 ? View.VISIBLE : View.GONE)) icon.setVisibility(max > 0 ? View.VISIBLE : View.GONE);
            icon.setLevel(value, max);
            icon.update(value > 0, max > 0 && climate.running());
            String description = "Ventilação do banco · " + name + " · Nível " + value;
            if (!TextUtils.equals(icon.getContentDescription(), description)) icon.setContentDescription(description);
        });
        pulse(p, icon, climate, key);
        return icon;
    }

    private static void popup(NativePanels.Panel p, Climate climate) {
        NativePanels ui = p.ui;
        TextView summary = p.text("", 13, true);
        summary.setTag("climate:summary");
        summary.setSingleLine(true);
        summary.setEllipsize(TextUtils.TruncateAt.END);
        summary.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        summary.setLetterSpacing(.08f);
        summary.setPaddingRelative(ui.dp(12), 0, 0, 0);
        p.header.addView(summary, new LinearLayout.LayoutParams(0, -1, 1));
        p.bind(() -> {
            String mode = !climate.enabled() ? "SEM SINAL DO CARRO"
                    : !climate.running() ? "DESLIGADO" : climate.selected(AUTO, "1") ? "AUTOMÁTICO" : "MANUAL";
            String summaryText = "DENTRO " + sensor(ui, INSIDE, "26") + " · FORA " + sensor(ui, OUTSIDE, "27") + " · " + mode;
            if (ui.awaiting(POWER) || ui.awaiting(DRIVER) || ui.awaiting(PASS) || ui.awaiting(FAN)) {
                summaryText += " · PENDENTE";
            }
            if (ui.demo()) {
                ui.text(summary, summaryText + " · DEMO");
                String accessible = summaryText + " · " + NativePanels.DEMO;
                if (!TextUtils.equals(summary.getContentDescription(), accessible)) summary.setContentDescription(accessible);
            } else {
                ui.text(summary, summaryText);
                if (summary.getContentDescription() != null) summary.setContentDescription(null);
            }
        });

        LinearLayout airflow = p.row();
        airflow.setTag("climate:airflow");
        airflow.setGravity(Gravity.CENTER);
        choices(p, airflow, climate, BLOWER, "0", 0, "Rosto", "Rosto e pés", "Pés", "Pés e para-brisa");
        p.space(8);

        Cabin cabin = new Cabin(climate);
        cabin.setTag("climate:cabin");
        LinearLayout zones = new LinearLayout(ui.context) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                cabin.getLayoutParams().width = NativePanelClimateData.popupCabinWidth(
                        MeasureSpec.getSize(widthSpec), ui.dp(232));
                super.onMeasure(widthSpec, heightSpec);
            }
        };
        zones.setTag("climate:zones");
        zones.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        zones.addView(new PopupZone(p, climate, true), new LinearLayout.LayoutParams(0, -1, 1));
        zones.addView(cabin, new LinearLayout.LayoutParams(ui.dp(232), -1));
        zones.addView(new PopupZone(p, climate, false), new LinearLayout.LayoutParams(0, -1, 1));
        p.body.addView(zones, new LinearLayout.LayoutParams(-1, ui.dp(212)));
        p.bind(cabin::update);
        p.space(8);
        fan(p, climate);
        p.space(8);
        toolbar(p, climate);
        NativePanelClimateSidebar.mount(p, climate);
    }

    private static void toolbar(NativePanels.Panel p, Climate climate) {
        LinearLayout controls = p.row();
        controls.setTag("climate:controls");
        if (p.popup) controls.setPaddingRelative(p.ui.dp(6), 0, p.ui.dp(6), 0);
        toggle(p, controls, climate, POWER, "Ligar", p.compact ? "Desl." : "Desligar", "1", false);
        toggle(p, controls, climate, AC, "A/C", "A/C", "1", false);
        toggle(p, controls, climate, AUTO, "AUTO", "AUTO", "1", true);
        toggle(p, controls, climate, SYNC, "SYNC", "SYNC", "1", true);
        toggle(p, controls, climate, CYCLE, p.compact ? "Recirc." : "Recircular",
                p.compact ? "Recirc." : "Recircular", "1", true);
        toggle(p, controls, climate, HVAC + "front_defrost_enable", "Para-brisa", "Para-brisa", "0", true);
        toggle(p, controls, climate, HVAC + "rear_defrost_enable", "Vidro traseiro", "Vidro traseiro", "0", true);
    }

    private static TemperatureGesture bindTemperature(NativePanels.Panel p, Climate climate, String key, Wheel wheel) {
        TemperatureGesture gesture = new TemperatureGesture(climate, key, wheel, p.popup);
        if (PASS.equals(key)) climate.passenger = gesture;
        wheel.setOnTouchListener(gesture);
        wheel.addOnAttachStateChangeListener(gesture);
        if (p.popup) wheel.setOnClickListener(v -> {});
        p.bind(gesture::refresh);
        return gesture;
    }

    private static final class PopupZone extends FrameLayout {
        private final NativePanels ui;
        private final FrameLayout wheelFrame;

        PopupZone(NativePanels.Panel p, Climate climate, boolean driver) {
            super(p.getContext());
            ui = p.ui;
            String name = driver ? "MOTORISTA" : "PASSAGEIRO";
            String key = driver ? DRIVER : PASS;
            String seatName = driver ? "Motorista" : "Passageiro";
            String seatKey = driver ? NativePanelClimatePending.DRIVER_SEAT : NativePanelClimatePending.PASSENGER_SEAT;
            String seatExample = driver ? "1" : "0";
            NativePanelClimateIcon seat = new NativePanelClimateIcon(ui, NativePanelClimateGlyph.Kind.SEAT,
                    28, false, seatName, () -> climate.cycleSeat(seatKey, seatExample));
            LayoutParams seatParams = new LayoutParams(ui.dp(62), ui.dp(66), (driver ? Gravity.LEFT : Gravity.RIGHT) | Gravity.BOTTOM);
            seatParams.bottomMargin = ui.dp(8);
            addView(seat, seatParams);
            p.bind(() -> {
                int max = climate.maxSeat();
                int value = climate.seat(seatKey, seatExample, max);
                seat.update(value > 0, max > 0 && climate.running());
                seat.setLevel(value, max);
                if (seat.getVisibility() != (max > 0 ? VISIBLE : INVISIBLE)) seat.setVisibility(max > 0 ? VISIBLE : INVISIBLE);
                String label = "Ventilação do banco · " + seatName + " · " + (max <= 0 ? "Indisponível" : "Nível " + value);
                if (!TextUtils.equals(seat.getContentDescription(), label)) seat.setContentDescription(label);
            });
            pulse(p, seat, climate, seatKey);

            wheelFrame = new FrameLayout(ui.context);
            LayoutParams wheelParams = new LayoutParams(ui.dp(176), ui.dp(176), (driver ? Gravity.RIGHT : Gravity.LEFT) | Gravity.BOTTOM);
            wheelParams.bottomMargin = ui.dp(8);
            addView(wheelFrame, wheelParams);
            Wheel wheel = new Wheel(p, climate, key, name);
            wheelFrame.addView(wheel, new LayoutParams(-1, -1));
            TemperatureGesture gesture = bindTemperature(p, climate, key, wheel);

            TextView label = p.text(name, 11, true);
            label.setGravity(Gravity.CENTER);
            label.setLetterSpacing(.12f);
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams caption = new LayoutParams(-1, -2, Gravity.TOP);
            caption.topMargin = ui.dp(4);
            wheelFrame.addView(label, caption);
            wheel.up = addStep(p, climate, gesture, key, name, driver, true);
            wheel.down = addStep(p, climate, gesture, key, name, driver, false);
            pulse(p, wheelFrame, climate, key);
        }

        private NativePanelClimateIcon addStep(NativePanels.Panel p, Climate climate, TemperatureGesture gesture,
                                               String key, String name, boolean driver, boolean up) {
            NativePanelClimateIcon step = new NativePanelClimateIcon(ui,
                    up ? NativePanelClimateGlyph.Kind.UP : NativePanelClimateGlyph.Kind.DOWN, 22, false,
                    name + (up ? " aumentar temperatura" : " diminuir temperatura"),
                    () -> climate.adjust(key, up ? .5 : -.5));
            LayoutParams stepParams = new LayoutParams(ui.dp(36), ui.dp(40),
                    (driver ? Gravity.RIGHT : Gravity.LEFT) | (up ? Gravity.TOP : Gravity.BOTTOM));
            if (driver) stepParams.rightMargin = ui.dp(4);
            else stepParams.leftMargin = ui.dp(4);
            if (up) stepParams.topMargin = ui.dp(14);
            else stepParams.bottomMargin = ui.dp(14);
            wheelFrame.addView(step, stepParams);
            step.setOnTouchListener(gesture);
            p.bind(() -> step.update(false, climate.enabled()));
            return step;
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            wheelFrame.getLayoutParams().width = NativePanelClimateData.popupWheelWidth(
                    MeasureSpec.getSize(widthSpec), ui.dp(176), ui.dp(62));
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    private static void fan(NativePanels.Panel p, Climate climate) {
        LinearLayout row = p.row();
        row.setTag("climate:fan");
        row.setGravity(Gravity.CENTER_VERTICAL);
        NativePanelClimateFan fan = new NativePanelClimateFan(climate, p.popup);
        View minus = fanButton(p, climate, false);
        View plus = fanButton(p, climate, true);
        minus.setOnTouchListener(fan::touchStrip);
        plus.setOnTouchListener(fan::touchStrip);
        // The whole fan strip owns widget touches, including the margins between controls.
        if (!p.popup) row.setOnTouchListener(fan::touchStrip);
        int buttonWidth = p.ui.dp(p.popup ? 44 : 32);
        int height = p.ui.dp(p.popup ? 40 : 32);
        int gap = p.ui.dp(p.popup ? 14 : 8);
        row.addView(minus, new LinearLayout.LayoutParams(buttonWidth, height));
        LinearLayout.LayoutParams fanSpace = new LinearLayout.LayoutParams(0, height, 1);
        fanSpace.setMargins(gap, 0, gap, 0);
        row.addView(fan, fanSpace);
        row.addView(plus, new LinearLayout.LayoutParams(buttonWidth, height));
        p.bind(fan::refresh);
        pulse(p, row, climate, FAN);
    }

    private static View fanButton(NativePanels.Panel p, Climate climate, boolean increase) {
        NativePanelClimateGlyph.Kind kind = increase ? NativePanelClimateGlyph.Kind.FAN_HIGH : NativePanelClimateGlyph.Kind.FAN_LOW;
        int size = increase ? 30 : 19;
        String description = increase ? "Aumentar ventilação" : "Diminuir ventilação";
        Runnable action = () -> climate.fan(climate.fanSetting() + (increase ? 1 : -1), true);
        NativePanelClimateIcon icon = new NativePanelClimateIcon(p.ui, kind, size, false, description, action);
        if (!p.popup) icon.suppressAutomaticPopupOnTouch();
        p.bind(() -> icon.update(false, climate.enabled()));
        return icon;
    }

    static void toggle(NativePanels.Panel p, LinearLayout row, Climate climate, String key,
                               String offLabel, String onLabel, String example, boolean requiresRunning) {
        NativePanelClimateGlyph.Kind kind = NativePanelClimateGlyph.toggle(key);
        if (kind != null) {
            class Toggle implements Runnable {
                final NativePanelStatus.TargetPress press = new NativePanelStatus.TargetPress();
                NativePanelClimateIcon icon;

                int target() {
                    // A/C while powered off starts the system even when A/C was already selected.
                    if (AC.equals(key) && !climate.power()) return 2;
                    return climate.selected(key, example) ? 0 : 1;
                }

                @Override public void run() {
                    if (!press.accepts(p.ui, target())) return;
                    climate.toggle(key, example, requiresRunning);
                    // A second deliberate tap may reverse the pending request before the next paint.
                    refresh();
                }

                void refresh() {
                    NativePanelClimateData.Indicator state = NativePanelClimateData.indicator(
                            climate.enabled(), requiresRunning, climate.running(), climate.selected(key, example));
                    boolean enabled = state != NativePanelClimateData.Indicator.DISABLED;
                    icon.update(state == NativePanelClimateData.Indicator.ON, enabled);
                    press.bind(p.ui, enabled ? target() : -1);
                    // A missing temperature dims the lamp without changing the power command.
                    String description = toggleDescription(key, offLabel, POWER.equals(key) && climate.power());
                    if (!TextUtils.equals(icon.getContentDescription(), description)) icon.setContentDescription(description);
                }
            }
            Toggle action = new Toggle();
            int glyphSize = p.popup ? (key.equals(CYCLE) ? 30 : 26) : p.compact ? 21 : 26;
            NativePanelClimateIcon icon = new NativePanelClimateIcon(p.ui, kind, glyphSize,
                    true, offLabel, action);
            action.icon = icon;
            icon.setOnTouchListener(action.press);
            if (!p.popup) icon.suppressAutomaticPopupOnTouch();
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, p.ui.dp(p.popup ? 56 : 44), 1);
            if (row.getChildCount() > 0) size.setMarginStart(p.ui.dp(p.popup ? 6 : 2));
            row.addView(icon, size);
            p.bind(action::refresh);
            pulse(p, icon, climate, key);
            return;
        }
        TextView button = p.button(offLabel, () -> climate.toggle(key, example, requiresRunning));
        p.cell(row, button);
        p.bind(() -> {
            boolean selected = climate.selected(key, example);
            boolean enabled = requiresRunning ? climate.running() : climate.enabled();
            p.ui.text(button, selected ? onLabel : offLabel);
            p.ui.styleButton(button, selected, enabled);
        });
        pulse(p, button, climate, key);
    }

    private static String toggleDescription(String key, String offLabel, boolean selected) {
        return POWER.equals(key) ? (selected ? "Desligar climatização" : "Ligar climatização")
                : CYCLE.equals(key) ? "Recircular o ar" : offLabel;
    }

    static void choices(NativePanels.Panel p, LinearLayout row, Climate climate, String key, String example,
                        int first, String... labels) {
        for (int i = 0; i < labels.length; i++) {
            String value = Integer.toString(i + first);
            boolean air = key.equals(BLOWER);
            Runnable action = () -> {
                if (air ? !climate.running() : !climate.enabled()) return;
                climate.ui.write(key, value);
                if (climate.ui.demo() && air) climate.ui.preview(AUTO, "0");
            };
            if (air) {
                NativePanelClimateIcon icon = new NativePanelClimateIcon(p.ui, NativePanelClimateGlyph.blower(i),
                        27, true, labels[i], action);
                if (!p.popup) icon.suppressAutomaticPopupOnTouch();
                int box = p.ui.dp(p.popup ? 52 : 40);
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(box, box);
                if (i != 0) size.setMarginStart(p.ui.dp(p.popup ? 22 : 14));
                row.addView(icon, size);
                p.bind(() -> {
                    boolean running = climate.running();
                    icon.update(running && value.equals(p.ui.value(key, example).trim()), running);
                });
                continue;
            }
            TextView b = p.button(labels[i], action);
            p.cell(row, b);
            p.bind(() -> {
                boolean selected = value.equals(p.ui.value(key, example).trim());
                p.ui.styleButton(b, selected, climate.enabled());
            });
        }
        pulse(p, row, climate, key);
    }

    static void pulse(NativePanels.Panel p, View view, Climate climate, String key) {
        NativePanelClimatePulse pulse = new NativePanelClimatePulse(view, p.ui);
        p.bind(() -> pulse.show(climate.pending(key)));
    }

    static String sensor(NativePanels ui, String key, String example) {
        double value = NativePanelData.number(ui.value(key, example));
        return value <= -40 || value >= 85 ? "—" : NativePanelData.limit(value, 0, "°");
    }

    static final class Climate {
        final NativePanels ui;
        private String rangeRaw = "";
        private double low = 16, high = 32;
        private final NativePanelClimateData.TemperaturePreview scrub = new NativePanelClimateData.TemperaturePreview();
        private TemperatureGesture passenger;
        Climate(NativePanels ui) { this.ui = ui; }
        boolean enabled() { return ui.demo() || ui.latchedLive(POWER); }
        boolean power() { return selected(POWER, "1"); }
        boolean running() { return enabled() && power() && NativePanelClimateData.temperatureAvailable(temp(DRIVER)); }
        boolean ionsOn() {
            return NativePanelClimateData.ionsOn(enabled(), power(), temp(DRIVER), selected(ANION, "1"));
        }
        Phase pending(String key) {
            if (key.equals(PASS) && passengerFollowsDriver()) key = DRIVER;
            return ui.climatePending(key);
        }
        private boolean passengerFollowsDriver() {
            boolean sync = selected(SYNC, "1");
            boolean passengerPending = ui.climatePending(PASS) != Phase.NONE;
            boolean sharedPending = ui.climatePending(DRIVER) != Phase.NONE || ui.climatePending(SYNC) != Phase.NONE;
            return NativePanelClimateData.passengerFollowsDriver(sync, passengerPending,
                    ui.demo() || sharedPending || scrub.active(), ui.climateOrder(PASS), ui.climateOrder(DRIVER), ui.climateOrder(SYNC));
        }
        String source() {
            if (ui.demo()) return NativePanels.DEMO;
            if (ui.awaiting(DRIVER) || ui.awaiting(PASS) || ui.awaiting(FAN) || ui.awaiting(POWER)) return "PENDENTE · AGUARDANDO O VEÍCULO";
            return ui.latchedLive(POWER) ? "VEÍCULO · AO VIVO" : "SEM SINAL DO AR CONDICIONADO";
        }
        boolean selected(String key, String example) {
            String v = ui.value(key, example).trim();
            return key.equals(CYCLE) ? "0".equals(v) : NativePanelData.on(v);
        }
        double temp(String key) {
            if (key.equals(PASS) && passengerFollowsDriver()) {
                // SYNC can arrive before the first driver report. Keep the passenger reading until then.
                double shared = scrub.driverOr(NativePanelData.number(ui.value(DRIVER, "22")));
                if (NativePanelData.finite(shared)) return shared;
            }
            return NativePanelData.number(ui.value(key, "22"));
        }
        void previewTemperature(String key, double value) {
            if (DRIVER.equals(key) && scrub.hold(value) && passenger != null) passenger.refresh();
        }
        void endTemperaturePreview(String key) {
            if (DRIVER.equals(key) && scrub.clear() && passenger != null) passenger.refresh();
        }
        double bound(int index) {
            String raw = ui.read(HVAC + "front_temperature_range");
            if (!rangeRaw.equals(raw)) {
                rangeRaw = raw;
                double[] range = NativePanelData.vector(raw);
                boolean valid = range.length == 2 && range[0] >= 0 && range[1] <= 55 && range[0] < range[1];
                low = valid ? range[0] : 16;
                high = valid ? range[1] : 32;
            }
            return index == 0 ? low : high;
        }
        double clamp(double value) { return NativePanelData.clamp(Math.round(value * 2) / 2d, bound(0), bound(1)); }
        String temperature(String key) { return temperature(temp(key)); }
        String temperature(double value) {
            if (!NativePanelClimateData.temperatureAvailable(value)) return NativePanelData.DASH;
            return NativePanelData.limit(value, value % 1 == 0 ? 0 : 1, "°");
        }
        double baseTemp(String key) {
            double value = temp(key);
            return !NativePanelData.finite(value) || value < bound(0) ? bound(0) : value;
        }
        void adjust(String key, double delta) { temp(key, baseTemp(key) + delta, true); }
        void temp(String key, double value, boolean delayed) {
            temp(key, value, delayed, true);
        }
        void temp(String key, double value, boolean delayed, boolean wake) {
            if (!enabled()) return;
            if (wake) ensurePower(true);
            String formatted = String.format(Locale.ROOT, "%.1f", clamp(value));
            if (delayed) ui.stageWrite(key, formatted);
            else ui.write(key, formatted);
            if (ui.demo() && selected(SYNC, "1")) {
                if (PASS.equals(key)) ui.preview(SYNC, "0");
                else if (DRIVER.equals(key)) ui.preview(PASS, ui.value(DRIVER, "22"));
            }
        }
        // An off display shows zero, but +/- steps from the last reported fan setting.
        private int fanSetting() { return (int) NativePanelData.number(ui.value(FAN, "3")); }
        int fan() { return power() ? fanSetting() : 0; }
        int maxFan() {
            int max = (int) NativePanelData.number(ui.read(HVAC + "fan_speed_range"));
            return max > 0 && max <= 16 ? max : 7;
        }
        int maxSeat() {
            return NativePanelClimatePending.seatLimit(ui.read(NativePanelClimatePending.SEAT_LIMIT), ui.demo());
        }
        int seat(String key, String example, int maximum) {
            return Math.max(0, Math.min(maximum, (int) NativePanelData.number(ui.value(key, example))));
        }
        void cycleSeat(String key, String example) {
            // A delayed power report can outlive the driver setpoint. Recheck at tap time.
            if (!running()) return;
            int maximum = maxSeat();
            if (maximum > 0) ui.write(key, Integer.toString((seat(key, example, maximum) + 1) % (maximum + 1)));
        }
        void toggle(String key, String example, boolean requiresRunning) {
            if (requiresRunning ? !running() : !enabled()) return;
            boolean selected = selected(key, example);
            if (POWER.equals(key)) {
                if (selected) turnOff();
                else ensurePower(true);
            } else if (AC.equals(key) && !power()) {
                ensurePower(true);
                if (!selected) ui.write(AC, "1");
            } else {
                boolean turnOn = !selected;
                boolean command = CYCLE.equals(key) ? !turnOn : turnOn;
                ui.write(key, command ? "1" : "0");
            }
        }
        void ensurePower(boolean fanIfEmpty) {
            if (power()) return;
            ui.write(POWER, "1");
            if (fanIfEmpty && fan() <= 0) ui.write(FAN, "1");
        }
        void turnOff() {
            ui.discardStage(FAN);
            ui.discardStage(DRIVER);
            ui.discardStage(PASS);
            ui.write(POWER, "0");
        }
        void fan(int target, boolean delayed) { fan(target, delayed, true); }
        void fan(int target, boolean delayed, boolean wake) {
            if (!enabled()) return;
            int level = Math.min(maxFan(), target);
            if (level <= 0) {
                turnOff();
                return;
            }
            if (wake) ensurePower(false);
            if (delayed) ui.stageWrite(FAN, Integer.toString(level));
            else ui.write(FAN, Integer.toString(level));
            if (ui.demo()) ui.preview(AUTO, "0");
        }
    }

    private static final class Wheel extends FrameLayout {
        private final Climate climate;
        private final TextView warmer, center, cooler;
        private final String key, name;
        private float pitch;
        private NativePanelClimateIcon up, down;
        private final boolean popup;
        private double value = Double.NaN, minimum = Double.NaN, maximum = Double.NaN;
        private ValueAnimator settle;
        private float offset;
        private boolean rendered;

        Wheel(NativePanels.Panel p, Climate climate, String key, String name) {
            super(p.ui.context);
            this.climate = climate;
            this.key = key;
            this.name = name;
            popup = p.popup;
            pitch = p.ui.dp(NativePanelClimateData.wheelPitch(popup, 1f));
            int near = popup ? 24 : 16;
            warmer = number(p, near, false);
            cooler = number(p, near, false);
            center = number(p, popup ? 70 : 46, false);
            Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);
            center.setTypeface(regular);
            warmer.setTypeface(regular);
            cooler.setTypeface(regular);
            center.setLetterSpacing(-.025f);
            if (!popup) setFocusable(true);
            setTag("climate:wheel:" + key);
            setContentDescription(name + " " + climate.temperature(key));
        }

        private TextView number(NativePanels.Panel p, int size, boolean muted) {
            TextView text = p.text("", size, muted);
            text.setGravity(Gravity.CENTER);
            text.setMaxLines(1);
            text.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(text, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
            return text;
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            if ((width != oldWidth || !popup && height != oldHeight) && width > 0 && height > 0) {
                float scale = popup ? Math.min(1f, (float) width / climate.ui.dp(154))
                        : Math.min(1f, Math.min((float) width / climate.ui.dp(104), (float) height / climate.ui.dp(94)));
                center.setTextSize((popup ? 70f : 46f) * scale);
                warmer.setTextSize((popup ? 24f : 16f) * scale);
                cooler.setTextSize((popup ? 24f : 16f) * scale);
                pitch = Math.max(1, climate.ui.dp(NativePanelClimateData.wheelPitch(popup, scale)));
                rendered = false;
                render(value, offset, false);
            }
        }

        @SuppressWarnings("deprecation") // Android 9 uses RangeInfo.obtain.
        @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            if (popup) return;
            boolean enabled = climate.enabled();
            info.setClassName(android.widget.SeekBar.class.getName());
            info.setEnabled(enabled);
            if (!enabled) return;
            float minimum = (float) climate.bound(0), maximum = (float) climate.bound(1);
            float current = (float) NativePanelData.clamp(climate.baseTemp(key), minimum, maximum);
            info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_FLOAT,
                    minimum, maximum, current));
            info.setScrollable(true);
            if (current < maximum) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            if (current > minimum) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        }

        @SuppressWarnings("deprecation")
        @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
            if (!popup && climate.enabled() && (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    || action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)) {
                climate.ui.action("climateWidgetTouch");
                climate.adjust(key, action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD ? .5 : -.5);
                return true;
            }
            return super.performAccessibilityAction(action, arguments);
        }

        void render(double temperature, float nextOffset, boolean scrub) {
            if (!rendered || Double.compare(value, temperature) != 0) {
                value = temperature;
                String text = climate.temperature(value);
                climate.ui.text(center, displayTemperature(text));
                setContentDescription(name + " " + text);
                updateNeighbors();
            } else if (!scrub && (minimum != climate.bound(0) || maximum != climate.bound(1))) {
                updateNeighbors();
            }
            nextOffset = NativePanelClimateData.wheelOffset(nextOffset);
            if (rendered && offset == nextOffset) return;
            rendered = true;
            center.setTranslationY(nextOffset * pitch);
            float magnitude = Math.abs(nextOffset);
            float scale = NativePanelClimateData.wheelCenterScale(popup, magnitude);
            center.setScaleX(scale);
            center.setScaleY(scale);
            center.setAlpha(1f - .70f * magnitude);
            positionNeighbor(warmer, -1, nextOffset);
            positionNeighbor(cooler, 1, nextOffset);
            offset = nextOffset;
        }

        private CharSequence displayTemperature(String value) {
            int degree = value.indexOf('°');
            if (degree < 0) return value;
            String number = value.replace(',', '.');
            SpannableString display = new SpannableString(number);
            int decimal = number.indexOf('.');
            if (decimal >= 0) display.setSpan(new RelativeSizeSpan(popup ? 30f / 70 : 20f / 46), decimal, degree, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            display.setSpan(new RelativeSizeSpan(popup ? 32f / 70 : 22f / 46), degree, degree + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            display.setSpan(new RaisedDegree(), degree, degree + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return display;
        }

        private void updateNeighbors() {
            minimum = climate.bound(0);
            maximum = climate.bound(1);
            boolean valid = NativePanelData.finite(value) && value >= minimum && value <= maximum;
            climate.ui.text(warmer, valid && value + .5 <= maximum ? neighbor(value + .5) : "");
            climate.ui.text(cooler, valid && value - .5 >= minimum ? neighbor(value - .5) : "");
        }

        private String neighbor(double value) {
            return climate.temperature(value).replace(',', '.');
        }

        private void positionNeighbor(TextView view, int side, float offset) {
            float focus = Math.max(0, -side * offset);
            view.setTranslationY((side + offset) * pitch);
            float scale = NativePanelClimateData.wheelNeighborScale(popup, focus);
            view.setScaleX(scale);
            view.setScaleY(scale);
            view.setAlpha(.30f + .35f * focus);
        }

        void reconcile(double confirmed) {
            if (Double.compare(value, confirmed) == 0) {
                if (settle == null) render(confirmed, offset, false);
                return;
            }
            animateTo(confirmed, NativePanelClimateData.wheelRollOffset(value, confirmed));
        }

        void release(double confirmed) {
            animateTo(confirmed, offset);
        }

        void scrub(boolean active) {
            int color = active ? climate.ui.accent() : climate.ui.ink();
            if (center.getCurrentTextColor() != color) center.setTextColor(color);
            if (up != null) up.setChevronScrubbing(active);
            if (down != null) down.setChevronScrubbing(active);
        }

        void cancelAnimation() {
            if (settle != null) settle.cancel();
            settle = null;
        }

        private void animateTo(double confirmed, float startOffset) {
            cancelAnimation();
            if (!isAttachedToWindow() || !isShown() || startOffset == 0
                    || (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled())) {
                render(confirmed, 0, false);
                return;
            }
            render(confirmed, startOffset, false);
            ValueAnimator easing = ValueAnimator.ofFloat(startOffset, 0);
            settle = easing;
            easing.setDuration(NativePanelClimateData.WHEEL_SETTLE_MS);
            easing.setInterpolator(NativePanelClimateData::wheelEase);
            easing.addUpdateListener(frame -> {
                render(confirmed, (Float) frame.getAnimatedValue(), true);
                if (frame.getAnimatedFraction() >= 1f) settle = null;
            });
            easing.start();
        }

        @Override protected void onDetachedFromWindow() {
            cancelAnimation();
            super.onDetachedFromWindow();
        }
    }

    private static final class RaisedDegree extends MetricAffectingSpan {
        @Override public void updateDrawState(TextPaint paint) { raise(paint); }
        @Override public void updateMeasureState(TextPaint paint) { raise(paint); }

        private static void raise(TextPaint paint) { paint.baselineShift -= Math.round(paint.getTextSize() * .68f); }
    }

    private static final class TemperatureGesture implements View.OnTouchListener, View.OnAttachStateChangeListener {
        private final Climate climate;
        private final String key;
        private final Wheel view;
        private final boolean popup;
        private boolean tracking;
        private float x, y;
        private double start, end;
        private boolean moving;
        private int pointer, session;
        private boolean wake;
        private View pressedStep;

        TemperatureGesture(Climate climate, String key, Wheel view, boolean popup) {
            this.climate = climate;
            this.key = key;
            this.view = view;
            this.popup = popup;
        }

        void refresh() {
            if (tracking && (!climate.enabled() || session != climate.ui.vehicleSession())) end(view, false);
            if (!tracking) view.reconcile(displayed());
            view.scrub(moving);
        }

        private double displayed() { return climate.enabled() ? climate.temp(key) : Double.NaN; }

        @Override public boolean onTouch(View v, MotionEvent e) {
            if (tracking && session != climate.ui.vehicleSession()) {
                end(v, false);
                if (e.getActionMasked() != MotionEvent.ACTION_DOWN) return true;
            }
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (!popup) climate.ui.action("climateWidgetTouch");
                    if (!climate.enabled()) return !popup;
                    tracking = true;
                    session = climate.ui.vehicleSession();
                    pointer = e.getPointerId(0);
                    pressedStep = v != view ? v : null;
                    if (pressedStep != null) pressedStep.setPressed(true);
                    view.cancelAnimation();
                    double reported = climate.temp(key);
                    view.render(reported, view.offset, false);
                    x = e.getRawX();
                    y = e.getRawY();
                    // Unlike a step button, a drag applies its offset before clamping the off value.
                    start = end = NativePanelData.finite(reported) ? reported : climate.bound(0);
                    moving = false;
                    if (popup) v.getParent().requestDisallowInterceptTouchEvent(true);
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (!tracking) return !popup;
                    int index = e.findPointerIndex(pointer);
                    if (index < 0) {
                        end(v, false);
                        return true;
                    }
                    float rawX = e.getRawX() + e.getX(index) - e.getX();
                    float distance = e.getRawY() + e.getY(index) - e.getY() - y;
                    if (!popup && !moving && NativePanelClimateData.yieldControlToDesktop(rawX - x,
                            distance, climate.ui.dp(10))) {
                        end(v, false);
                        return true;
                    }
                    if (!moving) {
                        if (Math.abs(distance) < climate.ui.dp(NativePanelClimateData.SCRUB_THRESHOLD)) return true;
                        moving = true;
                        climate.ui.supersedeClimateAdjustment(key);
                        clearPressedStep();
                        view.scrub(true);
                        if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    float travel = distance / view.pitch;
                    int steps = Math.round(travel);
                    if (steps == 0 && end == start && start < climate.bound(0)) return true;
                    double next = climate.clamp(start + steps * .5);
                    // The Web decides to wake at the adjustment, never again on release.
                    if (next != end) wake = !climate.power();
                    end = next;
                    view.render(end, travel - steps, true);
                    climate.previewTemperature(key, end);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!tracking) return !popup;
                    boolean tap = pressedStep == null || e.getX() >= 0 && e.getX() < v.getWidth()
                            && e.getY() >= 0 && e.getY() < v.getHeight();
                    end(v, e.getActionMasked() == MotionEvent.ACTION_UP && (moving || tap));
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    if (!popup && tracking) end(v, false);
                    return true;
                case MotionEvent.ACTION_POINTER_UP:
                    if (tracking && e.getPointerId(e.getActionIndex()) == pointer) end(v, false);
                    return true;
                default: return true;
            }
        }

        private void end(View v, boolean commit) {
            View clicked = pressedStep;
            clearPressedStep();
            if (v.getParent() != null) v.getParent().requestDisallowInterceptTouchEvent(false);
            if (commit && moving && end != start) climate.temp(key, end, false, wake);
            else if (commit && !moving && clicked != null) clicked.performClick();
            tracking = false;
            moving = false;
            view.scrub(false);
            climate.endTemperaturePreview(key);
            view.release(displayed());
        }

        private void clearPressedStep() {
            if (pressedStep == null) return;
            pressedStep.setPressed(false);
            pressedStep = null;
        }

        @Override public void onViewAttachedToWindow(View attached) {
            // A detached wheel can retain a cancelled tween or an uncommitted scrub.
            view.render(displayed(), 0, false);
        }

        @Override public void onViewDetachedFromWindow(View detached) {
            tracking = false;
            moving = false;
            clearPressedStep();
            view.scrub(false);
            climate.endTemperaturePreview(key);
        }
    }

    private static final class Cabin extends View {
        private static final String[] MODES = {"face", "facefeet", "feet", "feetglass", "feetglass"};
        private final Climate climate;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final RectF bounds = new RectF();
        private String requested = "";
        private int requestedVariant = -1;
        private Bitmap before, image;
        private long animationAt;
        private int fallbackColor;
        Cabin(Climate climate) {
            super(climate.ui.context);
            this.climate = climate;
        }

        void update() {
            boolean night = climate.ui.night();
            int mode = climate.running() ? (int) NativePanelData.clamp(
                    NativePanelData.number(climate.ui.value(BLOWER, "0")), 0, MODES.length - 1) : MODES.length;
            int variant = 2 * mode + (night ? 1 : 0);
            if (requestedVariant != variant) {
                requestedVariant = variant;
                String art = "ui/clima/" + (mode == MODES.length ? "off" : MODES[mode]) + (night ? "-night.webp" : "-day.webp");
                requested = art;
                climate.ui.art.load(art, bitmap -> {
                    if (!requested.equals(art) || bitmap == image) return;
                    before = image;
                    image = bitmap;
                    animationAt = SystemClock.elapsedRealtime();
                    invalidate();
                });
                invalidate();
            }
            int accent = climate.ui.accent();
            if (image == null && fallbackColor != accent) invalidate();
            fallbackColor = accent;
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            if (image != null) {
                float phase = Math.min(1, (SystemClock.elapsedRealtime() - animationAt) / 190f);
                if (before != null && phase < 1) drawArt(c, before, 255);
                drawArt(c, image, before == null ? 255 : Math.round(255 * phase));
                if (before != null && phase < 1 && isShown() && hasWindowFocus()) postInvalidateDelayed(33);
                else before = null;
                return;
            }
            c.save();
            c.translate(getWidth() / 2f, getHeight() / 2f);
            float scale = Math.min(getWidth() / 240f, getHeight() / 100f);
            c.scale(scale, scale);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(climate.ui.inset());
            bounds.set(-115, -41, 115, 41);
            c.drawRoundRect(bounds, 30, 30, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(climate.ui.outline());
            paint.setStrokeWidth(2);
            c.drawRoundRect(bounds, 30, 30, paint);
            for (int side = -1; side <= 1; side += 2) {
                float x = side * 47;
                paint.setColor(climate.ui.muted());
                bounds.set(x - 17, -2, x + 17, 31);
                c.drawRoundRect(bounds, 10, 10, paint);
                bounds.set(x - 8, 1, x + 8, 12);
                c.drawRoundRect(bounds, 4, 4, paint);
                if (requestedVariant >= 0 && requestedVariant / 2 < MODES.length) {
                    paint.setColor(climate.ui.accent());
                    paint.setStrokeWidth(1.5f);
                    for (int i = -1; i <= 1; i++) {
                        float a = x + i * 9;
                        c.drawLine(a, -27, a, -11, paint);
                        c.drawLine(a, -11, a - 3, -16, paint);
                        c.drawLine(a, -11, a + 3, -16, paint);
                    }
                }
            }
            c.restore();
        }

        private void drawArt(Canvas c, Bitmap art, int alpha) {
            float scale = Math.min((float) getWidth() / art.getWidth(), (float) getHeight() / art.getHeight());
            float w = art.getWidth() * scale;
            float h = art.getHeight() * scale;
            float x = (getWidth() - w) / 2;
            float y = (getHeight() - h) / 2;
            bounds.set(x, y, x + w, y + h);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(alpha);
            c.drawBitmap(art, null, bounds, paint);
            paint.setAlpha(255);
        }
    }
}
