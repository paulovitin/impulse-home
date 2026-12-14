package com.havalh6.viewer;

import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

final class NativePanelRange {
    static final String DISTANCE = "h6_range_unit";
    static final String SOURCE = "h6_range_source_mode";
    static final String STYLE = "h6_range_card_style";
    static final String WIDE = "h6_range_popup_wide";
    static final String AUX_V = "car.basic.battery_voltage";
    static final String AUX_SOC = "car.basic.battery_power_level";
    static final String CHARGING = "car.ev_info.charging_state";
    private static final JSONArray DEMO_CYCLES = parseCycles("[{\"soc0\":92,\"lastSoc\":44,\"evKm\":85.6,\"km\":93,\"oem0\":146,\"hist0\":131,"
            + "\"points\":[[0,92,0,0],[1,84,14,16],[2,76,29,31],[3,68,43,47],[4,60,57,62],[5,52,71,78],[6,44,86,93]]},"
            + "{\"soc0\":95,\"lastSoc\":16,\"evKm\":118,\"oem0\":148,\"hist0\":131,\"end\":\"depleted\",\"lastOem\":0,\"lastHist\":2},"
            + "{\"soc0\":88,\"lastSoc\":44,\"evKm\":71,\"oem0\":139,\"hist0\":122,\"end\":\"charge\",\"lastOem\":58,\"lastHist\":49}]");

    private NativePanelRange() {}

    static long nextAlternateDelay(long wallMs) {
        long phase = wallMs % NativePanelRangeModel.ALT_INTERVAL_MS;
        return phase < 0 ? -phase : NativePanelRangeModel.ALT_INTERVAL_MS - phase;
    }

    static void build(NativePanels.Panel p) {
        p.watch(NativePanels.SOC, NativePanels.EV_RANGE, NativePanels.FUEL_RANGE, NativePanels.FUEL_LEVEL, AUX_V, AUX_SOC, CHARGING);
        p.timed = true;
        if (p.popup) NativePanelRangePopup.build(p);
        else NativePanelRangeWidget.build(p);
    }

    static String previous(JSONArray cycles, boolean miles) {
        if (cycles == null || cycles.length() < 2) return "";
        StringBuilder result = new StringBuilder("CICLOS ANTERIORES");
        SimpleDateFormat day = new SimpleDateFormat("dd/MM", Locale.ROOT);
        for (int i = 1; i < Math.min(4, cycles.length()); i++) {
            JSONObject cycle = cycles.optJSONObject(i);
            if (cycle == null) continue;
            long start = cycle.optLong("id", 0);
            double distance = NativePanelRangeModel.distanceInUnit(cycle.optDouble("evKm"), miles);
            result.append('\n').append(NativePanelGlance.joined(start > 0 ? day.format(new Date(start)) : "",
                    socRange(cycle.optDouble("soc0"), cycle.optDouble("lastSoc")),
                    NativePanelData.format(distance, 0) + (miles ? " MI em EV" : " KM em EV"),
                    cycleStatus(cycle.optString("end")), forecastError(cycle, "Hist. ", "hist0", "lastHist"),
                    forecastError(cycle, "Veíc. ", "oem0", "lastOem")));
        }
        return result.toString();
    }

    private static String cycleStatus(String end) {
        switch (end) {
            case "depleted": return "Esgotou";
            case "charge": return "Recarregou";
            case "gap": return "Incompleto";
            default: return "Em andamento";
        }
    }

    private static String forecastError(JSONObject cycle, String label, String initial, String remaining) {
        double error = NativePanelRangeForecast.forecastError(cycle, initial, remaining);
        if (!NativePanelData.finite(error)) return "";
        String approximate = "depleted".equals(cycle.optString("end")) ? "" : "≈";
        return label + approximate + difference(error);
    }

    private static String difference(double error) {
        if (!NativePanelData.finite(error)) return NativePanelData.DASH;
        return (error >= 0 ? "+" : "−") + Math.abs(Math.round(error * 100)) + "%";
    }

    private static String socRange(double start, double end) {
        return NativePanelData.limit(start, 0, "%") + " → " + NativePanelData.limit(end, 0, "%");
    }

