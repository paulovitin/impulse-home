package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * TripKit gives what tripKit.js gives, case by case (scripts/fixtures/trip-kit-vectors.json,
 * written from the JS by scripts/trip-kit-vectors.mjs), and the route map's bands agree with it.
 */
public class TripKitTest {
    private static JSONArray cases() throws Exception {
        for (String path : new String[]{"../scripts/fixtures/trip-kit-vectors.json", "scripts/fixtures/trip-kit-vectors.json"}) {
            File f = new File(path);
            if (f.isFile()) return new JSONArray(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        }
        throw new AssertionError("trip-kit-vectors.json not found");
    }

    @Test
    public void givesWhatTripKitJsGivesForEveryCase() throws Exception {
        JSONArray all = cases();
        JSONObject inputs = null;
        List<TripKit.Model> models = new ArrayList<>();
        Map<String, Integer> seen = new LinkedHashMap<>();
        for (int i = 0; i < all.length(); i++) {
            JSONObject c = all.getJSONObject(i);
            String fn = c.getString("fn");
            JSONArray a = c.getJSONArray("args");
            Object out;
            switch (fn) {
                case "inputs":
                    inputs = c.getJSONObject("out");
                    continue;
                case "cost":
                    out = cost(TripKit.cost(a.getJSONObject(0), d(a.get(1)), d(a.get(2))));
                    break;
                case "kmPerL":
                    out = TripKit.kmPerL(a.getJSONObject(0));
                    break;
                case "kpis":
                    out = kpis(TripKit.kpis(a.getJSONObject(0), d(a.get(1)), d(a.get(2))));
                    break;
                case "model": {
                    TripKit.Model m = TripKit.model(object(inputs, a.get(0)), array(inputs, a.get(1)), array(inputs, a.get(2)), clips(a.getJSONArray(3)));
                    models.add(m);
                    out = model(m);
                    break;
                }
                case "sample": {
                    TripKit.Model m = models.get(a.getInt(0));
                    double ms = d(a.get(1));
                    Map<String, Object> o = new LinkedHashMap<>();
                    o.put("sample", new LinkedHashMap<String, Object>(TripKit.sample(m, ms)));
                    o.put("hasVideo", TripKit.hasVideo(m, ms));
                    out = o;
                    break;
                }
                case "routeSegments":
                    out = bands(TripKit.routeSegments(array(inputs, a.get(0)), a.getString(1), a.getBoolean(2), a.getBoolean(3)));
                    break;
                case "chartValue":
                    out = TripKit.chartValue(TripKit.chartLine(a.getString(0)), text(a.get(1)));
                    break;
                case "chartSeries":
                    out = track(TripKit.chartSeries(TripKit.chartLine(a.getString(0)), series(a.getJSONObject(1))));
                    break;
                case "chartScale": {
                    double[] v = doubles(a.getJSONArray(1));
                    double[] s = TripKit.chartScale(TripKit.chartLine(a.getString(0)), v, v.length);
                    out = scale(s[0], s[1]);
                    break;
                }
                case "odometer": {
                    TripKit.Track t = track(a.getJSONObject(0));
                    out = list(TripKit.odometer(t.t, t.v, t.n));
                    break;
                }
                case "rampColor":
                    out = TripKit.rampColor(TripKit.chartLine(a.getString(0)), d(a.get(1)), d(a.get(2)), d(a.get(3)));
                    break;
                case "routeColors": {
                    List<double[]> places = new ArrayList<>();
                    JSONArray p = a.getJSONArray(0);
                    for (int k = 0; k < p.length(); k++) {
                        JSONObject q = p.getJSONObject(k);
                        places.add(new double[]{q.getDouble("t"), q.getDouble("lon"), q.getDouble("lat")});
                    }
                    List<Object> pieces = new ArrayList<>();
                    for (TripKit.Piece piece : TripKit.routeColors(places, TripKit.chartLine(a.getString(1)), track(a.getJSONObject(2)), d(a.get(3)), d(a.get(4)))) {
                        Map<String, Object> o = new LinkedHashMap<>();
                        o.put("color", piece.color);
                        o.put("coords", points(piece.coords));
                        pieces.add(o);
                    }
                    out = pieces;
                    break;
                }
                case "consumptionNow": {
                    TripKit.Now now = TripKit.consumptionNow(seriesMap(a.getJSONObject(0)), a.getLong(1));
                    if (now == null) {
                        out = null;
                    } else {
                        Map<String, Object> o = new LinkedHashMap<>();
                        o.put("kind", now.kind);
                        o.put("value", now.value);
                        out = o;
                    }
                    break;
                }
                case "rangeKm":
                    out = TripKit.rangeKm(text(a.get(0)));
                    break;
                case "gearLabel":
                    out = TripKit.gearLabel(text(a.get(0)));
                    break;
                case "flowLabel":
                    out = TripKit.flowLabel(text(a.get(0)));
                    break;
                case "lampOn":
                    out = TripKit.lampOn(text(a.get(0)));
                    break;
                case "clipKw": {
                    Map<String, RecordingTelemetry.Series> s = seriesMap(a.getJSONObject(0));
                    Map<String, Object> o = new LinkedHashMap<>();
                    o.put("clipKw", track(TripKit.clipKw(s)));
                    o.put("playerKw", track(TripKit.playerKw(s)));
                    out = o;
                    break;
                }
                default:
                    throw new AssertionError("no Java twin for tripKit." + fn);
            }
            same(fn + " #" + i + " " + a.toString().substring(0, Math.min(160, a.toString().length())), c.get("out"), out, "");
            seen.merge(fn, 1, Integer::sum);
        }
        assertTrue("every case read: " + seen, seen.values().stream().mapToInt(Integer::intValue).sum() >= 300);
    }

    @Test
    public void theRouteMapBandsAreTripKitsBands() throws Exception {
        JSONArray all = cases();
        JSONObject inputs = null;
        for (int i = 0; i < all.length() && inputs == null; i++) {
            if ("inputs".equals(all.getJSONObject(i).getString("fn"))) inputs = all.getJSONObject(i).getJSONObject("out");
        }
        for (String name : new String[]{"route", "flat", "shortRoute"}) {
            JSONArray route = inputs.getJSONArray(name);
            NativeRouteMapData map = new NativeRouteMapData(new JSONObject().put("route", route));
            double lo = Double.POSITIVE_INFINITY, hi = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < route.length(); i++) {
                JSONArray p = route.getJSONArray(i);
                double alt = p.length() > 6 && !p.isNull(6) ? p.getDouble(6) : Double.NaN;
                if (Double.isFinite(alt)) {
                    lo = Math.min(lo, alt);
                    hi = Math.max(hi, alt);
                }
            }
            assertTrue(name, map.route.size() > 1);
            for (NativeRouteMapData.Fix fix : map.route) {
                for (String metric : new String[]{"speed", "ev", "fuel", "alt"}) {
                    int kit = TripKit.band(metric, fix.speed, fix.power, fix.fuelMode, fix.fuel, fix.altitude, null, lo, hi);
                    assertEquals(name + " " + metric + " at " + fix.speed + " km/h", Math.max(-1, kit), map.band(fix, metric));
                }
            }
        }
    }

