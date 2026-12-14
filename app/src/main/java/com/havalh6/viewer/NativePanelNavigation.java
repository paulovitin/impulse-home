package com.havalh6.viewer;

import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.regex.Pattern;

/** Android Auto guidance, shared by both native glance surfaces. */
final class NativePanelNavigation {
    static final String NAV = "app.navigation.directions";
    static final String PLACE = "app.location.place";
    static final String SESSION = "app.androidauto.session";
    static final String AA = "com.ts.androidauto.app";
    static final String START_GUIDANCE = "Inicie a navegação para direções";
    static final String OPEN = "Abrir navegação";
    static final long DEMO_PERIOD = 2_800;

    private static final String[] TURNS = {"turn_right", "turn_left", "straight", "roundabout", "uturn", "fork", "merge", "exit", "destination"};
    private static final String[] STREETS = {"Avenida principal", "Via local", "Avenida central", "Rotatória", "Rua principal", "Via lateral", "Avenida urbana", "Saída 12", "Chegada"};
    private static final int[] STEPS = {450, 120, 800, 90, 60, 300, 200, 150, 40};
    private static final int[] REMAINING = {12300, 11850, 10500, 9800, 9200, 8100, 7400, 6100, 40};
    private static final int[] SECONDS = {840, 810, 720, 660, 620, 540, 480, 400, 45};
    private static final Pattern TURN_SEPARATOR = Pattern.compile("[\\s-]+");

    private String lastDirections = "";
    private String neighborhood = "", city = "", street = "";
    private String family = "straight", maneuver = "", step = "", absoluteEta = "";
    private String formatCache = "";
    private SimpleDateFormat time;
    private long arrival = -1;
    private double remaining = Double.NaN, duration = Double.NaN;
    private boolean guiding, connected, stopped, timedDirections;
    private int demoPhase;

    boolean signal(String key, String value, long wall) {
        switch (key) {
            case SESSION:
                String connection = value.trim();
                boolean wasConnected = connected;
                connected = connection.equalsIgnoreCase("active");
                // An idle startup snapshot is not a disconnect. A valid route can
                // arrive before the first active session and must still open AA.
                stopped = !connected && (wasConnected || stopped || (guiding && !connection.isEmpty()));
                if (stopped) clearDirections();
                // Guidance can arrive before the session. An empty packet still ends
                // that route, so invalidate the duplicate cache with a distinct marker.
                else lastDirections = null;
                return true;
            case NAV:
                if (value.equals(lastDirections)) {
                    return guiding && timedDirections && absoluteEta.isEmpty() && updateArrival(wall);
                }
                if (value.trim().isEmpty()) {
                    lastDirections = value;
                    clearDirections();
                    return true;
                }
                JSONObject packet = json(value);
                if (packet == null) return false;
                lastDirections = value;
                timedDirections = false;
                // This flag also determines whether a tap opens AA or the saved map app.
                Object active = packet.opt("active");
                if (!(Boolean.TRUE.equals(active) || "true".equals(active)
                        || active instanceof Number && ((Number) active).doubleValue() == 1)) {
                    clearDirections();
                    return true;
                }
                if (stopped) return false;
                String turn = string(packet, "turn");
                family = turnFamily(turn);
                maneuver = NativePanelData.first(string(packet, "street"), turn.replace('_', ' ').toUpperCase(Locale.ROOT), "Guiando");
                step = NativePanelData.first(string(packet, "distance"), metres(metric(packet.opt("distance_m"))));
                double nextRemaining = metric(packet.opt("remaining_m"));
                if (NativePanelData.finite(nextRemaining)) remaining = nextRemaining;
                double nextDuration = metric(packet.opt("remaining_s"));
                if (NativePanelData.finite(nextDuration)) {
                    duration = nextDuration;
                    timedDirections = true;
                    updateArrival(wall);
                }
                String nextEta = string(packet, "eta");
                if (!nextEta.isEmpty()) absoluteEta = nextEta;
                guiding = true;
                return true;
            case PLACE:
                JSONObject fix = json(value);
                if (fix == null) return false;
                String nextNeighborhood = string(fix, "neighborhood"), nextCity = string(fix, "city"), nextStreet = string(fix, "street");
                if (neighborhood.equals(nextNeighborhood) && city.equals(nextCity) && street.equals(nextStreet)) return false;
                neighborhood = nextNeighborhood;
                city = nextCity;
                street = nextStreet;
                return true;
            default: return false;
        }
    }

    boolean guidingOrConnected() { return guiding || connected; }

    void advanceDemo() { demoPhase = (demoPhase + 1) % (TURNS.length + 1); }

