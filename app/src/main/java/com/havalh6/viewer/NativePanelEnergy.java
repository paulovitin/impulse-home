package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.text.TextUtils;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

final class NativePanelEnergy {
    static final String FUEL_INSTANT = "car.basic.instant_fuel_consumption";
    static final String FUEL_UNIT = "h6_energy_fuel_unit";
    static final String EV_UNIT = "h6_energy_ev_unit";
    private static final String FUEL_BASIS = "h6_energy_fuel_basis";
    private static final String MAP_HALTS = "h6_energy_halts";
    private static final String WIDE_POPUP = "h6_energy_popup_wide";

    private NativePanelEnergy() {}

    private static NativePanelEnergyChart.Span configuredSpan(NativePanels ui) {
        return NativePanelEnergyChart.Span.parse(ui.preference(NativePanelEnergyChart.SPAN_KEY, ""),
                "1".equals(ui.preference(WIDE_POPUP, "0")));
    }

    private static NativePanelEnergyChart.Density configuredDensity(NativePanels ui) {
        return NativePanelEnergyChart.Density.parse(ui.preference(NativePanelEnergyChart.DENSITY_KEY, "high"));
    }

    static void build(NativePanels.Panel p) {
        p.watch("car.ev_info.", FUEL_INSTANT, NativePanels.FUEL_LEVEL, NativePanels.FLOW, NativePanels.SPEED);
        p.timed = true;
        if (p.popup || p.columns >= 4 && p.rows >= 2) {
            new Workspace(p).attach();
            p.openOnTap("consumption");
        } else new Glance(p);
    }

    private static final class Glance {
        private final NativePanels.Panel panel;
        private final NativePanels ui;
        private final NativePanelEnergyWidgetLayout layout;
        private final TextView source, fuelNow, evNow, tripTitle, tripMeta, distance, fuelTrip, evTrip;
        private final TextView gasoline, batteryUsed, recovered;
        private final LiveChart chart;
        private final TextView chartTitle;
        private final TextView tankLabel, batteryLabel;
        private final LevelView tank, battery;
        private final TextView[] wideUnits;
        private final LinearLayout[] wideTiles;
        private int wideTileFill;
        private boolean fuelOff;

