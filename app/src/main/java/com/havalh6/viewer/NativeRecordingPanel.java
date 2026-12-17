package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 1.3, the recording player's telemetry panel, as 1.0.3's page drew it in the hole RecordingPlayer
 * leaves: speed and gear, two rolling charts, consumption now, battery and tank with the range
 * left, the lamps, the route map with the car on it and six figures; along the bottom the chart
 * strip, with its chips, one wide chart and the shared cursor (tap or drag to seek). Always dark,
 * as it was. Painted straight into views a few times a second; the wide chart's lines are drawn
 * once per size and choice.
 */
final class NativeRecordingPanel {
    interface Host {
        void seek(long ms);
        void scrub(boolean on);
        String preference(String key, String fallback);
        void setPreference(String key, String value);
    }

    private static final int BG = 0xff0f141a, INK = 0xffe8edf2, MUTED = 0xff8b97a3, SOFT = 0xffb8c2cc,
            CARD = 0xff141b23, TRACK = 0xff1e262e, LAMP = 0xff161e27, MAP = 0xff151d26, CHIP_EDGE = 0xff2a333d,
            CHIP_ON = 0xff1c242d, GREEN = 0xff5dcaa5, AMBER = 0xffef9f27, RED = 0xffe24b4a, VIDEO = 0xd9b48cff;
    private static final String CHIPS = "h6_trip_chips", EVENTS = "h6_trip_events";
    private static final long SEEK_MS = 140;
    private static final Locale BR = new Locale("pt", "BR");

    private final Context context;
    private final FrameLayout parent;
    private final Host host;
    private final float density;
    final LinearLayout panel;
    final LinearLayout strip;
    private final TextView speed, gear, mode, now, socText, socKm, fuelText, fuelKm, scale, videoLegend;
    private final View socBar, fuelBar;
    private final android.widget.ImageView nowIcon;
    private final Mini speedChart, kwChart;
    private final Wide wide;
    private final LinearLayout chips;
    private final FrameLayout mapBox;
    private final TextView mapNote;
    private final Map<String, View> lamps = new HashMap<>();
    private final Map<String, TextView> tiles = new HashMap<>();
    private NativeRouteMap map;

    private Map<String, RecordingTelemetry.Series> data;
    private long total = 1;
    private List<long[]> video = new ArrayList<>(), events = new ArrayList<>();
    private final Map<String, Line> lines = new HashMap<>();
    private long[] odoT = new long[0];
    private double[] odo = new double[0];
    /** The route as 1.0.3 kept it: points about 12 m apart, {t, lat, lon}. */
    private final List<double[]> route = new ArrayList<>();
    private long at;
    private boolean scrubbing;

    /** One chip's line for this trip. */
    private static final class Line {
        final TripKit.ChartLine def;
        final TripKit.Track s;
        final double lo, hi;

        Line(TripKit.ChartLine def, TripKit.Track s, double[] scale) {
            this.def = def;
            this.s = s;
            lo = scale[0];
            hi = scale[1];
        }
    }

    NativeRecordingPanel(Context context, FrameLayout parent, float elevation, Host host) {
        this.context = context;
        this.parent = parent;
        this.host = host;
        density = context.getResources().getDisplayMetrics().density;

        panel = new LinearLayout(context);
        panel.setTag("player:panel");
        panel.setBackgroundColor(BG);
        panel.setPadding(dp(16), dp(14), dp(16), dp(14));
        panel.setElevation(elevation);
        panel.setClickable(true);
        panel.setVisibility(View.GONE);

        LinearLayout left = column();
        left.setTag("player:left");
        panel.addView(left, new LinearLayout.LayoutParams(0, -1));
        LinearLayout top = new LinearLayout(context);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout spd = new LinearLayout(context);
        speed = text(72, INK);
        speed.setTag("player:speed");
        spd.addView(speed);
        TextView unit = text(20, MUTED);
        unit.setText("km/h");
        unit.setPadding(dp(6), 0, 0, 0);
        spd.addView(unit);
        // 1.0.3's line-height .95: a 68 px row the number's font box overflows evenly, as CSS does.
        Paint.FontMetricsInt fm = speed.getPaint().getFontMetricsInt();
        LinearLayout.LayoutParams spdLp = new LinearLayout.LayoutParams(0, fm.descent - fm.ascent, 1);
        spdLp.gravity = Gravity.CENTER_VERTICAL;
        top.addView(spd, spdLp);
        top.setClipChildren(false);
        left.setClipChildren(false);
        gear = text(34, 0xff0a0d11);
        gear.setGravity(Gravity.CENTER);
        gear.setBackground(round(INK, 12));
        gear.setContentDescription("Marcha");
        top.addView(gear, new LinearLayout.LayoutParams(dp(58), dp(58)));
        left.addView(top, new LinearLayout.LayoutParams(-1, dp(68)));
        speedChart = new Mini("spd", 60, 0, 20);
        left.addView(chartBox(speedChart, label("Velocidade")), grow(dp(54)));
        mode = label("");
        kwChart = new Mini("kw", 30, -15, 10);
        left.addView(chartBox(kwChart, mode), grow(dp(54)));

        LinearLayout nowRow = row();
        nowRow.setContentDescription("Consumo agora");
        nowIcon = icon(R.drawable.ic_rp_bolt, MUTED);
        nowRow.addView(nowIcon, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView nowLabel = text(18, SOFT);
        nowLabel.setText("Consumo");
        nowRow.addView(nowLabel, gap(-2));
        nowRow.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1));
        now = text(18, INK);
        now.setTag("player:now");
        nowRow.addView(now);
        left.addView(nowRow, gap(-1));