    static final class ForecastSection {
        final NativePanels ui;
        final LinearLayout root;
        final Forecast chart;
        final TextView details, legend, past;
        final ForecastStat burn, projection, recharges;
        private JSONArray shownCycles;
        private JSONObject shownCycle;
        private String shownUnit = "";
        private int shownAccent, shownOutline;
        private double shownRating = Double.NaN;

        ForecastSection(NativePanels.Panel p, LinearLayout root) {
            ui = p.ui;
            this.root = root;
            int pad = ui.dp(13);
            root.setPadding(pad, pad, pad, pad);

            root.addView(p.text("PREVISÃO × REAL · BATERIA", 11, true));
            details = p.text("", 12, true);
            root.addView(details);
            LinearLayout stats = new LinearLayout(ui.context);
            stats.setBaselineAligned(false);
            root.addView(stats);
            burn = new ForecastStat(p, stats, "CONSUMO REAL");
            projection = new ForecastStat(p, stats, "PROJEÇÃO 100%");
            recharges = new ForecastStat(p, stats, "MÉDIA / RECARGA");
            chart = new Forecast(ui);
            root.addView(chart, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, ui.dp(164)));
            legend = p.text("Bateria real · Tendência · Histórico · Veículo", 11, true);
            root.addView(legend);
            past = p.text("", 11, true);
            root.addView(past);
        }

        void update(Snapshot s) {
            boolean simulated = ui.demo();
            JSONArray cycles = simulated ? DEMO_CYCLES : ui.rangeData.cycles;
            JSONObject cycle = cycles == null ? null : cycles.optJSONObject(0);
            boolean charging = simulated || NativePanelRangeForecast.charging(ui.fresh(CHARGING) ? ui.read(CHARGING) : null,
                    ui.fresh(NativePanels.FLOW) ? ui.read(NativePanels.FLOW) : null, s.ratedEvKm > 0);
            NativePanelRangeForecast model = chart.update(cycle, s.unit, charging);
            int accent = ui.accent(), outline = ui.outline();
            if (shownCycles == cycles && shownCycle == cycle && shownUnit.equals(s.unit) && shownAccent == accent
                    && shownOutline == outline && Double.compare(shownRating, s.ratedEvKm) == 0) return;
            shownCycles = cycles;
            shownCycle = cycle;
            shownUnit = s.unit;
            shownAccent = accent;
            shownOutline = outline;
            shownRating = s.ratedEvKm;
            root.setBackground(NativePanelRangePopup.surface(ui));
            burn.theme(outline);
            projection.theme(outline);
            recharges.theme(outline);
            NativePanelRangeForecast.History history = new NativePanelRangeForecast.History(cycles);
            recharges.update(s.distanceWithUnit(history.perCharge, " REAL"), socRange(history.socStart, history.socEnd),
                    NativePanelData.limit(history.socUsed, 0, "% usado") + "\n100% eq. " + s.distanceWithUnit(history.fullCharge, ""));
            boolean hasData = model != null && model.hasData();
            chart.setVisibility(hasData ? View.VISIBLE : View.GONE);
            legend.setVisibility(hasData ? View.VISIBLE : View.GONE);
            double ratedDifference = model == null ? Double.NaN : model.ratedDifference(s.ratedEvKm);
            if (model == null) {
                ui.text(details, simulated ? NativePanels.DEMO : "Nenhum ciclo registrado desde uma recarga.");
                burn.update(NativePanelData.DASH, socRange(Double.NaN, Double.NaN), NativePanelData.DASH);
                projection.update(NativePanelData.DASH, ratedComparison(Double.NaN, s), "Ciclo " + NativePanelData.DASH);
            }
            else {
                SpannableStringBuilder keys = new SpannableStringBuilder();
                if (model.measured) drawKey(keys, "Bateria real", accent);
                if (model.hasTrend()) drawKey(keys, "Tendência " + s.distance(model.trend) + " " + s.unit, Forecast.TREND);
                if (model.history > 0) drawKey(keys, "Histórico " + s.distance(model.history) + " " + s.unit, NativePanels.REGEN_COLOR);
                if (model.vehicle > 0) drawKey(keys, "Veículo " + s.distance(model.vehicle) + " " + s.unit, NativePanels.FUEL_COLOR);
                legend.setText(keys);
                ui.text(details, simulated ? NativePanels.DEMO : cycleStatus(cycle.optString("end")));
                burn.update(s.distanceWithUnit(model.evKm, " EV"), socRange(model.socStart, model.socEnd),
                        NativePanelData.limit(model.socUsed, 0, "% usado") + "\n" + NativePanelData.limit(
                                s.distanceValue(model.kmPerPercent), 2, s.miles ? " mi/%" : " km/%"));
                projection.update(s.distanceWithUnit(model.fullCharge, ""), ratedComparison(ratedDifference, s),
                        "Ciclo " + s.distanceWithUnit(model.trend, ""));
            }
            projection.context.setTextColor(comparisonColor(ratedDifference));
            String previous = previous(cycles, s.miles);
            past.setVisibility(previous.isEmpty() ? View.GONE : View.VISIBLE);
            ui.text(past, previous);
        }

