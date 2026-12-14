package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

/** Applies the panel models to the launcher rail's existing native card painters. */
final class NativePanelRail {
    private NativePanelRail() {}

    static final int NAVIGATION = 1;
    static final int STATUS = 2;

    static int fill(NativePanels ui, JSONObject payload) {
        JSONArray cards = payload.optJSONArray("bottomCards");
        if (cards == null) return 0;
        int timed = 0;
        for (int i = 0; i < cards.length(); i++) {
            JSONObject card = cards.optJSONObject(i);
            if (card == null) continue;
            try {
                switch (card.optString("id")) {
                    case "climate": climate(ui, card); break;
                    case "status":
                        timed |= STATUS;
                        status(ui, card, false);
                        break;
                    case "tires": status(ui, card, true); break;
                    case "roof": roof(ui, card); break;
                    case "range": range(ui, card); break;
                    case "power": power(ui, card); break;
                    case "consumption": consumption(ui, card); break;
                    case "driveMode": case "powerMode": case "regen": driving(ui, card); break;
                    case "navigation":
                        timed |= NAVIGATION;
                        navigation(ui, card);
                        break;
                    case "media": media(ui, card); break;
                    default: break;
                }
            } catch (JSONException malformed) {
                // Leave the available card fields in place if a single reading cannot serialize.
            }
        }
        return "cards".equals(payload.optString("dockMode", "cards")) ? timed : 0;
    }

    private static void climate(NativePanels ui, JSONObject card) throws JSONException {
        NativePanelClimate.Climate climate = new NativePanelClimate.Climate(ui);
        String rawWeather = ui.read("app.viewer.weather");
        JSONObject weather = NativePanelRange.parse(rawWeather);
        String inside = NativePanelClimate.sensor(ui, NativePanelClimate.INSIDE, "26");
        String outside = NativePanelClimate.sensor(ui, NativePanelClimate.OUTSIDE, "27");
        String state = !climate.enabled() ? "unavailable" : !climate.power() ? "off"
                : climate.selected(NativePanelClimate.ANION, "1") ? "ions" : "on";
        String secondary = state.equals("unavailable") ? "SEM SINAL DO CARRO" : state.equals("off") ? "DESLIGADO"
                : climate.selected(NativePanelClimate.AUTO, "1") ? "AUTOMÁTICO" : "MANUAL";
        double driver = climate.temp(NativePanelClimate.DRIVER);
        visual(card, climate.enabled() && driver >= 0 ? NativePanelData.limit(driver, 1, "°") : "—", secondary, "INTERNA " + inside,
                Integer.toString(climate.maxFan()), climate.fan() * 100 / climate.maxFan(), state, ui.demo());
        String icon = NativePanelGlance.string(weather, "icon");
        StringBuilder forecast = new StringBuilder("HOJE|").append(icon).append('|').append(climate.enabled() ? outside : "—").append("|1");
        JSONArray days = weather == null ? null : weather.optJSONArray("days");
        if (days != null) for (int i = 0; i < Math.min(2, days.length()); i++) {
            JSONObject day = days.optJSONObject(i);
            if (day == null) continue;
            forecast.append(';').append(NativePanelGlance.string(day, "d")).append('|')
                    .append(NativeWeather.forecastIcon(weather, day)).append('|')
                    .append(NativePanelData.limit(day.optDouble("max"), 0, "°"));
        }
        card.put("weatherIcon", icon);
        card.put("forecast", forecast.toString());
        card.put("inside", climate.enabled() ? inside : "");
    }

    private static void status(NativePanels ui, JSONObject card, boolean tiresOnly) throws JSONException {
        NativePanelStatus.Snapshot s = new NativePanelStatus.Snapshot(ui);
        String source = s.source(tiresOnly);
        boolean demo = NativePanels.DEMO.equals(source);
        String state = demo ? "demo" : source.contains("DESATUALIZADO") ? "stale"
                : source.startsWith("PARCIAL") ? "partial" : source.endsWith("AO VIVO") ? "live" : "unavailable";
        if (tiresOnly) {
            if (s.warningCount() > 0 || s.aggregateWarning()) state = "warning";
            visual(card, s.pressure(0) + " · " + s.pressure(1), source, s.pressure(2) + " · " + s.pressure(3), s.unit(), 0, state, demo);
        } else {
            visual(card, s.summary(), source, s.beltSummary(), "", 20 * s.knownOpenings(), state, s.demo);
        }
        StringBuilder wheels = new StringBuilder();
        StringBuilder pressures = new StringBuilder();
        StringBuilder temps = new StringBuilder();
        StringBuilder doors = new StringBuilder();
        StringBuilder belts = new StringBuilder();
        for (int j = 0; j < 5; j++) {
            if (j > 0) { doors.append(','); belts.append(','); }
            double door = s.door(j);
            double belt = NativePanelData.at(s.belts, j);
            doors.append(NativePanelData.finite(door) ? door > 0 ? "open" : "closed" : "unknown");
            belts.append(NativePanelData.finite(belt) ? belt > 0 ? "unfastened" : "fastened" : "unknown");
            if (j == 4) break;
            if (j > 0) { wheels.append(','); pressures.append('/'); temps.append('/'); }
            wheels.append(s.warning(j) ? "warning" : NativePanelData.finite(s.bar(j)) ? "normal" : "unavailable");
            pressures.append(s.pressure(j));
            temps.append(s.temperature(j));
        }
        card.put("wheelStates", wheels);
        card.put("tirePressures", pressures);
        card.put("tireTemperatures", temps);
        card.put("tirePressureUnit", s.unit());
        card.put("openingStates", doors);
        card.put("seatBeltStates", belts);
        card.put("sunroofLevel", level(s.roof));
        card.put("curtainLevel", level(s.shade));
    }

