package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.RectF;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

final class NativePanelPower {
    private static final int DRIVE = 0xff22c9ff;
    private static final int RECOVERY = 0xff53ed91;
    private static final int ENGINE = 0xffffb65c;
    private static final String CHARGING = "car.ev_info.charging_state";
    private static final String DRIVE_STATE = "car.ev_info.energy_drive_state";
    private static final String RPM = "car.basic.engine_speed";
    static final long DEMO_STEP_MS = 4200;
    private static final Flow IDLE = new Flow("idle", false, 0, 0);
    private static final Flow[] DEMO_FLOW = {
            new Flow("ev", false, 1, 0), new Flow("ev", false, 1, 1),
            new Flow("idle", true, 0, 0), new Flow("hybrid", true, 1, 0),
            new Flow("hybrid", true, 1, 1), new Flow("regen", false, -1, 0),
            new Flow("regen", false, 0, -1), new Flow("regen", false, -1, -1),
            IDLE, new Flow("charge", false, 0, 0)
    };

    private NativePanelPower() {}

    static void build(NativePanels.Panel p) {
        NativePanels ui = p.ui;
        p.watch(NativePanels.FLOW, NativePanels.SOC, NativePanels.VOLTS, NativePanels.AMPS,
                DRIVE_STATE, RPM, CHARGING, NativePanels.READY, NativePanels.SPEED);
        p.timed = true;
        if (p.popup) {
            buildPopup(p);
            return;
        }
        buildWidget(p);
    }