        private String ratedComparison(double error, Snapshot s) {
            return s.ratedEvKm > 0 ? difference(error) + " vs " + s.distanceWithUnit(s.ratedEvKm, "")
                    : "Referência da versão " + NativePanelData.DASH;
        }

        private int comparisonColor(double error) {
            if (!NativePanelData.finite(error)) return ui.muted();
            if (error >= 0) return ui.night() ? 0xff4ade80 : 0xff146637;
            if (error >= -.10) return ui.night() ? 0xfffde047 : 0xff805300;
            return ui.night() ? 0xffffa3a3 : 0xffaf2737;
        }

        private void drawKey(SpannableStringBuilder keys, String label, int color) {
            if (keys.length() > 0) keys.append("  ·  ");
            int start = keys.length();
            keys.append("━");
            keys.setSpan(new ForegroundColorSpan(color), start, keys.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            keys.append(' ').append(label);
        }
    }

    private static final class ForecastStat {
        private final NativePanels ui;
        private final LinearLayout card;
        private final TextView value, context, detail;

        ForecastStat(NativePanels.Panel p, LinearLayout row, String title) {
            ui = p.ui;
            card = new LinearLayout(ui.context);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(ui.dp(8), ui.dp(5), ui.dp(8), ui.dp(5));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
            params.setMargins(ui.dp(2), ui.dp(5), ui.dp(2), ui.dp(4));
            row.addView(card, params);
            card.addView(p.text(title, 10, true));
            value = p.text("", 19, false);
            card.addView(value);
            context = p.text("", 11, false);
            card.addView(context);
            detail = p.text("", 10, true);
            card.addView(detail);
        }

        void theme(int outline) { card.setBackground(ui.box(ui.inset(), outline, 8)); }

        void update(String main, String caption, String description) {
            ui.text(value, main);
            ui.text(context, caption);
            ui.text(detail, description);
        }
    }

    static final class Snapshot {
        final String unit, source;
        final boolean demo, gauge, alternate, history, miles;
        final double total, ev, fuel, soc, level, auxV, auxSoc, historicalEv;
        final double capacity, tankCapacity, ratedEvKm;
        final double evEfficiency, fuelEfficiency;

