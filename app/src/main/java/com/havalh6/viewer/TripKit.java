package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The trip model and its pure helpers, the native twin of {@code tripKit.js}
 * (docs/features/trips-and-recordings.md, "Shared pieces"). The PC viewer keeps the JS; the car
 * reads trips through here. Both are held to the same cases in
 * {@code scripts/fixtures/trip-kit-vectors.json}, which the JS writes and {@code TripKitTest}
 * reads, so a sum or a colour band means the same on the car and on the PC.
 *
 * <p>No views, no state. Values follow the JS: NaN where it has NaN, null where it has null.
 */
final class TripKit {
    private TripKit() {}

    // ── Numbers as the JS reads them ────────────────────────────────────────

    /** JS {@code Number(v)}: null 0, booleans 1 and 0, text parsed (blank is 0), anything else NaN. */
    static double number(Object v) {
        if (v == null || v == JSONObject.NULL) return 0;
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof Boolean) return (Boolean) v ? 1 : 0;
        String s = v.toString().trim();
        if (s.isEmpty()) return 0;
        // Java's parser takes a type suffix ("5d") that JS does not.
        char last = s.charAt(s.length() - 1);
        if (last == 'd' || last == 'D' || last == 'f' || last == 'F') return Double.NaN;
        try {
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }

    /** tripKit's {@code num(v)}: missing or empty is NaN, anything else {@link #number}. */
    static double num(Object v) {
        return absent(v) || "".equals(v) ? Double.NaN : number(v);
    }

    /** JS {@code v == null}: null, JSON null or (for an array cell) past the end. */
    static boolean absent(Object v) {
        return v == null || v == JSONObject.NULL;
    }

    private static Object cell(JSONArray row, int i) {
        return row == null || i >= row.length() ? null : row.opt(i);
    }

    private static Object field(JSONObject o, String key) {
        return o == null ? null : o.opt(key);
    }

    /** {@code Number(t[key]) || 0}. */
    private static double or0(JSONObject o, String key) {
        double v = number(o.has(key) ? o.opt(key) : "x");
        return Double.isNaN(v) ? 0 : v;
    }

