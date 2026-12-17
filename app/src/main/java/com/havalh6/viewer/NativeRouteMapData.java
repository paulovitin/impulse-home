package com.havalh6.viewer;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Draw-ready Web Mercator route, colours and stop data shared by compact and expanded maps. */
final class NativeRouteMapData {
    static final int MIN_ZOOM = 3;
    static final int MAX_ZOOM = 18;
    private static final int FOLLOW_ZOOM = 13;
    private static final int LIVE_MAX_ZOOM = 16;
    private static final int MAX_POINTS = 3000;
    static final int[] COLORS = {0xff2fbf71, 0xff9ccc3d, 0xffe8b93a, 0xfff2994a, 0xffe5484d};

    static final class Fix {
        final double x;
        final double y;
        final double speed;
        final double power;
        final int fuelMode;
        final double fuel;
        final double altitude;

        Fix(double x, double y, double speed, double power, int fuelMode, double fuel, double altitude) {
            this.x = x;
            this.y = y;
            this.speed = speed;
            this.power = power;
            this.fuelMode = fuelMode;
            this.fuel = fuel;
            this.altitude = altitude;
        }
    }

    static final class Camera {
        final int zoom;
        final double x;
        final double y;

        Camera(int zoom, double x, double y) {
            this.zoom = zoom;
            this.x = x;
            this.y = y;
        }

        // Same tolerance as the WebView map for a pinch that snaps back to its original zoom.
        boolean movedTo(Camera next) {
            return zoom != next.zoom || Math.abs(x - next.x) > 12 || Math.abs(y - next.y) > 12;
        }

        Camera recenter(double dx, double dy) {
            return new Camera(zoom, x + dx, y + dy);
        }

        Camera anchored(int newZoom, float width, float height, float oldX, float oldY, float newX, float newY) {
            double factor = Math.scalb(1d, newZoom - zoom);
            double cx = (x + oldX - width / 2) * factor - newX + width / 2;
            double cy = (y + oldY - height / 2) * factor - newY + height / 2;
            return new Camera(newZoom, cx, cy);
        }
    }

    static final class Mark {
        final double x;
        final double y;
        final int color;
        final String glyph;
        final String text;
        final boolean halt;
        final long timeMs;

        Mark(double x, double y, int color, String glyph, String text, boolean halt) {
            this(x, y, color, glyph, text, halt, 0);
        }

        Mark(double x, double y, int color, String glyph, String text, boolean halt, long timeMs) {
            this.timeMs = timeMs;
            this.x = x;
            this.y = y;
            this.color = color;
            this.glyph = glyph;
            this.text = text;
            this.halt = halt;
        }

        boolean visible(boolean expanded, boolean showHalts) { return !halt || expanded && showHalts; }
    }

    final List<Fix> route = new ArrayList<>();
    final List<Mark> marks = new ArrayList<>();
    final TripMapMath.Frame snapshot;
    private double left = Double.POSITIVE_INFINITY;
    private double right = Double.NEGATIVE_INFINITY;
    private double top = Double.POSITIVE_INFINITY;
    private double bottom = Double.NEGATIVE_INFINITY;
    private double low = Double.POSITIVE_INFINITY;
    private double high = Double.NEGATIVE_INFINITY;

    NativeRouteMapData(JSONObject trip) {
        JSONArray fixes = trip.optJSONArray("route");
        JSONArray points = trip.optJSONArray("points");
        boolean compact = fixes != null && fixes.length() >= 2;
        if (!compact) fixes = points;
        if (fixes != null) takeRoute(fixes, compact);
        snapshot = parseSnapshot(trip.optString("snapshotView"));
        if (!route.isEmpty()) {
            takeStops(trip.optJSONArray("stops"));
            takeHalts(points);
        }
    }

