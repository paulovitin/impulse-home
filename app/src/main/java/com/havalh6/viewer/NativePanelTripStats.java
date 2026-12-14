package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Date;
import java.util.Locale;

/** Display analysis for recorded trips and comparable periods. */
final class NativePanelTripStats {
    private static final long DAY = 86_400_000;

    private NativePanelTripStats() {}

    static String driving(JSONObject trip, JSONObject summary) {
        double km = trip.optDouble("kmIntegrated", trip.optDouble("km"));
        long drive = trip.optLong("driveMs"), idle = trip.optLong("idleMs");
        double average = drive > 0 ? km * 3_600_000 / drive : Double.NaN;
        String stops = stopCount(summary);
        return NativePanelGlance.joined(NativePanelData.limit(trip.optDouble("km"), 1, " km"), showDuration(drive, "dirigindo"), showDuration(idle, "parado"))
                + "\n" + NativePanelGlance.joined(NativePanelData.limit(average, 0, " km/h média"),
                NativePanelData.limit(trip.optDouble("maxKmh"), 0, " km/h máx."), NativePanelData.limit(trip.optDouble("climbM"), 0, " m de subida"))
                + "\n" + NativePanelGlance.joined(stops,
                trip.optInt("harshAccel") + " acelerações e " + trip.optInt("harshBrake") + " frenagens bruscas");
    }

    private static String stopCount(JSONObject summary) {
        int stops = summary == null ? -1 : summary.optInt("stops", -1);
        return stops < 0 ? "" : stops + (stops == 1 ? " parada" : " paradas");
    }

    static String fuel(NativePanelEnergy.Snapshot model, JSONObject trip, JSONArray stops) {
        double avg = model.tripFuel(trip);
        double litres = trip.optDouble("fuelL");
        double refuel = replenished(stops, false);
        return NativePanelGlance.joined(NativePanelData.finite(avg) ? model.fuel(avg) + " " + model.fuelUnit() : "—",
                NativePanelData.limit(litres, 2, " L usados"), refuel > 0 ? NativePanelData.limit(refuel, 1, " L abastecidos") : "");
    }

    static String electric(NativePanelEnergy.Snapshot model, JSONObject trip, JSONArray stops) {
        double avg = trip.optDouble("kwhPer100Km");
        double use = trip.optDouble("kwhOut"), regen = trip.optDouble("kwhIn"), share = trip.optDouble("evShare");
        double charge = replenished(stops, true);
        return NativePanelGlance.joined(NativePanelData.finite(avg) ? model.electric(avg) + " " + model.evUnit() : "—",
                NativePanelData.limit(100 * share, 0, "% em EV"), NativePanelData.limit(use, 2, " kWh usados"),
                NativePanelData.limit(regen, 2, " kWh recuperados"), charge > 0 ? NativePanelData.limit(charge, 0, "% recarregado") : "");
    }

    static String guidance(JSONObject trip) {
        String arrived = trip.optInt("arrived") != 0 ? "Chegou ao destino"
                : trip.optBoolean("open") ? "Rota da viagem atual" : "Navegação encerrada antes do destino";
        String planned = NativePanelGlance.joined(NativePanelData.limit(trip.optDouble("plannedKm"), 1, " km"), NativePanelData.duration(trip.optLong("plannedS") * 1000));
        String guided = NativePanelGlance.joined(NativePanelData.limit(trip.optDouble("guidedKm"), 1, " km"), NativePanelData.duration(trip.optLong("guidedS") * 1000));
        return arrived + "\nPlanejado " + planned + "   ·   Guiado " + guided;
    }

    private static String showDuration(long duration, String when) { return duration > 0 ? NativePanelData.duration(duration) + " " + when : ""; }

    private static double replenished(JSONArray stops, boolean charge) {
        double total = 0;
        if (stops != null) for (int i = 0; i < stops.length(); i++) {
            JSONObject stop = stops.optJSONObject(i);
            if (stop != null && "charge".equals(stop.optString("kind")) == charge) total += stop.optDouble("amount", 0);
        }
        return total;
    }

