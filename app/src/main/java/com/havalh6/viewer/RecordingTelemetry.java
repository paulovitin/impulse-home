package com.havalh6.viewer;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One recording's telemetry (the {@code .tlm} sidecars, TelemetryEncoder's format) on the player's
 * single timeline: every record is placed at its clip's offset plus its own time, so position
 * {@code ms} in the player is the same {@code ms} here. Pure Java: RecordingTelemetryTest.
 *
 * <p>What the player needs from it: the series for the page's panel ({@link #toJson}), the speed
 * profile drawn behind the scrubber ({@link #speedProfile}) and the moments worth marking on it
 * ({@link #events}).
 */
final class RecordingTelemetry {
    /** Not sent to the page: big (nav, tpms), or not shown (the accelerometer is not usable). */
    private static final String[] SKIP = {"nav", "tpms", "ax", "ay", "az", "alt"};

    static final int EVENT_BRAKE = 1;
    static final int EVENT_TURN_LEFT = 2;
    static final int EVENT_TURN_RIGHT = 3;

    /** A hard stop: this much speed lost (km/h) within {@link #BRAKE_WINDOW_MS}. ~3.3 m/s². */
    static final double BRAKE_DROP_KMH = 18;
    static final long BRAKE_WINDOW_MS = 1500;
    /** Marks of one kind closer than this are one mark. */
    static final long EVENT_MERGE_MS = 5000;

    static final class Series {
        long[] t = new long[64];
        String[] v = new String[64];
        int n;

        void add(long at, String value) {
            // The file opens every clip with a snapshot: the same value again is not a change.
            if (n > 0 && value.equals(v[n - 1])) return;
            if (n == t.length) {
                t = java.util.Arrays.copyOf(t, n * 2);
                v = java.util.Arrays.copyOf(v, n * 2);
            }
            // A clip's records can start a little before the previous clip's last one ended.
            if (n > 0 && at < t[n - 1]) at = t[n - 1];
            t[n] = at;
            v[n] = value;
            n++;
        }

        /** The value held at {@code at}: the newest record not after it, else null. */
        String at(long at) {
            int lo = 0, hi = n - 1, found = -1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                if (t[mid] <= at) {
                    found = mid;
                    lo = mid + 1;
                } else {
                    hi = mid - 1;
                }
            }
            return found < 0 ? null : v[found];
        }
    }

    private final Map<String, Series> series = new LinkedHashMap<>();
    private final long total;

    RecordingTelemetry(long total) {
        this.total = Math.max(1, total);
    }

    Series series(String id) {
        return series.get(id);
    }

    /** Every series by id, for the native player panel (read-only). */
    Map<String, Series> all() {
        return java.util.Collections.unmodifiableMap(series);
    }

    long total() {
        return total;
    }

    /** [from, to] ms where the timeline has video. */
    List<long[]> video() {
        return video == null ? new ArrayList<>() : video;
    }

    boolean isEmpty() {
        return series.isEmpty();
    }

    /**
     * Adds one clip's sidecar. {@code offsetMs} is where the clip starts on the timeline,
     * {@code clipStart} its epoch start (CameraRecorder's), {@code lengthMs} its length. A file that
     * is not telemetry adds nothing.
     */
    void addClip(Reader in, long offsetMs, long clipStart, long lengthMs) throws IOException {
        BufferedReader r = in instanceof BufferedReader ? (BufferedReader) in : new BufferedReader(in);
        String head = r.readLine();
        if (head == null || !head.startsWith(TelemetryEncoder.MAGIC + " ")) return;
        // The header's epoch and the clip's may differ by the time it took to open the file.
        long shift = 0;
        String[] h = head.split(" ", 4);
        if (h.length >= 3) {
            try {
                long epoch = Long.parseLong(h[2]);
                if (Math.abs(epoch - clipStart) < 10_000) shift = epoch - clipStart;
            } catch (NumberFormatException ignored) {}
        }
        long t = shift;
        long end = lengthMs + 1_000;
        String line;
        while ((line = r.readLine()) != null) {
            if (line.isEmpty() || line.charAt(0) == '#') continue;
            int a = line.indexOf(' ');
            int b = a < 0 ? -1 : line.indexOf(' ', a + 1);
            if (b < 0) continue;
            long dt;
            try {
                dt = Long.parseLong(line.substring(0, a));
            } catch (NumberFormatException e) {
                continue;
            }
            t += dt;
            if (t > end) break;
            String id = line.substring(a + 1, b);
            if (skipped(id)) continue;
            Series s = series.get(id);
            if (s == null) series.put(id, s = new Series());
            s.add(offsetMs + Math.max(0, t), line.substring(b + 1));
        }
    }

    /** Trip samples (TripStore rows) the panel can use between recordings: column -> series id. */
    private static final String[] POINT_IDS = {"spd", "kw", "lat", "lon", "fuelI"};
    /** Where the timeline has video, {from, to}; sent to the page for the chart's bands. */
    private List<long[]> video = new ArrayList<>();

    /**
     * Trip playback: the trip's own samples where no clip has video, so the panel, the map and the
     * scrubber go on between recordings (docs/features/trips-and-recordings.md, step 5). Each row is
     * {epoch ms, kmh, kw, lat, lon, fuel mode, fuel rate} (NaN: unknown; the last two optional, as
     * the car's {@code {metric,value}}); {@code video} is {from, to} on the timeline;
     * {@code tripStart} is the timeline's 0. Inside a video the clip's own records stay.
     */
    void addTripPoints(long tripStart, List<double[]> rows, List<long[]> video) {
        for (int col = 0; col < POINT_IDS.length; col++) {
            String id = POINT_IDS[col];
            Series old = series.get(id);
            Series out = new Series();
            int i = 0;
            for (double[] row : rows) {
                long at = (long) row[0] - tripStart;
                String value = pointValue(id, row, col);
                if (at < 0 || at > total || value == null || inside(at, video)) continue;
                while (old != null && i < old.n && old.t[i] <= at) {
                    out.add(old.t[i], old.v[i]);
                    i++;
                }
                out.add(at, value);
            }
            while (old != null && i < old.n) {
                out.add(old.t[i], old.v[i]);
                i++;
            }
            if (out.n > 0) series.put(id, out);
        }
    }

    /** One trip sample as the clips write it; null: unknown. */
    private static String pointValue(String id, double[] row, int col) {
        if ("fuelI".equals(id)) {
            if (row.length < 7 || Double.isNaN(row[5]) || Double.isNaN(row[6])) return null;
            return "{" + (int) Math.round(row[5]) + "," + (Math.round(row[6] * 10) / 10.0) + "}";
        }
        double v = row.length > col + 1 ? row[col + 1] : Double.NaN;
        if (Double.isNaN(v)) return null;
        return col >= 2 ? String.format(java.util.Locale.US, "%.6f", v) : String.valueOf(Math.round(v * 10) / 10.0);
    }

    /** Where the timeline has video ({from, to}), for the page's chart. */
    void setVideo(List<long[]> spans) {
        video = new ArrayList<>(spans);
    }

    private static boolean inside(long at, List<long[]> spans) {
        for (long[] s : spans) if (at >= s[0] && at < s[1]) return true;
        return false;
    }

    private static boolean skipped(String id) {
        if (id.startsWith("L.")) return true;
        for (String s : SKIP) if (s.equals(id)) return true;
        return false;
    }

    static double num(String v, double fallback) {
        if (v == null) return fallback;
        try {
            return Double.parseDouble(v.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    /** Highest speed in each of {@code buckets} equal slices of the timeline; -1 where unknown. */
    float[] speedProfile(int buckets) {
        float[] out = new float[Math.max(1, buckets)];
        java.util.Arrays.fill(out, -1f);
        Series s = series.get("spd");
        if (s == null || s.n == 0) return out;
        int i = 0;
        double held = -1;
        for (int k = 0; k < out.length; k++) {
            long from = total * k / out.length;
            long to = total * (k + 1) / out.length;
            while (i < s.n && s.t[i] <= from) held = num(s.v[i++], held);
            double max = held;
            while (i < s.n && s.t[i] < to) {
                held = num(s.v[i++], held);
                max = Math.max(max, held);
            }
            out[k] = (float) max;
        }
        return out;
    }

    /** {time ms, kind} pairs, in time order: hard stops and each turn signal switched on. */
    List<long[]> events() {
        List<long[]> out = new ArrayList<>();
        Series spd = series.get("spd");
        if (spd != null) {
            long last = -EVENT_MERGE_MS; // not MIN_VALUE: t - last would overflow
            for (int i = 0; i < spd.n; i++) {
                // The highest speed inside the window, not only at its start: a stop from a peak counts.
                double before = num(spd.at(spd.t[i] - BRAKE_WINDOW_MS), Double.NaN);
                for (int j = i - 1; j >= 0 && spd.t[j] >= spd.t[i] - BRAKE_WINDOW_MS; j--) {
                    double v = num(spd.v[j], Double.NaN);
                    if (!Double.isNaN(v) && (Double.isNaN(before) || v > before)) before = v;
                }
                double now = num(spd.v[i], Double.NaN);
                if (before - now >= BRAKE_DROP_KMH && spd.t[i] - last >= EVENT_MERGE_MS) {
                    out.add(new long[]{spd.t[i], EVENT_BRAKE});
                    last = spd.t[i];
                }
            }
        }
        turns(out, "turnL", EVENT_TURN_LEFT);
        turns(out, "turnR", EVENT_TURN_RIGHT);
        java.util.Collections.sort(out, (x, y) -> Long.compare(x[0], y[0]));
        return out;
    }

    private void turns(List<long[]> out, String id, int kind) {
        Series s = series.get(id);
        if (s == null) return;
        long last = -EVENT_MERGE_MS; // not MIN_VALUE: t - last would overflow
        boolean on = false;
        for (int i = 0; i < s.n; i++) {
            boolean now = num(s.v[i], 0) != 0;
            // Switched on, and not the snapshot at the very start: that one was already on.
            if (now && !on && s.t[i] > 0 && s.t[i] - last >= EVENT_MERGE_MS) {
                out.add(new long[]{s.t[i], kind});
                last = s.t[i];
            }
            on = now;
        }
    }

    /**
     * {@code {"total":ms,"series":{"spd":{"t":[..],"v":[..]},..}}}. Values that read as numbers are
     * numbers, the rest strings exactly as the car sent them.
     */
    String toJson() {
        StringBuilder b = new StringBuilder(64 * 1024);
        b.append("{\"total\":").append(total).append(",\"video\":[");
        for (int i = 0; i < video.size(); i++) {
            if (i > 0) b.append(',');
            b.append('[').append(video.get(i)[0]).append(',').append(video.get(i)[1]).append(']');
        }
        b.append("],\"events\":[");
        List<long[]> ev = events();
        for (int i = 0; i < ev.size(); i++) {
            if (i > 0) b.append(',');
            b.append('[').append(ev.get(i)[0]).append(',').append(ev.get(i)[1]).append(']');
        }
        b.append("],\"series\":{");
        boolean first = true;
        for (Map.Entry<String, Series> e : series.entrySet()) {
            Series s = e.getValue();
            if (!first) b.append(',');
            first = false;
            quote(b, e.getKey());
            b.append(":{\"t\":[");
            for (int i = 0; i < s.n; i++) {
                if (i > 0) b.append(',');
                b.append(s.t[i]);
            }
            b.append("],\"v\":[");
            for (int i = 0; i < s.n; i++) {
                if (i > 0) b.append(',');
                value(b, s.v[i]);
            }
            b.append("]}");
        }
        return b.append("}}").toString();
    }

    private static final java.util.regex.Pattern NUMBER =
            java.util.regex.Pattern.compile("-?(0|[1-9]\\d*)(\\.\\d+)?([eE][+-]?\\d+)?");

    private static void value(StringBuilder b, String v) {
        if (NUMBER.matcher(v).matches()) b.append(v);
        else quote(b, v);
    }

    private static void quote(StringBuilder b, String s) {
        b.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '"' || c == '\\') b.append('\\').append(c);
            else if (c < 0x20) b.append(String.format(java.util.Locale.US, "\\u%04x", (int) c));
            else b.append(c);
        }
        b.append('"');
    }

    /** For tests and logs: how many records each series kept. */
    Map<String, Integer> counts() {
        Map<String, Integer> m = new HashMap<>();
        for (Map.Entry<String, Series> e : series.entrySet()) m.put(e.getKey(), e.getValue().n);
        return m;
    }
}