    private void takeRoute(JSONArray fixes, boolean compact) {
        int stride = Math.max(1, (fixes.length() + MAX_POINTS - 1) / MAX_POINTS);
        int longitudeIndex = compact ? 1 : 2;
        for (int i = 0; i < fixes.length(); ) {
            JSONArray p = fixes.optJSONArray(i);
            boolean last = i == fixes.length() - 1;
            if (p != null && valid(p.optDouble(longitudeIndex - 1), p.optDouble(longitudeIndex))) {
                double x = TripMapMath.worldX(p.optDouble(longitudeIndex), 0);
                if (!route.isEmpty()) x = TripMapMath.wrapNear(x, route.get(route.size() - 1).x);
                double y = TripMapMath.worldY(p.optDouble(longitudeIndex - 1), 0);
                double elevation = p.optDouble(compact ? 6 : 3);
                route.add(new Fix(x, y, p.optDouble(compact ? 2 : 4), p.optDouble(compact ? 3 : 5),
                        p.optInt(compact ? 4 : 6), p.optDouble(compact ? 5 : 7), elevation));
                left = Math.min(left, x);
                right = Math.max(right, x);
                top = Math.min(top, y);
                bottom = Math.max(bottom, y);
                if (Double.isFinite(elevation)) {
                    low = Math.min(low, elevation);
                    high = Math.max(high, elevation);
                }
            }
            if (last) break;
            i = Math.min(fixes.length() - 1, i + stride);
        }
    }

    private void takeStops(JSONArray stops) {
        if (stops == null) return;
        DateFormat time = DateFormat.getTimeInstance(DateFormat.SHORT);
        for (int i = 0; i < stops.length(); i++) {
            JSONObject stop = stops.optJSONObject(i);
            if (stop == null) continue;
            double lat = stop.optDouble("lat"), lon = stop.optDouble("lon");
            if (!valid(lat, lon)) continue;
            boolean charge = "charge".equals(stop.optString("kind"));
            double amount = stop.optDouble("amount");
            String label = charge ? "Recarga" : "Abastecimento";
            if (Double.isFinite(amount)) {
                label += charge ? " · +" + Math.round(amount) + "%" : String.format(Locale.getDefault(), " · +%.1f L", amount);
            }
            double before = stop.optDouble("before"), after = stop.optDouble("after");
            if (Double.isFinite(before) && Double.isFinite(after)) {
                label += " · " + Math.round(before) + "% → " + Math.round(after) + "%";
            }
            long timeMs = stop.optLong("t");
            if (timeMs > 0) label += " · " + time.format(new Date(timeMs));
            marks.add(new Mark(TripMapMath.wrapNear(TripMapMath.worldX(lon, 0), (left + right) / 2),
                    TripMapMath.worldY(lat, 0), charge ? 0xff46d698 : 0xffffa94f, charge ? "+" : "F", label, false, timeMs));
        }
    }

    private void takeHalts(JSONArray points) {
        if (points == null || points.length() < 2) {
            boolean wasSlow = false;
            for (Fix fix : route) {
                boolean slow = fix.speed >= 0 && fix.speed < 3;
                if (!wasSlow && slow) halt(fix.x, fix.y, 0, 0);
                wasSlow = slow;
            }
            return;
        }
        long start = 0;
        long end = 0;
        double x = 0;
        double y = 0;
        for (int i = 0; i <= points.length(); i++) {
            JSONArray p = points.optJSONArray(i);
            double kmh = p == null ? Double.NaN : p.optDouble(4);
            if (p == null || kmh < 0 || !(kmh < 3) || !valid(p.optDouble(1), p.optDouble(2))) {
                if (start > 0 && end - start >= 30_000L) halt(x, y, start, end - start);
                start = 0;
            } else {
                long t = p.optLong(0);
                if (start == 0 || t - end > 10_000L) {
                    if (start > 0 && end - start >= 30_000L) halt(x, y, start, end - start);
                    start = t;
                    x = TripMapMath.wrapNear(TripMapMath.worldX(p.optDouble(2), 0), (left + right) / 2);
                    y = TripMapMath.worldY(p.optDouble(1), 0);
                }
                end = t;
            }
        }
    }

    private void halt(double x, double y, long start, long duration) {
        long seconds = Math.round(duration / 1000d);
        String suffix = seconds == 0 ? "" : seconds >= 60 ? " · " + seconds / 60 + " min " + seconds % 60 + " s" : " · " + seconds + " s";
        marks.add(new Mark(x, y, 0xff53616a, "", "Parada" + suffix, true, start));
    }