        Snapshot(NativePanels ui) {
            boolean any = ui.known(NativePanels.EV_RANGE) || ui.known(NativePanels.FUEL_RANGE) || ui.known(NativePanels.SOC);
            demo = ui.demo() && !any;
            miles = ui.preference(DISTANCE, "km").equals("mi");
            unit = miles ? "MI" : "KM";
            gauge = ui.preference(STYLE, "linear").equals("gauge");
            soc = demo ? 64 : NativePanelData.percent(read(ui, NativePanels.SOC));
            double fuelLevel = demo ? 88 : NativePanelData.percent(fresh(ui, NativePanels.FUEL_LEVEL));
            double reportedEv = demo ? 42 : read(ui, NativePanels.EV_RANGE);
            double reportedFuel = demo ? 510 : read(ui, NativePanels.FUEL_RANGE);
            String selectedMode = ui.preference(SOURCE, "oem");
            alternate = "alt".equals(selectedMode);
            history = NativePanelRangeModel.usesHistory(selectedMode, System.currentTimeMillis());
            double recordedEv = demo ? NativePanelDemoTrips.Efficiency.EV : ui.rangeData.evKmKwh;
            double recordedFuel = demo ? NativePanelDemoTrips.Efficiency.FUEL : ui.rangeData.fuelKmL;
            String selectedTrim = ui.preference("modelTrim", "phev34");
            String reportedTrim = ui.read("app.viewer.model").trim().toLowerCase(Locale.ROOT);
            NativePanelRangeModel.Spec rated = NativePanelRangeModel.knownSpec(reportedTrim.isEmpty() ? selectedTrim : reportedTrim);
            ratedEvKm = rated == null || rated.ratedEvKm <= 0 ? Double.NaN : rated.ratedEvKm;
            NativePanelRangeModel.Spec spec = rated == null ? NativePanelRangeModel.spec(selectedTrim) : rated;
            capacity = spec.batteryKwh;
            tankCapacity = spec.tankLitres;
            boolean socFresh = demo || current(ui, NativePanels.SOC);
            boolean evFresh = demo || current(ui, NativePanels.EV_RANGE);
            boolean fuelFresh = demo || current(ui, NativePanels.FUEL_RANGE);
            NativePanelRangeModel.Estimate estimate = NativePanelRangeModel.estimate(spec, history, socFresh ? soc : Double.NaN,
                    fuelLevel, reportedEv, reportedFuel, recordedEv, recordedFuel);
            ev = estimate.ev;
            fuel = estimate.fuel;
            total = estimate.total;
            level = estimate.tankLevel;
            evEfficiency = NativePanelRangeModel.referenceEvEfficiency(spec, recordedEv);
            fuelEfficiency = NativePanelRangeModel.referenceFuelEfficiency(spec, recordedFuel,
                    fuelFresh ? reportedFuel : Double.NaN, level);
            historicalEv = estimate.historyEv;
            double twelve = demo ? 14.4 : auxiliary(ui, AUX_V);
            auxV = twelve > 5 && twelve < 20 ? twelve : Double.NaN;
            auxSoc = demo ? 100 : NativePanelRangeModel.auxiliaryPercent(auxV, NativePanelData.percent(auxiliary(ui, AUX_SOC)));
            boolean live = socFresh && fuelFresh && (spec.ratedEvKm == 0 || evFresh)
                    && NativePanelData.finite(soc) && NativePanelData.finite(reportedFuel)
                    && (spec.ratedEvKm == 0 || NativePanelData.finite(reportedEv));
            boolean anyFresh = socFresh && NativePanelData.finite(soc) || evFresh && NativePanelData.finite(reportedEv)
                    || fuelFresh && NativePanelData.finite(reportedFuel) || NativePanelData.finite(fuelLevel);
            source = demo ? NativePanels.DEMO
                    : !NativePanelData.finite(total) ? (any ? "AUTONOMIA INDISPONÍVEL" : "SEM SINAL DE AUTONOMIA")
                    : !anyFresh ? "DESATUALIZADO · AUTONOMIA DO VEÍCULO"
                    : estimate.historical ? "ESTIMATIVA · HISTÓRICO DE CONSUMO"
                    : estimate.estimated ? "ESTIMATIVA · REFERÊNCIA DO MODELO"
                    : live ? "VEÍCULO · AUTONOMIA AO VIVO" : "PARCIAL · AUTONOMIA DO VEÍCULO";
        }
        // Range and pack readings may remain unchanged while the vehicle bus is active.
        private static boolean current(NativePanels ui, String key) {
            return ui.fresh(key) || ui.latchedLive(key);
        }

        static double reading(String raw) {
            // Match the range card's _carNumber. The first field of a pair is not the value.
            String text = raw == null ? "" : raw.trim();
            double value = text.startsWith("{") ? NativePanelData.carNumber(text) : NativePanelData.number(text);
            return value >= 0 ? value : Double.NaN;
        }