        View[] bar = new View[1];
        TextView[] pct = new TextView[1], km = new TextView[1];
        left.addView(gauge(R.drawable.ic_rp_soc, "Bateria", bar, pct, km), gap(-1));
        socBar = bar[0];
        socText = pct[0];
        socKm = km[0];
        left.addView(gauge(R.drawable.ic_rp_fuel, "Combustível", bar, pct, km), gap(-1));
        fuelBar = bar[0];
        fuelText = pct[0];
        fuelKm = km[0];

        LinearLayout lampRow = row();
        lampRow.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        String[][] lampIds = {{"turnL", "Seta esquerda"}, {"bsdL", "Ponto cego esquerdo"}, {"lowB", "Farol"},
                {"highB", "Farol alto"}, {"hazard", "Pisca-alerta"}, {"doors", "Porta aberta"}, {"fog", "Neblina"},
                {"bsdR", "Ponto cego direito"}, {"turnR", "Seta direita"}};
        int[] lampIcons = {R.drawable.ic_rp_turn_l, R.drawable.ic_rp_bsd_l, R.drawable.ic_rp_low_b,
                R.drawable.ic_rp_high_b, R.drawable.ic_rp_hazard, R.drawable.ic_rp_doors, R.drawable.ic_rp_fog,
                R.drawable.ic_rp_bsd_r, R.drawable.ic_rp_turn_r};
        for (int i = 0; i < lampIds.length; i++) {
            FrameLayout lamp = new FrameLayout(context);
            lamp.setBackground(round(LAMP, 8));
            lamp.setAlpha(.3f);
            lamp.setTag("player:lamp:" + lampIds[i][0]);
            lamp.setContentDescription(lampIds[i][1]);
            android.widget.ImageView ic = new android.widget.ImageView(context);
            ic.setImageResource(lampIcons[i]);
            lamp.addView(ic, new FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(34), 1);
            if (i > 0) lp.setMarginStart(dp(6));
            lampRow.addView(lamp, lp);
            lamps.put(lampIds[i][0], lamp);
        }
        // 1.0.3: each lamp at most 44 wide, the row starting from the left.
        lampRow.setWeightSum(lampIds.length);
        left.addView(lampRow, gap(-1));
        lampRow.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int most = dp(44) * lampIds.length + dp(6) * (lampIds.length - 1);
            int pad = Math.max(0, (r - l) - most);
            if (v.getPaddingEnd() != pad) v.post(() -> v.setPaddingRelative(0, 0, pad, 0));
        });

        LinearLayout right = column();
        LinearLayout.LayoutParams rightLp = new LinearLayout.LayoutParams(0, -1, 1);
        rightLp.setMarginStart(dp(16));
        panel.addView(right, rightLp);
        mapBox = new FrameLayout(context);
        mapBox.setTag("player:map");
        mapBox.setBackground(round(MAP, 12));
        mapBox.setClipToOutline(true);
        mapNote = text(16, MUTED);
        mapNote.setText("Carregando…");
        mapBox.addView(mapNote, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        LinearLayout.LayoutParams mapLp = grow(dp(120));
        mapLp.topMargin = 0;
        right.addView(mapBox, mapLp);
        LinearLayout grid = new LinearLayout(context);
        grid.setOrientation(LinearLayout.VERTICAL);
        String[][] tileIds = {{"dist", "Distância"}, {"avg", "Média"}, {"time", "Tempo"},
                {"temp", "Temperatura"}, {"v12", "Bateria 12 V"}, {"odo", "Hodômetro"}};
        LinearLayout tileRow = null;
        for (int i = 0; i < tileIds.length; i++) {
            if (i % 3 == 0) {
                tileRow = new LinearLayout(context);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                if (i > 0) lp.topMargin = dp(8);
                grid.addView(tileRow, lp);
            }
            LinearLayout tile = new LinearLayout(context);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setBackground(round(CARD, 10));
            tile.setPadding(dp(10), dp(6), dp(10), dp(6));
            TextView name = text(13, MUTED);
            name.setText(tileIds[i][1]);
            tile.addView(name);
            TextView value = text(19, INK);
            value.setSingleLine(true);
            value.setEllipsize(android.text.TextUtils.TruncateAt.END);
            value.setTag("player:tile:" + tileIds[i][0]);
            tile.addView(value);
            tiles.put(tileIds[i][0], value);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
            if (i % 3 > 0) lp.setMarginStart(dp(8));
            tileRow.addView(tile, lp);
        }
        right.addView(grid, gap(-1));

        strip = new LinearLayout(context);
        strip.setTag("player:strip");
        strip.setOrientation(LinearLayout.VERTICAL);
        strip.setBackgroundColor(BG);
        strip.setPadding(dp(16), dp(8), dp(16), dp(10));
        strip.setElevation(elevation);
        strip.setClickable(true);
        strip.setVisibility(View.GONE);
        chips = new LinearLayout(context);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        chips.setTag("player:chips");
        strip.addView(chips, new LinearLayout.LayoutParams(-1, dp(40)));
        FrameLayout chart = new FrameLayout(context);
        chart.setBackground(round(CARD, 10));
        chart.setClipToOutline(true);
        wide = new Wide();
        wide.setTag("player:chart");
        chart.addView(wide, new FrameLayout.LayoutParams(-1, -1));
        scale = text(13, MUTED);
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        sl.setMargins(dp(8), dp(4), 0, 0);
        chart.addView(scale, sl);
        LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(-1, 0, 1);
        cl.topMargin = dp(6);
        strip.addView(chart, cl);
        videoLegend = text(15, SOFT);
        videoLegend.setText("Com vídeo");
        GradientDrawable dash = new GradientDrawable();
        dash.setColor(VIDEO);
        dash.setCornerRadius(dp(2));
        dash.setSize(dp(22), dp(5));
        videoLegend.setCompoundDrawablesRelativeWithIntrinsicBounds(dash, null, null, null);
        videoLegend.setCompoundDrawablePadding(dp(8));

        parent.addView(panel, new FrameLayout.LayoutParams(0, 0, Gravity.TOP | Gravity.START));
        parent.addView(strip, new FrameLayout.LayoutParams(0, 0, Gravity.TOP | Gravity.START));
        paint();
    }

    // ── The host: where, what, when ─────────────────────────────────────────────────────

    /** RecordingPlayer's hole on the right and its strip along the bottom, in the parent's px. */
    void place(boolean shown, int l, int t, int w, int h, int sl, int st, int sw, int sh) {
        panel.setVisibility(shown && w > 0 && h > 0 ? View.VISIBLE : View.GONE);
        strip.setVisibility(shown && sw > 0 && sh > 0 ? View.VISIBLE : View.GONE);
        place(panel, l, t, w, h);
        place(strip, sl, st, sw, sh);
        // 1.0.3: flex 0 0 38% of the content box, then the 16 px gap.
        View left = panel.getChildAt(0);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) left.getLayoutParams();
        int lw = Math.round((w - panel.getPaddingLeft() - panel.getPaddingRight()) * .38f);
        if (lp.width != lw) {
            lp.width = lw;
            left.setLayoutParams(lp);
        }
    }

    private static void place(View v, int x, int y, int w, int h) {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
        if (lp.leftMargin == x && lp.topMargin == y && lp.width == w && lp.height == h) return;
        lp.leftMargin = x;
        lp.topMargin = y;
        lp.width = w;
        lp.height = h;
        v.setLayoutParams(lp);
    }

    /** The recording's series, read off the main thread; {@code demo}: the route is simulated. */
    void setData(RecordingTelemetry t, List<long[]> events, boolean demo) {
        Map<String, RecordingTelemetry.Series> all = new HashMap<>(t.all());
        // Battery power: the pack's kW from the clips, the trip's own in the gaps (TripKit.playerKw).
        TripKit.Track kw = TripKit.playerKw(all);
        if (kw != null) {
            RecordingTelemetry.Series s = new RecordingTelemetry.Series();
            for (int i = 0; i < kw.n; i++) s.add(kw.t[i], Double.isFinite(kw.v[i]) ? Double.toString(kw.v[i]) : "");
            all.put("kw", s);
        }
        data = all;
        total = Math.max(1, t.total());
        video = t.video();
        this.events = events == null ? new ArrayList<>() : events;
        lines.clear();
        for (TripKit.ChartLine def : TripKit.CHART_LINES) {
            TripKit.Track s = TripKit.chartSeries(def, all.get(def.key));
            if (s != null) lines.put(def.id, new Line(def, s, TripKit.chartScale(def, s.v, s.n)));
        }
        RecordingTelemetry.Series spd = all.get("spd");
        if (spd != null) {
            double[] v = new double[spd.n];
            for (int i = 0; i < spd.n; i++) v[i] = RecordingTelemetry.num(spd.v[i], Double.NaN);
            odoT = java.util.Arrays.copyOf(spd.t, spd.n);
            odo = TripKit.odometer(odoT, v, spd.n);
        }
        buildRoute();
        buildChips();
        startMap(demo);
        wide.base = null;
        paint();
    }

    /** RecordingPlayer's position, a few times a second; the finger on the chart leads while it scrubs. */
    void at(long ms) {
        if (scrubbing) return;
        at = ms;
        paint();
    }

    void remove() {
        parent.removeView(panel);
        parent.removeView(strip);
        if (wide.base != null) wide.base.recycle();
        wide.base = null;
    }

    // ── The values at the moment ────────────────────────────────────────────────────────

    private String raw(String id, long ms) {
        RecordingTelemetry.Series s = data == null ? null : data.get(id);
        if (s == null || s.n == 0) return null;
        int i = TripKit.indexAt(s.t, s.n, ms);
        // Before the first record: the first one (each clip opens with a snapshot at its start).
        return s.v[Math.max(0, i)];
    }

    private double num(String id, long ms) {
        String v = raw(id, ms);
        return v == null || v.isEmpty() ? Double.NaN : RecordingTelemetry.num(v, Double.NaN);
    }

    private void paint() {
        if (data == null) {
            set(speed, "–");
            return;
        }
        long ms = at;
        double spd = num("spd", ms);
        set(speed, Double.isFinite(spd) ? String.valueOf(Math.round(spd)) : "–");
        String g = TripKit.gearLabel(raw("gear", ms));
        set(gear, g);
        gear.setVisibility(g.isEmpty() ? View.INVISIBLE : View.VISIBLE);
        double kw = num("kw", ms), rpm = num("rpm", ms);
        String m = TripKit.flowLabel(raw("flow", ms));
        if (Double.isFinite(kw)) {
            m += " · " + (kw < 0 ? "−" : "") + String.format(Locale.ROOT, Math.abs(kw) < 10 ? "%.1f" : "%.0f",
                    Math.abs(kw)).replace('.', ',') + " kW";
        }
        if (rpm > 0) m += " · " + String.format(BR, "%,d", Math.round(rpm)) + " rpm";
        set(mode, m);
        speedChart.invalidate();
        kwChart.invalidate();
        gauge(socText, socBar, num("soc", ms), GREEN);
        gauge(fuelText, fuelBar, num("fuel", ms), AMBER);
        paintNow(ms);
        paintTiles(ms);
        lamp("turnL", on("turnL", ms));
        lamp("turnR", on("turnR", ms));
        lamp("lowB", on("lowB", ms));
        lamp("highB", on("highB", ms));
        lamp("hazard", on("hazard", ms));
        lamp("fog", on("fogF", ms) || on("fogR", ms));
        lamp("doors", level(raw("doors", ms)));
        // Any non-zero warning level, as Impulse reads the pair.
        lamp("bsdL", level(raw("bsdL", ms)));
        lamp("bsdR", level(raw("bsdR", ms)));
        paintMap(ms);
        wide.invalidate();
    }

    private boolean on(String id, long ms) {
        return TripKit.lampOn(raw(id, ms));
    }

    private static boolean level(String v) {
        return v != null && v.matches(".*[1-9].*");
    }

    private void lamp(String id, boolean on) {
        View v = lamps.get(id);
        float a = on ? 1f : .3f;
        if (v != null && v.getAlpha() != a) v.setAlpha(a);
    }

    private void gauge(TextView text, View bar, double v, int color) {
        set(text, Double.isFinite(v) ? Math.round(v) + "%" : "–");
        float share = Double.isFinite(v) ? (float) Math.max(0, Math.min(100, v)) / 100f : 0f;
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) bar.getLayoutParams();
        if (lp.weight != share) {
            lp.weight = share;
            bar.setLayoutParams(lp);
        }
        int c = Double.isFinite(v) && v < 15 ? RED : color;
        GradientDrawable d = (GradientDrawable) bar.getBackground();
        if (!Integer.valueOf(c).equals(bar.getTag())) {
            bar.setTag(c);
            d.setColor(c);
        }
    }

    /** Consumption now and the range left beside each bar, in the units ENERGIA uses. */
    private void paintNow(long ms) {
        TripKit.Now n = TripKit.consumptionNow(data, ms);
        boolean l100 = "l100".equals(host.preference(NativePanelEnergy.FUEL_UNIT, "kml"));
        boolean kmkwh = "kmkwh".equals(host.preference(NativePanelEnergy.EV_UNIT, "kwh100"));
        String text = "–";
        if (n != null && "fuel".equals(n.kind)) {
            text = NativePanelEnergyPresentation.fuel(100 / n.value, l100) + " " + NativePanelEnergyPresentation.fuelUnit(l100, true);
        } else if (n != null && "idle".equals(n.kind)) {
            text = String.format(Locale.ROOT, "%.1f", n.value) + " L/h";
        } else if (n != null) {
            text = NativePanelEnergyPresentation.electric(n.value, kmkwh) + " " + NativePanelEnergyPresentation.electricUnit(kmkwh, true);
        }
        set(now, text.replace('.', ','));
        // A drop while the engine burns fuel, a bolt otherwise.
        boolean burning = n != null && !"ev".equals(n.kind);
        int icon = burning ? R.drawable.ic_rp_drop : R.drawable.ic_rp_bolt;
        int color = burning ? AMBER : n != null ? GREEN : MUTED;
        String key = icon + ":" + color;
        if (!key.equals(nowIcon.getTag())) {
            nowIcon.setTag(key);
            nowIcon.setImageResource(icon);
            nowIcon.setColorFilter(color);
        }
        boolean mi = "mi".equals(host.preference(NativePanelRange.DISTANCE, "km"));
        set(socKm, left(raw("evR", ms), mi));
        set(fuelKm, left(raw("fuelR", ms), mi));
    }

    private static String left(String raw, boolean mi) {
        double km = TripKit.rangeKm(raw == null ? "" : raw);
        return Double.isFinite(km) ? Math.round(mi ? km * 0.621371 : km) + (mi ? " mi" : " km") : "";
    }

    /** The figures under the map; "–" where the recording has no such reading. */
    private void paintTiles(long ms) {
        int k = TripKit.indexAt(odoT, odoT.length, ms);
        double done = k >= 0 ? odo[k] : 0, all = odo.length > 0 ? odo[odo.length - 1] : 0;
        set(tiles.get("dist"), all >= .1 ? one(done) + " de " + one(all) + " km" : "–");
        double h = ms / 3600000d;
        set(tiles.get("avg"), h > .005 && done > 0 ? Math.round(done / h) + " km/h" : "–");
        set(tiles.get("time"), clock(ms) + " de " + clock(total));
        double out = num("tOut", ms), in = num("tIn", ms);
        set(tiles.get("temp"), Double.isFinite(out)
                ? Math.round(out) + "° fora" + (Double.isFinite(in) ? " · " + Math.round(in) + "° dentro" : "")
                : Double.isFinite(in) ? Math.round(in) + "° dentro" : "–");
        double v12 = num("v12", ms);
        set(tiles.get("v12"), Double.isFinite(v12) ? one(v12) + " V" : "–");
        double odometer = num("odo", ms);
        set(tiles.get("odo"), Double.isFinite(odometer) && odometer > 0 ? String.format(BR, "%,d", Math.round(odometer)) + " km" : "–");
    }

    private static String one(double v) {
        return String.format(Locale.ROOT, "%.1f", v).replace('.', ',');
    }

    private static String clock(long ms) {
        long sec = Math.max(0, Math.round(ms / 1000d));
        return sec / 60 + ":" + (sec % 60 < 10 ? "0" : "") + sec % 60;
    }

    private static void set(TextView v, String text) {
        if (v != null && !text.contentEquals(v.getText())) v.setText(text);
    }

    // ── The map ─────────────────────────────────────────────────────────────────────────

    /** 1.0.3's _recRoute: GPS points about 12 m apart. */
    private void buildRoute() {
        route.clear();
        RecordingTelemetry.Series la = data.get("lat"), lo = data.get("lon");
        if (la == null || lo == null || la.n == 0 || lo.n == 0) return;
        long[] times = new long[la.n + lo.n];
        System.arraycopy(la.t, 0, times, 0, la.n);
        System.arraycopy(lo.t, 0, times, la.n, lo.n);
        java.util.Arrays.sort(times);
        double[] prev = null;
        for (int i = 0; i < times.length; i++) {
            if (i > 0 && times[i] == times[i - 1]) continue;
            double lat = num("lat", times[i]), lon = num("lon", times[i]);
            if (!Double.isFinite(lat) || !Double.isFinite(lon) || lat == 0 && lon == 0) continue;
            if (prev != null) {
                double dy = (lat - prev[1]) * 111320, dx = (lon - prev[2]) * 111320 * Math.cos(Math.toRadians(lat));
                if (dx * dx + dy * dy < 144) continue;
            }
            prev = new double[]{times[i], lat, lon};
            route.add(prev);
        }
    }

    private void startMap(boolean demo) {
        if (route.size() < 2) {
            mapNote.setText("Sem GPS nesta gravação");
            return;
        }
        JSONObject trip = new JSONObject();
        JSONArray points = new JSONArray();
        try {
            for (double[] q : route) {
                long t = (long) q[0];
                JSONArray p = new JSONArray();
                p.put(t).put(q[1]).put(q[2]).put(JSONObject.NULL);
                put(p, num("spd", t));
                put(p, num("kw", t));
                p.put(JSONObject.NULL).put(JSONObject.NULL);
                points.put(p);
            }
            trip.put("points", points);
            trip.put("startMs", 1);
            if (demo) trip.put(NativePanelDemoTrips.SIMULATED_ROUTE, true);
        } catch (JSONException e) {
            return;
        }
        if (map == null) {
            map = new NativeRouteMap(context, trip, null, false);
            map.setTag("player:route");
            map.setTracking(this::seekAlong);
            mapBox.addView(map, 0, new FrameLayout.LayoutParams(-1, -1));
        } else {
            map.setTrip(trip, null, false);
        }
        mapNote.setVisibility(View.GONE);
        colourMap();
    }

    private static void put(JSONArray p, double v) throws JSONException {
        if (Double.isFinite(v)) p.put(v);
        else p.put(JSONObject.NULL);
    }

    /** The route in the first chip's colours where the map has that measure; speed otherwise. */
    private void colourMap() {
        if (map == null) return;
        List<String> ids = chosen();
        String first = ids.isEmpty() ? "spd" : ids.get(0);
        map.setMetric("kw".equals(first) ? "ev" : "speed", false, false);
    }

    private void paintMap(long ms) {
        if (map == null || route.isEmpty()) return;
        int k = indexOf(ms);
        double along = route.size() > 1 ? Math.max(0, k) / (double) (route.size() - 1) : 0;
        map.setCursor(num("lat", ms), num("lon", ms), num("hdg", ms), along);
    }

    private int indexOf(long ms) {
        int lo = 0, hi = route.size() - 1, found = -1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (route.get(mid)[0] <= ms) {
                found = mid;
                lo = mid + 1;
            } else hi = mid - 1;
        }
        return found;
    }

    /** A tap on the route: play from that point (the time between its two samples). */
    private void seekAlong(double fraction) {
        if (route.size() < 2) return;
        double f = fraction * (route.size() - 1);
        int i = (int) Math.floor(f);
        double[] a = route.get(Math.min(i, route.size() - 1)), b = route.get(Math.min(i + 1, route.size() - 1));
        long t = Math.round(a[0] + (b[0] - a[0]) * (f - i));
        at = t;
        paint();
        host.seek(t);
    }

    // ── The strip: chips, the wide chart, the cursor ────────────────────────────────────

    /** The chips chosen, in the order chosen (the first colours the map); remembered as 1.0.3 did. */
    private List<String> chosen() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray ids = new JSONArray(host.preference(CHIPS, "[\"spd\",\"kw\"]"));
            for (int i = 0; i < ids.length() && out.size() < TripKit.MAX_CHART_LINES; i++) {
                String id = ids.optString(i);
                if (TripKit.chartLine(id) != null && (data == null || lines.containsKey(id))) out.add(id);
            }
        } catch (JSONException e) {
            out.add("spd");
            out.add("kw");
        }
        return out;
    }

    private boolean eventsOn() {
        return !"0".equals(host.preference(EVENTS, "1"));
    }

    private void buildChips() {
        chips.removeAllViews();
        List<String> ids = chosen();
        for (TripKit.ChartLine def : TripKit.CHART_LINES) {
            boolean na = !lines.containsKey(def.id), on = ids.contains(def.id);
            int color = parse(def.color);
            TextView chip = chip(def.label, on, na, on && ids.get(0).equals(def.id), color, false);
            chip.setTag("player:chip:" + def.id);
            if (!na) chip.setOnClickListener(v -> toggle(def.id));
        }
        if (!events.isEmpty()) {
            TextView ev = chip("Freadas e setas", eventsOn(), false, false, RED, true);
            ev.setTag("player:chip:events");
            ev.setOnClickListener(v -> {
                host.setPreference(EVENTS, eventsOn() ? "0" : "1");
                wide.base = null;
                buildChips();
                wide.invalidate();
            });
        }
        if (!video.isEmpty()) {
            if (videoLegend.getParent() != null) ((ViewGroup) videoLegend.getParent()).removeView(videoLegend);
            chips.addView(new View(context), new LinearLayout.LayoutParams(0, 1, 1));
            chips.addView(videoLegend);
        }
    }

    private TextView chip(String label, boolean on, boolean na, boolean mapped, int color, boolean dot) {
        TextView b = text(16, on ? INK : SOFT);
        b.setText(label);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setPadding(dp(14), 0, dp(14), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(19));
        bg.setColor(on ? CHIP_ON : 0);
        if (na) bg.setStroke(dp(2), CHIP_EDGE, dp(5), dp(4));
        else bg.setStroke(dp(2), on ? color : CHIP_EDGE);
        b.setBackground(bg);
        b.setAlpha(na ? .45f : 1f);
        b.setEnabled(!na);
        GradientDrawable mark = new GradientDrawable();
        mark.setColor(color);
        mark.setCornerRadius(dp(dot ? 5 : 2));
        mark.setSize(dp(dot ? 10 : 18), dp(dot ? 10 : 4));
        Drawable end = null;
        if (mapped) {
            end = context.getDrawable(R.drawable.ic_rp_map);
            if (end != null) {
                end.setTint(on ? INK : SOFT);
                end.setBounds(0, 0, dp(18), dp(18));
            }
        }
        mark.setBounds(0, 0, mark.getIntrinsicWidth(), mark.getIntrinsicHeight());
        b.setCompoundDrawables(mark, null, end, null);
        b.setCompoundDrawablePadding(dp(8));
        b.setSelected(on);
        b.setContentDescription(label + (on ? ", no gráfico" : ""));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(38));
        if (chips.getChildCount() > 0) lp.setMarginStart(dp(8));
        chips.addView(b, lp);
        return b;
    }

    private void toggle(String id) {
        List<String> ids = chosen();
        if (ids.contains(id)) ids.remove(id);
        else {
            ids.add(id);
            // Three at most: the oldest choice gives way.
            while (ids.size() > TripKit.MAX_CHART_LINES) ids.remove(0);
        }
        host.setPreference(CHIPS, new JSONArray(ids).toString());
        wide.base = null;
        buildChips();
        colourMap();
        wide.invalidate();
    }

    /** The wide chart: TripKit.drawChart's lines, drawn once per size and choice; the cursor each position. */
    private final class Wide extends View {
        Bitmap base;
        private String key = "";
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private long lastSeek;
        private long pending = -1;
        private final Runnable seekNow = this::seekNow;

        Wide() {
            super(context);
            setContentDescription("Gráfico da viagem: toque para ir a um momento");
        }

        @Override protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            if (data == null || w < 4 || h < 4) return;
            List<String> ids = chosen();
            boolean ev = eventsOn();
            String k = w + "x" + h + ":" + ids + (ev ? ":ev" : "");
            if (base == null || !k.equals(key)) {
                if (base != null) base.recycle();
                base = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                drawLines(new Canvas(base), w, h, ids, ev);
                key = k;
                Line first = ids.isEmpty() ? null : lines.get(ids.get(0));
                scale.setText(first == null ? "" : whole(first.lo) + "–" + whole(first.hi) + " " + first.def.unit);
                if (first != null) scale.setTextColor(parse(first.def.color));
            }
            c.drawBitmap(base, 0, 0, null);
            float x = Math.round(at / (float) Math.max(1, total) * w);
            p.setColor(0x590f141a);
            c.drawRect(x, 0, w, h, p);
            p.setColor(INK);
            c.drawRect(x - density, 0, x + density, h, p);
        }

        /** TripKit.drawChart: the video band, a faint grid, each line on its own scale, the events. */
        private void drawLines(Canvas c, int w, int h, List<String> ids, boolean ev) {
            float d = density, top = 22 * d, bot = h - 10 * d;
            p.setStyle(Paint.Style.FILL);
            p.setColor(VIDEO);
            for (long[] v : video) {
                float a = x(v[0], w), b = x(v[1], w);
                c.drawRect(a, h - 4 * d, a + Math.max(2 * d, b - a), h, p);
            }
            p.setColor(0x0fffffff);
            for (int g = 0; g <= 4; g++) {
                float y = Math.round(top + (bot - top) * g / 4);
                c.drawRect(0, y, w, y + d, p);
            }
            Path path = new Path();
            for (int n = 0; n < ids.size(); n++) {
                Line L = lines.get(ids.get(n));
                if (L == null) continue;
                path.rewind();
                boolean pen = false;
                float lastY = 0, lastX = -1;
                double span = L.hi - L.lo != 0 ? L.hi - L.lo : 1;
                for (int i = 0; i < L.s.n; i++) {
                    double v = L.s.v[i];
                    float px = x(L.s.t[i], w);
                    if (!Double.isFinite(v)) {
                        pen = false;
                        continue;
                    }
                    float py = (float) (bot - (v - L.lo) / span * (bot - top));
                    if (!pen) {
                        path.moveTo(px, py);
                        pen = true;
                    } else {
                        path.lineTo(px, lastY);
                        path.lineTo(px, py);
                    }
                    lastX = px;
                    lastY = py;
                }
                if (pen && lastX < w && L.s.n > 0) path.lineTo(x(Math.min(total, L.s.t[L.s.n - 1] + 1000), w), lastY);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeJoin(Paint.Join.ROUND);
                p.setStrokeWidth((n == 0 ? 2.4f : 1.8f) * d);
                p.setColor(parse(L.def.color));
                p.setAlpha(n == 0 ? 255 : 217);
                c.drawPath(path, p);
                p.setStyle(Paint.Style.FILL);
                p.setAlpha(255);
                if (L.def.zero && L.lo < 0) {
                    p.setColor(0x2effffff);
                    float y = (float) Math.round(bot - (0 - L.lo) / span * (bot - top));
                    c.drawRect(0, y, w, y + d, p);
                }
            }
            if (!ev) return;
            // Hard stops: a red dot along the top and a faint line down; turn signals: amber ticks.
            for (long[] e : events) {
                float ex = x(e[0], w);
                if (e[1] == 1) {
                    p.setColor(0x59e24b4a);
                    c.drawRect(ex - d / 2, top, ex + d / 2, bot, p);
                    p.setColor(RED);
                    c.drawCircle(ex, 6 * d, 4.5f * d, p);
                } else {
                    p.setColor(0xd9ef9f27);
                    c.drawRect(ex - d, 0, ex + d, 8 * d, p);
                }
            }
        }

        private float x(long t, int w) {
            return t / (float) Math.max(1, total) * w;
        }

        /** Tap or drag: the cursor goes there, the video follows (paused while dragging). */
        @Override public boolean onTouchEvent(MotionEvent e) {
            if (data == null) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    scrubbing = true;
                    host.scrub(true);
                    move(e.getX());
                    return true;
                case MotionEvent.ACTION_MOVE:
                    move(e.getX());
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    removeCallbacks(seekNow);
                    seekNow();
                    scrubbing = false;
                    host.scrub(false);
                    return true;
                default:
                    return true;
            }
        }

        private void move(float px) {
            long t = Math.round(Math.max(0, Math.min(1, px / Math.max(1, getWidth()))) * total);
            at = t;
            paint();
            pending = t;
            removeCallbacks(seekNow);
            postDelayed(seekNow, Math.max(0, SEEK_MS - (SystemClock.uptimeMillis() - lastSeek)));
        }

        private void seekNow() {
            if (pending < 0) return;
            lastSeek = SystemClock.uptimeMillis();
            host.seek(pending);
            pending = -1;
        }
    }

    private static String whole(double v) {
        return String.valueOf(Math.round(v)).replace('-', '−');
    }

    /** 1.0.3's rolling chart of one series: the last minute up to now and the next 20 s, dimmed. */
    private final class Mini extends View {
        private final String id;
        private final double minTop, minBottom, step;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path(), area = new Path();
        private float[] xs = new float[64], ys = new float[64];

        Mini(String id, double minTop, double minBottom, double step) {
            super(context);
            this.id = id;
            this.minTop = minTop;
            this.minBottom = minBottom;
            this.step = step;
            p.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override protected void onDraw(Canvas c) {
            RecordingTelemetry.Series s = data == null ? null : data.get(id);
            int w = getWidth(), h = getHeight();
            if (s == null || s.n == 0 || w < 4 || h < 4) return;
            long ms = at, from = ms - 60000, to = ms + 20000;
            int i = Math.max(0, TripKit.indexAt(s.t, s.n, from));
            int n = 0;
            double lo = minBottom, hi = minTop;
            double first = RecordingTelemetry.num(s.v[i], 0);
            n = add(n, from, first);
            for (i = i + 1; i < s.n && s.t[i] <= to; i++) n = add(n, s.t[i], RecordingTelemetry.num(s.v[i], 0));
            n = add(n, to, ys[n - 1]);
            for (int k = 0; k < n; k++) {
                hi = Math.max(hi, ys[k]);
                lo = Math.min(lo, ys[k]);
            }
            hi = Math.ceil(hi / step) * step;
            lo = Math.floor(lo / step) * step;
            float top = 30 * density, bot = h - 4 * density;
            float zero = y(Math.max(lo, Math.min(hi, 0)), lo, hi, top, bot);
            path.rewind();
            for (int k = 0; k < n; k++) {
                float px = (float) ((xs[k] - from) / (double) (to - from) * w);
                float py = y(ys[k], lo, hi, top, bot);
                if (k == 0) path.moveTo(px, py);
                else {
                    // A held value: step, not slope.
                    path.lineTo(px, y(ys[k - 1], lo, hi, top, bot));
                    path.lineTo(px, py);
                }
            }
            area.set(path);
            area.lineTo(w, zero);
            area.lineTo(0, zero);
            area.close();
            draw(c, 0, zero, w, INK, 0x29e8edf2);
            if (lo < 0) {
                draw(c, zero, h, w, GREEN, 0x475dcaa5);
                p.setStyle(Paint.Style.FILL);
                p.setColor(0x2effffff);
                c.drawRect(0, zero, w, zero + density, p);
            }
            float nowX = (float) ((ms - from) / (double) (to - from) * w);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x99141b23);
            c.drawRect(nowX, 0, w, h, p);
            p.setColor(INK);
            c.drawRect(nowX - density, top - 6 * density, nowX + density, bot, p);
        }

        private void draw(Canvas c, float clipTop, float clipBot, int w, int line, int fill) {
            c.save();
            c.clipRect(0, clipTop, w, clipBot);
            p.setStyle(Paint.Style.FILL);
            p.setColor(fill);
            c.drawPath(area, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2 * density);
            p.setColor(line);
            c.drawPath(path, p);
            c.restore();
        }

        private int add(int n, long t, double v) {
            if (n == xs.length) {
                xs = java.util.Arrays.copyOf(xs, n * 2);
                ys = java.util.Arrays.copyOf(ys, n * 2);
            }
            xs[n] = t;
            ys[n] = (float) v;
            return n + 1;
        }

        private float y(double v, double lo, double hi, float top, float bot) {
            return (float) (bot - (v - lo) / (hi - lo) * (bot - top));
        }
    }

    // ── Building blocks ─────────────────────────────────────────────────────────────────

    private FrameLayout chartBox(View chart, TextView label) {
        FrameLayout box = new FrameLayout(context);
        box.setBackground(round(CARD, 10));
        box.setClipToOutline(true);
        box.addView(chart, new FrameLayout.LayoutParams(-1, -1));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        lp.setMargins(dp(10), dp(6), 0, 0);
        box.addView(label, lp);
        return box;
    }

    private LinearLayout gauge(int iconId, String name, View[] bar, TextView[] pct, TextView[] km) {
        LinearLayout row = row();
        row.setContentDescription(name);
        row.addView(icon(iconId, 0), new LinearLayout.LayoutParams(dp(24), dp(24)));
        LinearLayout track = new LinearLayout(context);
        track.setBackground(round(TRACK, 6));
        track.setClipToOutline(true);
        track.setWeightSum(1);
        View fill = new View(context);
        fill.setBackground(round(GREEN, 6));
        track.addView(fill, new LinearLayout.LayoutParams(0, -1, 0));
        row.addView(track, gap(dp(12), 1));
        bar[0] = fill;
        pct[0] = text(18, INK);
        pct[0].setGravity(Gravity.END);
        row.addView(pct[0], new LinearLayout.LayoutParams(dp(52), -2));
        km[0] = text(18, SOFT);
        km[0].setGravity(Gravity.END);
        km[0].setSingleLine(true);
        km[0].setContentDescription("Autonomia");
        LinearLayout.LayoutParams kl = new LinearLayout.LayoutParams(dp(66), -2);
        kl.setMarginStart(dp(10));
        row.addView(km[0], kl);
        return row;
    }

    private LinearLayout column() {
        LinearLayout c = new LinearLayout(context);
        c.setOrientation(LinearLayout.VERTICAL);
        return c;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(context);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    /** A column child that grows: 1.0.3's flex 1 with a min-height, 10 below the one before. */
    private LinearLayout.LayoutParams grow(int min) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 0, 1);
        lp.topMargin = dp(10);
        return lp;
    }

    /** -1: a full-width column child 10 below the one before; -2: a row child 10 after. */
    private LinearLayout.LayoutParams gap(int kind) {
        if (kind == -1) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(10);
            return lp;
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginStart(dp(10));
        return lp;
    }

    private LinearLayout.LayoutParams gap(int height, float weight) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, height, weight);
        lp.setMarginStart(dp(10));
        return lp;
    }

    private TextView label(String text) {
        TextView t = text(15, SOFT);
        t.setText(text);
        return t;
    }

    /**
     * 1.0.3 asked for 500 on the speed, the gear and the figures, but shipped DM Sans in 400, 600
     * and 700 only, so the browser drew them at 400: every text here is regular.
     */
    private TextView text(int size, int color) {
        TextView t = new TextView(context);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setTypeface(NativeFonts.regular());
        t.setFontFeatureSettings("tnum");
        return t;
    }

    private android.widget.ImageView icon(int id, int tint) {
        android.widget.ImageView v = new android.widget.ImageView(context);
        v.setImageResource(id);
        if (tint != 0) v.setColorFilter(tint);
        return v;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }

    private static int parse(String hex) {
        return android.graphics.Color.parseColor(hex);
    }

    private int dp(float v) {
        return Math.round(v * density);
    }
}