    Camera fit(int width, int height, float padding, boolean live) {
        if (route.isEmpty()) return new Camera(MIN_ZOOM, 0, 0);
        int zoom = live ? LIVE_MAX_ZOOM : MAX_ZOOM;
        double w = Math.max(1, width - 2 * padding);
        double h = Math.max(1, height - 2 * padding);
        while (zoom > MIN_ZOOM && ((right - left) * (1 << zoom) > w || (bottom - top) * (1 << zoom) > h)) zoom--;
        if (live && zoom < FOLLOW_ZOOM) {
            Fix current = route.get(route.size() - 1);
            return new Camera(FOLLOW_ZOOM, Math.scalb(current.x, FOLLOW_ZOOM), Math.scalb(current.y, FOLLOW_ZOOM));
        }
        return new Camera(zoom, Math.scalb((left + right) / 2, zoom), Math.scalb((top + bottom) / 2, zoom));
    }

    double worldOffset(Camera camera) {
        double world = Math.scalb((double) TripMapMath.TILE, camera.zoom);
        double center = Math.scalb((left + right) / 2, camera.zoom);
        return Math.rint((camera.x - center) / world) * world;
    }

    Mark restoreSelection(Mark old, boolean expanded, boolean showHalts) {
        // Amounts and durations can change while recording. Match the event
        // by time and type, falling back to draw order for untimed legacy data.
        for (int i = marks.size() - 1; i >= 0; i--) {
            Mark mark = marks.get(i);
            if (mark.timeMs == old.timeMs && mark.halt == old.halt && mark.glyph.equals(old.glyph)
                    && mark.x == old.x && mark.y == old.y && mark.visible(expanded, showHalts)) return mark;
        }
        return null;
    }

    Mark markAt(Camera camera, int width, int height, float x, float y, float radius,
                boolean expanded, boolean showHalts) {
        double originX = camera.x - width * .5 - worldOffset(camera);
        double originY = camera.y - height * .5;
        double limit = radius * radius;
        double nearest = limit;
        Mark selected = null;
        // The closest mark wins. At the same point, use the drawing order:
        // replenishments above halts, then the last mark within its layer.
        for (int i = marks.size() - 1; i >= 0; i--) {
            Mark mark = marks.get(i);
            if (!mark.visible(expanded, showHalts)) continue;
            double dx = Math.scalb(mark.x, camera.zoom) - originX - x;
            double dy = Math.scalb(mark.y, camera.zoom) - originY - y;
            double distance = dx * dx + dy * dy;
            if (distance > limit) continue;
            if (selected == null || distance < nearest || distance == nearest && selected.halt && !mark.halt) {
                selected = mark;
                nearest = distance;
            }
        }
        return selected;
    }

    /**
     * How far along the route (0..1, by point) the route passes nearest to a screen point within
     * {@code radius}; NaN when it passes farther. The segment's own share, not just its points.
     */
    double alongAt(Camera camera, int width, int height, float x, float y, float radius) {
        int n = route.size();
        if (n < 2) return Double.NaN;
        double originX = camera.x - width * .5 - worldOffset(camera);
        double originY = camera.y - height * .5;
        double best = radius * (double) radius, along = Double.NaN;
        double ax = Math.scalb(route.get(0).x, camera.zoom) - originX, ay = Math.scalb(route.get(0).y, camera.zoom) - originY;
        for (int i = 1; i < n; i++) {
            double bx = Math.scalb(route.get(i).x, camera.zoom) - originX, by = Math.scalb(route.get(i).y, camera.zoom) - originY;
            double dx = bx - ax, dy = by - ay, len = dx * dx + dy * dy;
            double k = len > 0 ? Math.max(0, Math.min(1, ((x - ax) * dx + (y - ay) * dy) / len)) : 0;
            double ex = ax + k * dx - x, ey = ay + k * dy - y, d = ex * ex + ey * ey;
            if (d < best) {
                best = d;
                along = (i - 1 + k) / (n - 1);
            }
            ax = bx;
            ay = by;
        }
        return along;
    }