    static ArrayList<String> insights(JSONObject trip, JSONArray peers) {
        ArrayList<Insight> candidates = new ArrayList<>();
        double km = trip.optDouble("km", 0);
        ArrayList<String> results = new ArrayList<>(3);
        if (km <= 0) return results;
        double peerKm = 0, peerEv = 0, fuelKm = 0, peerFuel = 0, peerElectric = 0;
        int sample = 0, peerEvents = 0;
        if (peers != null) for (int i = 0; i < peers.length(); i++) {
            JSONObject peer = peers.optJSONObject(i);
            if (peer == null || peer.optLong("startMs") == trip.optLong("startMs")) continue;
            double distance = peer.optDouble("km", 0);
            if (distance < 1) continue;
            double litres = peer.optDouble("fuelL", 0);
            if (litres >= .05) { fuelKm += distance; peerFuel += litres; }
            peerKm += distance;
            peerEv += peer.optDouble("evKm", 0);
            peerElectric += peer.optDouble("kwhOut", 0) - peer.optDouble("kwhIn", 0);
            peerEvents += peer.optInt("harshAccel") + peer.optInt("harshBrake");
            sample++;
        }
        double fuel = trip.optDouble("fuelL", 0);
        double drawn = trip.optDouble("kwhOut", 0), regained = trip.optDouble("kwhIn", 0);
        double net = drawn - regained;
        if (sample >= 3 && km >= 1) {
            if (fuel >= .2 && peerFuel >= 1) {
                double diff = (km / fuel) / (fuelKm / peerFuel) - 1;
                if (Math.abs(diff) >= .08) candidates.add(new Insight(40 + percent(diff), percent(diff) + "% "
                        + (diff > 0 ? "melhor" : "pior") + " consumo de combustível que nas viagens recentes"));
            } else if (peerElectric > .5 && net > 0 && peerKm > 0) {
                double diff = 1 - net / km / (peerElectric / peerKm);
                if (Math.abs(diff) >= .08) candidates.add(new Insight(38 + percent(diff), percent(diff) + "% "
                        + (diff > 0 ? "menos" : "mais") + " eletricidade por km que nas viagens recentes"));
            }
        }
        double electric = Math.min(1, trip.optDouble("evKm", 0) / km);
        if (sample >= 3 && peerKm >= 5) {
            double prior = Math.min(1, peerEv / peerKm);
            if (Math.abs(electric - prior) >= .15) candidates.add(new Insight(20 + .8 * percent(electric - prior),
                    "Elétrico em " + percent(electric) + "% da distância · " + percent(prior) + "% nas viagens recentes"));
        } else if (electric >= .5 && km >= 1) {
            candidates.add(new Insight(20, "Elétrico em " + percent(electric) + "% da distância"));
        }
        int events = trip.optInt("harshAccel") + trip.optInt("harshBrake");
        double rate = events * 10 / km;
        double recentRate = peerKm >= 5 ? peerEvents * 10 / peerKm : Double.NaN;
        if (km >= 2 && events >= 2 && rate >= Math.max(.5, recentRate * 1.5)) {
            candidates.add(new Insight(33, "Acelerações e frenagens bruscas acima da média recente"));
        } else if (km >= 5 && events == 0) candidates.add(new Insight(15, "Nenhuma aceleração ou frenagem brusca"));
        long drive = trip.optLong("driveMs"), idle = trip.optLong("idleMs");
        if (idle >= 180_000 && idle >= (drive + idle) * .2) candidates.add(new Insight(18 + percent((double) idle / (drive + idle)) * .5,
                "Parado com o carro ligado por " + NativePanelData.duration(idle)));
        if (regained >= .1) candidates.add(new Insight(10 + Math.min(20, .4 * percent(drawn > 0 ? regained / drawn : 0)),
                "Recuperou " + NativePanelData.limit(regained, 1, " kWh") + " nas desacelerações"));
        double climb = trip.optDouble("climbM", 0);
        if (climb >= 60) candidates.add(new Insight(12 + Math.min(15, climb / 20), "Subiu " + NativePanelData.limit(climb, 0, " m") + " ao longo do trajeto"));
        long planned = trip.optLong("plannedS"), guided = trip.optLong("guidedS");
        if (trip.optInt("arrived") != 0 && planned >= 300 && guided > 0) {
            double diff = (double) guided / planned - 1;
            if (Math.abs(diff) >= .15) candidates.add(new Insight(22 + Math.min(20, percent(diff) * .3),
                    "Levou " + NativePanelData.duration(guided * 1000) + " · estimativa do Android Auto " + NativePanelData.duration(planned * 1000)));
        }
        Collections.sort(candidates, (a, b) -> Double.compare(b.score, a.score));
        for (int i = 0; i < Math.min(3, candidates.size()); i++) results.add(candidates.get(i).text);
        return results;
    }