        private static double read(NativePanels ui, String key) { return reading(ui.read(key)); }
        private static double fresh(NativePanels ui, String key) {
            return current(ui, key) ? read(ui, key) : Double.NaN;
        }
        private static double auxiliary(NativePanels ui, String key) {
            return current(ui, key) ? NativePanelData.number(ui.read(key)) : Double.NaN;
        }
        double distanceValue(double km) { return NativePanelRangeModel.distanceInUnit(km, miles); }
        String distance(double km) { return NativePanelData.format(distanceValue(km), 0); }
        String distanceWithUnit(double km, String suffix) { return NativePanelData.limit(distanceValue(km), 0, " " + unit + suffix); }
        String resource(boolean electric) {
            double max = electric ? capacity : tankCapacity;
            double percent = electric ? soc : level;
            String suffix = electric ? " kWh" : " L";
            return NativePanelData.finite(max) && NativePanelData.finite(percent)
                    ? NativePanelData.limit(max * percent / 100, 1, suffix) + " / " + NativePanelData.limit(max, 1, suffix) : "";
        }
        String efficiency(NativePanels ui, boolean electric) {
            if (electric) {
                boolean perKwh = ui.preference("h6_energy_ev_unit", "kwh100").equals("kmkwh");
                return NativePanelData.limit(perKwh ? evEfficiency : 100 / evEfficiency, 1, perKwh ? " km/kWh" : " kWh/100 km");
            }
            boolean per100 = ui.preference("h6_energy_fuel_unit", "kml").equals("l100");
            return NativePanelData.limit(per100 ? 100 / fuelEfficiency : fuelEfficiency, 1, per100 ? " L/100 km" : " km/L");
        }
        String soc() { return NativePanelData.limit(soc, 0, "%"); }
        String level() { return NativePanelData.limit(level, 0, "%"); }
        String auxText() {
            String volts = NativePanelData.limit(auxV, 1, " V");
            return NativePanelData.finite(auxSoc) ? NativePanelData.limit(auxSoc, 0, "%") + " · " + volts : volts;
        }
        String auxState() {
            if (!NativePanelData.finite(auxV)) return "unavailable";
            if (auxV >= 13.4) return "charging";
            if (auxV >= 12.3) return "healthy";
            return auxV >= 11.8 ? "low" : "critical";
        }
    }

    static final class Data {
        double evKmKwh = Double.NaN;
        double fuelKmL = Double.NaN;
        JSONArray cycles;
        private long totalsAt, cyclesAt, reportAt;
        private boolean loadingTotals, loadingCycles;
        private boolean reported;

        void load(NativePanels ui, boolean forecast) {
            TripBridge bridge = ui.host.trips();
            if (bridge == null) return;
            long now = SystemClock.elapsedRealtime();
            if (!loadingTotals && (totalsAt == 0 || now - totalsAt >= 20_000)) {
                loadingTotals = true;
                ui.worker(() -> parse(bridge.getTotals()), value -> {
                    totalsAt = SystemClock.elapsedRealtime();
                    loadingTotals = false;
                    if (value == null) return;
                    double km = value.optDouble("km");
                    double ev = value.optDouble("evKm");
                    double out = value.optDouble("kwhOut", 0);
                    double in = value.optDouble("kwhIn", 0);
                    double litres = value.optDouble("fuelL", 0);
                    double nextEv = NativePanelRangeModel.evEfficiency(km, ev, out, in);
                    double nextFuel = NativePanelRangeModel.fuelEfficiency(km, ev, litres);
                    boolean changed = Double.compare(nextEv, evKmKwh) != 0 || Double.compare(nextFuel, fuelKmL) != 0;
                    evKmKwh = nextEv;
                    fuelKmL = nextFuel;
                    if (changed) {
                        ui.invalidatePanels();
                        ui.host.onPanelChanged();
                    }
                    report(ui);
                });
            }
            if (!forecast || loadingCycles || cyclesAt != 0 && now - cyclesAt < 20_000) return;
            loadingCycles = true;
            ui.worker(() -> parseCycles(bridge.getRangeCycles(8)), value -> {
                cycles = value;
                cyclesAt = SystemClock.elapsedRealtime();
                loadingCycles = false;
                ui.invalidatePanels();
            });
        }

        void report(NativePanels ui) {
            TripBridge bridge = ui.host.trips();
            if (bridge == null) return;
            if (ui.demo() || !ui.fresh(NativePanels.SOC) || !NativePanelData.finite(evKmKwh)) {
                clearForecast(bridge);
                return;
            }
            long now = SystemClock.elapsedRealtime();
            if (reportAt != 0 && now - reportAt < 15_000) return;
            Snapshot data = new Snapshot(ui);
            if (!NativePanelData.finite(data.historicalEv) || !NativePanelData.finite(data.soc)) {
                clearForecast(bridge);
                return;
            }
            reportAt = now;
            reported = true;
            bridge.setRangeForecast(Double.toString(data.historicalEv), Double.toString(data.soc));
        }