    int band(Fix fix, String metric) {
        switch (metric) {
            case "ev":
                if (!Double.isFinite(fix.power)) return -1;
                if (fix.power < 0) return 0;
                if (!(fix.speed >= 10)) return -1;
                double consumption = fix.power * 100 / fix.speed;
                return consumption < 10 ? 1 : consumption < 20 ? 2 : consumption < 35 ? 3 : 4;
            case "fuel":
                if (fix.fuelMode == 4) return 3;
                if (fix.fuelMode != 1 || !Double.isFinite(fix.fuel) || !(fix.fuel > 0)) return -1;
                return fix.fuel < 5 ? 1 : fix.fuel < 8 ? 2 : fix.fuel < 12 ? 3 : 4;
            case "alt":
                if (!Double.isFinite(fix.altitude) || !Double.isFinite(low)) return -1;
                if (high - low < 5) return 2;
                return Math.min(4, (int) ((fix.altitude - low) * 5 / (high - low)));
            default:
                if (!Double.isFinite(fix.speed) || fix.speed < 0) return -1;
                return fix.speed < 30 ? 0 : fix.speed < 60 ? 1 : fix.speed < 90 ? 2 : fix.speed < 110 ? 3 : 4;
        }
    }

    String[] legend(String metric, boolean fuelPer100, boolean evByKm) {
        switch (metric) {
            case "ev": return evByKm
                    ? new String[]{"Regen.", "> 10 km/kWh", "5–10", "2,9–5", "≤ 2,9 km/kWh"}
                    : new String[]{"Regen.", "< 10 kWh/100 km", "10–20", "20–35", "≥ 35 kWh/100 km"};
            case "fuel": return fuelPer100
                    ? new String[]{null, "< 5 L/100 km", "5–8", "8–12", "≥ 12 L/100 km"}
                    : new String[]{null, "> 20 km/L", "12,5–20", "8,3–12,5", "≤ 8,3 km/L"};
            case "alt":
                if (!Double.isFinite(low)) return new String[]{null, null, "Sem altitude"};
                if (high - low < 5) return new String[]{null, null, Math.round((low + high) / 2) + " m"};
                return new String[]{"< " + altitude(1) + " m", altitude(1) + "–" + altitude(2),
                        altitude(2) + "–" + altitude(3), altitude(3) + "–" + altitude(4), "≥ " + altitude(4) + " m"};
            default: return new String[]{"< 30 km/h", "30–60", "60–90", "90–110", "≥ 110 km/h"};
        }
    }

    private long altitude(int band) { return Math.round(low + (high - low) * band / 5); }

    static int pinchZoom(int oldZoom, float scale) {
        if (!Float.isFinite(scale) || !(scale > 0)) return Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, oldZoom));
        int delta = (int) Math.round(Math.log(scale) / Math.log(2));
        return Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, oldZoom + delta));
    }

    /** Inline legends wrap at item boundaries. Zero-width items are absent. */
    static final class LegendLayout {
        final float[] x;
        final int[] row;
        final int count;
        final float width;

        LegendLayout(float[] widths, float available) {
            x = new float[widths.length];
            row = new int[widths.length];
            float[] lines = new float[widths.length];
            int current = 0, present = 0;
            for (int i = 0; i < widths.length; i++) {
                if (!(widths[i] > 0)) { row[i] = -1; continue; }
                float item = Math.min(widths[i], available);
                if (lines[current] > 0 && lines[current] + item > available) current++;
                row[i] = current;
                x[i] = lines[current];
                lines[current] += item;
                present++;
            }
            count = present == 0 ? 0 : current + 1;
            float max = 0;
            for (float line : lines) max = Math.max(max, line);
            width = max;
            for (int i = 0; i < x.length; i++) if (row[i] >= 0) x[i] += (max - lines[row[i]]) * .5f;
        }
    }

    private static boolean valid(double lat, double lon) {
        return lat >= -90 && lat <= 90 && lon >= -180 && lon <= 180;
    }

    private static TripMapMath.Frame parseSnapshot(String raw) {
        String[] fields = raw.split(",");
        if (fields.length != 3) return null;
        try {
            int zoom = Integer.parseInt(fields[0].trim());
            double x = Double.parseDouble(fields[1].trim());
            double y = Double.parseDouble(fields[2].trim());
            if (zoom >= MIN_ZOOM && zoom <= MAX_ZOOM && Double.isFinite(x) && Double.isFinite(y)) return new TripMapMath.Frame(zoom, x, y);
        } catch (NumberFormatException ignored) {}
        return null;
    }
}