    private static void roof(NativePanels ui, JSONObject card) throws JSONException {
        NativePanelStatus.Snapshot s = new NativePanelStatus.Snapshot(ui);
        visual(card, s.roof > 2 || s.shade > 2 ? "ABERTO" : "TETO E CORTINA", s.source(false),
                "TETO " + NativePanelData.limit(s.roof, 0, "%"), "CORTINA " + NativePanelData.limit(s.shade, 0, "%"),
                (level(s.roof) + level(s.shade)) / 2, "", s.demo);
    }

    private static void range(NativePanels ui, JSONObject card) throws JSONException {
        ui.rangeData.load(ui, false);
        NativePanelRange.Snapshot s = new NativePanelRange.Snapshot(ui);
        String ev = s.distance(s.ev), fuel = s.distance(s.fuel), total = s.distance(s.total);
        visual(card, total + " " + s.unit, s.source, "EV " + ev + " " + s.unit, "COMBUSTÍVEL " + fuel + " " + s.unit,
                level(s.soc), s.gauge ? "gauge" : "linear", s.demo);
        card.put("rangeTotal", total);
        card.put("rangeUnit", s.unit);
        card.put("rangeEv", ev);
        card.put("rangeFuel", fuel);
        card.put("rangeSoc", s.soc());
        card.put("rangeEvPct", s.total > 0 && NativePanelData.finite(s.ev) ? level(s.ev / s.total * 100) : -1);
        card.put("rangeFuelPct", s.total > 0 && NativePanelData.finite(s.fuel) ? level(s.fuel / s.total * 100) : -1);
        card.put("fuelLevel", NativePanelData.finite(s.level) ? level(s.level) : -1);
        card.put("battery12vVoltage", NativePanelData.limit(s.auxV, 1, " V"));
        card.put("battery12vPct", NativePanelData.finite(s.auxSoc) ? level(s.auxSoc) : -1);
        card.put("battery12vCharging", s.auxV >= 13.4);
        card.put("battery12vState", s.auxState());
    }

    private static void power(NativePanels ui, JSONObject card) throws JSONException {
        NativePanelPower.Snapshot s = new NativePanelPower.Snapshot(ui);
        NativePanelPower.Flow flow = s.flow;
        visual(card, NativePanelData.format(s.kw, 1), s.source, flow == null ? "—" : s.stateLabel(),
                NativePanelData.limit(s.voltage, 0, " V") + " · " + NativePanelData.limit(s.current, 1, " A"),
                level(s.soc), flow == null ? "unavailable" : flow.state, s.demo);
        card.put("powerVariant", s.variant);
        card.put("socKnown", NativePanelData.finite(s.soc));
        card.put("powerSoc", NativePanelData.finite(s.soc) ? s.soc : 0);
        card.put("powerRouteMs", NativePanelPower.routePeriodMillis(s.kw));
        card.put("glyphText", flow == null ? "" : flow.front + "," + flow.rear + "," + (flow.ice ? "1" : "0"));
    }

    private static void consumption(NativePanels ui, JSONObject card) throws JSONException {
        ui.energyData.load(ui, 7, false);
        NativePanelEnergy.Snapshot s = new NativePanelEnergy.Snapshot(ui);
        int percent = s.trip != null ? level(s.trip.optDouble("evShare", 0) * 100) : 0;
        visual(card, s.railPrimary(), s.railSummary(), s.evUnit(), "", percent, "", s.demo);
        card.put("energyBars", ui.energyData.bars(s.demo));
    }

    private static void driving(NativePanels ui, JSONObject card) throws JSONException {
        NativePanelDriving.fillRail(ui, card);
    }

    private static void navigation(NativePanels ui, JSONObject card) throws JSONException {
        NativePanelNavigation.Snapshot s = ui.navigationSnapshot();
        visual(card, s.street, s.active ? NativePanelGlance.joined(s.remaining, s.duration) : s.hint,
                s.distance, s.eta, 0, s.state, s.demo);
        card.put("navRemaining", s.remaining);
        card.put("navDuration", s.duration);
        card.put("navEta", s.eta);
        card.put("navIdleCity", s.city);
        card.put("navIdleAction", s.active ? "" : NativePanelNavigation.START_GUIDANCE);
        card.put("glyph", NativePanelNavigation.turnGlyph(s.state));
        card.put("appPackage", s.packageName);
    }

    private static void media(NativePanels ui, JSONObject card) throws JSONException {
        NativePanelGlance.Media s = ui.mediaSnapshot();
        long position = ui.playback.position(s.position, s.duration);
        visual(card, s.title, s.source, s.artist, "", s.duration > 0 ? level(position * 100d / s.duration) : 0, "", false);
        card.put("appPackage", s.packageName);
    }

    private static int level(double n) { return (int) Math.round(NativePanelData.clamp(n, 0, 100)); }

    private static void visual(JSONObject j, String primary, String secondary, String a, String b,
                               int progress, String state, boolean demo) throws JSONException {
        j.put("value", NativePanelGlance.joined(primary, secondary));
        j.put("primary", primary);
        j.put("secondary", secondary);
        j.put("metricA", a);
        j.put("metricB", b);
        j.put("progress", progress);
        j.put("state", state);
        j.put("demo", demo);
    }
}