        Glance(NativePanels.Panel panel) {
            this.panel = panel;
            ui = panel.ui;
            layout = NativePanelEnergyWidgetLayout.of(panel.columns, panel.rows);
            boolean wide = layout == NativePanelEnergyWidgetLayout.WIDE;
            if (wide) panel.setPadding(ui.dp(11), ui.dp(10), ui.dp(11), ui.dp(10));
            if (panel.compact) {
                panel.title("Consumo");
                source = panel.single("", 8, true);
            } else {
                LinearLayout heading = panel.row();
                TextView title = panel.text("CONSUMO", 11, true);
                title.setLetterSpacing(.095f);
                if (wide) {
                    heading.setMinimumHeight(ui.dp(20));
                    heading.setGravity(Gravity.CENTER_VERTICAL);
                    title.setTextSize(10);
                    title.setLetterSpacing(.14f);
                    title.setTypeface(NativeFonts.of("sans-serif-medium", Typeface.NORMAL));
                }
                heading.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
                source = panel.text("", 9, true);
                heading.addView(source, new LinearLayout.LayoutParams(-2, -2));
                panel.space(6);
            }

            LinearLayout instant = group(LinearLayout.HORIZONTAL);
            if (panel.compact || wide) instant.setGravity(Gravity.CENTER_VERTICAL);
            int instantSize = wide ? 24 : panel.compact ? 13 : 20;
            fuelNow = value(instant, "COMBUSTÍVEL", instantSize);
            evNow = value(instant, "ELÉTRICO", instantSize);
            LinearLayout trip = group(LinearLayout.VERTICAL);
            tripTitle = panel.text("", panel.compact ? 9 : 10, true);
            tripMeta = panel.compact ? null : panel.text("", 9, true);
            if (wide) {
                trip.setGravity(Gravity.CENTER_VERTICAL);
                LinearLayout header = group(LinearLayout.HORIZONTAL);
                header.setGravity(Gravity.CENTER_VERTICAL);
                tripTitle.setSingleLine(true);
                tripTitle.setEllipsize(TextUtils.TruncateAt.END);
                tripTitle.setLetterSpacing(.09f);
                tripMeta.setSingleLine(true);
                tripMeta.setGravity(Gravity.END);
                tripMeta.setTextSize(10);
                tripMeta.setPaddingRelative(ui.dp(4), 0, 0, 0);
                header.addView(tripTitle, new LinearLayout.LayoutParams(0, -2, 1));
                header.addView(tripMeta, new LinearLayout.LayoutParams(-2, -2));
                append(trip, header, 0);
            } else {
                append(trip, tripTitle, 0);
                if (tripMeta != null) append(trip, tripMeta, 2);
            }
            LinearLayout tripMetrics = group(LinearLayout.HORIZONTAL);
            if (panel.compact) tripMetrics.setGravity(Gravity.CENTER_VERTICAL);
            append(trip, tripMetrics, wide ? 6 : 0);
            int tripSize = wide ? 18 : panel.compact ? 13 : 17;
            distance = value(tripMetrics, "DISTÂNCIA", tripSize);
            fuelTrip = value(tripMetrics, "COMBUSTÍVEL", tripSize);
            evTrip = value(tripMetrics, "ELÉTRICO", tripSize);
            if (layout.tripTotals) {
                LinearLayout totals = group(LinearLayout.HORIZONTAL);
                append(trip, totals, 5);
                gasoline = value(totals, "GASOLINA", 12);
                batteryUsed = value(totals, "BATERIA", 12);
                recovered = value(totals, "RECUPERADO", 12);
            } else gasoline = batteryUsed = recovered = null;

            LinearLayout levels = layout.levels
                    ? group(layout.levelsTogether ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL) : null;
            if (layout.levels) {
                tankLabel = panel.text("", 11, false);
                batteryLabel = panel.text("", 11, false);
                tank = new LevelView(ui, false);
                battery = new LevelView(ui, true);
                addGauge(levels, tankLabel, tank, false);
                addGauge(levels, batteryLabel, battery, true);
            } else {
                tankLabel = batteryLabel = null;
                tank = battery = null;
            }

            LinearLayout trend = layout.chart ? group(LinearLayout.VERTICAL) : null;
            chart = layout.chart ? new LiveChart(ui, false, wide) : null;
            chartTitle = layout.chartHeading ? panel.text("", 10, true) : null;
            if (chart != null) {
                if (chartTitle != null) {
                    trend.addView(chartTitle, new LinearLayout.LayoutParams(-1, -2));
                }
                grow(trend, chart, layout.chartHeading ? 4 : 0);
            }
            if (wide) {
                wideUnits = new TextView[]{addUnit(fuelNow, 11), addUnit(evNow, 11), addUnit(distance, 10),
                        addUnit(fuelTrip, 10), addUnit(evTrip, 10)};
                wideTiles = new LinearLayout[]{instant, trip, trend};
                instant.setTag("energy:glance-instant");
                trip.setTag("energy:glance-trip");
                trend.setTag("energy:glance-chart");
                for (LinearLayout zone : wideTiles) zone.setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6));
            } else {
                wideUnits = null;
                wideTiles = null;
            }
            arrange(instant, trip, levels, trend);
            panel.bind(this::refresh);
            panel.openOnTap("consumption");
        }

        private void arrange(LinearLayout instant, LinearLayout trip, LinearLayout levels, LinearLayout trend) {
            switch (layout) {
                case COMPACT:
                    append(panel.body, instant, 0);
                    append(panel.body, trip, 6);
                    return;
                case TALL:
                    append(panel.body, instant, 0);
                    append(panel.body, trip, 9);
                    append(panel.body, levels, 9);
                    grow(panel.body, trend, 9);
                    return;
                case WIDE:
                    LinearLayout paired = group(LinearLayout.HORIZONTAL);
                    panel.body.addView(paired, new LinearLayout.LayoutParams(-1, ui.dp(79)));
                    column(paired, instant, 1, 0, -1);
                    column(paired, trip, 1.3f, 6, -1);
                    grow(panel.body, trend, 6);
                    return;
                case THREE_COLUMNS:
                    LinearLayout three = group(LinearLayout.HORIZONTAL);
                    grow(panel.body, three, 0);
                    column(three, withLevels(instant, levels), 1, 0, -1);
                    column(three, trip, 1.25f, 10, -1);
                    column(three, trend, 1.1f, 10, -1);
                    return;
                default:
                    LinearLayout top = group(LinearLayout.HORIZONTAL);
                    append(panel.body, top, 0);
                    column(top, withLevels(instant, levels), 1, 0, -2);
                    column(top, trip, 1, 12, -2);
                    grow(panel.body, trend, 10);
            }
        }

        private LinearLayout withLevels(LinearLayout instant, LinearLayout levels) {
            LinearLayout group = group(LinearLayout.VERTICAL);
            append(group, instant, 0);
            append(group, levels, 7);
            return group;
        }

        private void addGauge(LinearLayout parent, TextView label, LevelView bar, boolean second) {
            LinearLayout gauge = group(LinearLayout.VERTICAL);
            gauge.addView(label, new LinearLayout.LayoutParams(-1, -2));
            gauge.addView(bar, new LinearLayout.LayoutParams(-1, ui.dp(7)));
            if (layout.levelsTogether) column(parent, gauge, 1, second ? 8 : 0, -2);
            else append(parent, gauge, second ? 4 : 0);
        }

        private TextView value(LinearLayout row, String label, int size) {
            LinearLayout cell = group(LinearLayout.VERTICAL);
            TextView caption = panel.text(label, size > 13 ? 9 : 8, true);
            TextView value = panel.text("", size, false);
            caption.setGravity(Gravity.CENTER_HORIZONTAL);
            value.setGravity(Gravity.CENTER_HORIZONTAL);
            value.setMaxLines(2);
            if (layout == NativePanelEnergyWidgetLayout.WIDE) {
                caption.setLetterSpacing(.08f);
                caption.setSingleLine(true);
                value.setTypeface(NativeFonts.of("sans-serif-medium", Typeface.NORMAL));
                value.setFontFeatureSettings("tnum");
                if (size == 24) value.setGravity(Gravity.CENTER);
            }
            append(cell, caption, 0);
            if (layout == NativePanelEnergyWidgetLayout.WIDE && size == 24) {
                cell.addView(value, new LinearLayout.LayoutParams(-1, ui.dp(31)));
            } else append(cell, value, 0);
            panel.cell(row, cell);
            return value;
        }

        private TextView addUnit(TextView value, int size) {
            TextView unit = panel.text("", size, true);
            unit.setGravity(Gravity.CENTER);
            unit.setSingleLine(true);
            append((LinearLayout) value.getParent(), unit, 0);
            return unit;
        }

        private LinearLayout group(int orientation) {
            LinearLayout group = new LinearLayout(ui.context);
            group.setOrientation(orientation);
            return group;
        }

        private void append(LinearLayout parent, View child, int gap) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = ui.dp(gap);
            parent.addView(child, params);
        }

        private void grow(LinearLayout parent, View child, int gap) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, 0, 1);
            params.topMargin = ui.dp(gap);
            parent.addView(child, params);
        }

        private void column(LinearLayout parent, View child, float weight, int gap, int height) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, height, weight);
            params.setMarginStart(ui.dp(gap));
            parent.addView(child, params);
        }

        private void refresh() {
            ui.energyData.load(ui, 7, false);
            Snapshot s = new Snapshot(ui);
            ui.text(source, s.demo ? "DEMO" : "");
            NativePanelGlance.show(source, s.demo);
            if (layout == NativePanelEnergyWidgetLayout.WIDE) {
                refreshWide(s);
                return;
            }
            String fuelUnit = s.fuelUnit().replace("L/100 km", "L/100");
            String evUnit = s.evUnit().replace("kWh/100 km", "kWh/100");
            String reading = s.fuel(s.fuelKmPerL);
            String instantFuel = measure(reading, fuelUnit);
            if (reading.equals("—")) {
                if (s.fuelNote.startsWith("MOTOR DESLIGADO")) instantFuel = "Motor desligado";
                else if (s.fuelNote.startsWith("PARADO · ")) instantFuel = s.fuelNote.substring("PARADO · ".length());
            }
            ui.text(fuelNow, instantFuel);
            ui.text(evNow, measure(s.electric(s.electricPer100), evUnit));
            JSONObject active = s.trip;
            ui.text(tripTitle, active == null ? "NENHUMA VIAGEM" : s.demo || ui.energyData.live != null
                    ? "VIAGEM ATUAL" : "ÚLTIMA VIAGEM");
            if (tripMeta != null) {
                String meta = "";
                if (active != null) {
                    double share = active.optDouble("evShare");
                    meta = NativePanelGlance.joined(NativePanelData.duration(active.optLong("driveMs") + active.optLong("idleMs")),
                            NativePanelData.finite(share) ? NativePanelData.limit(share * 100, 0, "% elétrico") : "");
                }
                ui.text(tripMeta, meta);
                NativePanelGlance.show(tripMeta, !meta.isEmpty());
                int evColor = s.kw < -.4 ? NativePanels.REGEN_COLOR : ui.ink();
                if (evNow.getCurrentTextColor() != evColor) evNow.setTextColor(evColor);
                boolean off = s.fuelNote.startsWith("MOTOR DESLIGADO");
                if (off != fuelOff) {
                    fuelOff = off;
                    fuelNow.setTextSize(off ? 13 : 20);
                }
            }
            ui.text(distance, active == null ? "—" : NativePanelData.limit(active.optDouble("km"), 1, " km"));
            ui.text(fuelTrip, measure(s.fuel(s.tripFuel(active)), fuelUnit));
            ui.text(evTrip, active == null ? "—" : measure(s.electric(active.optDouble("kwhPer100Km")), evUnit));
            if (layout.tripTotals) {
                ui.text(gasoline, total(active, "fuelL", 2, " L"));
                ui.text(batteryUsed, total(active, "kwhOut", 1, " kWh"));
                ui.text(recovered, total(active, "kwhIn", 1, " kWh"));
            }
            if (layout.levels) {
                updateLevel(ui, tank, tankLabel, s.fuelLevel, s.levelAtStart(false), false, " · ");
                updateLevel(ui, battery, batteryLabel, s.soc, s.levelAtStart(true), true, " · ");
            }
            refreshChart(s);
        }

        private void refreshWide(Snapshot s) {
            int tileFill = ui.night() ? 0x0affffff : 0x0a000000;
            if (wideTileFill != tileFill) {
                wideTileFill = tileFill;
                for (LinearLayout pane : wideTiles) pane.setBackground(ui.box(tileFill, 0, 16));
            }
            source.setTextColor(ui.night() ? 0xfff0bd65 : 0xff8a5d1c);
            if (s.demo && source.getContentDescription() == null) source.setContentDescription(NativePanels.DEMO);
            boolean litres = "l100".equals(ui.preference(FUEL_UNIT, "kml"));
            boolean distancePerKwh = "kmkwh".equals(ui.preference(EV_UNIT, "kwh100"));
            boolean stopped = s.fuelNote.startsWith("MOTOR DESLIGADO");
            boolean idle = NativePanelData.finite(s.idleFuelPerHour);
            if (fuelOff != stopped) {
                fuelOff = stopped;
                fuelNow.setTextSize(stopped ? 13 : 24);
                fuelNow.setTypeface(stopped ? NativeFonts.regular() : NativeFonts.semibold());
            }
            String fuel = stopped ? "Motor\ndesligado" : idle ? NativePanelEnergyPresentation.number(s.idleFuelPerHour, 1)
                    : NativePanelEnergyPresentation.fuel(s.fuelKmPerL, litres);
            setWideReading(fuelNow, 0, fuel, stopped ? "" : idle ? "L/h" : NativePanelEnergyPresentation.fuelUnit(litres, false));
            setWideReading(evNow, 1, NativePanelEnergyPresentation.electric(s.electricPer100, distancePerKwh),
                    NativePanelEnergyPresentation.electricUnit(distancePerKwh, false));
            fuelNow.setTextColor(stopped ? ui.muted() : ui.ink());
            evNow.setTextColor(s.kw < -.4 ? NativePanelEnergyPresentation.REGEN : ui.ink());
            JSONObject trip = s.trip;
            ui.text(tripTitle, trip == null ? "NENHUMA VIAGEM" : s.demo || ui.energyData.live != null ? "VIAGEM ATUAL" : "ÚLTIMA VIAGEM");
            String meta = "";
            if (trip != null) {
                double share = trip.optDouble("evShare");
                meta = NativePanelGlance.joined(NativePanelData.duration(trip.optLong("driveMs") + trip.optLong("idleMs")),
                        NativePanelData.finite(share) ? NativePanelData.limit(share * 100, 0, "% elétrico") : "");
            }
            ui.text(tripMeta, meta);
            NativePanelGlance.show(tripMeta, !meta.isEmpty());
            setWideReading(distance, 2, NativePanelEnergyPresentation.distance(trip == null ? Double.NaN : trip.optDouble("km")), "km");
            setWideReading(fuelTrip, 3, NativePanelEnergyPresentation.fuel(s.tripFuel(trip), litres),
                    NativePanelEnergyPresentation.fuelUnit(litres, true));
            setWideReading(evTrip, 4, NativePanelEnergyPresentation.electric(trip == null ? Double.NaN : trip.optDouble("kwhPer100Km"), distancePerKwh),
                    NativePanelEnergyPresentation.electricUnit(distancePerKwh, true));
            refreshChart(s);
        }

        private void refreshChart(Snapshot s) {
            if (chart == null) return;
            NativePanelEnergyChart.Span span = configuredSpan(ui);
            if (chartTitle != null) ui.text(chartTitle, span.title);
            chart.update(s.demo, span, configuredDensity(ui));
        }

        private void setWideReading(TextView text, int index, String amount, String unit) {
            ui.text(text, amount);
            TextView appendix = wideUnits[index];
            ui.text(appendix, NativePanelData.DASH.equals(amount) ? "" : unit);
        }

        private String total(JSONObject trip, String key, int digits, String unit) {
            return trip == null ? "—" : NativePanelData.limit(trip.optDouble(key), digits, unit);
        }

        private String measure(String value, String unit) {
            return value.equals("—") ? value : value + " " + unit;
        }
    }

    private static void updateLevel(NativePanels ui, LevelView gauge, TextView label, double now, double start,
                                    boolean battery, String separator) {
        NativePanelEnergyLevel value = new NativePanelEnergyLevel(now, start);
        String delta = value.delta(ui.prices.capacity(battery), battery ? " kWh" : " L", battery ? 1 : 0);
        ui.text(label, (battery ? "Bateria " : "Tanque ") + NativePanelData.limit(value.now, 0, "%")
                + (delta.isEmpty() ? "" : separator + delta));
        gauge.update(value);
    }

    static final class Snapshot {
        final NativePanels ui;
        final boolean demo;
        final double kw, speed, soc, fuelLevel;
        // Popup and wide widget format these themselves. Only build compact text where displayed.
        final double fuelKmPerL, electricPer100, idleFuelPerHour;
        final String fuelNote;
        final JSONObject trip;

        Snapshot(NativePanels ui) {
            this.ui = ui;
            demo = ui.demo();
            double time = SystemClock.elapsedRealtime() / 1000d;
            kw = demo ? demoPower(time) : ui.fresh(NativePanels.VOLTS) && ui.fresh(NativePanels.AMPS)
                    ? NativePanelData.packPower(NativePanelData.number(ui.read(NativePanels.VOLTS)), NativePanelData.number(ui.read(NativePanels.AMPS))) : Double.NaN;
            speed = demo ? demoSpeed(time) : NativePanelData.number(ui.read(NativePanels.SPEED));
            soc = demo ? 58 : NativePanelData.percent(NativePanelData.number(ui.read(NativePanels.SOC)));
            fuelLevel = demo ? 62 : NativePanelData.percent(NativePanelData.number(ui.read(NativePanels.FUEL_LEVEL)));
            TripSignals.FuelRate fuel = demo ? new TripSignals.FuelRate(TripSignals.FUEL_RUNNING, demoFuel(time))
                    : ui.fresh(FUEL_INSTANT) ? TripSignals.parseFuelInst(ui.read(FUEL_INSTANT)) : null;
            NativePanelPower.Flow flow = NativePanelPower.Flow.parse(ui.read(NativePanels.FLOW));
            boolean off = demo ? fuel != null && fuel.value < .01 : flow != null && !flow.ice && ui.fresh(NativePanels.FLOW);
            fuelKmPerL = !off && fuel != null && fuel.mode == TripSignals.FUEL_RUNNING && fuel.value > 0
                    ? 100 / fuel.value : Double.NaN;
            idleFuelPerHour = fuel != null && fuel.mode == TripSignals.FUEL_IDLE ? fuel.value : Double.NaN;
            if (fuel != null && fuel.mode == TripSignals.FUEL_IDLE) {
                fuelNote = "PARADO · " + NativePanelData.limit(fuel.value, 1, " L/h");
            } else if (off) {
                fuelNote = "MOTOR DESLIGADO · EV";
            } else {
                fuelNote = fuel == null || fuel.mode == TripSignals.FUEL_UNKNOWN ? "SEM SINAL" : "INSTANTÂNEO";
            }
            electricPer100 = speed >= 10 ? kw * 100 / speed : Double.NaN;
            trip = demo ? ui.energyData.examples().live(System.currentTimeMillis()) : ui.energyData.live != null ? ui.energyData.live
                    : ui.energyData.trips != null ? ui.energyData.trips.optJSONObject(0) : null;
        }

        String fuelUnit() { return "l100".equals(ui.preference(FUEL_UNIT, "kml")) ? "L/100 km" : "km/L"; }
        String evUnit() { return "kmkwh".equals(ui.preference(EV_UNIT, "kwh100")) ? "km/kWh" : "kWh/100 km"; }
        String fuel(double kmL) {
            return NativePanelData.format(fuelUnit().startsWith("L/") && kmL > 0 ? 100 / kmL : kmL, 1);
        }
        String electric(double per100) {
            return NativePanelData.format(NativePanelEnergyChart.electricDisplay(per100, evUnit().equals("km/kWh")), 1);
        }
        String powerText() {
            return NativePanelData.finite(kw) ? (kw > .05 ? "+" : kw < -.05 ? "−" : "") + NativePanelData.limit(Math.abs(kw), 1, " kW") : "— kW";
        }
        String source() {
            if (demo) return NativePanels.DEMO;
            if (NativePanelData.finite(kw) || !fuelNote.equals("SEM SINAL")) return "VEÍCULO · AO VIVO";
            return "SEM SINAL DE CONSUMO";
        }
        double tripFuel(JSONObject t) {
            if (t == null) return Double.NaN;
            return NativePanelEnergyHistory.fuelRatio(t.optDouble("km"), t.optDouble("evKm", 0),
                    t.optDouble("fuelL"), "total".equals(ui.preference(FUEL_BASIS, "ice")));
        }
        double levelAtStart(boolean battery) {
            if (demo) return battery ? 72 : 64;
            JSONObject active = ui.energyData.live;
            return active == null ? Double.NaN : active.optDouble(battery ? "socStart" : "fuelPctStart");
        }
        String railPrimary() { return trip == null ? electric(electricPer100) : electric(trip.optDouble("kwhPer100Km")); }
        String railSummary() {
            if (trip == null) return "NENHUMA VIAGEM";
            double share = trip.optDouble("evShare");
            double fuel = tripFuel(trip);
            long minutes = Math.round((trip.optLong("driveMs") + trip.optLong("idleMs")) / 60000d);
            String duration = minutes == 0 ? "" : minutes < 60 ? minutes + "m" : Math.round(minutes / 60d) + "h";
            return NativePanelGlance.joined(NativePanelData.finite(share) ? NativePanelData.limit(share * 100, 0, "% EV") : "",
                    NativePanelData.finite(fuel) ? fuel(fuel) + " " + fuelUnit() : "",
                    duration);
        }
    }

    static final class History {
        private static final int CAPACITY = 14_400;
        final NativePanelEnergyChart.Samples samples = new NativePanelEnergyChart.Samples(CAPACITY);
        private NativePanelEnergyChart.Samples demoSamples;
        private long last;
        private long demoAt;
        void sample(NativePanels ui, long now) {
            if (now - last < NativePanelEnergyChart.MIN_INTERVAL_MS) return;
            long voltageAt = ui.stamp(NativePanels.VOLTS);
            long currentAt = ui.stamp(NativePanels.AMPS);
            double kw = voltageAt > 0 && currentAt > 0 && now - voltageAt <= 2000
                    && now - currentAt <= 2000 && Math.abs(voltageAt - currentAt) <= 1500
                    ? NativePanelData.packPower(NativePanelData.number(ui.read(NativePanels.VOLTS)),
                            NativePanelData.number(ui.read(NativePanels.AMPS))) : Double.NaN;
            long fuelAt = ui.stamp(FUEL_INSTANT);
            TripSignals.FuelRate rate = fuelAt > 0 && now - fuelAt <= 5000
                    ? TripSignals.parseFuelInst(ui.read(FUEL_INSTANT)) : null;
            NativePanelPower.Flow flow = NativePanelPower.Flow.parse(ui.read(NativePanels.FLOW));
            boolean flowKnown = flow != null && ui.fresh(NativePanels.FLOW);
            boolean engineOff = flowKnown && !flow.ice;
            double fuel = !engineOff && rate != null && rate.mode == TripSignals.FUEL_RUNNING ? rate.value : Double.NaN;
            if (!NativePanelData.finite(kw) && !NativePanelData.finite(fuel)) return;
            double speed = now - ui.stamp(NativePanels.SPEED) <= 2000
                    ? NativePanelData.number(ui.read(NativePanels.SPEED)) : Double.NaN;
            int state = !flowKnown ? NativePanelEnergyChart.ENGINE_UNKNOWN
                    : engineOff ? NativePanelEnergyChart.ELECTRIC : NativePanelEnergyChart.ENGINE_RUNNING;
            if (samples.append(now, speed, kw, fuel, state)) last = now;
        }

        NativePanelEnergyChart.Samples demo(long now) {
            long at = now / 1000 * 1000;
            if (demoSamples == null) {
                demoSamples = new NativePanelEnergyChart.Samples(CAPACITY);
                for (long previous = at - 9_000_000; previous < at; previous += 1000) appendDemo(previous);
                demoAt = at - 1000;
            }
            if (at != demoAt) {
                appendDemo(at);
                demoAt = at;
            }
            return demoSamples;
        }

        private void appendDemo(long at) {
            double seconds = at / 1000d;
            double fuel = demoFuel(seconds);
            demoSamples.append(at, demoSpeed(seconds), demoPower(seconds), fuel > 0 ? fuel : Double.NaN,
                    fuel > 0 ? NativePanelEnergyChart.ENGINE_RUNNING : NativePanelEnergyChart.ELECTRIC);
        }
    }

    private static double demoPhase(double seconds) { return (seconds % 300 + 300) % 300; }
    private static double demoPower(double seconds) {
        double phase = demoPhase(seconds);
        return phase > 190 && phase < 240 ? -6 - 5 * Math.abs(Math.sin(seconds / 9))
                : 12 + 10 * Math.sin(seconds / 40) + 5 * Math.sin(seconds / 13);
    }
    private static double demoFuel(double seconds) {
        double phase = demoPhase(seconds);
        return phase > 60 && phase < 170 ? 6.5 + 3 * Math.sin(seconds / 11) : 0;
    }
    private static double demoSpeed(double seconds) { return 45 + 18 * Math.sin(seconds / 70); }

    static final class Data {
        JSONObject live, totals;
        JSONArray trips, days, months;
        private long liveAt, historyAt, lastHistoryDemand;
        private boolean loadingLive, loadingHistory;
        private int historyDays;
        int unitRevision;
        private final JSONObject[] stopsByPeriod = new JSONObject[NativePanelEnergyHistory.Period.values().length];
        private String tripsJson, railBars = "";
        // The recorder exposes one export result shared by all panels.
        String lastExportIds;
        private NativePanelDemoTrips examples;

        boolean demoHistory(NativePanels ui) { return ui.demo(); }

        NativePanelDemoTrips examples() {
            if (examples == null) examples = new NativePanelDemoTrips();
            return examples;
        }

        JSONArray displayTrips(NativePanels ui) { return demoHistory(ui) ? examples().trips : trips; }
        JSONArray displayDays(NativePanels ui) { return demoHistory(ui) ? examples().days() : days; }
        JSONArray displayMonths(NativePanels ui) {
            return demoHistory(ui) ? examples().months() : months;
        }
        JSONObject displayStops(NativePanels ui, NativePanelEnergyHistory.Period period) {
            return demoHistory(ui) ? examples().stopsFor(period) : stopsByPeriod[period.ordinal()];
        }

        void load(NativePanels ui, int days, boolean history) {
            if (ui.demo()) return;
            TripBridge bridge = ui.host.trips();
            if (bridge == null) return;
            long now = SystemClock.elapsedRealtime();
            if (history) lastHistoryDemand = now;
            if (!loadingLive && (liveAt == 0 || now - liveAt >= 1000)) {
                loadingLive = true;
                ui.worker(() -> NativePanelRange.parse(bridge.getLiveTrip()), result -> {
                    liveAt = SystemClock.elapsedRealtime();
                    loadingLive = false;
                    boolean ended = live != null && (result == null || result.optLong("startMs") != live.optLong("startMs"));
                    live = result;
                    if (ended) {
                        historyAt = 0;
                        ui.host.onPanelChanged();
                    }
                });
            }
            int span = history ? Math.max(days, 62) : Math.max(historyDays, 7);
            if (loadingHistory || historyDays == span && historyAt != 0 && now - historyAt < 20_000) return;
            boolean includeStops = history || lastHistoryDemand != 0 && now - lastHistoryDemand < 3_000;
            loadingHistory = true;
            ui.worker(() -> {
                SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
                Calendar to = Calendar.getInstance();
                Calendar from = (Calendar) to.clone();
                from.add(Calendar.DAY_OF_YEAR, 1 - span);
                JSONObject[] stopTotals = new JSONObject[stopsByPeriod.length];
                if (includeStops) for (NativePanelEnergyHistory.Period period : NativePanelEnergyHistory.Period.values()) {
                    stopTotals[period.ordinal()] = NativePanelRange.parse(bridge.getStopTotals(
                            Long.toString(period.start(to.getTimeInMillis()))));
                }
                return new Object[]{bridge.getTrips(0, 80), parseArray(bridge.getDays(fmt.format(from.getTime()), fmt.format(to.getTime()))),
                        parseArray(bridge.getMonths()), NativePanelRange.parse(bridge.getTotals()), stopTotals};
            }, result -> {
                historyAt = SystemClock.elapsedRealtime();
                historyDays = span;
                loadingHistory = false;
                if (result == null) return;
                String nextTrips = (String) result[0];
                if (!java.util.Objects.equals(tripsJson, nextTrips)) {
                    tripsJson = nextTrips;
                    trips = parseArray(nextTrips);
                }
                this.days = (JSONArray) result[1];
                railBars = dailyBars(this.days);
                months = (JSONArray) result[2];
                totals = (JSONObject) result[3];
                if (includeStops) System.arraycopy(result[4], 0, stopsByPeriod, 0, stopsByPeriod.length);
                ui.invalidatePanels();
                ui.host.onPanelChanged();
            });
        }

        String bars(boolean demo) {
            return demo ? examples().bars() : railBars;
        }

        void refreshAfterFinish() {
            liveAt = 0;
            historyAt = 0;
        }

        private static String dailyBars(JSONArray days) {
            if (days == null || days.length() == 0) return "";
            SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
            Calendar date = Calendar.getInstance();
            date.add(Calendar.DAY_OF_YEAR, -6);
            double[] values = new double[7];
            for (int i = 0; i < values.length; i++) {
                String key = format.format(date.getTime());
                date.add(Calendar.DAY_OF_YEAR, 1);
                for (int j = days.length() - 1; j >= 0; j--) {
                    JSONObject day = days.optJSONObject(j);
                    if (day == null || !key.equals(day.optString("period"))) continue;
                    double km = day.optDouble("km");
                    values[i] = km > .5 ? day.optDouble("kwhOut", 0) * 100 / km : 0;
                    break;
                }
            }
            return NativePanelEnergyHistory.normalizedBars(values);
        }
    }

    static JSONArray parseArray(String raw) {
        if (raw == null) return new JSONArray();
        try { return new JSONArray(raw); }
        catch (org.json.JSONException ignored) { return new JSONArray(); }
    }

    static final class GestureRegion extends LinearLayout implements NativeDesktopView.ScrollContainer {
        GestureRegion(Context context, String tag) {
            super(context);
            setOrientation(VERTICAL);
            setTag(tag);
        }
    }

    static final class Selection {
        int tab;
        long savedTrip;
        boolean dataOnly, useProfile, historyAsList, settingsOpen;
        String mapMetric = "speed";
        NativePanelEnergyHistory.Period historyPeriod = NativePanelEnergyHistory.Period.WEEK;
        /** Viagens asks for the trip manager on the next open; CONSUMO leaves a way back to it. */
        boolean openManager, managerBack, keptOnly;
        String managerKey = "";
        final TripManagerRows.Demo demoVideo = new TripManagerRows.Demo();
    }

    // Match a share action to the specific recorder result that produced it.
    static final class ExportStatus {
        final String raw, zip, summary;
        final boolean running, bluetooth, failed;

        ExportStatus(String raw) {
            this.raw = raw;
            JSONObject result = NativePanelRange.parse(raw);
            String state = NativePanelGlance.string(result, "state");
            running = "running".equals(state);
            failed = "error".equals(state);
            zip = "done".equals(state) ? NativePanelGlance.string(result, "zip") : "";
            bluetooth = !zip.isEmpty() && result.optBoolean("bluetooth");
            if (running) summary = "Exportando viagens…";
            else if ("done".equals(state)) {
                int trips = result.optInt("trips");
                summary = ("selection".equals(result.optString("scope")) ? "Seleção" : "Exportação completa")
                        + " · " + trips + (trips == 1 ? " viagem" : " viagens") + " · "
                        + result.optInt("points") + " amostras\n" + NativePanelGlance.string(result, "dir")
                        + (zip.isEmpty() ? "" : "\n" + zip);
            } else if ("idle".equals(state)) summary = "";
            else switch (NativePanelGlance.string(result, "reason")) {
                case "permission": summary = "Sem permissão de armazenamento para exportar as viagens."; break;
                case "empty": summary = "Nenhuma viagem salva foi escolhida."; break;
                case "unavailable": summary = "O registro de viagens ainda não abriu. Tente novamente."; break;
                default: summary = "Não foi possível exportar as viagens. Verifique o espaço livre.";
            }
        }

        boolean canRetry(String ids) {
            return failed && ids != null && !ids.isEmpty();
        }

        boolean canShare(String latest) {
            return !zip.isEmpty() && raw.equals(latest);
        }
    }

    static final class TripPick {
        final Set<Long> ids = new HashSet<>();
        boolean active;

        void reset(boolean enabled) {
            active = enabled;
            ids.clear();
        }

        boolean submitted(String request) {
            if (!active || request == null || request.isEmpty() || !request.equals(snapshot())) return false;
            reset(false);
            return true;
        }

        // An empty selection must never become null, which means export everything.
        String snapshot() {
            StringBuilder selected = new StringBuilder();
            for (long id : ids) {
                if (selected.length() > 0) selected.append(',');
                selected.append(id);
            }
            return selected.toString();
        }
    }

    static final class Workspace {
        final NativePanels.Panel p;
        final NativePanels ui;
        final LinearLayout body;
        final Selection selection;
        final NativePanelEnergySegment[] tabs = new NativePanelEnergySegment[3];
        final TripPick pick = new TripPick();
        boolean wide, resizeQueued;
        int tab, lastTab, lastTabsFill;
        long settingsTrip;
        boolean settingsLive, settingsList;
        NativePanelEnergyChart.Span chartSpan;
        NativePanelEnergyChart.Density chartDensity;
        boolean showHalts, liveDetail, loadingPoints, exampleDetail;
        boolean tripsListOnly, reloadTripOnAttach, olderTrips;
        long detailId, tripRequest;
        long lastPoint, detailAt;
        Object rendered;
        int historyCosts, historyUnits;
        JSONObject detail;
        JSONObject renderedLive;
        Bitmap map;
        LinearLayout exporter;
        ExportStatus exportStatus;
        String renderedExportIds;
        LiveChart graph;
        TextView liveStats, nowValues, source, totals, tripsEmpty;
        LevelView batteryGauge, tankGauge;
        TextView batteryLevel, tankLevel;
        TextView chartPeriod, chartDetail, finishButton;
        TextView detailPrice;
        TextView detailDriving, detailFuel, detailElectric, detailGuidance, detailGuideHeading, detailPriceHeading;
        TextView currentTrip;
        TextView demoBadge;
        LinearLayout tabBar;
        NativePanelEnergySegment settings;
        PopupNow popupNow;
        LinearLayout tripList;
        LinearLayout tripDetailColumn;
        NativeRouteMap routeMap;
        NativePanelEnergyMapOverlay mapOverlay;
        RouteGraphic routeGraphic;
        NativePanelTripManager manager;
        boolean hasManagerBack;

        Workspace(NativePanels.Panel panel) {
            p = panel;
            ui = p.ui;
            selection = p.popup ? ui.energyPopupSelection : new Selection();
            wide = wideWorkspace();
            showHalts = !"0".equals(ui.preference(MAP_HALTS, "1"));
            chartSpan = configuredSpan(ui);
            chartDensity = configuredDensity(ui);
            body = new LinearLayout(ui.context);
            body.setOrientation(LinearLayout.VERTICAL);
        }

        void attach() {
            attachTabs();
            if (p.popup) {
                p.body.addView(body, new LinearLayout.LayoutParams(-1, -2));
                p.addOnLayoutChangeListener((v, l, t, r, b, pl, pt, pr, pb) -> {
                    if (r - l != pr - pl && wide != wideWorkspace() && !resizeQueued) {
                        resizeQueued = true;
                        p.post(this::resizeWorkspace);
                    }
                });
            } else {
                ScrollView scroll = new ScrollView(ui.context);
                scroll.setClipToPadding(false);
                body.setOnClickListener(v -> p.performClick());
                scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
                p.body.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
            }
            lastTab = selection.tab;
            boolean toManager = p.popup && selection.openManager;
            if (!toManager) selection.managerBack = false;
            selection.openManager = false;
            // Panel.paint performs the first update when attached or measured offscreen.
            renderContent(toManager ? NativePanelTripManager.MODE : selection.settingsOpen ? 3 : lastTab, false);
            p.bind(this::update);
            p.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) {
                    if (!reloadTripOnAttach) return;
                    reloadTripOnAttach = false;
                    if (tab == 1 && detailId != 0 && detail == null) showTrip(detailId, liveDetail);
                }
                @Override public void onViewDetachedFromWindow(View view) {
                    tripRequest++;
                    loadingPoints = false;
                    reloadTripOnAttach = tab == 1 && detailId != 0 && detail == null;
                    NativePanelEnergyMapOverlay open = mapOverlay;
                    if (open != null) new Handler(Looper.getMainLooper()).post(() -> {
                        if (mapOverlay == open) closeMapOverlay();
                    });
                }
            });
        }

        private void attachTabs() {
            demoBadge = p.popup ? p.badge : p.single("", 10, true);
            LinearLayout host = p.popup ? p.header : p.row();
            tabBar = new LinearLayout(ui.context);
            tabBar.setTag("energy:tabs");
            tabBar.setGravity(Gravity.CENTER_VERTICAL);
            tabBar.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
            LinearLayout.LayoutParams bar = new LinearLayout.LayoutParams(-2, -2);
            if (p.popup) bar.setMarginStart(ui.dp(24));
            int at = p.popup ? host.indexOfChild(p.badge) : host.getChildCount();
            host.addView(tabBar, at, bar);
            if (p.popup) {
                // CONSUMO from the trip manager: VOLTAR in the close button's place, as 1.0.3.
                p.back(() -> render(NativePanelTripManager.MODE)).setContentDescription("Voltar para Viagens");
                hasManagerBack = true;
                at++;
            }
            String[] names = {"Agora", "Viagens", "Histórico"};
            for (int i = 0; i < names.length; i++) {
                int index = i;
                tabs[i] = segment(tabBar, names[i], -2, () -> selectTab(index));
                tabs[i].setHeaderTab(p.popup);
            }
            settings = new NativePanelEnergySegment(ui, "⚙", this::toggleSettings);
            settings.setTag("energy:settings");
            settings.setTextSize(23);
            settings.setPadding(0, 0, 0, 0);
            LinearLayout.LayoutParams gear = new LinearLayout.LayoutParams(ui.dp(40), ui.dp(40));
            gear.setMarginStart(ui.dp(6));
            host.addView(settings, at + 1, gear);
            if (!p.popup) p.cell(host, p.button("Abrir", () -> ui.open("consumption")));
        }

        /** CONSUMO in the trip manager: the trip in VIAGENS, with its full map and figures. */
        void toTrips() {
            pick.reset(false);
            render(1);
        }

        private void selectTab(int index) {
            selection.tab = index;
            pick.reset(false);
            olderTrips = false;
            render(index);
        }

        private void toggleSettings() {
            if (tab == 3) {
                int back = lastTab;
                render(back, back == 1 && settingsList);
                if (back == 1 && settingsTrip != 0 && settingsTrip != detailId) showTrip(settingsTrip, settingsLive);
            } else {
                settingsTrip = detailId;
                settingsLive = liveDetail;
                settingsList = tripsListOnly || settingsTrip != 0;
                render(3);
            }
        }

        private NativePanelEnergySegment segment(LinearLayout row, String title, int width, Runnable action) {
            NativePanelEnergySegment button = new NativePanelEnergySegment(ui, title, action);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(width, ui.dp(36), width == 0 ? 1f : 0f);
            if (row.getChildCount() > 0) params.setMarginStart(ui.dp(3));
            row.addView(button, params);
            return button;
        }

        private boolean wideWorkspace() {
            return p.popup ? "1".equals(ui.preference(WIDE_POPUP, "0"))
                    : p.columns >= 4 && p.rows >= 2;
        }

        private void resizeWorkspace() {
            resizeQueued = false;
            boolean next = wideWorkspace();
            if (!p.isAttachedToWindow() || next == wide) return;
            wide = next;
            chartSpan = configuredSpan(ui);
            if (tab == 1 && detailId != 0) {
                closeMapOverlay();
                exporter = null;
                body.removeAllViews();
                tripDetailColumn = null;
                if (splitTrips()) renderTrips();
                drawDetail();
            } else render(tab);
        }

        void render(int value) {
            render(value, false);
        }

        private void render(int value, boolean listOnly) {
            // Tabs share the panel scroll view. Do not inherit a previous pane's offset.
            if (p.popup && value != tab && p.body.getParent() instanceof ScrollView) {
                ((ScrollView) p.body.getParent()).scrollTo(0, 0);
            }
            renderContent(value, listOnly);
            update();
        }

        private void renderContent(int value, boolean listOnly) {
            closeMapOverlay();
            if (manager != null) {
                manager.leave();
                manager = null;
            }
            tripRequest++;
            tab = value;
            selection.settingsOpen = tab == 3;
            if (tab != 3) lastTab = tab;
            tripsListOnly = listOnly;
            detailId = 0;
            exampleDetail = false;
            routeMap = null;
            routeGraphic = null;
            rendered = null;
            source = null; nowValues = null; liveStats = null; graph = null;
            popupNow = null;
            batteryGauge = tankGauge = null;
            totals = null; tripList = null; tripDetailColumn = null; tripsEmpty = null; currentTrip = null; exporter = null;
            body.removeAllViews();
            switch (tab) {
                case 1: renderTrips(); break;
                case 2: renderHistory(); break;
                case 3: renderSettings(); break;
                case NativePanelTripManager.MODE:
                    manager = new NativePanelTripManager(this);
                    manager.attachHead();
                    manager.render();
                    break;
                default: renderNow(); break;
            }
        }

        void update() {
            for (int i = 0; i < tabs.length; i++) tabs[i].display(i == lastTab);
            settings.display(tab == 3);
            ui.text(settings, tab == 3 ? "‹" : "⚙");
            String settingsLabel = tab == 3 ? "Voltar" : "Configurações de consumo";
            if (!TextUtils.equals(settings.getContentDescription(), settingsLabel)) settings.setContentDescription(settingsLabel);
            int tabsFill = ui.night() ? 0x13ffffff : 0x15182a38;
            if (lastTabsFill != tabsFill) {
                lastTabsFill = tabsFill;
                tabBar.setBackground(ui.box(tabsFill, 0, 14));
            }
            // Settings only needs the export status. Returning to any data tab calls update().
            if (tab != 3) ui.energyData.load(ui, 62, tab == 2);
            if (exporter != null) updateExport(ui.host.trips());
            Snapshot now = tab == 0 ? new Snapshot(ui) : null;
            boolean showDemo = now != null ? now.demo : ui.energyData.demoHistory(ui)
                    && (tab != 1 || !liveDetail || detailId == 0 || exampleDetail);
            ui.text(demoBadge, showDemo ? p.popup ? "DEMO" : NativePanels.DEMO : "");
            if (p.popup && showDemo && demoBadge.getContentDescription() == null) demoBadge.setContentDescription(NativePanels.DEMO);
            NativePanelGlance.show(demoBadge, showDemo && manager == null);
            if (hasManagerBack) p.showBack(selection.managerBack && manager == null);
            if (manager != null) {
                manager.update();
                return;
            }
            if (now != null) {
                chartSpan = configuredSpan(ui);
                chartDensity = configuredDensity(ui);
                Snapshot s = now;
                if (popupNow != null) {
                    popupNow.update(s);
                    return;
                }
                ui.text(source, s.source());
                ui.text(nowValues, NativePanelGlance.joined(s.fuel(s.fuelKmPerL) + " " + s.fuelUnit(),
                        s.electric(s.electricPer100) + " " + s.evUnit())
                        + "\n" + NativePanelGlance.joined(s.fuelNote, s.powerText()));
                ui.text(liveStats, liveStats(s));
                graph.update(s.demo, chartSpan, chartDensity);
                ui.text(chartPeriod, "Últimos " + chartSpan.label);
                ui.text(chartDetail, chartDensity.label);
                updateLevel(ui, batteryGauge, batteryLevel, s.soc, s.levelAtStart(true), true, "\n");
                updateLevel(ui, tankGauge, tankLevel, s.fuelLevel, s.levelAtStart(false), false, "\n");
                NativePanelGlance.show(finishButton, !ui.demo() && ui.energyData.live != null && ui.host.trips() != null);
            } else if (tab == 1) {
                if (detailId == 0 || splitTrips()) updateTripList();
                if (splitTrips() && detailId == 0 && !pick.active && !tripsListOnly && p.isAttachedToWindow()) {
                    showPreferredTrip();
                }
                if (detailId != 0) updateTripDetail();
            } else if (tab == 2) {
                if (!ui.demo()) ui.prices.refresh();
                JSONArray days = ui.energyData.displayDays(ui);
                int costs = ui.prices.costRevision();
                if (rendered != days || historyCosts != costs || historyUnits != ui.energyData.unitRevision) {
                    historyUnits = ui.energyData.unitRevision;
                    rendered = days;
                    historyCosts = costs;
                    populateHistory();
                }
            }
        }

        private void showPreferredTrip() {
            JSONArray trips = ui.energyData.displayTrips(ui);
            if (selection.savedTrip != 0) {
                if (trips == null) return;
                if (savedSummary(trips, selection.savedTrip) != null) {
                    showTrip(selection.savedTrip, false);
                    return;
                }
            }
            JSONObject live = currentLive();
            JSONObject first = live != null ? live : trips == null ? null : trips.optJSONObject(0);
            if (first != null) showTrip(first.optLong("startMs"), live != null);
        }

        private void selectTrip(long id, boolean live) {
            if (id <= 0) return;
            selection.savedTrip = live ? 0 : id;
            showTrip(id, live);
        }

        private void updateTripList() {
            JSONArray list = ui.energyData.displayTrips(ui);
            if (rendered != list) populateTrips(list);
            if (currentTrip != null) {
                if (pick.active) {
                    ui.text(currentTrip, pick.ids.isEmpty() ? "Exportar" : "Exportar " + pick.ids.size());
                    ui.styleButton(currentTrip, false, !pick.ids.isEmpty());
                } else {
                    JSONObject live = currentLive();
                    String tripStatus = live == null ? "" : NativePanelGlance.joined(
                            NativePanelData.duration(live.optLong("driveMs") + live.optLong("idleMs")),
                            NativePanelData.limit(live.optDouble("km"), 1, " km"));
                    ui.text(currentTrip, NativePanelGlance.joined("Viagem atual", tripStatus));
                    ui.styleButton(currentTrip, liveDetail && detailId != 0, live != null);
                }
            }
            if (tripsEmpty != null) {
                boolean any = currentLive() != null || list != null && list.length() > 0;
                ui.text(tripsEmpty, any ? "" : "Nenhuma viagem gravada");
                NativePanelGlance.show(tripsEmpty, !any);
            }
        }

        void updateTripDetail() {
            if (liveDetail && exampleDetail) {
                updateDemoTrip();
                return;
            }
            if (liveDetail && !exampleDetail) {
                JSONObject live = ui.energyData.live;
                if (live == null || live.optLong("startMs") != detailId) {
                    showTrip(detailId, false);
                    return;
                }
                if (live != renderedLive && live != null && live.optLong("startMs") == detailId) {
                    renderedLive = live;
                    refreshDetailStats(live);
                }
                if (!loadingPoints && SystemClock.elapsedRealtime() - detailAt >= 1000) fetchLive(detailId);
            }
            if (detailPrice != null) refreshDetailCost(liveDetail && renderedLive != null ? renderedLive : detail);
        }

        void renderNow() {
            if (p.popup) {
                popupNow = new PopupNow();
                return;
            }
            source = label(body, "", 10, true);
            label(body, "COMBUSTÍVEL · ELÉTRICO", 11, true);
            nowValues = label(body, "", 18, false);
            LinearLayout chartColumn = body, dataColumn = body;
            if (wide) {
                LinearLayout panes = row(body);
                chartColumn = column(panes, 1.15f);
                dataColumn = column(panes, 1);
            }
            label(chartColumn, "CONSUMO INSTANTÂNEO", 11, true);
            LinearLayout settings = row(chartColumn);
            chartPeriod = add(settings, "Últimos " + chartSpan.label, this::selectChartSpan);
            chartDetail = add(settings, chartDensity.label, this::selectChartDensity);
            graph = new LiveChart(ui);
            chartColumn.addView(graph, new LinearLayout.LayoutParams(-1, ui.dp(wide ? 150 : 88)));
            liveStats = label(dataColumn, "", 13, false);
            label(dataColumn, "NÍVEIS", 11, true);
            LinearLayout levels = row(dataColumn);
            LinearLayout battery = levelColumn(levels);
            batteryLevel = label(battery, "", 12, false);
            batteryGauge = new LevelView(ui, true);
            battery.addView(batteryGauge, new LinearLayout.LayoutParams(-1, ui.dp(10)));
            LinearLayout tank = levelColumn(levels);
            tankLevel = label(tank, "", 12, false);
            tankGauge = new LevelView(ui, false);
            tank.addView(tankGauge, new LinearLayout.LayoutParams(-1, ui.dp(10)));
            finishButton = add(row(dataColumn), "Finalizar viagem", this::confirmFinish);
        }

        private final class PopupNow {
            private final Reading fuel, electric;
            private final Reading[] tripReadings = new Reading[6];
            private final TextView tripTitle, tripMeta, levelsTitle;
            private final TextView[] legendLabels = new TextView[4];
            private final TextView windowTitle;
            private final View tripDivider;
            private final LevelLine tank, battery;
            private final LinearLayout instant, trip, chart, levels;
            private final LinearLayout controls;
            private int tileColor;

            PopupNow() {
                LinearLayout panes = new LinearLayout(ui.context) {
                    @Override protected void onMeasure(int widthSpec, int heightSpec) {
                        if (getChildCount() == 2) {
                            int space = MeasureSpec.getSize(widthSpec) - ui.dp(9);
                            getChildAt(0).getLayoutParams().width = Math.min(ui.dp(360), Math.max(1, Math.round(space * .46f)));
                        }
                        super.onMeasure(widthSpec, heightSpec);
                    }
                };
                LinearLayout.LayoutParams panesParams = new LinearLayout.LayoutParams(-1, -2);
                panesParams.setMargins(ui.dp(2), ui.dp(2), ui.dp(2), 0);
                body.addView(panes, panesParams);
                panes.setTag("energy:now");
                LinearLayout left = column(panes, 0f);
                LinearLayout right = column(panes, 1f);

                instant = tile(left, "energy:instant", 136, 0);
                instant.setOrientation(LinearLayout.HORIZONTAL);
                instant.setGravity(Gravity.CENTER);
                instant.setPadding(ui.dp(14), ui.dp(24), ui.dp(14), ui.dp(7));
                fuel = new Reading(instant, "COMBUSTÍVEL", 42);
                electric = new Reading(instant, "ELÉTRICO", 42);

                trip = tile(left, "energy:trip-summary", 234, 10);
                trip.setPadding(ui.dp(14), ui.dp(20), ui.dp(14), ui.dp(7));
                LinearLayout headline = row(trip);
                headline.setGravity(Gravity.CENTER_VERTICAL);
                tripTitle = caption("", 13);
                headline.addView(tripTitle, new LinearLayout.LayoutParams(-2, -2));
                tripMeta = caption("", 13);
                tripMeta.setGravity(Gravity.END);
                tripMeta.setLetterSpacing(.02f);
                tripMeta.setPaddingRelative(ui.dp(8), 0, 0, 0);
                headline.addView(tripMeta, new LinearLayout.LayoutParams(0, -2, 1));
                LinearLayout top = tripReadingsRow(trip, ui.dp(112));
                tripReadings[0] = new Reading(top, "DISTÂNCIA", 32);
                tripReadings[1] = new Reading(top, "COMBUSTÍVEL", 32);
                tripReadings[2] = new Reading(top, "ELÉTRICO", 32);
                tripDivider = new View(ui.context);
                trip.addView(tripDivider, new LinearLayout.LayoutParams(-1, ui.dp(1)));
                LinearLayout figures = tripReadingsRow(trip, 0);
                tripReadings[3] = new Reading(figures, "GASOLINA", 22);
                tripReadings[4] = new Reading(figures, "BATERIA", 22);
                tripReadings[5] = new Reading(figures, "RECUPERADO", 22);
                finishButton = add(row(left), "Finalizar viagem", Workspace.this::confirmFinish);

                chart = tile(right, "energy:chart-zone", 308, 0);
                windowTitle = caption("", 13);
                windowTitle.setTypeface(NativeFonts.bold());
                chart.addView(windowTitle);
                LinearLayout legend = row(chart);
                legend.setGravity(Gravity.CENTER_VERTICAL);
                legendLabels[0] = legendItem(legend, "L/100 km", NativePanelEnergyPresentation.FUEL, 0);
                legendLabels[1] = legendItem(legend, "kW tração", NativePanelEnergyPresentation.DRIVE, 0);
                legendLabels[2] = legendItem(legend, "kW regen.", NativePanelEnergyPresentation.REGEN, 0);
                legendLabels[3] = legendItem(legend, "médias", NativePanelEnergyPresentation.FUEL, NativePanelEnergyPresentation.DRIVE);
                if (wide) {
                    controls = row(chart);
                    chartPeriod = segment(controls, "", 0, Workspace.this::selectChartSpan);
                    chartDetail = segment(controls, "", 0, Workspace.this::selectChartDensity);
                    ((NativePanelEnergySegment) chartPeriod).display(false);
                    ((NativePanelEnergySegment) chartDetail).display(false);
                } else controls = null;
                graph = new LiveChart(ui, true);
                graph.setTag("energy:live-chart");
                chart.addView(graph, new LinearLayout.LayoutParams(-1, 0, 1));
                levels = tile(right, "energy:levels", 62, 10);
                levelsTitle = caption("NÍVEIS", 13);
                levelsTitle.setTypeface(NativeFonts.bold());
                levels.addView(levelsTitle);
                LinearLayout gauges = row(levels);
                gauges.setGravity(Gravity.CENTER_VERTICAL);
                tank = new LevelLine(gauges, false);
                battery = new LevelLine(gauges, true);
            }

            private LinearLayout tile(LinearLayout parent, String name, int height, int margin) {
                LinearLayout tile = new LinearLayout(ui.context);
                tile.setOrientation(LinearLayout.VERTICAL);
                tile.setTag(name);
                tile.setPadding(ui.dp(14), ui.dp(7), ui.dp(14), ui.dp(7));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, ui.dp(height));
                params.topMargin = ui.dp(margin);
                parent.addView(tile, params);
                return tile;
            }

            private LinearLayout tripReadingsRow(LinearLayout parent, int height) {
                LinearLayout row = new LinearLayout(ui.context);
                row.setGravity(Gravity.CENTER_VERTICAL);
                parent.addView(row, new LinearLayout.LayoutParams(-1, height, height == 0 ? 1f : 0f));
                return row;
            }

            private TextView legendItem(LinearLayout row, String text, int color, int second) {
                View swatch = new View(ui.context) {
                    private final Paint paint = NativeFonts.paint();
                    @Override protected void onDraw(Canvas canvas) {
                        paint.setColor(color);
                        float corner = getHeight() * .5f;
                        if (second == 0) canvas.drawRoundRect(0, 0, getWidth(), getHeight(), corner, corner, paint);
                        else {
                            canvas.drawRect(0, 0, getWidth() * .45f, getHeight(), paint);
                            paint.setColor(second);
                            canvas.drawRect(getWidth() * .55f, 0, getWidth(), getHeight(), paint);
                        }
                    }
                };
                LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(ui.dp(12), ui.dp(4));
                size.setMarginStart(ui.dp(8));
                size.setMarginEnd(ui.dp(5));
                row.addView(swatch, size);
                TextView view = caption(text, 12);
                view.setLetterSpacing(0f);
                row.addView(view, new LinearLayout.LayoutParams(-2, -2));
                return view;
            }

            private TextView caption(String title, int size) {
                TextView view = new TextView(ui.context);
                view.setText(title);
                view.setTextSize(size);
                view.setTextColor(ui.muted());
                view.setIncludeFontPadding(false);
                view.setSingleLine(true);
                view.setEllipsize(TextUtils.TruncateAt.END);
                view.setLetterSpacing(.07f);
                return view;
            }

            void update(Snapshot s) {
                int fill = ui.night() ? 0x0affffff : 0x0a000000;
                if (tileColor != fill) {
                    tileColor = fill;
                    instant.setBackground(ui.box(fill, 0, 16));
                    trip.setBackground(ui.box(fill, 0, 16));
                    chart.setBackground(ui.box(fill, 0, 16));
                    levels.setBackground(ui.box(fill, 0, 16));
                    tripDivider.setBackgroundColor(ui.night() ? 0x14ffffff : 0x14182a38);
                    for (TextView item : legendLabels) item.setTextColor(ui.muted());
                    levelsTitle.setTextColor(ui.muted());
                }
                int muted = ui.muted(), ink = ui.ink();
                boolean stopped = s.fuelNote.startsWith("MOTOR DESLIGADO");
                boolean idle = NativePanelData.finite(s.idleFuelPerHour);
                boolean litresPer100 = "l100".equals(ui.preference(FUEL_UNIT, "kml"));
                boolean distancePerKwh = "kmkwh".equals(ui.preference(EV_UNIT, "kwh100"));
                String fuelValue = stopped ? "Motor\ndesligado" : idle ? NativePanelEnergyPresentation.number(s.idleFuelPerHour, 1)
                        : NativePanelEnergyPresentation.fuel(s.fuelKmPerL, litresPer100);
                String fuelUnit = stopped ? "" : idle ? "L/h" : NativePanelEnergyPresentation.fuelUnit(litresPer100, false);
                fuel.display(fuelValue, fuelUnit, stopped ? muted : ink, stopped || idle);
                electric.display(NativePanelEnergyPresentation.electric(s.electricPer100, distancePerKwh),
                        NativePanelEnergyPresentation.electricUnit(distancePerKwh, false),
                        s.kw < -.4 ? NativePanelEnergyPresentation.REGEN : ink, false);
                JSONObject row = s.trip;
                ui.text(tripTitle, row == null ? "NENHUMA VIAGEM" : s.demo || ui.energyData.live != null ? "VIAGEM ATUAL" : "ÚLTIMA VIAGEM");
                tripTitle.setTextColor(muted);
                tripMeta.setTextColor(muted);
                ui.text(tripMeta, row == null ? "" : NativePanelGlance.joined(NativePanelData.duration(row.optLong("driveMs") + row.optLong("idleMs")),
                        NativePanelData.finite(row.optDouble("evShare")) ? NativePanelData.limit(row.optDouble("evShare") * 100, 0, "% elétrico") : ""));
                tripReadings[0].display(NativePanelEnergyPresentation.distance(row == null ? Double.NaN : row.optDouble("km")), "km", ink, false);
                tripReadings[1].display(NativePanelEnergyPresentation.fuel(s.tripFuel(row), litresPer100),
                        NativePanelEnergyPresentation.fuelUnit(litresPer100, true), ink, false);
                tripReadings[2].display(row == null ? NativePanelData.DASH : NativePanelEnergyPresentation.electric(row.optDouble("kwhPer100Km"), distancePerKwh),
                        NativePanelEnergyPresentation.electricUnit(distancePerKwh, true), ink, false);
                tripReadings[3].display(tripValue(row, "fuelL", 2, " L"), "", ink, false);
                tripReadings[4].display(tripValue(row, "kwhOut", 1, " kWh"), "", ink, false);
                tripReadings[5].display(tripValue(row, "kwhIn", 1, " kWh"), "", ink, false);
                String title = chartSpan.title;
                if (!s.demo && !NativePanelData.finite(s.kw) && s.fuelNote.equals("SEM SINAL")) title += " · SEM SINAL";
                ui.text(windowTitle, title);
                windowTitle.setTextColor(muted);
                if (controls != null) {
                    ui.text(chartPeriod, chartSpan.label);
                    ui.text(chartDetail, chartDensity.label);
                }
                graph.update(s.demo, chartSpan, chartDensity);
                tank.update(s.fuelLevel, s.levelAtStart(false));
                battery.update(s.soc, s.levelAtStart(true));
                NativePanelGlance.show((View) finishButton.getParent(), !ui.demo() && ui.energyData.live != null && ui.host.trips() != null);
            }

            private String tripValue(JSONObject row, String key, int digits, String suffix) {
                double value = row == null ? Double.NaN : row.optDouble(key);
                return NativePanelData.finite(value) ? NativePanelEnergyPresentation.number(value, digits) + suffix : NativePanelData.DASH;
            }

            private final class Reading {
                private final TextView caption, value, unit;
                private final int size;
                private boolean shortValue;

                Reading(LinearLayout row, String name, int size) {
                    this.size = size;
                    boolean instant = size > 33;
                    LinearLayout column = new LinearLayout(ui.context);
                    column.setOrientation(LinearLayout.VERTICAL);
                    column.setGravity(Gravity.CENTER_HORIZONTAL);
                    row.addView(column, new LinearLayout.LayoutParams(0, instant ? -1 : -2, 1));
                    caption = caption(name, 12);
                    caption.setTypeface(NativeFonts.of("sans-serif-medium", Typeface.NORMAL));
                    caption.setGravity(Gravity.CENTER);
                    column.addView(caption);
                    value = caption("—", size);
                    value.setTypeface(NativeFonts.of("sans-serif-medium", Typeface.NORMAL));
                    value.setLetterSpacing(0f);
                    value.setFontFeatureSettings("tnum");
                    value.setGravity(Gravity.CENTER);
                    column.addView(value, new LinearLayout.LayoutParams(-1, instant ? ui.dp(48) : -2));
                    unit = caption("", instant ? 14 : 12);
                    unit.setLetterSpacing(0f);
                    unit.setGravity(Gravity.CENTER);
                    column.addView(unit);
                }

                void display(String shown, String suffix, int color, boolean word) {
                    if (shortValue != word) {
                        shortValue = word;
                        value.setTextSize(word ? 18 : size);
                        value.setSingleLine(!word);
                        value.setMaxLines(word ? 2 : 1);
                    }
                    ui.text(value, shown);
                    value.setTextColor(color);
                    caption.setTextColor(ui.muted());
                    unit.setTextColor(ui.muted());
                    ui.text(unit, suffix);
                    NativePanelGlance.show(unit, !suffix.isEmpty() && !shown.equals("—"));
                }
            }

            private final class LevelLine {
                private final boolean electric;
                private final TextView percentage, delta;
                private final LevelView gauge;

                LevelLine(LinearLayout row, boolean electric) {
                    this.electric = electric;
                    LinearLayout cell = column(row, 1f);
                    cell.setOrientation(LinearLayout.HORIZONTAL);
                    cell.setGravity(Gravity.CENTER_VERTICAL);
                    percentage = caption("—", 17);
                    percentage.setTypeface(NativeFonts.bold());
                    cell.addView(percentage);
                    gauge = new LevelView(ui, electric, true);
                    LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ui.dp(8), 1);
                    params.setMarginStart(ui.dp(8));
                    params.setMarginEnd(ui.dp(8));
                    cell.addView(gauge, params);
                    delta = caption("", 10);
                    cell.addView(delta);
                }

                void update(double level, double start) {
                    NativePanelEnergyLevel reading = new NativePanelEnergyLevel(level, start);
                    String percent = NativePanelData.limit(reading.now, 0, "%");
                    ui.text(percentage, percent);
                    percentage.setContentDescription((electric ? "Bateria " : "Tanque ") + percent);
                    percentage.setTextColor(electric ? NativePanelEnergyPresentation.DRIVE : NativePanelEnergyPresentation.FUEL);
                    delta.setTextColor(ui.muted());
                    ui.text(delta, reading.delta(ui.prices.capacity(electric), electric ? " kWh" : " L", electric ? 1 : 0).replace(',', '.'));
                    gauge.update(reading);
                }
            }
        }

        private void confirmFinish() {
            if (ui.demo()) return;
            TripBridge bridge = ui.host.trips();
            JSONObject live = ui.energyData.live;
            if (bridge == null || live == null) return;
            long start = live.optLong("startMs");
            new AlertDialog.Builder(ui.context).setTitle("Finalizar viagem?")
                    .setMessage("O gravador vai encerrar esta viagem e salvá-la se houver dados suficientes.")
                    .setNegativeButton("Cancelar", null).setPositiveButton("Finalizar", (d, which) -> {
                        JSONObject current = ui.energyData.live;
                        if (!p.isAttachedToWindow() || ui.demo() || current == null || current.optLong("startMs") != start) return;
                        bridge.finishTrip();
                        ui.energyData.refreshAfterFinish();
                        selection.tab = 1;
                        if (tab != 1) render(1, true);
                        selectTrip(start, false);
                    }).show();
        }

        private void selectChartSpan() {
            NativePanelEnergyChart.Span[] choices = NativePanelEnergyChart.Span.values();
            String[] labels = new String[choices.length];
            for (int i = 0; i < labels.length; i++) labels[i] = choices[i].label;
            new AlertDialog.Builder(ui.context).setTitle("Janela do gráfico")
                    .setSingleChoiceItems(labels, chartSpan.ordinal(), (dialog, choice) -> {
                        chartSpan = choices[choice];
                        ui.preferenceSet(NativePanelEnergyChart.SPAN_KEY, chartSpan.key);
                        if (tab == 3) render(3);
                        else update();
                        dialog.dismiss();
                    }).setNegativeButton("Cancelar", null).show();
        }

        private void selectChartDensity() {
            NativePanelEnergyChart.Density[] choices = NativePanelEnergyChart.Density.values();
            String[] labels = new String[choices.length];
            for (int i = 0; i < labels.length; i++) labels[i] = choices[i].label;
            new AlertDialog.Builder(ui.context).setTitle("Detalhe do gráfico")
                    .setSingleChoiceItems(labels, chartDensity.ordinal(), (dialog, choice) -> {
                        chartDensity = choices[choice];
                        ui.preferenceSet(NativePanelEnergyChart.DENSITY_KEY, chartDensity.key);
                        if (tab == 3) render(3);
                        else update();
                        dialog.dismiss();
                    }).setNegativeButton("Cancelar", null).show();
        }

        private LinearLayout levelColumn(LinearLayout levels) {
            LinearLayout column = new LinearLayout(ui.context);
            column.setOrientation(LinearLayout.VERTICAL);
            p.cell(levels, column);
            return column;
        }

        String liveStats(Snapshot s) {
            JSONObject trip = s.trip;
            if (trip == null) return "NENHUMA VIAGEM";
            String cost = ui.prices.cost(trip);
            return (ui.energyData.live == null && !s.demo ? "ÚLTIMA VIAGEM" : "VIAGEM ATUAL") + "\n"
                    + NativePanelGlance.joined(NativePanelData.limit(trip.optDouble("km"), 1, " km"), s.railSummary(), cost);
        }

        void renderTrips() {
            LinearLayout listColumn = body;
            if (splitTrips()) {
                LinearLayout panes = row(body);
                listColumn = column(panes, .78f);
                tripDetailColumn = column(panes, 2.22f);
                listColumn.setTag("energy:trip-list");
                tripDetailColumn.setTag("energy:trip-detail");
                label(tripDetailColumn, "Selecione uma viagem", 12, true);
            }
            LinearLayout actions = row(listColumn);
            TextView select = add(actions, pick.active ? "Cancelar seleção" : "Selecionar", () -> {
                pick.reset(!pick.active); render(1);
            });
            ui.styleButton(select, pick.active, !ui.energyData.demoHistory(ui));
            currentTrip = add(actions, pick.active ? "Exportar seleção" : "Viagem atual", () -> {
                JSONObject live = currentLive();
                if (pick.active) export(pick.snapshot());
                else if (live != null) selectTrip(live.optLong("startMs"), true);
            });
            GestureRegion listContent = gestureRegion(listColumn, "energy:trip-rows");
            tripsEmpty = label(listContent, "", 12, true);
            tripList = new LinearLayout(ui.context);
            tripList.setOrientation(LinearLayout.VERTICAL);
            if (splitTrips()) {
                ScrollView scroll = new ScrollView(ui.context);
                scroll.addView(tripList, new ScrollView.LayoutParams(-1, -2));
                listContent.addView(scroll, new LinearLayout.LayoutParams(-1, ui.dp(p.popup ? 260 : 190)));
            } else listContent.addView(tripList);
            populateTrips(ui.energyData.displayTrips(ui));
        }

        private boolean splitTrips() { return p.popup || wide; }

        JSONObject currentLive() {
            return ui.demo() ? ui.energyData.examples().live(System.currentTimeMillis()) : ui.energyData.live;
        }

        void populateTrips(JSONArray trips) {
            if (tripList == null) return;
            rendered = trips;
            tripList.removeAllViews();
            if (trips == null) return;
            int count = NativePanelTripList.visibleCount(trips, olderTrips, selection.savedTrip);
            for (int i = 0; i < count; i++) {
                JSONObject item = trips.optJSONObject(i);
                if (item == null) continue;
                long id = item.optLong("startMs");
                String start = NativePanelGlance.string(item, "startPlace");
                String end = NativePanelGlance.string(item, "endPlace");
                boolean named = !start.isEmpty() || !end.isEmpty();
                String dayTime = when(id);
                String title = !named ? dayTime : start.equals(end) ? start
                        : (start.isEmpty() ? "—" : start) + " → " + (end.isEmpty() ? "—" : end);
                long duration = item.optLong("driveMs") + item.optLong("idleMs");
                String meta = named ? dayTime : duration > 0 ? NativePanelData.duration(duration) : "";
                String text = title + "\n" + NativePanelGlance.joined(meta, NativePanelData.limit(item.optDouble("km"), 1, " km"));
                TextView b = add(row(tripList), (pick.active && pick.ids.contains(id) ? "✓ " : "") + text, () -> {
                    if (pick.active) {
                        clearTripExport();
                        if (!pick.ids.add(id)) pick.ids.remove(id);
                        populateTrips(ui.energyData.displayTrips(ui));
                        updateTripList();
                    } else selectTrip(id, false);
                });
                b.setTag("energy:trip:" + id);
                ui.styleButton(b, pick.active ? pick.ids.contains(id) : !liveDetail && detailId == id, true);
            }
            if (count < trips.length()) {
                add(row(tripList), "Viagens anteriores", () -> {
                    olderTrips = true;
                    populateTrips(ui.energyData.displayTrips(ui));
                }).setTag("energy:older-trips");
            }
        }

        private void focusTrip(long id, boolean live) {
            if (id != detailId) clearTripExport();
            if (tripList != null && !pick.active) {
                TextView previous = liveDetail ? null : tripList.findViewWithTag("energy:trip:" + detailId);
                TextView next = live ? null : tripList.findViewWithTag("energy:trip:" + id);
                if (previous != null && previous != next) ui.styleButton(previous, false, true);
                if (next != null) ui.styleButton(next, true, true);
            }
            detailId = id;
            liveDetail = live;
            updateTripList();
        }

        void showTrip(long id, boolean live) {
            if (id <= 0) return;
            long request = ++tripRequest;
            tripsListOnly = false;
            renderedLive = null;
            exampleDetail = ui.demo();
            if (exampleDetail) {
                NativePanelDemoTrips samples = ui.energyData.examples();
                JSONObject row = live ? samples.live(System.currentTimeMillis()) : null;
                if (!live) for (int i = 0; i < samples.trips.length(); i++) {
                    JSONObject t = samples.trips.optJSONObject(i);
                    if (t != null && t.optLong("startMs") == id) { row = t; break; }
                }
                if (row == null) {
                    render(manager != null ? NativePanelTripManager.MODE : 1, true);
                    return;
                }
                focusTrip(id, live);
                detail = samples.detail(row);
                renderedLive = live ? row : null;
                map = null;
                drawDetail();
                return;
            }
            if (ui.host.trips() == null) return;
            ui.prices.refresh();
            focusTrip(id, live);
            lastPoint = 0;
            detailAt = SystemClock.elapsedRealtime();
            loadingPoints = false;
            detail = null;
            map = null;
            drawDetail();
            if (live) { fetchLive(id); return; }
            loadSaved(ui.host.trips(), id, request, 0);
        }

        private boolean waitingFor(long id, long request) {
            return p.isAttachedToWindow() && (tab == 1 || manager != null) && detailId == id && tripRequest == request;
        }

        private void loadSaved(TripBridge bridge, long id, long request, int attempt) {
            ui.worker(() -> {
                JSONObject value = NativePanelRange.parse(bridge.getTrip(Long.toString(id), 800));
                Bitmap bitmap = NativePanelTripLoad.result(id, value, attempt) == NativePanelTripLoad.Result.SAVED
                        ? fromDataUrl(bridge.getTripMap(Long.toString(id))) : null;
                return new Object[]{value, bitmap};
            }, result -> {
                if (!waitingFor(id, request)) return;
                JSONObject saved = result == null ? null : (JSONObject) result[0];
                switch (NativePanelTripLoad.result(id, saved, attempt)) {
                    case SAVED:
                        detail = saved;
                        map = (Bitmap) result[1];
                        drawDetail();
                        break;
                    case RETRY:
                        p.postDelayed(() -> {
                            if (waitingFor(id, request)) loadSaved(bridge, id, request, attempt + 1);
                        }, NativePanelTripLoad.RETRY_MS);
                        break;
                    case LIST:
                        ui.energyData.refreshAfterFinish();
                        render(manager != null ? NativePanelTripManager.MODE : 1, true);
                        break;
                }
            });
        }

        void fetchLive(long id) {
            if (ui.demo()) return;
            TripBridge bridge = ui.host.trips();
            if (id <= 0 || bridge == null) return;
            loadingPoints = true;
            long request = tripRequest;
            long after = lastPoint;
            ui.worker(() -> NativePanelRange.parse(bridge.getTripPointsSince(Long.toString(id), Long.toString(after), 800)), result -> {
                if (!liveDetail || !waitingFor(id, request)) return;
                loadingPoints = false;
                detailAt = SystemClock.elapsedRealtime();
                if (result == null) return;
                JSONObject live = ui.energyData.live;
                if (live != null && live.optLong("startMs") != id) { showTrip(id, false); return; }
                JSONArray next = result.optJSONArray("points");
                JSONArray saved = detail == null ? null : detail.optJSONArray("points");
                boolean first = detail == null;
                int count = next == null ? 0 : next.length();
                JSONArray stops = result.optJSONArray("stops");
                JSONArray oldStops = detail == null ? null : detail.optJSONArray("stops");
                if (!first && count == 0 && sameStops(oldStops, stops)) return;
                JSONArray all = saved == null ? new JSONArray() : saved;
                if (count > 0) {
                    NativePanelTripStats.RouteUpdate merged = NativePanelTripStats.appendRoute(saved, next, lastPoint, 3000);
                    all = merged.points;
                    lastPoint = merged.latest;
                }
                try {
                    JSONObject updated = new JSONObject(live == null ? "{}" : live.toString());
                    updated.put("startMs", id).put("points", all);
                    if (stops != null) updated.put("stops", stops);
                    detail = updated;
                } catch (org.json.JSONException invalid) { return; }
                if (first) drawDetail();
                else if (routeMap != null) routeMap.setTrip(detail, null, showHalts);
                else if (routeGraphic != null) routeGraphic.update(detail, selection.mapMetric);
                if (!first && !sameStops(oldStops, stops)) refreshDetailStats(renderedLive == null ? detail : renderedLive);
            });
        }

        private void updateDemoTrip() {
            NativePanelDemoTrips examples = ui.energyData.examples();
            JSONObject summary = examples.live(System.currentTimeMillis());
            if (summary == renderedLive) return;
            renderedLive = summary;
            JSONObject next = examples.detail(summary);
            if (detail != next) {
                detail = next;
                if (routeMap != null) routeMap.setTrip(detail, null, showHalts);
                if (routeGraphic != null) routeGraphic.update(detail, selection.mapMetric);
            }
            refreshDetailStats(summary);
        }

        private static boolean sameStops(JSONArray one, JSONArray two) {
            if (one == null || one.length() == 0) return two == null || two.length() == 0;
            return two != null && one.length() == two.length() && one.toString().equals(two.toString());
        }

        void drawDetail() {
            if (manager != null) {
                manager.drawMap();
                return;
            }
            closeMapOverlay();
            LinearLayout target = splitTrips() && tripDetailColumn != null ? tripDetailColumn : body;
            target.removeAllViews();
            routeMap = null;
            routeGraphic = null;
            detailDriving = detailFuel = detailElectric = detailGuidance = detailGuideHeading = null;
            detailPrice = detailPriceHeading = null;
            LinearLayout actions = row(target);
            if (!wide) segment(actions, "‹ Viagens", 0, () -> render(1, true)).display(false);
            segment(actions, "Mapa", 0, () -> showTripPane(false)).display(!selection.dataOnly && !selection.useProfile);
            segment(actions, "Gráfico", 0, () -> showTripPane(true)).display(!selection.dataOnly && selection.useProfile);
            if (!wide) segment(actions, "Dados", 0, () -> {
                selection.dataOnly = true;
                drawDetail();
            }).display(selection.dataOnly);
            if (!liveDetail && !exampleDetail) add(actions, "Exportar", () -> export(Long.toString(detailId)));
            if (liveDetail && !exampleDetail && !ui.demo()) add(actions, "Finalizar", this::confirmFinish);
            label(target, liveDetail ? "VIAGEM ATUAL" : when(detailId), 13, false);
            if (detail == null) {
                label(target, "Aguardando dados da viagem…", 12, true);
                return;
            }
            LinearLayout graphColumn = target;
            LinearLayout dataColumn = null;
            if (wide) {
                LinearLayout panes = row(target);
                graphColumn = column(panes, 1.12f);
                dataColumn = column(panes, 1, new GestureRegion(ui.context, "energy:trip-data"));
            } else if (selection.dataOnly) {
                dataColumn = new GestureRegion(ui.context, "energy:trip-data");
                target.addView(dataColumn, new LinearLayout.LayoutParams(-1, -2));
            }
            if (wide || !selection.dataOnly) {
                LinearLayout graphControls = row(graphColumn);
                String[] keys = {"speed", "fuel", "ev", "alt"};
                String[] labels = {"Velocidade", "Combustível", "Elétrico", "Altitude"};
                TextView[] metricButtons = new TextView[keys.length];
                for (int i = 0; i < keys.length; i++) {
                    String key = keys[i];
                    TextView choice = add(graphControls, labels[i], () -> {
                        selection.mapMetric = key;
                        if (routeMap != null) chooseMapMetric();
                        else if (routeGraphic != null) routeGraphic.update(detail, selection.mapMetric);
                        for (int j = 0; j < keys.length; j++) ui.styleButton(metricButtons[j], key.equals(keys[j]), true);
                    });
                    if (wide) {
                        String[] shortNames = {"Vel.", "Comb.", "EV", "Alt."};
                        choice.setText(shortNames[i]);
                        choice.setContentDescription(labels[i]);
                    }
                    metricButtons[i] = choice;
                    ui.styleButton(choice, selection.mapMetric.equals(key), true);
                }
                if (!selection.useProfile) {
                    LinearLayout actionsMap = row(graphColumn);
                    routeMap = new NativeRouteMap(ui.context, detail, map, showHalts);
                    routeMap.setLive(liveDetail);
                    chooseMapMetric();
                    routeMap.setExpandAction(this::toggleMapOverlay);
                    add(actionsMap, "Ampliar mapa", this::toggleMapOverlay);
                    graphColumn.addView(routeMap, new LinearLayout.LayoutParams(-1, ui.dp(185)));
                } else {
                    routeGraphic = new RouteGraphic(ui, detail, selection.mapMetric);
                    graphColumn.addView(routeGraphic, new LinearLayout.LayoutParams(-1, ui.dp(150)));
                }
            }
            if (dataColumn == null) return;
            label(dataColumn, "VIAGEM", 10, true);
            detailDriving = label(dataColumn, "", 13, false);
            label(dataColumn, "COMBUSTÍVEL", 10, true);
            detailFuel = label(dataColumn, "", 13, false);
            label(dataColumn, "ELÉTRICO", 10, true);
            detailElectric = label(dataColumn, "", 13, false);
            detailPriceHeading = label(dataColumn, "CUSTO ESTIMADO", 10, true);
            detailPrice = label(dataColumn, "", 13, false);
            detailGuideHeading = label(dataColumn, "ANDROID AUTO", 10, true);
            detailGuidance = label(dataColumn, "", 12, false);
            refreshDetailStats(liveDetail && renderedLive != null ? renderedLive : detail);
            JSONArray segments = detail.optJSONArray("settingSegments");
            if (segments != null && segments.length() > 0) {
                Snapshot s = new Snapshot(ui);
                label(dataColumn, "AJUSTES AO LONGO DA VIAGEM", 10, true);
                for (int i = 0; i < segments.length(); i++) {
                    JSONObject segment = segments.optJSONObject(i);
                    if (segment == null || segment.optDouble("km", 0) < .05) continue;
                    double fuel = segment.optDouble("kmPerL"), electric = segment.optDouble("kwhPer100Km");
                    label(dataColumn, NativePanelGlance.joined(NativePanelGlance.string(segment, "label"), NativePanelData.limit(segment.optDouble("km"), 1, " km"),
                            NativePanelData.finite(fuel) ? s.fuel(fuel) + " " + s.fuelUnit() : "",
                            NativePanelData.finite(electric) ? s.electric(electric) + " " + s.evUnit() : ""), 12, false);
                }
            }
            ArrayList<String> insights = NativePanelTripStats.insights(detail, ui.energyData.displayTrips(ui));
            if (!insights.isEmpty()) {
                label(dataColumn, "ANÁLISE DA VIAGEM", 10, true);
                for (String insight : insights) label(dataColumn, insight, 12, false);
            }
            JSONArray entries = detail.optJSONArray("stops");
            if (entries != null) for (int i = 0; i < entries.length(); i++) {
                JSONObject stop = entries.optJSONObject(i);
                if (stop == null) continue;
                boolean charge = "charge".equals(stop.optString("kind"));
                String title = charge ? "Recarga" : "Abastecimento";
                label(dataColumn, NativePanelGlance.joined(when(stop.optLong("t")), title,
                        NativePanelData.limit(stop.optDouble("amount"), charge ? 0 : 1, charge ? "%" : " L")), 11, true);
            }
        }

        private void showTripPane(boolean profile) {
            selection.dataOnly = false;
            selection.useProfile = profile;
            drawDetail();
        }

        private void refreshDetailStats(JSONObject summary) {
            if (detailDriving == null || summary == null) return;
            Snapshot model = new Snapshot(ui);
            JSONObject uploaded = !liveDetail ? savedSummary(ui.energyData.displayTrips(ui), detailId) : summary;
            JSONArray replenishments = detail == null ? null : detail.optJSONArray("stops");
            ui.text(detailDriving, NativePanelTripStats.driving(summary, uploaded));
            ui.text(detailFuel, NativePanelTripStats.fuel(model, summary, replenishments));
            ui.text(detailElectric, NativePanelTripStats.electric(model, summary, replenishments));
            String guidance = summary.optInt("guided") != 0 ? NativePanelTripStats.guidance(summary) : "";
            ui.text(detailGuidance, guidance);
            NativePanelGlance.show(detailGuidance, !guidance.isEmpty());
            NativePanelGlance.show(detailGuideHeading, !guidance.isEmpty());
            refreshDetailCost(summary);
        }

        private static JSONObject savedSummary(JSONArray trips, long id) {
            if (trips != null) for (int i = 0; i < trips.length(); i++) {
                JSONObject row = trips.optJSONObject(i);
                if (row != null && row.optLong("startMs") == id) return row;
            }
            return null;
        }

        private void refreshDetailCost(JSONObject summary) {
            String cost = ui.prices.cost(summary);
            ui.text(detailPrice, cost);
            NativePanelGlance.show(detailPriceHeading, !cost.isEmpty());
            NativePanelGlance.show(detailPrice, !cost.isEmpty());
        }

        void chooseMapMetric() {
            routeMap.setMetric(selection.mapMetric, "l100".equals(ui.preference(FUEL_UNIT, "kml")),
                    "kmkwh".equals(ui.preference(EV_UNIT, "kwh100")));
        }

        private void toggleMapOverlay() {
            if (mapOverlay != null) { closeMapOverlay(); return; }
            if (!(p.getParent() instanceof FrameLayout) || routeMap == null || routeMap.getParent() == null
                    || !p.isAttachedToWindow()) return;
            FrameLayout workspace = (FrameLayout) p.getParent();
            showHalts = !"0".equals(ui.preference(MAP_HALTS, "1"));
            routeMap.setHaltsVisible(showHalts);
            mapOverlay = new NativePanelEnergyMapOverlay(ui, p, routeMap, showHalts, value -> {
                showHalts = value;
                ui.preferenceSet(MAP_HALTS, value ? "1" : "0");
                routeMap.setHaltsVisible(value);
            }, this::closeMapOverlay);
            workspace.addView(mapOverlay, new FrameLayout.LayoutParams(-1, -1));
            mapOverlay.requestFocus();
        }

        private void closeMapOverlay() {
            if (mapOverlay == null) return;
            NativePanelEnergyMapOverlay open = mapOverlay;
            mapOverlay = null;
            open.close();
        }

        void renderHistory() {
            LinearLayout filters = row(body);
            filters.setTag("energy:history-controls");
            filters.setGravity(Gravity.CENTER_VERTICAL);
            if (!wide) {
                LinearLayout display = controlGroup(filters);
                segment(display, "Gráfico", -2, () -> { selection.historyAsList = false; render(2); }).display(!selection.historyAsList);
                segment(display, "Dados", -2, () -> { selection.historyAsList = true; render(2); }).display(selection.historyAsList);
            }
            filters.addView(new View(ui.context), new LinearLayout.LayoutParams(0, 1, 1));
            LinearLayout period = controlGroup(filters);
            for (NativePanelEnergyHistory.Period choice : NativePanelEnergyHistory.Period.values()) {
                segment(period, choice.label, -2, () -> { selection.historyPeriod = choice; render(2); })
                        .display(selection.historyPeriod == choice);
            }
            totals = label(body, "", 15, false);
            tripList = new LinearLayout(ui.context);
            tripList.setOrientation(LinearLayout.VERTICAL);
            body.addView(tripList);
        }

        private LinearLayout controlGroup(LinearLayout parent) {
            LinearLayout group = new LinearLayout(ui.context);
            int padding = ui.dp(3);
            group.setPadding(padding, padding, padding, padding);
            group.setBackground(ui.box(ui.night() ? 0x13ffffff : 0x15182a38, 0, 14));
            parent.addView(group, new LinearLayout.LayoutParams(-2, -2));
            return group;
        }

        void populateHistory() {
            tripList.removeAllViews();
            JSONArray daily = ui.energyData.displayDays(ui);
            long now = System.currentTimeMillis();
            JSONObject recorded = ui.energyData.demoHistory(ui) ? null : ui.energyData.totals;
            NativePanelEnergyHistory history = new NativePanelEnergyHistory(selection.historyPeriod, daily,
                    ui.energyData.displayMonths(ui), recorded, now);
            NativePanelTripStats.Totals values = history.totals;
            ui.text(totals, values.trips == 0 ? "Nenhum histórico no período" :
                    NativePanelGlance.joined(selection.historyPeriod.label, NativePanelData.limit(values.km, 1, " km"),
                            values.trips + (values.trips == 1 ? " viagem" : " viagens")));
            LinearLayout graphColumn = tripList, dataColumn = null;
            if (wide) {
                LinearLayout panes = row(tripList);
                graphColumn = column(panes, 1);
                dataColumn = column(panes, 1, new GestureRegion(ui.context, "energy:history-data"));
            } else if (selection.historyAsList) {
                dataColumn = gestureRegion(tripList, "energy:history-data");
            }
            if ((wide || !selection.historyAsList) && history.peak > 0) {
                label(graphColumn, "DISTÂNCIA · ELÉTRICO / COMBUSTÃO", 11, true);
                graphColumn.addView(new Bars(ui, history), new LinearLayout.LayoutParams(-1, ui.dp(p.popup ? 242 : 124)));
            }
            if (dataColumn == null) return;
            if (values.trips > 0) showHistoryData(dataColumn, history, recorded);
            JSONObject[] extremes = NativePanelTripStats.extremes(ui.energyData.displayTrips(ui), now);
            boolean compareMonths = selection.historyPeriod != NativePanelEnergyHistory.Period.ALL;
            if (!compareMonths && extremes.length != 2) return;
            LinearLayout comparisons = historyTopic(dataColumn,
                    compareMonths ? "ESTE MÊS VS ANTERIOR" : "TUDO", ui.muted());
            comparisons.setTag("energy:history-comparison");
            if (compareMonths) {
                showMonthComparison(comparisons, NativePanelTripStats.compareMonths(daily, now));
            }
            if (extremes.length == 2) {
                LinearLayout compare = row(comparisons);
                String[] names = {"Melhor consumo", "Maior consumo"};
                Snapshot model = new Snapshot(ui);
                for (int i = 0; i < extremes.length; i++) {
                    JSONObject trip = extremes[i];
                    add(compare, names[i] + " · " + model.fuel(trip.optDouble("km") / trip.optDouble("fuelL"))
                            + " " + model.fuelUnit(), () -> openHistoryTrip(trip.optLong("startMs")));
                }
            }
        }

        private void openHistoryTrip(long id) {
            if (id <= 0) return;
            selection.tab = 1;
            // A comparison can point past the first 30 rows. Build that list once
            // with the destination already selected, without loading a default trip.
            selection.savedTrip = id;
            render(1, true);
            showTrip(id, false);
            if (!p.popup || tripList == null || !(tripList.getParent() instanceof ScrollView)) return;
            View selected = tripList.findViewWithTag("energy:trip:" + id);
            if (selected == null) return;
            View row = (View) selected.getParent();
            ScrollView list = (ScrollView) tripList.getParent();
            list.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
                @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                     int oldL, int oldT, int oldR, int oldB) {
                    v.removeOnLayoutChangeListener(this);
                    if (detailId == id && row.getParent() == tripList && row.getBottom() > v.getHeight()) {
                        list.scrollTo(0, row.getBottom() - v.getHeight());
                    }
                }
            });
        }

        private void showMonthComparison(LinearLayout column, NativePanelTripStats.MonthComparison months) {
            NativePanelTripStats.Totals current = months.current, previous = months.previous;
            boolean fuelPer100 = "l100".equals(ui.preference(FUEL_UNIT, "kml"));
            boolean electricPerKwh = "kmkwh".equals(ui.preference(EV_UNIT, "kwh100"));
            boolean totalFuelDistance = "total".equals(ui.preference(FUEL_BASIS, "ice"));
            double fuel = kmPerL(current, totalFuelDistance), previousFuel = kmPerL(previous, totalFuelDistance);
            double electricity = current.km >= .1 ? current.net * 100 / current.km : Double.NaN;
            double previousElectricity = previous.km >= .1 ? previous.net * 100 / previous.km : Double.NaN;
            double share = current.km >= .1 ? current.electric / current.km : Double.NaN;
            double previousShare = previous.km >= .1 ? previous.electric / previous.km : Double.NaN;
            boolean comparable = months.comparable;
            label(column, "Dias 1–" + months.day + (months.day == months.previousDay
                    ? "" : " · Dias 1–" + months.previousDay + " no mês anterior"), 11, true);
            comparisonRow(column, "Distância", NativePanelData.limit(current.km, 1, " km"),
                    NativePanelEnergyPresentation.relativeChange(current.km, previous.km, comparable, null));
            comparisonRow(column, "Consumo", withUnit(NativePanelEnergyPresentation.fuel(fuel, fuelPer100),
                    NativePanelEnergyPresentation.fuelUnit(fuelPer100, true)),
                    NativePanelEnergyPresentation.relativeChange(fuelPer100 ? 100 / fuel : fuel,
                            fuelPer100 ? 100 / previousFuel : previousFuel, comparable, !fuelPer100));
            comparisonRow(column, "Combustível", NativePanelData.limit(current.fuel, 1, " L"),
                    NativePanelEnergyPresentation.relativeChange(current.fuel, previous.fuel, comparable, false));
            comparisonRow(column, "Elétrico", withUnit(NativePanelEnergyPresentation.electric(electricity, electricPerKwh),
                    NativePanelEnergyPresentation.electricUnit(electricPerKwh, true)),
                    NativePanelEnergyPresentation.relativeChange(NativePanelEnergyChart.electricDisplay(electricity, electricPerKwh),
                            NativePanelEnergyChart.electricDisplay(previousElectricity, electricPerKwh), comparable, electricPerKwh));
            comparisonRow(column, "% elétrico", NativePanelData.limit(share * 100, 0, "%"),
                    NativePanelEnergyPresentation.shareChange(share, previousShare, comparable));
        }

        private void comparisonRow(LinearLayout column, String name, String value, NativePanelEnergyPresentation.Change change) {
            LinearLayout line = row(column);
            p.cell(line, p.text(name, 11, true));
            p.cell(line, p.text(value, 12, false));
            TextView delta = p.text(change.label, 11, true);
            delta.setGravity(Gravity.END);
            if (change.tone != 0) {
                delta.setTextColor(change.tone > 0 ? ui.night() ? 0xff6aebb1 : 0xff12684d
                        : ui.night() ? 0xffff9292 : 0xffa02d37);
            }
            p.cell(line, delta);
        }

        private static double kmPerL(NativePanelTripStats.Totals totals, boolean totalDistance) {
            return NativePanelEnergyHistory.fuelRatio(totals.km, totals.electric, totals.fuel, totalDistance);
        }

        void showHistoryData(LinearLayout dataColumn, NativePanelEnergyHistory history, JSONObject recorded) {
            NativePanelTripStats.Totals t = history.totals;
            Snapshot model = new Snapshot(ui);
            double engineKm = Math.max(0, t.km - t.electric);
            double kmPerL = kmPerL(t, "total".equals(ui.preference(FUEL_BASIS, "ice")));
            double kwh100 = t.km >= .1 ? t.net * 100 / t.km : Double.NaN;
            double tank = ui.prices.capacity(false);
            double measured = recorded == null ? Double.NaN : recorded.optDouble("capacityKwh");
            double capacity = measured > 0 ? measured : ui.prices.capacity(true);
            JSONObject stops = ui.energyData.displayStops(ui, selection.historyPeriod);
            LinearLayout topics = p.popup && !wide ? row(dataColumn) : dataColumn;
            LinearLayout distanceCard = historyTopic(topics, "DISTÂNCIA", ui.muted());
            label(distanceCard, NativePanelGlance.joined(history.electricDistance(),
                    NativePanelData.limit(engineKm, 1, " km a combustão"),
                    NativePanelData.duration(t.driveMs), history.distanceAverages()), 13, false);
            if (selection.historyPeriod == NativePanelEnergyHistory.Period.ALL && recorded != null && !recorded.isNull("firstDay")) {
                label(distanceCard, "Desde " + recorded.optString("firstDay"), 11, true);
            }
            LinearLayout fuelCard = historyTopic(topics, "COMBUSTÍVEL", NativePanels.FUEL_COLOR);
            label(fuelCard, NativePanelGlance.joined(withUnit(model.fuel(kmPerL), model.fuelUnit()),
                    NativePanelData.limit(t.fuel, 1, " L consumidos"),
                    t.fuel >= 1 ? NativePanelData.limit(t.km / t.fuel * tank, 0, " km por tanque (estimativa)") : ""), 13, false);
            if (stops != null && stops.optInt("refuels") > 0) {
                label(fuelCard, stops.optInt("refuels") + " abastecimentos · "
                        + NativePanelData.limit(stops.optDouble("refuelPct", 0) * tank / 100, 1, " L"), 12, false);
            }
            LinearLayout electricCard = historyTopic(topics, "ELETRICIDADE", NativePanels.REGEN_COLOR);
            label(electricCard, NativePanelGlance.joined(withUnit(model.electric(kwh100), model.evUnit()),
                    NativePanelData.limit(t.drawn, 1, " kWh da bateria"),
                    history.recoveredEnergy()), 13, false);
            String trim = NativePanelPower.variant(ui);
            boolean plugIn = !"hev2".equals(trim);
            if (stops != null && stops.optInt("charges") > 0) {
                label(electricCard, stops.optInt("charges") + " recargas · "
                        + NativePanelData.limit(stops.optDouble("chargePct", 0) * capacity / 100, 1, " kWh"), 12, false);
            }
            label(electricCard, NativePanelData.limit(capacity, 1, measured > 0 ? " kWh medidos" : " kWh nominais"), 12, false);
            if (plugIn && t.electric >= 20 && t.net > 0 && capacity > 0) {
                double perCharge = capacity * t.electric / t.net;
                double wltp = "phev19".equals(trim) ? 115 : 170;
                label(electricCard, NativePanelGlance.joined(NativePanelData.limit(perCharge, 0, " km por carga (estimativa)"),
                        NativePanelData.limit(100 * perCharge / wltp, 0, "% da autonomia WLTP")), 12, false);
            }
            NativePanelPrice.Cost cost = ui.prices.periodCost(history.rows, selection.historyPeriod.monthly());
            if (cost.known) {
                LinearLayout costs = historyTopic(dataColumn, cost.partial ? "CUSTO ESTIMADO · PARCIAL" : "CUSTO ESTIMADO", NativePanels.REGEN_COLOR);
                label(costs, NativePanelGlance.joined(NativePanelPrice.money(cost.total()),
                        t.km >= .5 ? NativePanelPrice.money(cost.total() / t.km) + "/km" : "",
                        "Combustível " + NativePanelPrice.money(cost.knownFuel ? cost.fuel : Double.NaN),
                        "Energia " + NativePanelPrice.money(cost.knownElectric ? cost.electric : Double.NaN)), 13, false);
            }
        }

        private LinearLayout historyTopic(LinearLayout parent, String name, int color) {
            LinearLayout topic;
            if (parent.getOrientation() == LinearLayout.HORIZONTAL) topic = column(parent, 1f);
            else {
                topic = new LinearLayout(ui.context);
                topic.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
                params.topMargin = ui.dp(6);
                parent.addView(topic, params);
            }
            topic.setPadding(ui.dp(12), ui.dp(4), ui.dp(12), ui.dp(6));
            topic.setBackground(ui.box(ui.night() ? 0x0effffff : 0x40ffffff, 0, 14));
            TextView heading = label(topic, name, 12, true);
            heading.setTextColor(color);
            heading.setLetterSpacing(.08f);
            return topic;
        }

        private String withUnit(String value, String unit) { return value.equals("—") ? "" : value + " " + unit; }

        void renderSettings() {
            LinearLayout options = gestureRegion(body, "energy:settings-body");
            label(options, "UNIDADES DE CONSUMO", 11, true);
            setting(options, FUEL_UNIT, "Combustível", "km/L", "kml", "L/100 km", "l100");
            setting(options, EV_UNIT, "Elétrico", "kWh/100 km", "kwh100", "km/kWh", "kmkwh");
            setting(options, FUEL_BASIS, "Base do consumo de combustível", "Só com motor ligado", "ice", "Trajeto todo", "total");
            if (p.popup) {
                LinearLayout chartOptions = row(options);
                add(chartOptions, "Janela do gráfico · " + chartSpan.label, this::selectChartSpan);
                add(chartOptions, "Detalhe do gráfico · " + chartDensity.label, this::selectChartDensity);
            }
            price(options, "Combustível (R$/L)", false);
            price(options, "Energia (R$/kWh)", true);
            boolean ask = ui.prices.ask();
            add(row(options), "Perguntar ao abastecer e recarregar · " + (ask ? "Sim" : "Não"), () -> {
                ui.prices.setAsk(!ask);
                render(3);
            });
            if (!ui.demo() && ui.host.trips() != null) {
                label(options, "EXPORTAR VIAGENS", 11, true);
                add(row(options), "Exportar tudo", () -> export(null));
                attachExport(options);
            }
        }

        private void setConsumptionUnit(String pref, String value) {
            // A popup and an expanded widget can share the same cached history.
            ui.energyData.unitRevision++;
            ui.preferenceSet(pref, value);
            render(3);
        }

        void setting(LinearLayout options, String pref, String label, String a, String va, String b, String vb) {
            label(options, label, 12, false);
            LinearLayout row = row(options);
            TextView one = add(row, a, () -> setConsumptionUnit(pref, va));
            TextView two = add(row, b, () -> setConsumptionUnit(pref, vb));
            String value = ui.preference(pref, va);
            ui.styleButton(one, value.equals(va), true);
            ui.styleButton(two, value.equals(vb), true);
        }

        void price(LinearLayout options, String label, boolean charge) {
            double previous = ui.prices.defaultPrice(charge);
            add(row(options), label + " · " + NativePanelPrice.money(previous), () -> {
                EditText field = new EditText(ui.context);
                field.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
                field.setText(NativePanelData.finite(previous) ? NativePanelData.format(previous, 2) : "");
                new AlertDialog.Builder(ui.context).setTitle(label).setView(field)
                        .setNegativeButton("Cancelar", null).setPositiveButton("Salvar", (dialog, which) -> {
                            double value = NativePanelData.number(field.getText().toString());
                            ui.prices.setDefaultPrice(charge, value);
                            render(3);
                        }).show();
            });
        }

        private void clearTripExport() {
            if (exporter != null) body.removeView(exporter);
            exporter = null;
        }

        private void attachExport(LinearLayout parent) {
            exporter = new LinearLayout(ui.context);
            exporter.setOrientation(LinearLayout.VERTICAL);
            parent.addView(exporter, -1, -2);
            exportStatus = null;
        }

        void export(String ids) {
            if (ui.demo() || (ids != null && ids.isEmpty())) return;
            TripBridge bridge = ui.host.trips();
            if (bridge == null) return;
            if (new ExportStatus(bridge.getExportStatus()).running) {
                android.widget.Toast.makeText(ui.context, "Aguarde a exportação em andamento.",
                        android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            if (ids == null) bridge.exportTrips(); else bridge.exportTripsOf(ids);
            ui.energyData.lastExportIds = ids;
            if (tab == 1 && pick.submitted(ids)) render(1, true);
            if (exporter == null) attachExport(body);
            updateExport(bridge);
        }

        // The workspace already ticks once a second while visible. Replace the
        // entire result together, including buttons bound to the previous ZIP.
        private void updateExport(TripBridge bridge) {
            if (bridge == null) return;
            String raw = bridge.getExportStatus();
            String ids = ui.energyData.lastExportIds;
            if (exportStatus != null && java.util.Objects.equals(exportStatus.raw, raw)
                    && java.util.Objects.equals(renderedExportIds, ids)) return;
            renderedExportIds = ids;
            ExportStatus result = exportStatus = new ExportStatus(raw);
            exporter.removeAllViews();
            if (result.summary.isEmpty()) return;
            TextView status = label(exporter, result.summary, 12, true);
            if (result.canRetry(ids)) {
                add(row(exporter), "Tentar novamente a seleção", () -> {
                    if (ids.equals(ui.energyData.lastExportIds) && result.raw.equals(bridge.getExportStatus())) export(ids);
                    else updateExport(bridge);
                });
            }
            if (result.zip.isEmpty()) return;
            LinearLayout actions = row(exporter);
            add(actions, "QR code", () -> {
                if (result.canShare(bridge.getExportStatus())) NativePanelExportQr.show(p, bridge, result.zip);
                else updateExport(bridge);
            });
            if (result.bluetooth) add(actions, "Bluetooth", () -> {
                if (!result.canShare(bridge.getExportStatus())) {
                    updateExport(bridge);
                    return;
                }
                boolean opened = bridge.sendExportBluetooth(result.zip);
                String message = opened ? "Escolha o celular no Bluetooth e aceite o arquivo. Para iPhone, use o QR code."
                        : "Não foi possível abrir o Bluetooth. Os arquivos foram salvos na central.";
                ui.text(status, result.summary + "\n" + message);
            });
        }

        TextView label(LinearLayout to, String value, int size, boolean muted) {
            TextView t = new TextView(ui.context);
            t.setTextSize(size);
            t.setTextColor(muted ? ui.muted() : ui.ink());
            t.setText(value);
            t.setPadding(0, ui.dp(5), 0, ui.dp(5));
            to.addView(t, new LinearLayout.LayoutParams(-1, -2));
            return t;
        }

        LinearLayout column(LinearLayout row, float weight) {
            return column(row, weight, new LinearLayout(ui.context));
        }

        private LinearLayout column(LinearLayout row, float weight, LinearLayout column) {
            column.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, weight);
            if (row.getChildCount() > 0) params.setMarginStart(ui.dp(9));
            row.addView(column, params);
            return column;
        }

        private GestureRegion gestureRegion(LinearLayout parent, String tag) {
            GestureRegion region = new GestureRegion(ui.context, tag);
            parent.addView(region, new LinearLayout.LayoutParams(-1, -2));
            return region;
        }

        LinearLayout row(LinearLayout to) {
            LinearLayout row = new LinearLayout(ui.context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = ui.dp(4);
            to.addView(row, params);
            return row;
        }

        TextView add(LinearLayout row, String text, Runnable onClick) {
            TextView button = new TextView(ui.context);
            button.setText(text);
            button.setTextSize(12);
            button.setGravity(android.view.Gravity.CENTER);
            button.setMinHeight(ui.dp(40));
            button.setPadding(ui.dp(7), ui.dp(5), ui.dp(7), ui.dp(5));
            button.setOnClickListener(v -> onClick.run());
            button.setFocusable(true);
            ui.styleButton(button, false, true);
            p.cell(row, button);
            return button;
        }
    }

    private static String when(long start) { return new SimpleDateFormat("dd/MM · HH:mm", Locale.getDefault()).format(new Date(start)); }

    private static Bitmap fromDataUrl(String value) {
        if (value == null || !value.startsWith("data:image/")) return null;
        int offset = value.indexOf(',');
        if (offset < 0) return null;
        try {
            byte[] data = Base64.decode(value.substring(offset + 1), Base64.DEFAULT);
            return BitmapFactory.decodeByteArray(data, 0, data.length);
        } catch (IllegalArgumentException ignored) { return null; }
    }

    private static final class LevelView extends View {
        private final Paint paint = NativeFonts.paint();
        private final NativePanels ui;
        private final boolean battery;
        private final boolean popupPalette;
        private ValueAnimator motion;
        private NativePanelEnergyLevel target;
        private float shown;

        LevelView(NativePanels ui, boolean battery) {
            this(ui, battery, false);
        }

        LevelView(NativePanels ui, boolean battery, boolean popupPalette) {
            super(ui.context);
            this.ui = ui;
            this.battery = battery;
            this.popupPalette = popupPalette;
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void update(NativePanelEnergyLevel next) {
            boolean same = target != null && Double.compare(next.now, target.now) == 0;
            if (same && Double.compare(next.start, target.start) == 0) return;
            boolean animate = target != null && NativePanelData.finite(target.now) && NativePanelData.finite(next.now)
                    && ui.foreground && isAttachedToWindow() && isShown();
            target = next;
            if (!same) {
                if (motion != null) motion.cancel();
                if (animate) {
                    motion = ValueAnimator.ofFloat(shown, (float) next.now);
                    motion.setDuration(260);
                    motion.addUpdateListener(value -> {
                        shown = (float) value.getAnimatedValue();
                        invalidate();
                    });
                    motion.start();
                } else shown = NativePanelData.finite(next.now) ? (float) next.now : 0;
            }
            invalidate();
        }

        @Override protected void onDetachedFromWindow() {
            if (motion != null) motion.cancel();
            motion = null;
            if (target != null) shown = NativePanelData.finite(target.now) ? (float) target.now : 0;
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight(), radius = h * .45f;
            paint.setColor(popupPalette ? (ui.night() ? 0x14ffffff : 0x14182a38) : ui.inset());
            canvas.drawRoundRect(0, 0, w, h, radius, radius, paint);
            if (target == null || !NativePanelData.finite(target.now)) return;
            float x = w * shown / 100;
            boolean hasStart = NativePanelData.finite(target.start);
            float mark = hasStart ? w * (float) target.start / 100 : x;
            int color = popupPalette ? (battery ? NativePanelEnergyPresentation.DRIVE : NativePanelEnergyPresentation.FUEL)
                    : battery ? ui.accent() : NativePanels.FUEL_COLOR;
            paint.setColor(color);
            canvas.drawRoundRect(0, 0, Math.min(x, mark), h, radius, radius, paint);
            if (!hasStart) return;
            int gain = popupPalette ? NativePanelEnergyPresentation.REGEN : NativePanels.REGEN_COLOR;
            paint.setColor(x > mark ? gain : (color & 0x00ffffff) | (popupPalette ? 0x47000000 : 0x55000000));
            canvas.drawRect(Math.min(x, mark), 0, Math.max(x, mark), h, paint);
            paint.setColor(ui.ink());
            paint.setStrokeWidth(ui.dp(2));
            mark = Math.max(ui.dp(1), Math.min(w - ui.dp(1), mark));
            canvas.drawLine(mark, 0, mark, h, paint);
        }
    }

    private static final class LiveChart extends View {
        private enum Curve { DRIVE, REGEN, FUEL }

        private final NativePanels ui;
        private final boolean footer, widgetPlot;
        private final float pixel;
        private final Paint paint = NativeFonts.paint();
        private final Path drive = new Path(), regen = new Path(), fuel = new Path();
        private final RectF plot = new RectF();
        private final DashPathEffect dash;
        private NativePanelEnergyChart.Window samples;
        private NativePanelEnergyChart.Span span;
        private NativePanelEnergyChart.Density density;
        private boolean demo, tall, geometryDirty = true;
        private long frameAt = -1;
        private boolean fuelPer100, evByKm;
        private float zero;
        private int peak, trough, fuelPeak;
        private String summary = "", peakLabel = "", troughLabel = "", fuelLabel = "";
        private String leftLabel = "", middleLabel = "";

        LiveChart(NativePanels ui) { this(ui, false); }

        LiveChart(NativePanels ui, boolean footer) {
            this(ui, footer, false);
        }

        LiveChart(NativePanels ui, boolean footer, boolean widgetPlot) {
            super(ui.context);
            this.ui = ui;
            this.footer = footer;
            this.widgetPlot = widgetPlot;
            pixel = getResources().getDisplayMetrics().density;
            dash = new DashPathEffect(new float[]{6 * pixel, 5 * pixel}, 0);
            setContentDescription("Potência do veículo, regeneração e consumo de combustível");
        }

        void update(boolean demo, NativePanelEnergyChart.Span span, NativePanelEnergyChart.Density density) {
            long second = SystemClock.elapsedRealtime() / 1000;
            boolean fuelPer100 = "l100".equals(ui.preference(FUEL_UNIT, "kml"));
            boolean evByKm = "kmkwh".equals(ui.preference(EV_UNIT, "kwh100"));
            if (second == frameAt && this.demo == demo && this.span == span && this.density == density
                    && this.fuelPer100 == fuelPer100 && this.evByKm == evByKm) return;
            if (this.span != span || this.density != density) {
                setContentDescription("Potência do veículo, regeneração e consumo de combustível · "
                        + span.title + " · " + density.label);
            }
            this.demo = demo;
            this.span = span;
            this.density = density;
            this.fuelPer100 = fuelPer100;
            this.evByKm = evByKm;
            frameAt = second;
            geometryDirty = true;
            invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) { geometryDirty = true; }

        private void prepare() {
            geometryDirty = false;
            long now = SystemClock.elapsedRealtime();
            NativePanelEnergyChart.Samples series = demo ? ui.energyHistory.demo(now) : ui.energyHistory.samples;
            int capacity = series.windowCapacity(span, density);
            if (samples == null || samples.x.length != capacity) samples = new NativePanelEnergyChart.Window(capacity);
            series.collect(samples, span, density, now);
            tall = getHeight() >= ui.dp(widgetPlot ? 32 : 72);
            int edge = ui.dp(8);
            int top = ui.dp(widgetPlot || !tall ? 2 : footer ? 4 : 17);
            int bottom = ui.dp(widgetPlot || !tall ? 2 : footer ? 39 : 16);
            plot.set(edge, top, getWidth() - edge, getHeight() - bottom);
            zero = samples.scale.powerY(0, plot.top, plot.bottom);
            drive.rewind(); regen.rewind(); fuel.rewind();
            if (samples.count > 0 && plot.width() > 0) {
                series(samples.kw, Curve.DRIVE, drive);
                if (zero < plot.bottom) series(samples.kw, Curve.REGEN, regen);
                series(samples.fuel, Curve.FUEL, fuel);
            }
            if (tall) prepareLabels();
        }

        private void prepareLabels() {
            if (!widgetPlot) {
                leftLabel = "−" + span.label;
                middleLabel = "−" + (long) (span.size / (span.distance ? 2 : 120_000));
                summary = NativePanelEnergyPresentation.averages(span, samples.fuelEconomy(), samples.electricConsumption(),
                        samples.electricShare(), fuelPer100, evByKm);
            }
            peak = trough = fuelPeak = -1;
            for (int i = 0; i < samples.count; i++) {
                float kw = samples.kw[i], petrol = samples.fuel[i];
                if (kw > .5 && (peak < 0 || kw > samples.kw[peak])) peak = i;
                if (kw < -.5 && (trough < 0 || kw < samples.kw[trough])) trough = i;
                if (petrol > .05 && (fuelPeak < 0 || petrol > samples.fuel[fuelPeak])) fuelPeak = i;
            }
            peakLabel = peak < 0 ? "" : NativePanelEnergyPresentation.number(samples.kw[peak], 0);
            troughLabel = trough < 0 ? "" : NativePanelEnergyPresentation.number(samples.kw[trough], 0);
            fuelLabel = fuelPeak < 0 ? "" : NativePanelEnergyPresentation.number(samples.fuel[fuelPeak], samples.fuel[fuelPeak] >= 10 ? 0 : 1);
        }

        @Override protected void onDraw(Canvas c) {
            if (span == null || getWidth() <= 0 || getHeight() <= 0) return;
            if (geometryDirty) prepare();
            if (plot.width() <= 0 || plot.height() <= 0) return;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.BUTT);
            paint.setColor(ui.night() ? 0x1affffff : 0x24213849);
            paint.setStrokeWidth(ui.dp(1));
            grid(c, plot.top);
            grid(c, plot.bottom);
            band(c, drive, NativePanelEnergyPresentation.DRIVE);
            if (zero < plot.bottom) band(c, regen, NativePanelEnergyPresentation.REGEN);
            paint.setColor(ui.night() ? 0x8cc8d0d8 : 0x66374956);
            paint.setStrokeWidth(1.5f * pixel);
            grid(c, zero);
            if (samples.count > 0) {
                paint.setColor(NativePanelEnergyPresentation.FUEL);
                paint.setStrokeWidth(ui.dp(2));
                paint.setStrokeCap(Paint.Cap.ROUND);
                paint.setStrokeJoin(Paint.Join.ROUND);
                c.drawPath(fuel, paint);
                paint.setStrokeCap(Paint.Cap.BUTT);
                paint.setStrokeJoin(Paint.Join.MITER);
                if (tall) {
                    average(c, Curve.DRIVE, samples.kwSum, samples.kwCount, NativePanelEnergyPresentation.DRIVE);
                    average(c, Curve.FUEL, samples.fuelSum, samples.fuelCount, NativePanelEnergyPresentation.FUEL);
                    mark(c, peak, Curve.DRIVE, peakLabel, NativePanelEnergyPresentation.DRIVE);
                    mark(c, trough, Curve.REGEN, troughLabel, NativePanelEnergyPresentation.REGEN);
                    mark(c, fuelPeak, Curve.FUEL, fuelLabel, NativePanelEnergyPresentation.FUEL);
                }
            }
            if (tall && !widgetPlot) axes(c);
        }

        private void grid(Canvas c, float y) { c.drawLine(plot.left, y, plot.right, y, paint); }

        private void average(Canvas c, Curve curve, double sum, int count, int color) {
            if (count == 0) return;
            paint.setStyle(Paint.Style.STROKE);
            paint.setColor(color);
            paint.setAlpha(230);
            paint.setStrokeWidth(1.4f * pixel);
            paint.setPathEffect(dash);
            float y = curve == Curve.FUEL ? samples.scale.fuelY(sum / count, plot.top, zero)
                    : samples.scale.powerY(sum / count, plot.top, plot.bottom);
            grid(c, y);
            paint.setPathEffect(null);
            paint.setAlpha(255);
            paint.setStyle(Paint.Style.FILL);
        }

        private void axes(Canvas c) {
            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(NativeFonts.regular());
            paint.setTextSize(ui.dp(12));
            paint.setColor(ui.muted());
            paint.setTextAlign(Paint.Align.LEFT);
            float bottom = plot.bottom + ui.dp(14);
            c.drawText(leftLabel, plot.left, bottom, paint);
            paint.setTextAlign(Paint.Align.CENTER);
            c.drawText(middleLabel, plot.centerX(), bottom, paint);
            if (!footer) c.drawText(summary, plot.centerX(), ui.dp(10), paint);
            paint.setTextAlign(Paint.Align.RIGHT);
            c.drawText("agora", plot.right, bottom, paint);
            if (footer && !summary.isEmpty()) {
                paint.setTextAlign(Paint.Align.LEFT);
                c.drawText(summary, 0, getHeight() - ui.dp(5), paint);
            }
        }

        private void mark(Canvas c, int at, Curve curve, String label, int color) {
            if (at < 0) return;
            boolean trough = curve == Curve.REGEN;
            float fraction = (seriesY(curve == Curve.FUEL ? samples.fuel[at] : samples.kw[at], curve) - plot.top) / plot.height();
            float x = plot.left + plot.width() * NativePanelEnergyPresentation.peakX(samples.x[at]);
            float y = plot.top + plot.height() * NativePanelEnergyPresentation.peakY(fraction, trough);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            paint.setAlpha(242);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(NativeFonts.bold());
            paint.setTextSize(ui.dp(footer || widgetPlot ? 20 : 16));
            paint.setShadowLayer(ui.dp(3), 0, 0, 0xd9000000);
            float baseline = y + (trough ? ui.dp(18) : -ui.dp(5));
            if (widgetPlot) baseline = Math.max(ui.dp(15), Math.min(getHeight() - ui.dp(2), baseline));
            c.drawText(label, x, baseline, paint);
            paint.clearShadowLayer();
        }

        private void series(float[] values, Curve curve, Path path) {
            boolean petrol = curve == Curve.FUEL;
            for (int i = 0; i < samples.count;) {
                if (!NativePanelData.finite(values[i])) { i++; continue; }
                int start = i, end = i;
                while (end + 1 < samples.count && samples.linked[end + 1]
                        && NativePanelData.finite(values[end + 1])) end++;
                i = end + 1;
                int from = petrol && start > 0 ? start - 1 : start;
                int to = petrol && end + 1 < samples.count ? end + 1 : end;
                if (petrol) path.moveTo(x(from), seriesY(values, from, start, end, curve));
                else {
                    path.moveTo(x(from), zero);
                    path.lineTo(x(from), seriesY(values[from], curve));
                }
                for (int point = from + 1; point <= to; point++) {
                    float x2 = x(point);
                    float y2 = seriesY(values, point, start, end, curve);
                    if (density == NativePanelEnergyChart.Density.DETAIL || to - from < 2) {
                        path.lineTo(x2, y2);
                    } else {
                        int previous = point - 1;
                        float x1 = x(previous);
                        float y1 = seriesY(values, previous, start, end, curve);
                        int before = Math.max(from, previous - 1), after = Math.min(to, point + 1);
                        float y0 = seriesY(values, before, start, end, curve);
                        float y3 = seriesY(values, after, start, end, curve);
                        float control1 = NativePanelEnergyChart.boundedControl(y1, y0, y2, y2);
                        float control2 = NativePanelEnergyChart.boundedControl(y2, y3, y1, y1);
                        float ctrlX1 = x1 + (x2 - x(before)) / 6;
                        float ctrlX2 = x2 - (x(after) - x1) / 6;
                        path.cubicTo(ctrlX1, control1, ctrlX2, control2, x2, y2);
                    }
                }
                if (!petrol) { path.lineTo(x(to), zero); path.close(); }
            }
        }

        private float seriesY(float[] values, int point, int start, int end, Curve curve) {
            return point < start || point > end ? zero : seriesY(values[point], curve);
        }
        private float x(int sample) { return plot.left + plot.width() * samples.x[sample]; }
        private float seriesY(float value, Curve curve) {
            if (curve == Curve.FUEL) return samples.scale.fuelY(value, plot.top, zero);
            return samples.scale.bandY(value, curve == Curve.DRIVE, plot.top, plot.bottom, zero);
        }

        private void band(Canvas c, Path path, int color) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            paint.setAlpha(77);
            c.drawPath(path, paint);
            paint.setAlpha(255);
            paint.setStrokeWidth(1.4f * pixel);
            paint.setStyle(Paint.Style.STROKE);
            c.drawPath(path, paint);
        }
    }

    private static final class Bars extends View {
        final NativePanels ui;
        final NativePanelEnergyHistory history;
        final Paint paint = NativeFonts.paint();
        final String[] readings;
        Bars(NativePanels ui, NativePanelEnergyHistory history) {
            super(ui.context);
            this.ui = ui;
            this.history = history;
            int count = history.bars.size();
            readings = new String[count];
            for (int i = 0; i < count; i++) {
                readings[i] = NativePanelEnergyPresentation.historyBarLabel(history.bars.get(i).km, history.peak, i, count);
            }
            setTag("energy:history-bars");
            setContentDescription("Distância por período, separada entre elétrico e combustão");
        }
        @Override protected void onDraw(Canvas c) {
            int count = history.bars.size();
            if (history.peak <= 0 || count == 0) return;
            float base = getHeight() - ui.dp(14);
            float height = Math.max(0, base - ui.dp(15));
            float step = getWidth() / (float) count;
            float width = Math.max(1, step * .63f);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(ui.dp(9));
            for (int i = 0; i < count; i++) {
                NativePanelEnergyHistory.Bar bar = history.bars.get(i);
                float x = step * (i + .5f), left = x - width * .5f, right = x + width * .5f;
                float total = (float) (height * NativePanelEnergyPresentation.historyBarHeight(bar.km, history.peak));
                float electric = bar.km > 0 ? (float) (total * bar.electric / bar.km) : 0;
                if (electric > 0) {
                    paint.setColor(ui.accent());
                    c.drawRect(left, base - electric, right, base, paint);
                }
                if (total > electric) {
                    paint.setColor(NativePanels.FUEL_COLOR);
                    c.drawRect(left, base - total, right, base - electric, paint);
                }
                if (!readings[i].isEmpty()) {
                    paint.setColor(ui.ink());
                    float half = paint.measureText(readings[i]) / 2;
                    float labelX = Math.max(half, Math.min(getWidth() - half, x));
                    c.drawText(readings[i], labelX, base - total - ui.dp(3), paint);
                }
                if (!bar.label.isEmpty()) {
                    paint.setColor(i == count - 1 ? ui.accent() : ui.muted());
                    c.drawText(bar.label, x, getHeight() - ui.dp(3), paint);
                }
            }
        }
    }

    private static final class RouteGraphic extends View implements NativeDesktopView.ScrollContainer {
        private final NativePanels ui;
        private final Path line = new Path(), area = new Path();
        private final Paint paint = NativeFonts.paint();
        private final RectF plot = new RectF();
        private final SimpleDateFormat time = new SimpleDateFormat("HH:mm", Locale.getDefault());
        private final String[] clockLabels = new String[5];
        private NativePanelTripProfile profile;
        private float cursor = Float.NaN;

        RouteGraphic(NativePanels ui, JSONObject trip, String metric) {
            super(ui.context);
            this.ui = ui;
            setContentDescription("Gráfico da viagem");
            update(trip, metric);
        }

        void update(JSONObject trip, String metric) {
            boolean fuelPer100 = "l100".equals(ui.preference(FUEL_UNIT, "kml"));
            profile = new NativePanelTripProfile(trip, metric, fuelPer100);
            if (profile.timed) for (int i = 0; i < clockLabels.length; i++) {
                clockLabels[i] = time.format(new Date(profile.start + (profile.end - profile.start) * i / (clockLabels.length - 1)));
            }
            makePath();
            invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) { makePath(); }

        private void makePath() {
            line.rewind();
            area.rewind();
            plot.set(ui.dp(30), ui.dp(21), getWidth() - ui.dp(9), getHeight() - ui.dp(20));
            if (profile == null || profile.count == 0 || plot.width() <= 0 || plot.height() <= 0) return;
            int previous = -1;
            float base = y(profile.metric.equals("alt") ? profile.low : 0);
            for (int i = 0; i < profile.values.length; i++) {
                float value = profile.values[i];
                if (!NativePanelData.finite(value)) continue;
                float x = x(i), y = y(value);
                if (previous < 0 || i - previous > 4) {
                    if (previous >= 0) { area.lineTo(x(previous), base); area.close(); }
                    line.moveTo(x, y);
                    area.moveTo(x, base);
                    area.lineTo(x, y);
                } else {
                    line.lineTo(x, y);
                    area.lineTo(x, y);
                }
                previous = i;
            }
            if (previous >= 0) { area.lineTo(x(previous), base); area.close(); }
        }

        private float x(int index) { return plot.left + plot.width() * (index + .5f) / NativePanelTripProfile.BUCKETS; }
        private float y(float value) { return plot.bottom - plot.height() * (value - profile.low) / (profile.high - profile.low); }

        @Override public boolean onTouchEvent(android.view.MotionEvent event) {
            if (profile.count == 0) return false;
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN:
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    cursor = event.getX();
                    invalidate();
                    return true;
                case android.view.MotionEvent.ACTION_MOVE:
                case android.view.MotionEvent.ACTION_UP:
                    cursor = event.getX();
                    invalidate();
                    if (event.getActionMasked() == android.view.MotionEvent.ACTION_UP) {
                        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                        performClick();
                    }
                    return true;
                case android.view.MotionEvent.ACTION_CANCEL:
                    cursor = Float.NaN;
                    if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
                    invalidate();
                    return true;
                default: return false;
            }
        }

        @Override public boolean performClick() { super.performClick(); return true; }

        @Override protected void onDraw(Canvas c) {
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(ui.inset());
            c.drawRoundRect(0, 0, getWidth(), getHeight(), ui.dp(9), ui.dp(9), paint);
            paint.setTextSize(ui.dp(11));
            paint.setColor(ui.muted());
            if (profile.count == 0 || plot.width() <= 0 || plot.height() <= 0) {
                paint.setTextAlign(Paint.Align.CENTER);
                c.drawText("Sem amostras para este gráfico", getWidth() / 2f, getHeight() / 2f, paint);
                return;
            }
            paint.setStrokeWidth(1);
            paint.setTextAlign(Paint.Align.RIGHT);
            for (int i = 0; i < 16; i++) {
                float tick = profile.low + i * profile.scale;
                if (tick > profile.high + profile.scale * .5f) break;
                float y = y(tick);
                paint.setColor(ui.outline());
                c.drawLine(plot.left, y, plot.right, y, paint);
                paint.setColor(ui.muted());
                paint.setTextSize(ui.dp(8));
                c.drawText(NativePanelData.format(tick, profile.scale < 1 ? 1 : 0), plot.left - ui.dp(3), y + ui.dp(3), paint);
            }
            if (profile.timed) {
                paint.setTextSize(ui.dp(8));
                for (int i = 0; i < clockLabels.length; i++) {
                    paint.setTextAlign(i == 0 ? Paint.Align.LEFT : i == clockLabels.length - 1 ? Paint.Align.RIGHT : Paint.Align.CENTER);
                    c.drawText(clockLabels[i], plot.left + plot.width() * i / (clockLabels.length - 1), getHeight() - ui.dp(5), paint);
                }
            }
            drawBand(c, ui.accent(), plot.top, profile.low < 0 && profile.metric.equals("ev") ? y(0) : plot.bottom);
            if (profile.low < 0 && profile.metric.equals("ev")) drawBand(c, NativePanels.REGEN_COLOR, y(0), plot.bottom);
            paint.setColor(ui.muted());
            paint.setTextSize(ui.dp(10));
            paint.setTextAlign(Paint.Align.LEFT);
            int selected = NativePanelData.finite(cursor) ? profile.nearest((cursor - plot.left) / plot.width()) : -1;
            if (selected < 0) {
                c.drawText(profile.unit, plot.left, ui.dp(13), paint);
            } else {
                float value = profile.values[selected];
                c.drawLine(x(selected), plot.top, x(selected), plot.bottom, paint);
                c.drawCircle(x(selected), y(value), ui.dp(3), paint);
                c.drawText(NativePanelData.limit(value, 1, " " + profile.unit), plot.left, ui.dp(13), paint);
            }
        }

        private void drawBand(Canvas c, int color, float top, float bottom) {
            c.save();
            c.clipRect(plot.left, top, plot.right, bottom);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(color);
            paint.setAlpha(44);
            c.drawPath(area, paint);
            paint.setAlpha(255);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(ui.dp(1.8f));
            c.drawPath(line, paint);
            c.restore();
            paint.setStyle(Paint.Style.FILL);
        }
    }
}