        private void clearForecast(TripBridge bridge) {
            if (!reported) return;
            reported = false;
            bridge.setRangeForecast("", "");
        }
    }

    static JSONObject parse(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        try { return new JSONObject(raw); }
        catch (org.json.JSONException ignored) { return null; }
    }

    private static JSONArray parseCycles(String raw) {
        if (raw == null || raw.isEmpty()) return null;
        try { return new JSONArray(raw); }
        catch (org.json.JSONException ignored) { return null; }
    }

    private static final class Forecast extends View {
        private static final int TREND = 0xff38bdf8;
        private static final int CHARGE_LINE = 0xff22c55e;
        private static final String CHART_LABEL = "Bateria real versus previsões do início do ciclo";
        final NativePanels ui;
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path samples = new Path();
        private final RectF plot = new RectF();
        private final Path area = new Path();
        private final RectF tag = new RectF();
        private List<NativePanelRangeForecast.Marker> markers = Collections.emptyList();
        private float tagWidth;
        private final DashPathEffect dash;
        private JSONObject cycle;
        private NativePanelRangeForecast model;
        private String unit = "";
        private String axis = "";
        private double chargeKm = Double.NaN;
        private int accent, outline;

        Forecast(NativePanels ui) {
            super(ui.context);
            this.ui = ui;
            dash = new DashPathEffect(new float[]{ui.dp(5), ui.dp(4)}, 0f);
            setContentDescription(CHART_LABEL);
        }

        NativePanelRangeForecast update(JSONObject value, String distanceUnit, boolean charging) {
            boolean changed = cycle != value;
            if (changed) {
                cycle = value;
                model = value == null ? null : new NativePanelRangeForecast(value);
                rebuild();
            }
            int nextAccent = ui.accent(), nextOutline = ui.outline();
            double nextCharge = model == null ? Double.NaN : model.chargingMarker(charging);
            if (changed || !unit.equals(distanceUnit) || accent != nextAccent || outline != nextOutline
                    || Double.compare(chargeKm, nextCharge) != 0) {
                unit = distanceUnit;
                accent = nextAccent;
                outline = nextOutline;
                double scale = NativePanelRangeModel.distanceInUnit(1, "MI".equals(unit));
                axis = model == null ? "" : NativePanelData.format(model.axisKm * scale, 0) + " " + unit;
                chargeKm = nextCharge;
                markers = model == null ? Collections.emptyList() : model.markers(charging, unit);
                positionMarkers();
                StringBuilder label = new StringBuilder(CHART_LABEL);
                // Keep the spoken order stable as distance estimates cross on the plot.
                for (NativePanelRangeForecast.Guide guide : NativePanelRangeForecast.Guide.values()) {
                    for (NativePanelRangeForecast.Marker m : markers) {
                        if (m.guide == guide) label.append(" · ").append(guide.title).append(' ').append(m.distance);
                    }
                }
                setContentDescription(label.toString());
                invalidate();
            }
            return model;
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            plot.set(ui.dp(34), ui.dp(12), w - ui.dp(8), h - ui.dp(18));
            rebuild();
            positionMarkers();
        }

        private void positionMarkers() {
            if (model == null || plot.isEmpty()) return;
            tagWidth = Math.min(plot.width(), ui.dp(72));
            model.position(markers, plot.width(), tagWidth, ui.dp(4));
        }

        private void rebuild() {
            samples.rewind();
            area.rewind();
            if (model == null || plot.isEmpty()) return;
            for (int i = 0; i < model.km.length; i++) {
                if (!model.sampleValid(i)) continue;
                float x = x(model.km[i]), y = y(model.soc[i]);
                if (i > 0 && model.sampleValid(i - 1)) {
                    samples.lineTo(x, y);
                    area.lineTo(x, y);
                } else {
                    samples.moveTo(x, y);
                    area.moveTo(x, plot.bottom);
                    area.lineTo(x, y);
                }
                if (i + 1 == model.km.length || !model.sampleValid(i + 1)) {
                    area.lineTo(x, plot.bottom);
                    area.close();
                }
            }
        }