    private static boolean truthy(Object v) {
        if (absent(v)) return false;
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof Number) {
            double d = ((Number) v).doubleValue();
            return d != 0 && !Double.isNaN(d);
        }
        return !v.toString().isEmpty();
    }

    // ── KPIs ────────────────────────────────────────────────────────────────

    /** The prices a trip is costed at until the driver sets their own (R$/L, R$/kWh). */
    static final double DEFAULT_FUEL_PRICE = 6.29;
    static final double DEFAULT_KWH_PRICE = 0.95;

    /** What a trip cost at the prices then; a missing price is NaN for its part and 0 in the total. */
    static final class Cost {
        final double fuel, ev, total, perKm;

        Cost(double fuel, double ev, double total, double perKm) {
            this.fuel = fuel;
            this.ev = ev;
            this.total = total;
            this.perKm = perKm;
        }
    }

    /** Null with no price at all (NaN for a missing one). */
    static Cost cost(JSONObject t, double fuelPrice, double kwhPrice) {
        boolean hasFuel = Double.isFinite(fuelPrice), hasKwh = Double.isFinite(kwhPrice);
        if (!hasFuel && !hasKwh) return null;
        double fuel = or0(t, "fuelL") * (hasFuel ? fuelPrice : 0);
        double ev = Math.max(0, or0(t, "kwhOut") - or0(t, "kwhIn")) * (hasKwh ? kwhPrice : 0);
        double km = or0(t, "km");
        return new Cost(hasFuel ? fuel : Double.NaN, hasKwh ? ev : Double.NaN, fuel + ev,
                km >= 0.5 ? (fuel + ev) / km : Double.NaN);
    }

    /** km per litre over the whole trip (EV km included); NaN under 0.05 L. */
    static double kmPerL(JSONObject t) {
        double fuelL = or0(t, "fuelL");
        double km = number(t.has("km") ? t.opt("km") : "x");
        return fuelL >= 0.05 && km > 0 ? km / fuelL : Double.NaN;
    }

    /** The numbers every trip screen shows, from a trip summary (TripStore.summaryJson). */
    static final class Kpis {
        double km, durationMs, driveMs, avgKmh, maxKmh, fuelL, kmPerL, lPer100, kwhOut, kwhIn, kwhPer100, evKm, evShare;
        Cost cost;
    }

    /** Null for no trip; prices per litre and per kWh, NaN when not set. */
    static Kpis kpis(JSONObject t, double fuelPrice, double kwhPrice) {
        if (t == null) return null;
        Kpis k = new Kpis();
        k.km = or0(t, "km");
        double integrated = num(field(t, "kmIntegrated"));
        double dist = Double.isFinite(integrated) ? integrated : k.km;
        k.driveMs = or0(t, "driveMs");
        k.durationMs = k.driveMs + or0(t, "idleMs");
        k.fuelL = or0(t, "fuelL");
        k.kwhOut = or0(t, "kwhOut");
        k.kwhIn = or0(t, "kwhIn");
        k.evKm = or0(t, "evKm");
        k.avgKmh = k.driveMs > 0 && dist > 0 ? dist / (k.driveMs / 3600000) : Double.NaN;
        double max = number(t.has("maxKmh") ? t.opt("maxKmh") : "x");
        k.maxKmh = max > 0 ? max : Double.NaN;
        k.kmPerL = kmPerL(t);
        k.lPer100 = Double.isFinite(k.kmPerL) ? 100 / k.kmPerL : Double.NaN;
        // The recorder's own figures win; they are worked out from more than the summary holds.
        double ownKwh = num(field(t, "kwhPer100Km"));
        k.kwhPer100 = Double.isFinite(ownKwh) ? ownKwh
                : (k.km >= 0.5 ? Math.max(0, k.kwhOut - k.kwhIn) * 100 / k.km : Double.NaN);
        double ownShare = num(field(t, "evShare"));
        k.evShare = Double.isFinite(ownShare) ? ownShare : (k.km > 0 ? Math.min(1, k.evKm / k.km) : Double.NaN);
        k.cost = cost(t, fuelPrice, kwhPrice);
        return k;
    }

    // ── The trip model ──────────────────────────────────────────────────────

    /** Channels the chart and the map read, in tripKit's order. */
    static final String[] CHANNELS = {"kmh", "kw", "rpm", "fuelMode", "fuelRate", "soc", "fuelPct", "alt", "lat", "lon", "km"};
    /** Point rows: [t, lat, lon, alt, kmh, kw, fuelMode, fuelRate, ice, km] (TripStore.tripJson). */
    private static final Map<String, Integer> POINT_COL = cols("lat", 1, "lon", 2, "alt", 3, "kmh", 4, "kw", 5, "fuelMode", 6, "fuelRate", 7, "km", 9);
    /** Route rows: [lat, lon, kmh, kw, fuelMode, fuelRate, alt, t, road] (kept forever). */
    private static final Map<String, Integer> ROUTE_COL = cols("lat", 0, "lon", 1, "kmh", 2, "kw", 3, "fuelMode", 4, "fuelRate", 5, "alt", 6);
    /** The clip telemetry key (RecordingTelemetry) for a channel. */
    private static final Map<String, String> CLIP_KEY = new LinkedHashMap<>();
    static {
        String[] keys = {"kmh", "spd", "rpm", "rpm", "soc", "soc", "fuelPct", "fuel", "lat", "lat", "lon", "lon", "kw", "kw"};
        for (int i = 0; i < keys.length; i += 2) CLIP_KEY.put(keys[i], keys[i + 1]);
    }

    private static Map<String, Integer> cols(Object... pairs) {
        Map<String, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], (Integer) pairs[i + 1]);
        return m;
    }

    /** A numeric series, t ascending: one channel of the model. */
    static final class Track {
        long[] t = new long[16];
        double[] v = new double[16];
        int n;

        void add(long at, double value) {
            if (n == t.length) {
                t = java.util.Arrays.copyOf(t, n * 2);
                v = java.util.Arrays.copyOf(v, n * 2);
            }
            t[n] = at;
            v[n] = value;
            n++;
        }
    }

    /** Index of the last t <= ms among the first n, -1 if none. */
    static int indexAt(long[] t, int n, double ms) {
        int lo = 0, hi = n - 1, found = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (t[mid] <= ms) {
                found = mid;
                lo = mid + 1;
            } else {
                hi = mid - 1;
            }
        }
        return found;
    }

    /** The value held at ms: the newest sample not after it; before the first, the first. NaN when empty. */
    static double valueAt(Track s, double ms) {
        if (s == null || s.n == 0) return Double.NaN;
        int i = indexAt(s.t, s.n, ms);
        return s.v[i < 0 ? 0 : i];
    }

    /** As {@link #valueAt(Track, double)} for clip telemetry (text values); null when empty. */
    static String valueAt(RecordingTelemetry.Series s, double ms) {
        if (s == null || s.n == 0) return null;
        int i = indexAt(s.t, s.n, ms);
        return s.v[i < 0 ? 0 : i];
    }

    /** One clip's span and telemetry ({@link RecordingTelemetry} keys: spd, rpm, soc, fuel, hvA, hvV, ...). */
    static final class Clip {
        final long start, end;
        final Map<String, RecordingTelemetry.Series> series;

        Clip(long start, long end, Map<String, RecordingTelemetry.Series> series) {
            this.start = start;
            this.end = end;
            this.series = series;
        }
    }

    /** A trip's timeline: start and end (infinite when nothing is known), channels, sources and video spans. */
    static final class Model {
        double start, end;
        final Map<String, Track> channels = new LinkedHashMap<>();
        /** Per channel: points, route, clip, points+clip, route+clip or "". */
        final Map<String, String> source = new LinkedHashMap<>();
        final List<double[]> video = new ArrayList<>();
    }

    /** Battery kW from pack current and voltage, one value per current record (+ out, - regen); null without both. */
    static Track clipKw(Map<String, RecordingTelemetry.Series> s) {
        RecordingTelemetry.Series a = s.get("hvA"), u = s.get("hvV");
        if (a == null || u == null || a.n == 0 || u.n == 0) return null;
        Track out = new Track();
        for (int i = 0; i < a.n; i++) {
            double v = num(valueAt(u, a.t[i])) * num(a.v[i]) / 1000;
            if (Double.isFinite(v)) out.add(a.t[i], Math.round(v * 10) / 10.0);
        }
        return out;
    }

    private static Track track(RecordingTelemetry.Series s) {
        if (s == null) return null;
        Track out = new Track();
        for (int i = 0; i < s.n; i++) out.add(s.t[i], num(s.v[i]));
        return out;
    }

    /**
     * One trip, from whatever is kept of it: the summary, the per-second points while the trip is
     * among the last 30, the compact route (kept forever) and the clips. For each channel and
     * moment the best source wins: a clip's own telemetry inside its video, the points elsewhere,
     * the route when no points are left.
     */
    static Model model(JSONObject trip, JSONArray points, JSONArray route, List<Clip> clips) {
        if (trip == null) trip = new JSONObject();
        if (points == null) points = new JSONArray();
        if (route == null) route = new JSONArray();
        List<Clip> list = new ArrayList<>();
        if (clips != null) for (Clip c : clips) if (c != null && c.series != null && c.end > c.start) list.add(c);
        Collections.sort(list, (x, y) -> Long.compare(x.start, y.start));
        Model m = new Model();
        boolean fromPoints = points.length() >= 2;
        String base = fromPoints ? "points" : "route";
        for (String name : CHANNELS) {
            Track s = new Track();
            Integer col = (fromPoints ? POINT_COL : ROUTE_COL).get(name);
            JSONArray rows = fromPoints ? points : route;
            int timeCol = fromPoints ? 0 : 7;
            if (col != null) for (int i = 0; i < rows.length(); i++) {
                JSONArray p = rows.optJSONArray(i);
                double v = num(cell(p, col));
                if (!absent(cell(p, timeCol)) && Double.isFinite(v)) s.add((long) number(cell(p, timeCol)), v);
            }
            String source = s.n > 0 ? base : "";
            String key = CLIP_KEY.get(name);
            // Inside each clip's span its own telemetry replaces the base, where the clip has the channel.
            for (Clip c : list) {
                if (key == null) continue;
                Track cs = "kw".equals(name)
                        ? (c.series.get("kw") != null ? track(c.series.get("kw")) : clipKw(c.series))
                        : track(c.series.get(key));
                if (cs == null || cs.n == 0) continue;
                Track out = new Track();
                int i = 0;
                for (; i < s.n && s.t[i] < c.start; i++) out.add(s.t[i], s.v[i]);
                for (int k = 0; k < cs.n; k++) {
                    if (cs.t[k] >= c.start && cs.t[k] <= c.end && Double.isFinite(cs.v[k])) out.add(cs.t[k], cs.v[k]);
                }
                for (; i < s.n; i++) if (s.t[i] > c.end) out.add(s.t[i], s.v[i]);
                s = out;
                if (!source.contains("clip")) source = source.isEmpty() ? "clip" : source + "+clip";
            }
            m.channels.put(name, s);
            m.source.put(name, source);
        }
        m.start = num(field(trip, "startMs"));
        m.end = num(field(trip, "endMs"));
        if (!Double.isFinite(m.start)) {
            m.start = Double.POSITIVE_INFINITY;
            for (Track s : m.channels.values()) if (s.n > 0) m.start = Math.min(m.start, s.t[0]);
        }
        if (!Double.isFinite(m.end)) {
            m.end = Double.NEGATIVE_INFINITY;
            for (Track s : m.channels.values()) if (s.n > 0) m.end = Math.max(m.end, s.t[s.n - 1]);
        }
        for (Clip c : list) {
            double a = Math.max(c.start, m.start), b = Math.min(c.end, m.end);
            if (b > a) m.video.add(new double[]{a, b});
        }
        return m;
    }

    /** Whether a moment of the trip has video, for the purple bands and the player's gaps. */
    static boolean hasVideo(Model m, double ms) {
        for (double[] v : m.video) if (ms >= v[0] && ms < v[1]) return true;
        return false;
    }

    /** Every channel's value at ms: what the panel shows for the cursor (NaN where unknown). */
    static Map<String, Double> sample(Model m, double ms) {
        Map<String, Double> out = new LinkedHashMap<>();
        for (Map.Entry<String, Track> e : m.channels.entrySet()) out.put(e.getKey(), valueAt(e.getValue(), ms));
        return out;
    }

    // ── Route colour bands ──────────────────────────────────────────────────

    /** A point's band: 0..4, {@link #BAND_NONE} (drawn grey) or {@link #BAND_GAP} (not drawn). */
    static final int BAND_NONE = -1;
    static final int BAND_GAP = -2;

    /** The route split into runs of one band for a metric (speed, ev, fuel, alt, road), with the legend. */
    static final class Bands {
        /** Each run: its band and its [lat, lon] points. */
        final List<Run> segments = new ArrayList<>();
        /** Each entry: band and label. */
        final List<Legend> legend = new ArrayList<>();
    }

    static final class Run {
        final int band;
        final List<double[]> pts = new ArrayList<>();

        Run(int band) { this.band = band; }
    }

    static final class Legend {
        final int band;
        final String label;

        Legend(int band, String label) {
            this.band = band;
            this.label = label;
        }
    }

    /** The band a value falls in for one metric; the altitude band needs the route's lowest and highest. */
    static int band(String metric, double kmh, double kw, double fuelMode, double fuelRate, double alt, Object road,
                    double altLo, double altHi) {
        switch (metric) {
            case "ev":
                if (!Double.isFinite(kw)) return BAND_NONE;
                if (kw < 0) return 0;
                if (!(kmh >= 10)) return BAND_NONE;
                double v = kw * 100 / kmh;
                return v < 10 ? 1 : v < 20 ? 2 : v < 35 ? 3 : 4;
            case "fuel":
                if (fuelMode == 4) return 3;
                if (fuelMode != 1 || !(fuelRate > 0)) return BAND_GAP;
                return fuelRate < 5 ? 1 : fuelRate < 8 ? 2 : fuelRate < 12 ? 3 : 4;
            case "alt":
                if (!Double.isFinite(altLo) || !Double.isFinite(alt)) return BAND_NONE;
                if (altHi - altLo < 5) return 2;
                return (int) Math.min(4, Math.floor((alt - altLo) / (altHi - altLo) * 5));
            case "road":
                return absent(road) ? BAND_NONE : truthy(road) ? 3 : 1;
            default:
                if (!Double.isFinite(kmh)) return BAND_NONE;
                return kmh < 30 ? 0 : kmh < 60 ? 1 : kmh < 90 ? 2 : kmh < 110 ? 3 : 4;
        }
    }

    private static double cellOrNaN(JSONArray p, int i) {
        Object v = cell(p, i);
        return absent(v) ? Double.NaN : number(v);
    }

    /** Route rows as above. Fuel in L/100 km instead of km/L, electric in km/kWh instead of kWh/100 km. */
    static Bands routeSegments(JSONArray route, String metric, boolean fuelPer100, boolean evByKm) {
        if (route == null) route = new JSONArray();
        Bands out = new Bands();
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        boolean roadKnown = false;
        for (int i = 0; i < route.length(); i++) {
            JSONArray p = route.optJSONArray(i);
            if (p == null) continue;
            double a = cellOrNaN(p, 6);
            if (Double.isFinite(a)) {
                lo = Math.min(lo, a);
                hi = Math.max(hi, a);
            }
            if (!absent(cell(p, 8))) roadKnown = true;
        }
        switch (metric) {
            case "ev":
                legend(out, evByKm
                        ? new Object[]{0, "REGEN.", 1, "> 10 km/kWh", 2, "5–10", 3, "2.9–5", 4, "< 2.9 km/kWh"}
                        : new Object[]{0, "REGEN.", 1, "< 10 kWh/100", 2, "10–20", 3, "20–35", 4, "> 35 kWh/100"});
                break;
            case "fuel":
                legend(out, !fuelPer100
                        ? new Object[]{1, "> 20 km/L", 2, "12.5–20", 3, "8.3–12.5", 4, "< 8.3 km/L"}
                        : new Object[]{1, "< 5 L/100", 2, "5–8", 3, "8–12", 4, "> 12 L/100"});
                break;
            case "alt":
                if (!Double.isFinite(lo)) legend(out, new Object[]{BAND_NONE, "sem altitude"});
                else if (hi - lo < 5) legend(out, new Object[]{2, Math.round((lo + hi) / 2) + " m"});
                else legend(out, new Object[]{0, "< " + cut(lo, hi, 1) + " m", 1, cut(lo, hi, 1) + "–" + cut(lo, hi, 2),
                        2, cut(lo, hi, 2) + "–" + cut(lo, hi, 3), 3, cut(lo, hi, 3) + "–" + cut(lo, hi, 4), 4, "> " + cut(lo, hi, 4) + " m"});
                break;
            case "road":
                legend(out, route.length() == 0 || roadKnown ? new Object[]{1, "CIDADE", 3, "ESTRADA"} : new Object[]{BAND_NONE, "sem dados de via"});
                break;
            default:
                legend(out, new Object[]{0, "< 30 km/h", 1, "30–60", 2, "60–90", 3, "90–110", 4, "> 110 km/h"});
        }
        Run cur = null;
        for (int i = 1; i < route.length(); i++) {
            JSONArray a = route.optJSONArray(i - 1), b = route.optJSONArray(i);
            if (a == null || b == null || absent(cell(a, 0)) || absent(cell(b, 0))) {
                cur = null;
                continue;
            }
            int band = band(metric, "ev".equals(metric) ? number(cell(b, 2)) : cellOrNaN(b, 2), cellOrNaN(b, 3),
                    number(cell(b, 4)), cellOrNaN(b, 5), cellOrNaN(b, 6), cell(b, 8), lo, hi);
            if (band == BAND_GAP) {
                cur = null;
                continue;
            }
            if (cur != null && cur.band == band) {
                cur.pts.add(new double[]{number(cell(b, 0)), number(cell(b, 1))});
            } else {
                cur = new Run(band);
                cur.pts.add(new double[]{number(cell(a, 0)), number(cell(a, 1))});
                cur.pts.add(new double[]{number(cell(b, 0)), number(cell(b, 1))});
                out.segments.add(cur);
            }
        }
        return out;
    }

    private static long cut(double lo, double hi, int k) {
        return Math.round(lo + (hi - lo) * k / 5);
    }

    private static void legend(Bands out, Object[] pairs) {
        for (int i = 0; i < pairs.length; i += 2) out.legend.add(new Legend((Integer) pairs[i], (String) pairs[i + 1]));
    }

    /** A band's colour as ENERGIA's legend paints it; grey for {@link #BAND_NONE}. */
    static String bandColor(int band) {
        switch (band) {
            case 0: return "#2fbf71";
            case 1: return "#9ccc3d";
            case 2: return "#e8b93a";
            case 3: return "#f2994a";
            case 4: return "#e5484d";
            default: return "#8a939c";
        }
    }

    // ── The trip chart ──────────────────────────────────────────────────────

    /** One chip of the trip chart: a line with its own scale and colour ramp. */
    static final class ChartLine {
        final String id, label, unit, color, key, read;
        /** Lowest real value (NaN: none), rounding step, through 0 (power), a percentage. */
        final double floor, step;
        final boolean zero, pct;
        final String[] ramp;

        ChartLine(String id, String label, String unit, String color, String key, double floor, double step,
                  boolean zero, boolean pct, String read, String... ramp) {
            this.id = id;
            this.label = label;
            this.unit = unit;
            this.color = color;
            this.key = key;
            this.floor = floor;
            this.step = step;
            this.zero = zero;
            this.pct = pct;
            this.read = read;
            this.ramp = ramp;
        }
    }

    private static final String[] COOL = {"#378ADD", "#5DCAA5", "#FAC775", "#EF9F27", "#E24B4A"};
    private static final String[] GREEN = {"#5DCAA5", "#9FE1CB", "#FAC775", "#EF9F27", "#E24B4A"};
    private static final String[] LEVEL = {"#E24B4A", "#EF9F27", "#FAC775", "#9FE1CB", "#5DCAA5"};

    /** The chips, in the order shown. */
    static final ChartLine[] CHART_LINES = {
            new ChartLine("spd", "Velocidade", "km/h", "#e8edf2", "spd", 0, 20, false, false, null, COOL),
            new ChartLine("kw", "Potência", "kW", "#5DCAA5", "kw", Double.NaN, 10, true, false, null, GREEN),
            new ChartLine("rpm", "RPM", "rpm", "#F0997B", "rpm", 0, 1000, false, false, null, COOL),
            new ChartLine("cons", "Consumo", "L/100 km", "#EF9F27", "fuelI", 0, 5, false, false, "fuelRunning", GREEN),
            new ChartLine("fuel", "Tanque", "%", "#ED93B1", "fuel", 0, 10, false, true, null, LEVEL),
            new ChartLine("soc", "Bateria", "%", "#378ADD", "soc", 0, 10, false, true, null, LEVEL),
    };
    static final int MAX_CHART_LINES = 3;

    static ChartLine chartLine(String id) {
        for (ChartLine line : CHART_LINES) if (line.id.equals(id)) return line;
        return null;
    }

    /** {mode,rate} as TripSignals writes the fuel figure: mode 1 L/100 km running, 4 an idle L/h. */
    private static final Pattern FUEL_PAIR = Pattern.compile("^\\s*\\{\\s*([-\\d.]+)\\s*,\\s*([-\\d.eE+]+)\\s*\\}\\s*$");

    /** One value as the chart reads it; NaN for the car's -1 sentinels, a percentage out of range, an idle rate. */
    static double chartValue(ChartLine def, String raw) {
        if ("fuelRunning".equals(def.read)) {
            Matcher m = FUEL_PAIR.matcher(String.valueOf(raw));
            if (m.matches()) {
                double mode = number(m.group(1)), rate = number(m.group(2));
                return mode == 1 && rate >= 0 && rate < 100 ? rate : Double.NaN;
            }
            double bare = num(raw);
            return bare >= 0 && bare < 100 ? bare : Double.NaN;
        }
        double v = num(raw);
        if (!Double.isFinite(v)) return Double.NaN;
        if (def.pct && (v < 0 || v > 100)) return Double.NaN;
        if (!Double.isNaN(def.floor) && v < def.floor) return Double.NaN;
        return v;
    }

    /** The line's values (NaN breaks it), or null when the trip has no value at all. */
    static Track chartSeries(ChartLine def, RecordingTelemetry.Series s) {
        if (def == null || s == null || s.n == 0) return null;
        Track out = new Track();
        boolean any = false;
        for (int i = 0; i < s.n; i++) {
            double v = chartValue(def, s.v[i]);
            if (Double.isFinite(v)) any = true;
            out.add(s.t[i], v);
        }
        return any ? out : null;
    }

    /** Round bounds {lo, hi} for one line: its own scale, through 0 where it goes negative (Potência). */
    static double[] chartScale(ChartLine def, double[] v, int n) {
        double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            if (!Double.isFinite(v[i])) continue;
            lo = Math.min(lo, v[i]);
            hi = Math.max(hi, v[i]);
        }
        if (!Double.isFinite(lo)) return new double[]{0, 1};
        if (def.zero || (def.floor == 0 && !def.pct)) lo = Math.min(lo, 0);
        if (def.pct) {
            // A battery from 97 to 93 % is a flat line on 0–100: zoom in, but keep a few % of room.
            lo = Math.max(0, lo - 2);
            hi = Math.min(100, hi + 2);
        }
        double step = def.step > 0 ? def.step : 1;
        lo = Math.floor(lo / step) * step;
        hi = Math.ceil(hi / step) * step;
        if (hi <= lo) hi = lo + step;
        return new double[]{lo, hi};
    }

    /** Kilometres driven up to each sample: speed held between samples, integrated; a gap over a minute is not driving. */
    static double[] odometer(long[] t, double[] v, int n) {
        double[] km = new double[n];
        double sum = 0;
        for (int i = 0; i < n; i++) {
            if (i > 0) {
                double speed = v[i - 1];
                long dt = t[i] - t[i - 1];
                if (Double.isFinite(speed) && speed > 0 && dt > 0 && dt <= 60000) sum += speed * dt / 3600000;
            }
            km[i] = sum;
        }
        return km;
    }

    /** The colour for a value on a line's ramp within {lo, hi}; "" when unknown. */
    static String rampColor(ChartLine def, double v, double lo, double hi) {
        if (!Double.isFinite(v)) return "";
        double span = hi - lo;
        double k = (v - lo) / (span != 0 ? span : 1);
        if (def.zero && v < 0) return def.ramp[0];
        if (def.zero) k = hi > 0 ? v / hi : 0;
        String[] r = def.ramp;
        int idx = def.zero ? 1 + (int) Math.min(r.length - 2, Math.floor(Math.max(0, k) * (r.length - 1)))
                : (int) Math.min(r.length - 1, Math.floor(Math.max(0, k) * r.length));
        return r[idx];
    }

    /** One piece of the route in one colour: its [lon, lat] points. */
    static final class Piece {
        final String color;
        final List<double[]> coords = new ArrayList<>();

        Piece(String color) { this.color = color; }
    }

    /**
     * Route pieces of one colour each, for the map: places {t, lon, lat} and a line's values.
     * Consecutive points of one colour make one piece; the colour is the line's at the piece's start.
     */
    static List<Piece> routeColors(List<double[]> route, ChartLine def, Track s, double lo, double hi) {
        List<Piece> out = new ArrayList<>();
        Piece cur = null;
        for (int i = 0; i + 1 < route.size(); i++) {
            double[] a = route.get(i), b = route.get(i + 1);
            String c = rampColor(def, valueAt(s, a[0]), lo, hi);
            if (c.isEmpty()) c = "#8b97a3";
            if (cur != null && cur.color.equals(c)) {
                cur.coords.add(new double[]{b[1], b[2]});
            } else {
                cur = new Piece(c);
                cur.coords.add(new double[]{a[1], a[2]});
                cur.coords.add(new double[]{b[1], b[2]});
                out.add(cur);
            }
        }
        return out;
    }

    // ── The player's panel ──────────────────────────────────────────────────

    /** Electric use is averaged over this long: power over speed at one instant jumps about. */
    static final long NOW_WINDOW_MS = 10000;

    /** Time-weighted mean of a held series over [from, to]; NaN when nothing was known. */
    static double meanOver(RecordingTelemetry.Series s, double from, double to) {
        if (s == null || s.n == 0 || !(to > from)) return Double.NaN;
        double sum = 0, dur = 0;
        for (int i = Math.max(0, indexAt(s.t, s.n, from)); i < s.n && s.t[i] < to; i++) {
            double a = Math.max(from, s.t[i]);
            double b = i + 1 < s.n ? Math.min(to, s.t[i + 1]) : to;
            double v = num(s.v[i]);
            if (b <= a || !Double.isFinite(v)) continue;
            sum += v * (b - a);
            dur += b - a;
        }
        return dur > 0 ? sum / dur : Double.NaN;
    }

    /** "Consumo agora": what kind of figure and its value. */
    static final class Now {
        /** fuel (L/100 km), idle (L/h) or ev (kWh/100 km, negative while regenerating). */
        final String kind;
        final double value;

        Now(String kind, double value) {
            this.kind = kind;
            this.value = value;
        }
    }

    /**
     * "Consumo agora" at ms from the player's series (fuelI, spd, kw); null when there is nothing to
     * say. The car's own electric figure is always -1, so that one is battery power over speed.
     */
    static Now consumptionNow(Map<String, RecordingTelemetry.Series> d, long ms) {
        RecordingTelemetry.Series f = d.get("fuelI");
        int i = f != null && f.n > 0 ? indexAt(f.t, f.n, ms) : -1;
        if (i >= 0) {
            Matcher m = FUEL_PAIR.matcher(String.valueOf(f.v[i]));
            boolean pair = m.matches();
            double mode = pair ? Math.round(number(m.group(1))) : 1;
            double rate = pair ? number(m.group(2)) : num(f.v[i]);
            // The limits of TripSignals.parseFuelInst: above them it is a sentinel, not a rate.
            if (mode == 1 && rate > 0 && rate <= 60) return new Now("fuel", rate);
            if (mode == 4 && rate > 0 && rate <= 10) return new Now("idle", rate);
        }
        long from = Math.max(0, ms - NOW_WINDOW_MS);
        double kmh = meanOver(d.get("spd"), from, ms);
        double kw = meanOver(d.get("kw"), from, ms);
        if (!(kmh >= 5) || !Double.isFinite(kw)) return null;
        return new Now("ev", kw / kmh * 100);
    }

    /** A remaining range in km as the car reports it; NaN for its sentinels. */
    static double rangeKm(String raw) {
        double v = "".equals(raw) ? Double.NaN : num(raw);
        return v >= 0 && v < 1023 ? v : Double.NaN;
    }

    /** gear_status: 2 D, 3 P, 4 R, any other number N; "" unknown. */
    static String gearLabel(String raw) {
        double g = num(raw);
        return g == 2 ? "D" : g == 3 ? "P" : g == 4 ? "R" : Double.isFinite(g) ? "N" : "";
    }

    /** The power flow's mode ("...|ev") as the panel names it; "Potência" when there is none. */
    static String flowLabel(String raw) {
        String[] parts = (raw == null ? "" : raw).split("\\|", -1);
        String mode = parts.length > 1 ? parts[1] : "";
        switch (mode) {
            case "ev": return "Elétrico";
            case "regen": return "Regenerando";
            case "ice": return "Motor";
            case "hev":
            case "hybrid": return "Híbrido";
            default: return "Potência";
        }
    }

    /** A lamp or signal is on: any value but empty and zero. */
    static boolean lampOn(String raw) {
        return raw != null && !raw.isEmpty() && number(raw) != 0 && !"0".equals(raw);
    }

    /** The player's battery kW: pack power from the clips, with the trip's own kW in the gaps, in time order. */
    static Track playerKw(Map<String, RecordingTelemetry.Series> s) {
        Track kw = clipKw(s);
        Track gap = track(s.get("kw"));
        if (kw == null) return gap;
        if (gap == null || gap.n == 0) return kw;
        List<double[]> all = new ArrayList<>();
        for (int i = 0; i < kw.n; i++) all.add(new double[]{kw.t[i], kw.v[i]});
        for (int i = 0; i < gap.n; i++) all.add(new double[]{gap.t[i], gap.v[i]});
        Collections.sort(all, (x, y) -> Double.compare(x[0], y[0]));
        Track out = new Track();
        for (double[] q : all) out.add((long) q[0], q[1]);
        return out;
    }
}