    // ── Inputs ──────────────────────────────────────────────────────────────

    private static double d(Object v) throws Exception {
        if (v instanceof Number) return ((Number) v).doubleValue();
        return Double.parseDouble(v.toString());
    }

    private static String text(Object v) throws Exception {
        return TripKit.absent(v) ? null : v.toString();
    }

    private static JSONObject object(JSONObject inputs, Object v) throws Exception {
        return v instanceof String ? inputs.getJSONObject((String) v) : (JSONObject) v;
    }

    private static JSONArray array(JSONObject inputs, Object v) throws Exception {
        return v instanceof String ? inputs.getJSONArray((String) v) : (JSONArray) v;
    }

    private static double[] doubles(JSONArray a) throws Exception {
        double[] v = new double[a.length()];
        for (int i = 0; i < v.length; i++) v[i] = d(a.get(i));
        return v;
    }

    private static RecordingTelemetry.Series series(JSONObject o) throws Exception {
        JSONArray t = o.getJSONArray("t"), v = o.getJSONArray("v");
        RecordingTelemetry.Series s = new RecordingTelemetry.Series();
        // Filled as given: add() would fold repeats, which these cases need to keep.
        s.t = new long[Math.max(1, t.length())];
        s.v = new String[Math.max(1, t.length())];
        for (int i = 0; i < t.length(); i++) {
            s.t[i] = t.getLong(i);
            s.v[i] = text(v.opt(i));
        }
        s.n = t.length();
        return s;
    }

    private static Map<String, RecordingTelemetry.Series> seriesMap(JSONObject o) throws Exception {
        Map<String, RecordingTelemetry.Series> out = new LinkedHashMap<>();
        for (String k : keys(o)) out.put(k, series(o.getJSONObject(k)));
        return out;
    }

    private static TripKit.Track track(JSONObject o) throws Exception {
        JSONArray t = o.getJSONArray("t"), v = o.getJSONArray("v");
        TripKit.Track out = new TripKit.Track();
        for (int i = 0; i < t.length(); i++) out.add(t.getLong(i), d(v.get(i)));
        return out;
    }

    private static List<TripKit.Clip> clips(JSONArray a) throws Exception {
        List<TripKit.Clip> out = new ArrayList<>();
        for (int i = 0; i < a.length(); i++) {
            JSONObject c = a.getJSONObject(i);
            out.add(new TripKit.Clip(c.getLong("start"), c.getLong("end"), seriesMap(c.getJSONObject("series"))));
        }
        return out;
    }

    // ── Outputs, shaped as the JS returns them ──────────────────────────────

    private static Object cost(TripKit.Cost c) throws Exception {
        if (c == null) return null;
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("fuel", c.fuel);
        o.put("ev", c.ev);
        o.put("total", c.total);
        o.put("perKm", c.perKm);
        return o;
    }