    private static void buildWidget(NativePanels.Panel p) {
        NativePanels ui = p.ui;
        boolean tall = p.columns == 1 && p.rows > 1;
        boolean twinReadings = tall || (p.columns >= 3 && p.rows == 1);
        boolean large = p.rows > 1 && p.columns > 1;
        LinearLayout header = p.row();
        TextView state = p.text("", p.compact ? 16 : large ? 24 : 19, false);
        state.setSingleLine();
        state.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(state, new LinearLayout.LayoutParams(0, -2, 1));
        TextView source = caption(p, "");
        source.setTextSize(p.compact ? 8 : 9);
        source.setGravity(Gravity.CENTER);
        source.setPadding(ui.dp(7), ui.dp(3), ui.dp(7), ui.dp(3));
        header.addView(source, new LinearLayout.LayoutParams(-2, -2));

        LinearLayout row = p.row();
        row.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        if (tall) row.setOrientation(LinearLayout.VERTICAL);
        Diagram diagram = new Diagram(ui, false);
        row.addView(diagram, new LinearLayout.LayoutParams(tall ? -1 : 0, tall ? 0 : -1, 1));
        LinearLayout metrics = new LinearLayout(ui.context);
        metrics.setOrientation(LinearLayout.VERTICAL);
        row.addView(metrics, new LinearLayout.LayoutParams(tall ? -1 : 0, -2, tall ? 0 : 1));
        TextView electrical = p.text("", p.compact ? 9 : 11, true);
        electrical.setSingleLine();
        electrical.setEllipsize(TextUtils.TruncateAt.END);
        if (tall) {
            electrical.setGravity(Gravity.CENTER);
            add(metrics, electrical, 0, ui);
        }
        LinearLayout readings = new LinearLayout(ui.context);
        readings.setOrientation(twinReadings ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        add(metrics, readings, 0, ui);
        float readingSize = p.compact ? 22 : large ? 38 : 29;
        TextView kw = widgetMetric(p, readings, "POTÊNCIA", "kW", readingSize, twinReadings, tall);
        if (!twinReadings) add(readings, electrical, 1, ui);
        TextView soc = widgetMetric(p, readings, "BATERIA", "%", readingSize, twinReadings, tall);
        soc.setTag("power:soc-value");
        if (twinReadings && !tall) add(metrics, electrical, 4, ui);
        HistoryChart history = large ? new HistoryChart(ui) : null;
        if (history != null) {
            LinearLayout.LayoutParams spark = new LinearLayout.LayoutParams(-1, ui.dp(44));
            spark.topMargin = ui.dp(5);
            metrics.addView(history, spark);
        }
        p.bind(() -> {
            Snapshot s = new Snapshot(ui);
            updateSource(source, s, ui, true);
            ui.text(state, s.stateLabel());
            ui.text(kw, popupNumber(s.kw, 1, false));
            kw.setTextColor(s.powerColor(ui));
            ui.text(soc, popupNumber(s.soc, 0, false));
            ui.text(electrical, popupNumber(s.voltage, 0, false) + " V · " + popupNumber(s.current, 1, true) + " A");
            diagram.update(s);
            if (history != null) history.update(s.now, s.demo);
        });
        p.openOnTap("power");
    }

    private static TextView widgetMetric(NativePanels.Panel p, LinearLayout parent, String label, String unit,
            float size, boolean horizontal, boolean centered) {
        NativePanels ui = p.ui;
        LinearLayout block = new LinearLayout(ui.context);
        block.setOrientation(LinearLayout.VERTICAL);
        if (centered) block.setGravity(Gravity.CENTER_HORIZONTAL);
        LinearLayout.LayoutParams area = new LinearLayout.LayoutParams(horizontal ? 0 : -1, -2, horizontal ? 1 : 0);
        if (!horizontal && parent.getChildCount() > 0) area.topMargin = ui.dp(p.compact ? 3 : 6);
        parent.addView(block, area);
        TextView name = caption(p, label);
        name.setTextSize(p.compact ? 8 : 10);
        block.addView(name);
        LinearLayout line = new LinearLayout(ui.context);
        line.setGravity(Gravity.BOTTOM);
        block.addView(line);
        TextView value = p.text("", size, false);
        value.setSingleLine();
        value.setLetterSpacing(-.045f);
        line.addView(value);
        TextView suffix = p.text(unit, p.compact ? 10 : 13, true);
        LinearLayout.LayoutParams suffixArea = new LinearLayout.LayoutParams(-2, -2);
        suffixArea.setMarginStart(ui.dp(3));
        line.addView(suffix, suffixArea);
        return value;
    }

    private static void updateSource(TextView badge, Snapshot s, NativePanels ui, boolean widget) {
        badge.setVisibility(s.sourceBadge.isEmpty() ? View.GONE : View.VISIBLE);
        ui.text(badge, s.sourceBadge);
        if (!TextUtils.equals(badge.getContentDescription(), s.source)) badge.setContentDescription(s.source);
        boolean warm = s.demo || "PARCIAL".equals(s.sourceBadge);
        int color = warm ? (ui.night() ? 0xffffba59 : 0xff885116) : ui.muted();
        if (badge.getCurrentTextColor() != color || badge.getBackground() == null) {
            badge.setTextColor(color);
            badge.setBackground(ui.box(warm ? 0x1fffb443 : 0x1fa8b7c2, widget ? 0 : color, 12));
        }
    }

    private static void buildPopup(NativePanels.Panel p) {
        NativePanels ui = p.ui;
        int screenHeight = ui.context.getResources().getDisplayMetrics().heightPixels;
        boolean narrow = ui.context.getResources().getConfiguration().screenWidthDp <= 760;
        int diagramHeight = narrow ? ui.dp(190) : Math.max(ui.dp(220), Math.min(ui.dp(410), screenHeight - ui.dp(340)));
        int chartHeight = Math.max(ui.dp(48), Math.min(ui.dp(112), screenHeight - ui.dp(620)));
        LinearLayout row = p.row();
        if (narrow) row.setOrientation(LinearLayout.VERTICAL);
        Diagram diagram = new Diagram(ui, true);
        row.addView(diagram, new LinearLayout.LayoutParams(narrow ? -1 : 0, diagramHeight, narrow ? 0 : 1.1f));
        LinearLayout right = new LinearLayout(ui.context);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(0, 0, narrow ? 0 : ui.dp(18), 0);
        LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(narrow ? -1 : 0, -2, narrow ? 0 : 1f);
        if (narrow) side.topMargin = ui.dp(8);
        else side.setMarginStart(ui.dp(18));
        row.addView(right, side);

        LinearLayout metrics = new LinearLayout(ui.context);
        metrics.setOrientation(LinearLayout.VERTICAL);
        metrics.setPadding(ui.dp(22), ui.dp(20), ui.dp(22), ui.dp(20));
        metrics.setMinimumHeight(ui.dp(256) + chartHeight);
        right.addView(metrics, new LinearLayout.LayoutParams(-1, -2));

        TextView state = p.text("", 28, false);
        state.setLetterSpacing(-.03f);
        add(metrics, state, 0, ui);
        TextView route = p.text("", 15, true);
        add(metrics, route, 4, ui);

        LinearLayout stats = new LinearLayout(ui.context);
        add(metrics, stats, 20, ui);
        Metric power = new Metric(p, stats, "POTÊNCIA", "kW", 0);
        Metric battery = new Metric(p, stats, "BATERIA", "%", 16);
        TextView electrical = p.text("", 13, true);
        electrical.setSingleLine();
        add(power.column, electrical, 4, ui);

        View divider = new View(ui.context);
        LinearLayout.LayoutParams rule = new LinearLayout.LayoutParams(-1, ui.dp(1));
        rule.topMargin = ui.dp(20);
        metrics.addView(divider, rule);
        LinearLayout historyHeader = new LinearLayout(ui.context);
        add(metrics, historyHeader, 10, ui);
        historyHeader.addView(caption(p, "ÚLTIMOS 60 S"), new LinearLayout.LayoutParams(0, -2, 1));
        TextView peak = caption(p, "");
        historyHeader.addView(peak, new LinearLayout.LayoutParams(-2, -2));
        HistoryChart history = new HistoryChart(ui);
        LinearLayout.LayoutParams graph = new LinearLayout.LayoutParams(-1, chartHeight);
        graph.topMargin = ui.dp(6);
        metrics.addView(history, graph);
        TextView empty = p.text("Aguardando leituras da bateria", 11, true);
        add(metrics, empty, 14, ui);
        p.badge.setText("DEMO");
        p.badge.setContentDescription(NativePanels.DEMO);
        DecimalReading powerText = new DecimalReading(false);
        DecimalReading currentText = new DecimalReading(true);
        DecimalReading peakText = new DecimalReading(false);
        int[] previousOutline = {0};
        p.bind(() -> {
            Snapshot s = new Snapshot(ui);
            int outline = ui.outline();
            boolean themeChanged = previousOutline[0] != outline;
            if (themeChanged) {
                previousOutline[0] = outline;
                metrics.setBackground(ui.box(ui.night() ? 0x13ffffff : 0x94ffffff, outline, 16));
                divider.setBackgroundColor(outline);
            }
            updateSource(p.badge, s, ui, false);
            ui.text(state, s.stateLabel());
            ui.text(route, flowRoute(s.flow));
            ui.text(power.value, powerText.format(s.kw));
            power.value.setTextColor(s.powerColor(ui));
            ui.text(battery.value, popupNumber(s.soc, 0, false));
            String volts = popupNumber(s.voltage, 0, false);
            String amps = currentText.format(s.current);
            paintStrongNumbers(electrical, volts + " V · " + amps + " A", volts, amps, ui.ink(), themeChanged);
            diagram.update(s);
            double maximum = history.update(s.now, s.demo);
            String peakValue = peakText.format(maximum);
            paintStrongNumbers(peak, "PICO " + peakValue + " KW", peakValue, null, ui.ink(), themeChanged);
            boolean hasData = history.hasData;
            history.setVisibility(hasData ? View.VISIBLE : View.GONE);
            empty.setVisibility(hasData ? View.GONE : View.VISIBLE);
        });
    }

    private static final class Metric {
        final LinearLayout column;
        final TextView value;

        Metric(NativePanels.Panel p, LinearLayout row, String label, String unit, int gap) {
            NativePanels ui = p.ui;
            column = new LinearLayout(ui.context);
            column.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams weight = new LinearLayout.LayoutParams(0, -2, 1);
            weight.setMarginStart(ui.dp(gap));
            row.addView(column, weight);
            add(column, caption(p, label), 0, ui);
            LinearLayout reading = new LinearLayout(ui.context);
            reading.setGravity(Gravity.BOTTOM);
            add(column, reading, 0, ui);
            value = p.text("", 48, false);
            value.setLetterSpacing(-.045f);
            value.setSingleLine();
            reading.addView(value);
            TextView suffix = p.text(unit, 17, true);
            LinearLayout.LayoutParams details = new LinearLayout.LayoutParams(-2, -2);
            details.setMarginStart(ui.dp(4));
            reading.addView(suffix, details);
        }
    }

    private static TextView caption(NativePanels.Panel p, String value) {
        TextView caption = p.text(value, 11, true);
        caption.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        caption.setLetterSpacing(.075f);
        caption.setSingleLine();
        return caption;
    }

    private static void add(LinearLayout column, View child, int gap, NativePanels ui) {
        LinearLayout.LayoutParams row = new LinearLayout.LayoutParams(-1, -2);
        row.topMargin = ui.dp(gap);
        column.addView(child, row);
    }

    // RPM and speed can repaint the popup while the electrical readings stay unchanged.
    static final class DecimalReading {
        private final boolean signed;
        private double previous = Double.NaN;
        private String text = "—";

        DecimalReading(boolean signed) { this.signed = signed; }

        String format(double value) {
            if (Double.compare(previous, value) != 0) {
                previous = value;
                text = popupNumber(value, 1, signed);
            }
            return text;
        }
    }

    static String popupNumber(double value, int digits, boolean signed) {
        if (!NativePanelData.finite(value)) return "—";
        if (digits == 0) return Long.toString(Math.round(value));
        return (signed && value > 0 ? "+" : "") + String.format(Locale.US, "%.1f", value);
    }

    private static void paintStrongNumbers(TextView view, String line, String first, String second, int color,
            boolean themeChanged) {
        if (!themeChanged && TextUtils.equals(view.getText(), line)) return;
        SpannableString text = new SpannableString(line);
        int start = line.indexOf(first);
        emphasize(text, start, first.length(), color);
        if (second != null) emphasize(text, line.indexOf(second, start + first.length()), second.length(), color);
        view.setText(text);
    }

    private static void emphasize(SpannableString text, int start, int length, int color) {
        text.setSpan(new ForegroundColorSpan(color), start, start + length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new StyleSpan(Typeface.BOLD), start, start + length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    static String flowRoute(Flow flow) {
        if (flow == null) return "Sem fluxo de energia";
        if (flow.engineCharging()) return "Combustão → Gerador → Bateria";
        switch (flow.state) {
            case "regen": return "Rodas → Motor → Bateria";
            case "charge": return "Carregador → Bateria";
            case "hybrid": return "Bateria + Combustão → Rodas";
            case "ice": return "Combustão → Rodas";
            case "ev": return flow.front > 0 && flow.rear > 0 ? "Bateria → 2 motores → Rodas" : "Bateria → Motor → Rodas";
            default: return "Sem fluxo de energia";
        }
    }

    static String variant(NativePanels ui) {
        String value = ui.read("app.viewer.model").toLowerCase(java.util.Locale.ROOT);
        switch (value) {
            case "phev19": case "phev-19": return "phev19";
            case "phev34": case "phev-34": case "gt": return "phev34";
            case "hev": case "hev2": return "hev2";
            default: return "";
        }
    }

    static final class Snapshot {
        final long now;
        final boolean demo;
        final double soc, voltage, current, kw;
        final Flow flow;
        final String source, variant, sourceBadge;

        Snapshot(NativePanels ui) {
            this(ui, SystemClock.elapsedRealtime());
        }

        Snapshot(NativePanels ui, long now) {
            this.now = now;
            variant = variant(ui);
            boolean known = ui.known(NativePanels.FLOW) || ui.known(NativePanels.SOC)
                    || ui.known(NativePanels.VOLTS) || ui.known(NativePanels.AMPS) || ui.known(DRIVE_STATE)
                    || ui.known(CHARGING);
            demo = ui.demo() && !known && !ui.graphData.hasTelemetry && !ui.known(NativePanels.READY)
                    && !ui.known(NativePanels.SPEED) && !ui.known(RPM);
            boolean socFresh = fresh(ui, NativePanels.SOC, now);
            boolean voltsFresh = fresh(ui, NativePanels.VOLTS, now);
            boolean ampsFresh = fresh(ui, NativePanels.AMPS, now);
            boolean packetFresh = fresh(ui, NativePanels.FLOW, now);
            soc = demo ? 64 : socFresh
                    ? NativePanelData.percent(TripSignals.parseNumber(ui.read(NativePanels.SOC))) : Double.NaN;
            double parsedVoltage = TripSignals.parseNumber(ui.read(NativePanels.VOLTS));
            voltage = demo ? 360 : voltsFresh && parsedVoltage >= 50 ? parsedVoltage : Double.NaN;
            current = demo ? demoKw(now) * 1000 / voltage : ampsFresh
                    ? TripSignals.parseNumber(ui.read(NativePanels.AMPS)) : Double.NaN;
            kw = Math.abs(NativePanelData.packPower(voltage, current));
            Flow received = demo ? demoFlow(now) : packetFresh ? Flow.parse(ui.read(NativePanels.FLOW))
                    : ui.known(NativePanels.FLOW) ? null : fallback(ui, now);
            flow = received == null ? null : received.forVariant(variant);
            boolean fresh = packetFresh || socFresh || voltsFresh || ampsFresh
                    || fresh(ui, DRIVE_STATE, now) || fresh(ui, CHARGING, now);
            if (demo) {
                source = NativePanels.DEMO;
                sourceBadge = "DEMO";
            } else if (flow != null && NativePanelData.finite(kw)) {
                source = "AO VIVO · FLUXO INFORMADO";
                sourceBadge = "";
            } else if (fresh) {
                source = "PARCIAL · SINAIS DE POTÊNCIA DO VEÍCULO";
                sourceBadge = "PARCIAL";
            } else if (known) {
                source = "DESATUALIZADO · SINAL DE POTÊNCIA";
                sourceBadge = "EXPIRADO";
            } else {
                source = "INDISPONÍVEL · SEM SINAL DE POTÊNCIA";
                sourceBadge = "SEM SINAL";
            }
        }

        String stateLabel() {
            if (flow == null) return "EXPIRADO".equals(sourceBadge) ? "Sinal perdido" : "Fluxo indisponível";
            return flow.engineCharging() ? "Motor carregando" : flow.label(soc);
        }

        int powerColor(NativePanels ui) {
            if (flow == null) return ui.ink();
            switch (flow.state) {
                case "ev": case "hybrid": return ui.accent();
                case "regen": case "charge": return ui.night() ? 0xff3ee08a : 0xff1a7a4c;
                default: return ui.ink();
            }
        }
    }

    static Flow demoFlow(long elapsedMs) { return DEMO_FLOW[(int) (elapsedMs / DEMO_STEP_MS % DEMO_FLOW.length)]; }

    static int routePeriodMillis(double kw) {
        if (!NativePanelData.finite(kw)) return 1000;
        double magnitude = Math.abs(kw);
        return magnitude < 8 ? 1500 : magnitude < 30 ? 1000 : 600;
    }

    // The 2D overlay uses CSS steps(12, end) for both the comet and hub rings.
    static float flowPhase(long timeMs, int periodMs) {
        return ((timeMs % periodMs) * 12 / periodMs) / 12f;
    }

    static float highlightPulse(long timeMs, int periodMs) {
        return NativePanelPowerPack.pulse(timeMs, periodMs, 14);
    }

    private static boolean fresh(NativePanels ui, String key, long now) {
        long at = ui.stamp(key);
        return ui.known(key) && (at == 0 || now - at <= NativePanels.FRESH_MS);
    }

    private static Flow fallback(NativePanels ui, long now) {
        if (fresh(ui, CHARGING, now) && Boolean.TRUE.equals(TripSignals.parseBool(ui.read(CHARGING)))) return new Flow("charge", false, 0, 0);
        if (!fresh(ui, DRIVE_STATE, now)) return null;
        boolean ice = fresh(ui, RPM, now) && TripSignals.parseNumber(ui.read(RPM)) >= 400;
        double mode = TripSignals.parseNumber(ui.read(DRIVE_STATE));
        if (!Double.isFinite(mode) || mode < 0 || mode != (int) mode) return null;
        switch ((int) mode) {
            case 0: case 10: case 11: case 21: return new Flow("idle", ice, 0, 0);
            case 14: case 22: case 42: return new Flow("ev", ice, 1, 0);
            case 41: return new Flow("ev", ice, 0, 1);
            case 40: return new Flow("ev", ice, 1, 1);
            case 6: case 13: case 38: return new Flow("regen", ice, -1, 0);
            case 39: return new Flow("regen", ice, 0, -1);
            case 15: case 16: case 17: case 20: case 36: return new Flow("hybrid", ice, 1, 0);
            case 31: case 35: case 37: return new Flow("hybrid", ice, 1, 1);
            case 34: return new Flow("hybrid", ice, 0, 1);
            case 3: return new Flow("ice", ice, 0, 0);
            case 1: case 32: return new Flow("charge", ice, 1, 0);
            case 12: case 18: case 23: case 45: case 46: return new Flow("charge", ice, 0, 0);
            case 30: return new Flow("charge", ice, 1, 1);
            case 33: return new Flow("charge", ice, 0, 1);
            default: return null;
        }
    }

    private static double demoKw(long now) {
        double t = now / 1000d;
        return 9 + 18 * Math.pow(Math.sin(t * .09), 2) + 5 * Math.pow(Math.sin(t * .31), 2);
    }

    static final class Flow {
        final String state;
        final boolean ice;
        final int front, rear;
        Flow(String state, boolean ice, int front, int rear) {
            this.state = state;
            this.ice = ice;
            this.front = front;
            this.rear = rear;
        }
        static Flow parse(String raw) {
            NativeScenePowerPacket packet = NativeScenePowerPacket.parse(raw);
            return packet == null ? null : new Flow(packet.state, packet.ice, packet.front, packet.rear);
        }
        Flow forVariant(String variant) {
            int supportedRear = variant.equals("phev34") ? rear : 0;
            String tone = state;
            if (state.equals("charge") && !NativeScenePowerMotion.plugAllowed(
                    variant.equals("phev19") || variant.equals("phev34"), true, ice, front, rear)) {
                if (front < 0 || supportedRear < 0) tone = "regen";
                else if (front > 0 || supportedRear > 0) tone = ice ? "hybrid" : "ev";
                else tone = "idle";
            }
            return supportedRear == rear && tone.equals(state) ? this : new Flow(tone, ice, front, supportedRear);
        }

        boolean engineCharging() { return ice && front == 0 && rear == 0 && state.equals("idle"); }

        boolean engineDriving() { return ice && (state.equals("ice") || state.equals("hybrid")); }

        // During recovery the engine path coexists with the green axle paths.
        // The primary state and its summary still describe regeneration.
        boolean showGeneratorRoute() {
            return engineCharging() || ice && state.equals("regen");
        }

        // The flow label can remain live after SOC expires. The diagram needs
        // a known pack level before showing the charging bolt or inlet.
        boolean showChargeMark(double soc) {
            return (state.equals("charge") || showGeneratorRoute()) && packDirection(soc) < 0;
        }

        int packDirection(double soc) {
            if (!NativePanelData.finite(soc) || front * rear < 0) return 0;
            if (state.equals("charge") || engineCharging() || front < 0 || rear < 0) return -1;
            return (front > 0 || rear > 0) && (state.equals("ev") || state.equals("hybrid")) ? 1 : 0;
        }

        String label(double soc) {
            boolean allWheelDrive = front > 0 && rear > 0;
            switch (state) {
                case "ev": return allWheelDrive ? "Elétrico 4x4" : "Elétrico";
                case "hybrid": return allWheelDrive ? "Híbrido 4x4" : "Híbrido";
                case "ice": return "Combustão";
                case "regen": return "Regenerando";
                case "charge": return soc >= 100 ? "Carregado" : "Carregando";
                default: return ice ? "Marcha lenta" : "Parado";
            }
        }

    }

    static final class History {
        static final long WINDOW_MS = 60_000;
        static final long MAX_GAP_MS = 2000;
        final long[] times = new long[241];
        final float[] values = new float[times.length];
        int count, next;
        long last;

        void sample(NativePanels ui, long now) {
            long voltageAt = ui.stamp(NativePanels.VOLTS);
            long currentAt = ui.stamp(NativePanels.AMPS);
            if (voltageAt <= 0 || currentAt <= 0) return;
            accept(now, voltageAt, currentAt, ui.read(NativePanels.VOLTS), ui.read(NativePanels.AMPS));
        }

        boolean accept(long now, long voltageAt, long currentAt, String voltage, String current) {
            return eligible(now, voltageAt, currentAt) && record(Math.max(voltageAt, currentAt),
                    TripSignals.parseNumber(voltage), TripSignals.parseNumber(current));
        }

        private boolean eligible(long now, long voltageAt, long currentAt) {
            return voltageAt > 0 && currentAt > 0 && now - voltageAt <= MAX_GAP_MS && now - currentAt <= MAX_GAP_MS
                    && Math.abs(voltageAt - currentAt) <= 1500
                    && (count == 0 || Math.max(voltageAt, currentAt) - last >= 250);
        }

        private boolean record(long time, double voltage, double current) {
            double power = NativePanelData.packPower(voltage, current);
            if (!NativePanelData.finite(power)) return false;
            last = time;
            times[next] = time;
            values[next] = (float) Math.abs(power);
            next = (next + 1) % times.length;
            count = Math.min(count + 1, times.length);
            return true;
        }

        int index(int order) { return (next + times.length - count + order) % times.length; }

        double peak(long now) {
            if (count == 0 || now - last > WINDOW_MS) return Double.NaN;
            double peak = Double.NaN;
            for (int i = 0; i < count; i++) {
                int j = index(i);
                if (now - times[j] <= WINDOW_MS && (Double.isNaN(peak) || values[j] > peak)) peak = values[j];
            }
            return peak;
        }
    }

    private static final class HistoryChart extends View {
        final NativePanels ui;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float[] example = new float[61];
        private final float[] segments;
        boolean demo;
        boolean hasData;
        long time;
        long historyAt;
        int outline;
        double peak = Double.NaN;

        HistoryChart(NativePanels ui) {
            super(ui.context);
            this.ui = ui;
            segments = new float[4 * (Math.max(example.length, ui.powerHistory.times.length) - 1)];
            setTag("power:history");
        }

        double update(long now, boolean demo) {
            History h = ui.powerHistory;
            int color = ui.outline();
            boolean changed = this.demo != demo || historyAt != h.last;
            if (!changed && outline == color && now / 1000 == time / 1000) return peak;
            boolean previouslyVisible = hasData;
            boolean themeChanged = outline != color;
            outline = color;
            historyAt = h.last;
            // Only the displayed trace is synthetic. The session buffer holds bus readings exclusively.
            this.demo = demo;
            time = now;
            hasData = demo;
            if (demo) {
                peak = 0;
                for (int i = 0; i < example.length; i++) {
                    example[i] = (float) demoKw(now - (example.length - 1 - i) * 1000L);
                    peak = Math.max(peak, example[i]);
                }
            } else {
                peak = h.peak(now);
                hasData = h.count > 1 && now - h.times[h.index(h.count - 2)] <= History.WINDOW_MS;
            }
            String label = demo ? "Exemplo simulado" : hasData ? "Potência da bateria nos últimos 60 s"
                    : "Aguardando leituras da bateria";
            if (!TextUtils.equals(getContentDescription(), label)) setContentDescription(label);
            if (hasData || previouslyVisible || themeChanged) invalidate();
            return peak;
        }

        @Override protected void onDraw(Canvas canvas) {
            float width = getWidth(), height = getHeight();
            float baseline = .88f * height;
            paint.setColor(outline);
            paint.setStrokeWidth(ui.dp(1));
            canvas.drawLine(0, baseline, width, baseline, paint);
            if (!hasData || !NativePanelData.finite(peak)) return;
            paint.setColor(ui.night() ? 0xff9ccaff : 0xff087d90);
            paint.setStrokeWidth(ui.dp(2));
            paint.setStrokeCap(Paint.Cap.ROUND);
            float max = (float) Math.max(10, Math.ceil(peak / 10) * 10);
            float plot = .78f * height;
            int used = 0;
            if (demo) {
                float previous = height;
                for (int i = 0; i < example.length; i++) {
                    float y = baseline - plot * example[i] / max;
                    if (i > 0) {
                        segments[used++] = width * (i - 1) / 60;
                        segments[used++] = previous;
                        segments[used++] = width * i / 60;
                        segments[used++] = y;
                    }
                    previous = y;
                }
                canvas.drawLines(segments, 0, used, paint);
                return;
            }
            History h = ui.powerHistory;
            float lastX = 0, lastY = 0;
            long lastT = 0;
            for (int i = 0; i < h.count; i++) {
                int j = h.index(i);
                long t = h.times[j];
                if (time - t > History.WINDOW_MS) continue;
                float x = width * Math.min(1, 1 - (time - t) / (float) History.WINDOW_MS);
                float y = baseline - plot * h.values[j] / max;
                if (lastT > 0 && t - lastT <= History.MAX_GAP_MS) {
                    segments[used++] = lastX;
                    segments[used++] = lastY;
                    segments[used++] = x;
                    segments[used++] = y;
                } else {
                    // Preserve the first dot of each run and its order relative to previous lines.
                    if (used > 0) canvas.drawLines(segments, 0, used, paint);
                    used = 0;
                    canvas.drawCircle(x, y, ui.dp(1.4f), paint);
                }
                lastX = x; lastY = y; lastT = t;
            }
            if (used > 0) canvas.drawLines(segments, 0, used, paint);
        }
    }

    static final class DiagramClock {
        // Thirds of a millisecond keep each 30 Hz deadline exactly 100 ticks apart.
        private long target;

        long delay(long frameMs, long nowMs) {
            long frame = frameMs * 3;
            // Drop missed periods after a stall instead of replaying them.
            if (target == 0 || Math.abs(frame - target) >= 100) target = frame;
            target += 100;
            // Wake half a 60 Hz refresh early. Vsync rounds the draw to the next
            // refresh, but its rounding error does not shift the following deadline.
            long wakeMs = (target - 25 + 1) / 3;
            return Math.max(1, wakeMs - Math.max(frameMs, nowMs));
        }

        void reset() { target = 0; }
    }

    private static final class Diagram extends View {
        private final NativePanels ui;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint cellBase = new Paint(paint);
        private final Paint cellLight = new Paint(paint);
        private final Paint cellWave = new Paint(paint);
        private final float[] moduleFill = new float[NativePanelPowerPack.MODULES];
        private int moduleEdge;
        private final RectF rect = new RectF();
        private final Rect visible = new Rect();
        private final float[] position = new float[2];
        private final float[] tangent = new float[2];
        private final Path tail = new Path();
        private final Paint halo = routeStroke(), glow = routeStroke(), line = routeStroke();
        private final Paint cableCore = routeStroke();
        private final Paint streak = routeStroke(), head = new Paint(paint);
        private float routeSize;
        private int routeColor;
        private boolean routeCharge;
        private final Path labelBolt = new Path();
        private float labelX, labelBaseline, captionBaseline;
        private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final Paint caption = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final Paint floor = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sweep = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final boolean popup;
        private final DiagramClock clock = new DiagramClock();
        private final Runnable frame = this::advanceFrame;
        private final ViewTreeObserver.OnScrollChangedListener scroll = this::viewportChanged;
        private boolean animate;
        private boolean powered, plugged, filling, chargeMark, frameQueued, observingScroll;
        private int routePeriod;
        private int outline, inset, muted;
        private Snapshot s;
        private Bitmap art;
        private Layout layout;
        private String variant;
        private String socLabel = "—", packCaption = "";

        Diagram(NativePanels ui, boolean popup) {
            super(ui.context);
            this.ui = ui;
            this.popup = popup;
            setTag("power:diagram");
            cellBase.setColor(0xc7060b0f);
            // The external cable stays distinguishable from the green internal trace.
            cableCore.setColor(0xf2f3fff5);
            cableCore.setStrokeWidth(5);
            floor.setShader(new RadialGradient(0, 0, 1, new int[] {0x3953ed91, 0x1453ed91, 0},
                    new float[] {0, .72f, 1}, Shader.TileMode.CLAMP));
            label.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            label.setTextAlign(Paint.Align.CENTER);
            caption.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            caption.setTextAlign(Paint.Align.CENTER);
            sweep.setShader(new LinearGradient(0, 0, 0, 1, new int[] {0x007cf571, 0xccd2ffcb, 0x007cf571},
                    new float[] {0, .45f, 1}, Shader.TileMode.CLAMP));
            animate = animationsEnabled();
            setContentDescription("Diagrama de energia");
        }

        @Override public void onWindowFocusChanged(boolean hasFocus) {
            super.onWindowFocusChanged(hasFocus);
            boolean wasAnimated = animate;
            animate = animationsEnabled();
            observeScroll(powered && animate);
            if (powered && wasAnimated != animate) invalidate();
            viewportChanged();
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            animate = animationsEnabled();
            observeScroll(powered && animate);
            viewportChanged();
        }

        @Override protected void onDetachedFromWindow() {
            observeScroll(false);
            stopFrames();
            super.onDetachedFromWindow();
        }

        @Override protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (powered) viewportChanged();
        }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (powered) viewportChanged();
        }

        private boolean canAnimate() {
            return powered && animate && ui.foreground && isAttachedToWindow() && isShown()
                    && hasWindowFocus() && getWindowVisibility() == VISIBLE && getGlobalVisibleRect(visible);
        }

        private void observeScroll(boolean watch) {
            if (watch == observingScroll || !isAttachedToWindow()) return;
            ViewTreeObserver observer = getViewTreeObserver();
            if (!observer.isAlive()) return;
            if (watch) observer.addOnScrollChangedListener(scroll);
            else observer.removeOnScrollChangedListener(scroll);
            observingScroll = watch;
        }

        private void viewportChanged() {
            if (!canAnimate()) stopFrames();
            else if (!frameQueued) invalidate();
        }

        private void advanceFrame() {
            frameQueued = false;
            if (canAnimate()) invalidate();
            else clock.reset();
        }

        private void stopFrames() {
            clock.reset();
            if (!frameQueued) return;
            removeCallbacks(frame);
            frameQueued = false;
        }

        private boolean animationsEnabled() {
            if (Build.VERSION.SDK_INT >= 26) return ValueAnimator.areAnimatorsEnabled();
            return android.provider.Settings.Global.getFloat(getContext().getContentResolver(),
                    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0;
        }

        void update(Snapshot snapshot) {
            Snapshot previous = s;
            s = snapshot;
            int previousPeriod = routePeriod;
            routePeriod = routePeriodMillis(s.kw);
            int newOutline = ui.outline(), newInset = ui.inset(), newMuted = ui.muted();
            boolean themeChanged = newOutline != outline || newInset != inset || newMuted != muted;
            outline = newOutline;
            inset = newInset;
            muted = newMuted;
            if (!snapshot.variant.equals(variant)) {
                variant = snapshot.variant;
                art = null;
                layout = Layout.of(variant);
                label.setTextSize(layout.pack.labelSize);
                caption.setTextSize(layout.pack.captionSize);
                String requested = variant;
                String artVariant = variant.isEmpty() ? "phev19" : variant;
                ui.art.load("power/graphics/approved-" + artVariant + "-chassis.png", result -> {
                    if (requested.equals(variant)) { art = result; invalidate(); }
                });
            }
            Flow flow = s.flow == null ? IDLE : s.flow;
            boolean wasCharging = chargeMark;
            chargeMark = flow.showChargeMark(s.soc);
            plugged = chargeMark && flow.state.equals("charge") && layout.charge.length > 0;
            filling = plugged && s.soc < 100;
            if (previous == null || Double.compare(previous.soc, s.soc) != 0) {
                float soc = (float) s.soc;
                moduleEdge = NativeScenePowerMotion.boundary(moduleFill.length, soc);
                for (int i = 0; i < moduleFill.length; i++)
                    moduleFill[i] = NativeScenePowerPath.moduleFill(soc, moduleFill.length, i);
                socLabel = NativePanelData.finite(s.soc) ? popupNumber(s.soc, 0, false) + "%" : "—";
            }
            packCaption = NativePanelPowerPack.caption(plugged, chargeMark && flow.showGeneratorRoute(), s.soc);
            caption.setLetterSpacing(chargeMark ? .2f : .08f);
            caption.setColor(chargeMark ? 0xff7cf571 : 0xffdfe8ee);
            boolean labelChanged = previous == null || !previous.variant.equals(s.variant)
                    || wasCharging != chargeMark || Double.compare(previous.soc, s.soc) != 0;
            if (labelChanged) layoutBatteryLabel();
            if (labelChanged || !previous.sourceBadge.equals(s.sourceBadge) || !sameFlow(previous.flow, s.flow)) {
                String title = variant.isEmpty() ? "Diagrama de energia, esquema de tração dianteira" : "Diagrama de energia";
                setContentDescription(title + ". " + s.stateLabel() + ". " + flowRoute(s.flow) + ". "
                        + (NativePanelData.finite(s.soc) ? "Bateria de alta tensão " + socLabel : "Carga da bateria indisponível"));
            }
            // Web starts the plug animation only when the pack has a lit module.
            powered = flow.front != 0 || flow.rear != 0 || flow.ice || (filling && moduleEdge >= 0);
            observeScroll(powered && animate);
            viewportChanged();
            if (themeChanged || previous == null || !previous.variant.equals(s.variant) || Double.compare(previous.soc, s.soc) != 0
                    || !sameFlow(previous.flow, s.flow) || powered && previousPeriod != routePeriod) invalidate();
        }

        private static boolean sameFlow(Flow first, Flow second) {
            return first == second || first != null && second != null && first.state.equals(second.state)
                    && first.ice == second.ice && first.front == second.front && first.rear == second.rear;
        }

        @Override protected void onDraw(Canvas c) {
            if (s == null || layout == null) return;
            Flow flow = s.flow == null ? IDLE : s.flow;
            boolean awd = layout.rear.length > 0;
            boolean playing = canAnimate();
            long time = playing ? SystemClock.elapsedRealtime() : 0;
            float phase = flowPhase(time, routePeriod);
            float size = Math.min(getWidth() / 350f, getHeight() / 770f);
            if (size <= 0) return;
            if (!popup) size *= 1.12f;
            c.save();
            c.translate((getWidth() - 350 * size) / 2, (getHeight() - 770 * size) / 2);
            c.scale(size, size);
            if (filling && !popup) chargingFloor(c, time, playing, size);
            if (art != null) {
                paint.setColor(0xffffffff);
                rect.set(0, 0, 350, 770);
                c.drawBitmap(art, null, rect, paint);
            } else {
                fill(c, 78, 30, 272, 740, 46, inset);
                for (int i = 0; i < layout.hubs.length; i += 2) {
                    float x = layout.hubs[i], y = layout.hubs[i + 1];
                    fill(c, x - 17, y - 48, x + 17, y + 48, 13, muted);
                }
            }
            int front = flow.front;
            int rear = awd ? flow.rear : 0;
            int direction = flow.packDirection(s.soc);
            boolean iceDrive = flow.engineDriving();
            boolean generator = flow.showGeneratorRoute();
            if (generator) motion(c, layout.generator, 1, ENGINE, phase, size, playing, false);
            if (iceDrive) for (Track track : layout.ice) motion(c, track, 1, ENGINE, phase, size, playing, false);
            if (filling) for (Track track : layout.charge) motion(c, track, 1, RECOVERY, phase, size, playing, true);
            if (front != 0) axle(c, layout.front, front, DRIVE, phase, time, size, 0, playing);
            else if (iceDrive) axle(c, Layout.NONE, 1, ENGINE, phase, time, size, 0, playing);
            if (rear != 0) axle(c, layout.rear, rear, DRIVE, phase, time, size, 4, playing);
            boolean packCharging = filling || generator && chargeMark;
            battery(c, direction, time, playing, packCharging, size);
            batteryLabel(c, chargeMark, time, playing);
            component(c, layout.frontMotor, front == 0 ? 0 : front > 0 ? DRIVE : RECOVERY, time, size, 2200);
            if (awd) component(c, layout.rearMotor, rear == 0 ? 0 : rear > 0 ? DRIVE : RECOVERY, time, size, 2200);
            component(c, layout.engine, flow.ice ? ENGINE : 0, time, size, 1100);
            if (plugged) chargingPort(c, filling, time, playing, size);
            c.restore();
            if (playing && !frameQueued) {
                frameQueued = postDelayed(frame, clock.delay(getDrawingTime(), SystemClock.uptimeMillis()));
            }
        }

        private void battery(Canvas c, int direction, long time, boolean playing, boolean filling, float size) {
            float[] b = layout.battery;
            if (filling) {
                float glow = .55f + .45f * highlightPulse(time, 1800);
                paint.setStyle(Paint.Style.STROKE);
                paint.setColor(withAlpha(RECOVERY, Math.round(26 * glow)));
                paint.setStrokeWidth(26);
                rect.set(b[0] - 9, b[1] - 9, b[0] + b[2] + 9, b[1] + b[3] + 9);
                c.drawRoundRect(rect, 16, 16, paint);
                paint.setColor(withAlpha(RECOVERY, Math.round(51 * glow)));
                paint.setStrokeWidth(12);
                rect.set(b[0] - 5, b[1] - 5, b[0] + b[2] + 5, b[1] + b[3] + 5);
                c.drawRoundRect(rect, 13, 13, paint);
            }
            fill(c, b[0], b[1], b[0] + b[2], b[1] + b[3], 12, 0xf21a252d);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(4, 1 / size));
            int tone = direction > 0 ? DRIVE : RECOVERY;
            paint.setColor(direction == 0 ? outline : withAlpha(tone,
                    140 + Math.round(115 * highlightPulse(time, 2200))));
            c.drawRoundRect(rect, 12, 12, paint);
            float soc = (float) s.soc;
            NativePanelPowerPack pack = layout.pack;
            int edge = moduleEdge;
            boolean cellMotion = playing && (direction > 0 || direction < 0 && soc < 100);
            boolean chargingSweep = cellMotion && filling && edge >= 0;
            // Both cells in a row use the same gradient. Keep the white wave separate
            // so drawing it never clears the gradient needed by the next cell.
            Shader[] gradients = direction > 0 ? layout.supply : layout.receive;
            paint.setStrokeWidth(1);
            paint.setColor(0x6bb0c0ca);
            for (int i = 0; i < NativePanelPowerPack.MODULES; i++) {
                float intensity = moduleFill[i];
                float x = pack.cellX[i], y = pack.cellY[i];
                rect.set(x, y, x + pack.cellWidth, y + pack.cellHeight);
                c.drawRoundRect(rect, 3, 3, cellBase);
                c.drawRoundRect(rect, 3, 3, paint);
                if (intensity <= 0) continue;
                if (cellMotion && direction < 0 && i == edge)
                    intensity *= NativePanelPowerPack.boundaryGain(time);
                rect.inset(1, 1);
                if ((i & 1) == 0) cellLight.setShader(gradients[i / 2]);
                cellLight.setColor(withAlpha(0xffffffff, Math.round(255 * intensity)));
                c.drawRoundRect(rect, 2, 2, cellLight);
                if (cellMotion) {
                    float wave = NativePanelPowerPack.wave(time, direction, i, edge);
                    if (wave > 0) {
                        cellWave.setColor(withAlpha(0xffffffff, Math.round(255 * wave)));
                        c.drawRoundRect(rect, 2, 2, cellWave);
                    }
                }
            }
            if (chargingSweep) {
                c.save();
                c.clipRect(pack.left, pack.top, pack.right, pack.bottom);
                c.translate(pack.left, pack.sweepTop(time));
                c.scale(pack.right - pack.left, pack.band);
                c.drawRect(0, 0, 1, 1, sweep);
                c.restore();
            }
        }

        // The shape and font metrics are local to the pack, independent of canvas scale and time.
        private void layoutBatteryLabel() {
            NativePanelPowerPack pack = layout.pack;
            labelX = pack.cx + (chargeMark ? pack.labelSize * .42f : 0);
            labelBaseline = pack.labelY - (label.ascent() + label.descent()) * .5f;
            captionBaseline = pack.captionY - (caption.ascent() + caption.descent()) * .5f;
            if (chargeMark) {
                float boltSize = pack.labelSize * .8f;
                float x = labelX - label.measureText(socLabel) * .5f - boltSize * .75f;
                float y = pack.labelY - boltSize * .5f;
                labelBolt.rewind();
                labelBolt.moveTo(x + boltSize * .62f, y);
                labelBolt.lineTo(x + boltSize * .12f, y + boltSize * .58f);
                labelBolt.lineTo(x + boltSize * .46f, y + boltSize * .58f);
                labelBolt.lineTo(x + boltSize * .34f, y + boltSize);
                labelBolt.lineTo(x + boltSize * .88f, y + boltSize * .40f);
                labelBolt.lineTo(x + boltSize * .54f, y + boltSize * .40f);
                labelBolt.close();
            }
        }

        private void batteryLabel(Canvas c, boolean charging, long time, boolean playing) {
            NativePanelPowerPack pack = layout.pack;
            if (pack.labelPlate) {
                fill(c, pack.cx - 44, pack.labelY - 15, pack.cx + 44, pack.labelY + 21, 8, 0xdb080f14);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(1);
                paint.setColor(0x73b4bdc5);
                c.drawRoundRect(rect, 8, 8, paint);
            }
            label.setStyle(Paint.Style.STROKE);
            label.setStrokeWidth(3);
            label.setColor(0x8c04090c);
            c.drawText(socLabel, labelX, labelBaseline, label);
            label.setStyle(Paint.Style.FILL);
            label.setColor(0xfff3f8fb);
            c.drawText(socLabel, labelX, labelBaseline, label);
            if (charging) {
                float glow = playing ? highlightPulse(time, 1600) : 1;
                label.setStyle(Paint.Style.STROKE);
                label.setStrokeWidth(1.5f);
                label.setColor(0x8c04090c);
                c.drawPath(labelBolt, label);
                label.setStyle(Paint.Style.FILL);
                label.setColor(withAlpha(0xff7cf571, 140 + Math.round(glow * 115)));
                c.drawPath(labelBolt, label);
            }
            c.drawText(packCaption, pack.cx, captionBaseline, caption);
        }

        private void chargingFloor(Canvas c, long time, boolean playing, float size) {
            float wave = playing ? NativeScenePowerMotion.breathe(NativeScenePowerMotion.phase(time, 2200)) : .5f;
            float radius = 159 * (.96f + .06f * wave);
            c.save();
            c.translate(175, 385);
            c.scale(radius, radius);
            c.drawCircle(0, 0, 1, floor);
            c.restore();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(5, 1.4f / size));
            paint.setColor(withAlpha(RECOVERY, 31 + Math.round(42 * wave)));
            c.drawCircle(175, 385, radius, paint);
            paint.setStrokeWidth(Math.max(2, .65f / size));
            paint.setColor(withAlpha(0xffb9ffaa, 133 + Math.round(109 * wave)));
            c.drawCircle(175, 385, radius, paint);
        }

        private void chargingPort(Canvas c, boolean filling, long time, boolean playing, float size) {
            Track outside = layout.charge[0];
            Track inside = layout.charge[1];
            outside.measure.getPosTan(0, position, null);
            float x = position[0], y = position[1];
            fill(c, x - 9, y - 4, x + 9, y + 22, 4, 0xfff6fff8);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2);
            paint.setColor(0xff2fb94f);
            c.drawRoundRect(rect, 4, 4, paint);
            paint.setStrokeWidth(3);
            c.drawLine(x + 2, y + 1, x - 3, y + 10, paint);
            c.drawLine(x - 3, y + 10, x + 3, y + 10, paint);
            c.drawLine(x + 3, y + 10, x - 2, y + 18, paint);
            inside.measure.getPosTan(0, position, null);
            x = position[0]; y = position[1];
            if (filling && playing) hub(c, x, y, RECOVERY, -1, time, size);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xfff6fff8);
            c.drawCircle(x, y, 12, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(RECOVERY);
            paint.setStrokeWidth(2.5f);
            c.drawCircle(x, y, 12, paint);
            paint.setColor(0xff1f9d45);
            paint.setStrokeWidth(2);
            paint.setStrokeCap(Paint.Cap.ROUND);
            c.drawLine(x - 4, y - 5, x - 4, y + 1, paint);
            c.drawLine(x + 4, y - 5, x + 4, y + 1, paint);
            c.drawLine(x - 5, y + 1, x + 5, y + 1, paint);
            c.drawLine(x, y + 1, x, y + 6, paint);
        }