        @Override protected void onDraw(Canvas c) {
            if (model == null || plot.isEmpty()) return;
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(outline);
            paint.setStrokeWidth(ui.dp(1));
            for (int i = 0; i <= 4; i++) {
                float row = plot.top + plot.height() * i / 4f;
                c.drawLine(plot.left, row, plot.right, row, paint);
            }
            paint.setColor(ui.muted());
            paint.setTextSize(ui.dp(10));
            paint.setTextAlign(Paint.Align.RIGHT);
            c.drawText("100%", plot.left - ui.dp(4), plot.top + ui.dp(4), paint);
            c.drawText("50%", plot.left - ui.dp(4), plot.centerY() + ui.dp(4), paint);
            c.drawText("0%", plot.left - ui.dp(4), plot.bottom, paint);
            c.drawText(axis, plot.right, getHeight() - ui.dp(3), paint);
            paint.setTextAlign(Paint.Align.LEFT);
            c.drawText("0", plot.left, getHeight() - ui.dp(3), paint);

            paint.setColor((accent & 0x00ffffff) | 0x1f000000);
            c.drawPath(area, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(ui.dp(2));
            paint.setPathEffect(dash);
            if (NativePanelRangeModel.finite(model.socStart)) {
                diagonal(c, 0, model.socStart, model.vehicle, NativePanels.FUEL_COLOR);
                diagonal(c, 0, model.socStart, model.history, NativePanels.REGEN_COLOR);
            }
            if (model.hasTrend()) diagonal(c, model.totalKm, model.socEnd, model.trend, TREND);
            paint.setPathEffect(null);
            paint.setColor(accent);
            c.drawPath(samples, paint);
            // Draw all guides before any labels so a nearby line never crosses a tag.
            paint.setPathEffect(dash);
            for (int i = 0; i < markers.size(); i++) {
                NativePanelRangeForecast.Marker m = markers.get(i);
                float x = x(m.km);
                paint.setColor(markerColor(m.guide));
                paint.setStrokeWidth(ui.dp(m.guide == NativePanelRangeForecast.Guide.CHARGE ? 2 : 1));
                c.drawLine(x, plot.top + ui.dp(28 * (m.row + 1)), x, plot.bottom, paint);
            }
            paint.setPathEffect(null);
            paint.setStrokeWidth(ui.dp(1));
            for (int i = 0; i < markers.size(); i++) drawMarker(c, markers.get(i));
        }

        private int markerColor(NativePanelRangeForecast.Guide guide) {
            switch (guide) {
                case HISTORY: return NativePanels.REGEN_COLOR;
                case VEHICLE: return NativePanels.FUEL_COLOR;
                case TREND: return TREND;
                default: return CHARGE_LINE;
            }
        }

        private void drawMarker(Canvas c, NativePanelRangeForecast.Marker marker) {
            float left = plot.left + marker.left;
            float top = plot.top + ui.dp(2 + marker.row * 28);
            tag.set(left, top, left + tagWidth, top + ui.dp(26));
            int color = markerColor(marker.guide);
            float radius = ui.dp(4);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(ui.night() ? 0xff14212d : 0xfff6fafc);
            c.drawRoundRect(tag, radius, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(color);
            c.drawRoundRect(tag, radius, radius, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(ui.night() ? 0xffeef6fd : 0xff162331);
            paint.setTextAlign(Paint.Align.CENTER);
            int save = c.save();
            c.clipRect(tag);
            paint.setTextSize(ui.dp(9));
            c.drawText(marker.guide.title, tag.centerX(), top + ui.dp(10), paint);
            paint.setTextSize(ui.dp(12));
            c.drawText(marker.distance, tag.centerX(), top + ui.dp(23), paint);
            c.restoreToCount(save);
        }

        private void diagonal(Canvas c, double start, double soc, double end, int color) {
            if (!(end > start)) return;
            paint.setColor(color);
            c.drawLine(x(start), y(soc), x(end), plot.bottom, paint);
        }

        private float x(double km) { return plot.left + (float) (model.x(km) * plot.width()); }
        private float y(double soc) { return plot.top + (float) (NativePanelRangeForecast.y(soc) * plot.height()); }
    }
}