    private static Object kpis(TripKit.Kpis k) throws Exception {
        if (k == null) return null;
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("km", k.km);
        o.put("durationMs", k.durationMs);
        o.put("driveMs", k.driveMs);
        o.put("avgKmh", k.avgKmh);
        o.put("maxKmh", k.maxKmh);
        o.put("fuelL", k.fuelL);
        o.put("kmPerL", k.kmPerL);
        o.put("lPer100", k.lPer100);
        o.put("kwhOut", k.kwhOut);
        o.put("kwhIn", k.kwhIn);
        o.put("kwhPer100", k.kwhPer100);
        o.put("evKm", k.evKm);
        o.put("evShare", k.evShare);
        o.put("cost", cost(k.cost));
        return o;
    }

    private static Object track(TripKit.Track s) throws Exception {
        if (s == null) return null;
        Map<String, Object> o = new LinkedHashMap<>();
        List<Object> t = new ArrayList<>(), v = new ArrayList<>();
        for (int i = 0; i < s.n; i++) {
            t.add((double) s.t[i]);
            v.add(s.v[i]);
        }
        o.put("t", t);
        o.put("v", v);
        return o;
    }

    private static Object model(TripKit.Model m) throws Exception {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("start", m.start);
        o.put("end", m.end);
        Map<String, Object> channels = new LinkedHashMap<>();
        for (Map.Entry<String, TripKit.Track> e : m.channels.entrySet()) channels.put(e.getKey(), track(e.getValue()));
        o.put("channels", channels);
        o.put("source", new LinkedHashMap<String, Object>(m.source));
        o.put("video", points(m.video));
        return o;
    }

    private static Object bands(TripKit.Bands b) throws Exception {
        Map<String, Object> o = new LinkedHashMap<>();
        List<Object> segments = new ArrayList<>(), legend = new ArrayList<>();
        for (TripKit.Run r : b.segments) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("cls", cls(r.band));
            s.put("pts", points(r.pts));
            segments.add(s);
        }
        for (TripKit.Legend l : b.legend) {
            Map<String, Object> s = new LinkedHashMap<>();
            s.put("cls", cls(l.band));
            s.put("label", l.label);
            legend.add(s);
        }
        o.put("segments", segments);
        o.put("legend", legend);
        return o;
    }

    private static String cls(int band) throws Exception {
        return band < 0 ? "none" : "b" + band;
    }

    private static Object scale(double lo, double hi) throws Exception {
        Map<String, Object> o = new LinkedHashMap<>();
        o.put("lo", lo);
        o.put("hi", hi);
        return o;
    }

    private static List<Object> list(double[] v) throws Exception {
        List<Object> out = new ArrayList<>();
        for (double x : v) out.add(x);
        return out;
    }

    private static List<Object> points(List<double[]> pts) throws Exception {
        List<Object> out = new ArrayList<>();
        for (double[] p : pts) out.add(list(p));
        return out;
    }

    // ── Comparison ──────────────────────────────────────────────────────────

    /** The JSON the JS wrote against what the Java gave: same shape, numbers within 1e-9 relative. */
    private static void same(String what, Object want, Object got, String path) throws Exception {
        if (TripKit.absent(want)) {
            if (got != null) fail(what + path + ": want null, got " + got);
            return;
        }
        if (want instanceof JSONObject) {
            if (!(got instanceof Map)) fail(what + path + ": want an object, got " + got);
            JSONObject w = (JSONObject) want;
            Map<?, ?> g = (Map<?, ?>) got;
            assertEquals(what + path + " keys", new java.util.TreeSet<>(keys(w)), new java.util.TreeSet<>(stringKeys(g)));
            for (String k : keys(w)) same(what, w.get(k), g.get(k), path + "." + k);
            return;
        }
        if (want instanceof JSONArray) {
            if (!(got instanceof List)) fail(what + path + ": want a list, got " + got);
            JSONArray w = (JSONArray) want;
            List<?> g = (List<?>) got;
            assertEquals(what + path + " length", w.length(), g.size());
            for (int i = 0; i < w.length(); i++) same(what, w.get(i), g.get(i), path + "[" + i + "]");
            return;
        }
        if (want instanceof Boolean || got instanceof Boolean) {
            assertEquals(what + path, want, got);
            return;
        }
        if (got instanceof Number) {
            double g = ((Number) got).doubleValue();
            double w = want instanceof Number ? ((Number) want).doubleValue() : Double.parseDouble(want.toString());
            if (Double.isNaN(w) || Double.isInfinite(w)) {
                assertEquals(what + path, w, g, 0);
            } else if (!(Math.abs(w - g) <= 1e-9 * Math.max(1, Math.abs(w)))) {
                fail(what + path + ": want " + w + ", got " + g);
            }
            return;
        }
        assertEquals(what + path, want.toString(), String.valueOf(got));
    }

    private static List<String> keys(JSONObject o) throws Exception {
        List<String> out = new ArrayList<>();
        for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) out.add(it.next());
        return out;
    }

    private static List<String> stringKeys(Map<?, ?> m) throws Exception {
        List<String> out = new ArrayList<>();
        for (Object k : m.keySet()) out.add(String.valueOf(k));
        return out;
    }
}