        private void component(Canvas c, float[] box, int color, long time, float size, int period) {
            if (color == 0) return;
            float pulse = highlightPulse(time, period);
            rect.set(box[0], box[1], box[0] + box[2], box[1] + box[3]);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(withAlpha(color, 20 + Math.round(22 * pulse)));
            c.drawRoundRect(rect, 9, 9, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(withAlpha(color, 135 + Math.round(90 * pulse)));
            paint.setStrokeWidth(Math.max(6, 1.6f / size));
            c.drawRoundRect(rect, 9, 9, paint);
        }

        private void axle(Canvas c, Track[] tracks, int direction, int supplyColor, float phase, long time,
                          float size, int index, boolean playing) {
            int color = direction > 0 ? supplyColor : RECOVERY;
            for (Track track : tracks) motion(c, track, direction, color, phase, size, playing, false);
            for (int i = index; i < index + 4; i += 2) {
                float x = layout.hubs[i], y = layout.hubs[i + 1];
                float breath = highlightPulse(time, 2200);
                fill(c, x - 20, y - 54, x + 20, y + 55, 11, withAlpha(color, 20 + Math.round(30 * breath)));
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(5, 1.4f / size));
                paint.setColor(withAlpha(color, 20 + Math.round(24 * breath)));
                c.drawRoundRect(rect, 11, 11, paint);
                paint.setStrokeWidth(Math.max(2, .7f / size));
                paint.setColor(withAlpha(color, 52 + Math.round(54 * breath)));
                c.drawRoundRect(rect, 11, 11, paint);
                if (playing) hub(c, x, y, color, direction, time, size);
            }
        }