    static Totals totals(JSONArray days, int span, long now) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        Calendar start = Calendar.getInstance();
        start.setTimeInMillis(now);
        start.add(Calendar.DATE, 1 - span);
        return sums(days, fmt.format(start.getTime()), fmt.format(new Date(now)));
    }

    static MonthComparison compareMonths(JSONArray days, long now) {
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        Calendar today = Calendar.getInstance();
        today.setTimeInMillis(now);
        int day = today.get(Calendar.DAY_OF_MONTH);
        Calendar start = (Calendar) today.clone();
        start.set(Calendar.DAY_OF_MONTH, 1);
        Totals current = sums(days, fmt.format(start.getTime()), fmt.format(today.getTime()));
        start.add(Calendar.MONTH, -1);
        Calendar end = (Calendar) start.clone();
        end.set(Calendar.DAY_OF_MONTH, Math.min(day, end.getActualMaximum(Calendar.DAY_OF_MONTH)));
        Totals prior = sums(days, fmt.format(start.getTime()), fmt.format(end.getTime()));
        return new MonthComparison(current, prior, day, end.get(Calendar.DAY_OF_MONTH));
    }

    static final class MonthComparison {
        final Totals current, previous;
        final int day, previousDay;
        final boolean comparable;

        MonthComparison(Totals current, Totals previous, int day, int previousDay) {
            this.current = current;
            this.previous = previous;
            this.day = day;
            this.previousDay = previousDay;
            comparable = current.km >= 1 && previous.km >= 1;
        }
    }

    private static Totals sums(JSONArray days, String from, String to) {
        Totals total = new Totals();
        if (days == null) return total;
        for (int i = 0; i < days.length(); i++) {
            JSONObject row = days.optJSONObject(i);
            if (row == null) continue;
            String date = row.optString("period");
            if (date.compareTo(from) >= 0 && date.compareTo(to) <= 0) total.add(row);
        }
        return total;
    }

    static JSONObject[] extremes(JSONArray trips, long now) {
        JSONObject best = null, worst = null;
        double bestRatio = Double.NEGATIVE_INFINITY, worstRatio = Double.POSITIVE_INFINITY;
        int count = 0;
        if (trips != null) for (int i = 0; i < trips.length(); i++) {
            JSONObject trip = trips.optJSONObject(i);
            if (trip == null || trip.optLong("startMs") < now - 30 * DAY) continue;
            double km = trip.optDouble("km", 0), fuel = trip.optDouble("fuelL", 0);
            if (km < 3 || fuel < .05) continue;
            count++;
            double ratio = km / fuel;
            if (ratio > bestRatio) { bestRatio = ratio; best = trip; }
            if (ratio <= worstRatio) { worstRatio = ratio; worst = trip; }
        }
        return count >= 2 ? new JSONObject[]{best, worst} : new JSONObject[0];
    }

    private static long percent(double value) { return Math.round(Math.abs(value) * 100); }

    static RouteUpdate appendRoute(JSONArray saved, JSONArray incoming, long latest, int max) {
        JSONArray additions = new JSONArray();
        if (incoming != null) for (int i = 0; i < incoming.length(); i++) {
            JSONArray point = incoming.optJSONArray(i);
            if (point == null || point.optLong(0) <= latest) continue;
            additions.put(point);
            latest = point.optLong(0);
        }
        JSONArray result = new JSONArray();
        if (saved != null) for (int i = 0; i < saved.length(); i++) result.put(saved.opt(i));
        for (int i = 0; i < additions.length(); i++) result.put(additions.opt(i));
        int limit = Math.max(16, max);
        while (result.length() > limit) {
            int half = result.length() / 2;
            JSONArray reduced = new JSONArray();
            for (int i = 0; i < half; i += 2) reduced.put(result.opt(i));
            for (int i = half; i < result.length(); i++) reduced.put(result.opt(i));
            result = reduced;
        }
        return new RouteUpdate(result, latest);
    }

    static final class RouteUpdate {
        final JSONArray points;
        final long latest;
        RouteUpdate(JSONArray points, long latest) { this.points = points; this.latest = latest; }
    }

    static final class Totals {
        double km, electric, fuel, net, drawn, recovered;
        long driveMs;
        int trips;
        void add(JSONObject row) {
            double distance = Math.max(0, row.optDouble("km", 0));
            km += distance;
            electric += NativePanelData.clamp(row.optDouble("evKm", 0), 0, distance);
            fuel += row.optDouble("fuelL", 0);
            drawn += row.optDouble("kwhOut", 0);
            recovered += row.optDouble("kwhIn", 0);
            net = drawn - recovered;
            driveMs += row.optLong("driveMs");
            trips += row.optInt("trips");
        }
    }

    private static final class Insight {
        final double score;
        final String text;
        Insight(double score, String text) { this.score = score; this.text = text; }
    }
}