    Snapshot snapshot(boolean demoEnabled, long wall) {
        boolean demo = demoEnabled && !guidingOrConnected();
        if (demo && demoPhase < TURNS.length) {
            int i = demoPhase;
            return new Snapshot(true, true, "DEMO · PRÉVIA DA ROTA", TURNS[i], STREETS[i], "",
                    metres(STEPS[i]), metres(REMAINING[i]), duration(SECONDS[i]), time(wall + SECONDS[i] * 1000L), "", "");
        }
        if (guiding) {
            return new Snapshot(true, false, "ANDROID AUTO · AO VIVO", family, maneuver, "", step,
                    metres(remaining), duration(duration), !absoluteEta.isEmpty() ? absoluteEta : time(arrival), AA, "");
        }
        String area = NativePanelData.first(neighborhood, city, demo ? "Centro" : "—");
        String hint = NativePanelData.first(street, connected ? "Sem rota" : demo ? "Nenhuma rota em andamento" : OPEN);
        return new Snapshot(false, demo, demo ? "DEMO · SEM ROTA" : connected ? "ANDROID AUTO · SEM ROTA" : "NAVEGAÇÃO · SEM DADOS DE ROTA",
                connected || demo ? "idle" : "unavailable", area, hint, "", "", "", "", connected ? AA : "", city.equals(area) ? "" : city);
    }

    private void clearDirections() {
        guiding = false;
        timedDirections = false;
        family = "straight";
        maneuver = step = absoluteEta = "";
        remaining = duration = Double.NaN;
        arrival = -1;
    }

    private boolean updateArrival(long wall) {
        long next = wall + Math.round(duration * 1000);
        boolean minuteChanged = arrival < 0 || next / 60_000 != arrival / 60_000;
        arrival = next;
        return minuteChanged;
    }

    private String time(long millis) {
        if (millis < 0) return "";
        Locale locale = Locale.getDefault();
        TimeZone zone = TimeZone.getDefault();
        String key = locale.toString() + '|' + zone.getID();
        if (!key.equals(formatCache)) {
            time = new SimpleDateFormat("HH:mm", locale);
            time.setTimeZone(zone);
            formatCache = key;
        }
        return time.format(new Date(millis));
    }

    private static double metric(Object raw) {
        double value;
        if (raw instanceof Number) value = ((Number) raw).doubleValue();
        else if (raw instanceof String) value = NativePanelData.carNumber((String) raw);
        else return Double.NaN;
        return NativePanelData.finite(value) ? Math.round(Math.max(0, value)) : Double.NaN;
    }

    static String metres(double metres) {
        if (!NativePanelData.finite(metres) || metres < 0) return "";
        if (metres < 1000) return Math.round(metres) + " m";
        long tenths = Math.round(metres / 100);
        if (metres >= 100_000 || tenths % 10 == 0) return Math.round(metres / 1000) + " km";
        return NativePanelData.limit(tenths / 10d, 1, " km");
    }

    static String duration(double seconds) {
        if (!NativePanelData.finite(seconds) || seconds < 0) return "";
        if (seconds < 45) return "<1 min";
        long minutes = Math.round(seconds / 60);
        if (minutes < 60) return minutes + " min";
        return minutes / 60 + " h" + (minutes % 60 > 0 ? " " + minutes % 60 + " min" : "");
    }

    static String turnFamily(String raw) {
        String turn = TURN_SEPARATOR.matcher(raw.trim().toUpperCase(Locale.ROOT)).replaceAll("_");
        if (turn.contains("DESTINATION")) return "destination";
        if (turn.contains("ROUNDABOUT") || turn.contains("ROTARY")) return "roundabout";
        if (turn.contains("U_TURN") || turn.equals("UTURN")) return "uturn";
        if (turn.contains("MERGE")) return "merge";
        if (turn.contains("FORK")) return "fork";
        if (turn.contains("EXIT") || turn.contains("OFF_RAMP") || turn.contains("OFFRAMP")) return "exit";
        if (turn.contains("STRAIGHT") || turn.contains("CONTINUE") || turn.contains("NAME_CHANGE") || turn.equals("DEPART")) return "straight";
        if (turn.contains("LEFT")) return "turn_left";
        if (turn.contains("RIGHT")) return "turn_right";
        return "straight";
    }

    static String turnGlyph(String state) {
        switch (state) {
            case "exit": return "M 6 4 L 6 20 M 6 12 L 18 12 M 14.5 8.5 L 18 12 L 14.5 15.5";
            case "destination": return "M 12 21 L 6.8 10.2 C 5.7 7.8 7.4 4.8 12 4.8 C 16.6 4.8 18.3 7.8 17.2 10.2 L 12 21";
            default: return "";
        }
    }

    private static JSONObject json(String raw) {
        try { return new JSONObject(raw); }
        catch (JSONException e) { return null; }
    }

    private static String string(JSONObject json, String key) {
        return json.isNull(key) ? "" : json.optString(key, "").trim();
    }

    static final class Snapshot {
        final boolean active, demo;
        final String source, state, street, hint, distance, remaining, duration, eta, packageName, city;
        Snapshot(boolean active, boolean demo, String source, String state, String street, String hint,
                 String distance, String remaining, String duration, String eta, String packageName, String city) {
            this.active = active; this.demo = demo; this.source = source; this.state = state; this.street = street;
            this.hint = hint; this.distance = distance; this.remaining = remaining; this.duration = duration;
            this.eta = eta; this.packageName = packageName; this.city = city;
        }
    }
}