        private void hub(Canvas c, float x, float y, int color, int direction, long time, float size) {
            float phase = flowPhase(time, 1400);
            float fade = direction > 0 ? 1 - phase : phase;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(5, 1.3f / size));
            paint.setColor(withAlpha(color, Math.round(230 * fade)));
            c.drawCircle(x, y, Math.max(17, 2.8f / size) * NativeScenePowerMotion.hubScale(phase, direction), paint);
        }

        private Paint routeStroke() {
            Paint stroke = new Paint(paint);
            stroke.setStyle(Paint.Style.STROKE);
            stroke.setStrokeCap(Paint.Cap.ROUND);
            stroke.setStrokeJoin(Paint.Join.ROUND);
            return stroke;
        }

        private void motion(Canvas c, Track track, int direction, int color, float phase, float size,
                            boolean playing, boolean charge) {
            // The tracks share a palette and scale. Only their positions change with phase.
            if (routeSize == 0) {
                // The port and static chevrons inherit round ends after the first route.
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
            }
            if (size != routeSize || charge != routeCharge) {
                halo.setStrokeWidth(Math.max(charge ? 46 : 34, 2.5f / size));
                glow.setStrokeWidth(Math.max(charge ? 22 : 16, 2 / size));
                line.setStrokeWidth(Math.max(4, 1.05f / size));
                streak.setStrokeWidth(Math.max(9, 1.6f / size));
                routeSize = size;
            }
            if (color != routeColor || charge != routeCharge) {
                halo.setColor(withAlpha(color, charge ? 56 : 36));
                glow.setColor(withAlpha(color, charge ? 97 : 71));
                line.setColor(withAlpha(color, 195));
                streak.setColor(withAlpha(color, 237));
                head.setColor(color == ENGINE ? 0xfffff4e2 : 0xfff4fdff);
                routeColor = color;
                routeCharge = charge;
            }
            c.drawPath(track.path, halo);
            c.drawPath(track.path, glow);
            c.drawPath(track.path, charge && track == layout.charge[0] ? cableCore : line);
            if (!playing) paint.setStyle(Paint.Style.STROKE);
            float gap = Math.max(48, 12 / size);
            float offset = playing ? phase * gap : gap * .35f;
            for (float d = offset - gap; d < track.length; d += gap) {
                if (playing) comet(c, track, direction, d, size);
                else if (d >= 0) chevron(c, track, direction, d, size);
            }
        }

        private void comet(Canvas c, Track track, int direction, float start, float size) {
            float end = start + 18;
            if (end < 0) return;
            float first = Math.max(0, start), last = Math.min(track.length, end);
            if (direction < 0) {
                first = track.length - last;
                last = track.length - Math.max(0, start);
            }
            tail.rewind();
            if (track.measure.getSegment(first, last, tail, true)) {
                c.drawPath(tail, streak);
            }
            if (end <= track.length && track.measure.getPosTan(direction < 0 ? first : last, position, null)) {
                c.drawCircle(position[0], position[1], Math.max(6, 1f / size), head);
            }
        }

        private void chevron(Canvas c, Track track, int direction, float distance, float size) {
            if (!track.measure.getPosTan(distance, position, tangent)) return;
            float x = position[0], y = position[1], dx = tangent[0] * direction, dy = tangent[1] * direction;
            paint.setStrokeWidth(Math.max(3, .8f / size));
            paint.setColor(0xffedffff);
            c.drawLine(x, y, x - dx * 13 + dy * 7, y - dy * 13 - dx * 7, paint);
            c.drawLine(x, y, x - dx * 13 - dy * 7, y - dy * 13 + dx * 7, paint);
        }

        private void fill(Canvas c, float l, float t, float r, float b, float radius, int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            rect.set(l, t, r, b);
            c.drawRoundRect(rect, radius, radius, paint);
        }
        private static int withAlpha(int color, int alpha) { return (color & 0x00ffffff) | (alpha << 24); }
    }

    private static final class Track {
        final Path path = new Path();
        final PathMeasure measure;
        final float length;
        Track(float... points) {
            path.moveTo(points[0], points[1]);
            for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
            measure = new PathMeasure(path, false);
            length = measure.getLength();
        }
    }

    /** Geometry measured on the approved chassis files, in their 350 × 770 coordinate space. */
    private static final class Layout {
        final float[] battery, engine, frontMotor, rearMotor, hubs;
        final NativePanelPowerPack pack;
        final Shader[] supply = new Shader[NativePanelPowerPack.MODULES / 2];
        final Shader[] receive = new Shader[supply.length];
        final Track[] front, rear, ice, charge;
        final Track generator;
        private static final Track[] NONE = new Track[0];
        private static final float[] NO_MOTOR = new float[0];

        Layout(float[] battery, float[] engine, float[] frontMotor, float[] rearMotor, float[] hubs,
               Track[] front, Track[] rear, Track[] ice, Track generator, Track[] charge) {
            this.battery = battery; this.engine = engine; this.frontMotor = frontMotor; this.rearMotor = rearMotor;
            this.hubs = hubs; this.front = front; this.rear = rear; this.ice = ice;
            this.generator = generator; this.charge = charge;
            pack = new NativePanelPowerPack(battery);
            for (int i = 0; i < supply.length; i++) {
                float y = pack.cellY[i * 2];
                supply[i] = new LinearGradient(0, y, 0, y + pack.cellHeight, 0xff4fdcff, 0xff1287d6, Shader.TileMode.CLAMP);
                receive[i] = new LinearGradient(0, y, 0, y + pack.cellHeight, 0xff7cf571, 0xff2fb94f, Shader.TileMode.CLAMP);
            }
        }

        static Layout of(String variant) {
            switch (variant) {
                case "phev34": return AWD;
                case "hev2": return HEV;
                default: return PHEV;
            }
        }

        private static final Layout PHEV = new Layout(box(112.5f, 303.4f, 128.2f, 162.3f), box(184.3f, 147.7f, 54.4f, 73.8f),
                box(124.1f, 149.6f, 56.3f, 62.2f), NO_MOTOR,
                box(283.4f, 184.6f, 67.8f, 184.6f, 283.4f, 588.4f, 67.8f, 588.4f),
                tracks(new Track(155.2f,303.4f,155.2f,260.3f,153.2f,211.8f),
                        new Track(180.4f,182.6f,258.1f,183.4f), new Track(124.1f,182.6f,96.9f,183.4f)),
                NONE, tracks(new Track(238.7f,192.3f,258.1f,192.3f), new Track(184.3f,192.3f,96.9f,192.3f)),
                new Track(211.5f,221.5f,211.5f,264.2f,211.5f,303.4f),
                tracks(new Track(320,700,320,565,304,540), new Track(304,540,274,540,274,460,241,460)));
        private static final Layout AWD = new Layout(box(93.6f,279.1f,150.4f,238.9f), box(171.2f,143,60.9f,63.7f),
                box(114.7f,143.8f,49.8f,73.6f), box(140.6f,571.7f,63.6f,63.7f),
                box(281.8f,178.4f,61,178.4f,281.8f,591.6f,61,591.6f),
                tracks(new Track(142.6f,279.1f,142.6f,247.3f,139.8f,217.4f), new Track(164.5f,177.6f,256,178.4f), new Track(114.7f,177.6f,86.9f,178.4f)),
                tracks(new Track(172.4f,518,172.4f,545.8f,172.4f,571.7f), new Track(204.2f,592.4f,257.2f,591.6f), new Track(140.6f,592.4f,86.9f,591.6f)),
                tracks(new Track(232.1f,186.8f,257.2f,186.8f), new Track(171.2f,186.8f,86.9f,186.8f)),
                new Track(198.3f,206.7f,198.3f,247.3f,198.3f,279.1f),
                tracks(new Track(318,690,318,570,300,548), new Track(300,548,274,548,274,506,244,506)));
        private static final Layout HEV = new Layout(box(150.7f,454.5f,61.1f,65.2f), box(185.2f,144.9f,55,70.1f),
                box(134.1f,150.6f,47.3f,56.8f), NO_MOTOR,
                box(283.8f,182.8f,69.6f,183.6f,283.8f,582.7f,67.8f,582.7f),
                tracks(new Track(160.6f,454.5f,131.8f,440.5f,131,328.7f,149.2f,239.6f,154.9f,207.4f),
                        new Track(181.4f,180.1f,255.3f,181.7f), new Track(134.1f,180.1f,100,181.7f)),
                NONE, tracks(new Track(240.2f,190.4f,255.3f,190.4f), new Track(185.2f,190.4f,100,190.4f)),
                new Track(202.3f,215,228.1f,241.5f,228.1f,440.5f,194.7f,454.5f), NONE);
        private static float[] box(float... coordinates) { return coordinates; }
        private static Track[] tracks(Track... paths) { return paths; }
    }
}
