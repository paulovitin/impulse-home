package com.havalh6.viewer;

import android.graphics.drawable.Drawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Viagens, the trip manager: ENERGIA's trips and the camera's recordings in one list
 * ({@link TripManagerRows}), and for the selected one its route, its video and four figures, as in
 * 1.0.3. A mode of ENERGIA's popup, so a trip loads the way VIAGENS loads it, and CONSUMO opens the
 * trip there with a way back. The timelapse (1.4), the recording settings (2.5) and the cloud
 * (wave 5) are not here yet: the video box shows an icon, the gear and ENVIAR are left out.
 */
final class NativePanelTripManager {
    static final int MODE = 4;
    private static final int VIDEO = 0xffb48cff, FIGURES = 0xff5dcaa5, STAR = 0xfff5c542, REC = 0xffff5a5f, PARK = 0xff5b9dff;
    private static final int TILE = 0x1f7f91a0, BOX = 0x297f91a0, ACTION = 0x2e7f91a0;
    private static final long STATE_MS = 3000, ASK_MS = 4000;

    private final NativePanelEnergy.Workspace w;
    private final NativePanels ui;
    private final NativePanelEnergy.Selection selection;
    private final boolean night;
    /** 1.0.3's secondary text: dates, distances, the figures' names. */
    private final int second;

    private FrameLayout head;
    private final TextView[] filters = new TextView[2];
    private TextView name, meta;
    private LinearLayout list, vis, acts;
    private TextView empty;
    private FrameLayout mapBox, box;
    private final TextView[][] figures = new TextView[4][2];
    private final LinearLayout[] tiles = new LinearLayout[4];

    private List<TripManagerRows.Recording> recordings = Collections.emptyList();
    private Map<Long, Boolean> video = new HashMap<>();
    private TripManagerRows.Now now = TripManagerRows.Now.NONE;
    private boolean usbIn = true;
    private int revision, shownRevision = -1;
    private long stateAt, askUntil;
    private String ask = "";
    private Object shownTrips;
    private boolean shownLive;
    private List<TripManagerRows.Row> rows = Collections.emptyList();
    private TripManagerRows.Row row;
    private final Map<String, LinearLayout> views = new HashMap<>();
    private Lapse lapse;

    NativePanelTripManager(NativePanelEnergy.Workspace workspace) {
        w = workspace;
        ui = w.ui;
        selection = w.selection;
        night = ui.night();
        second = night ? 0xffc7d1db : 0xff3d4b5a;
    }

    /**
     * 1.0.3's readable accent for the selected row's title and the chosen filter: its own lighter
     * and darker teal for the default accent, the desktop's readable accent otherwise.
     */
    /** 1.0.3 draws Viagens in DM Sans 600. */
    private static final android.graphics.Typeface SEMI = NativeFonts.semibold();

    private int readable() {
        int a = ui.accent();
        if (night && a == 0xff63d9e7) return 0xffa4e9ef;
        if (!night && a == 0xff007683) return 0xff126071;
        return a;
    }

    // ── Header: close, Todas / Salvas, the title, and the selected trip at the right ──

    /** Swaps ENERGIA's tabs and gear in the header for the manager's. */
    void attachHead() {
        LinearLayout header = w.p.header;
        for (int i = 1; i < header.getChildCount(); i++) header.getChildAt(i).setVisibility(View.GONE);
        head = new FrameLayout(ui.context);
        head.setTag("trips:head");
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -1, 1);
        lp.setMarginStart(ui.dp(10));
        header.addView(head, lp);

        LinearLayout seg = new LinearLayout(ui.context);
        seg.setTag("trips:filter");
        seg.setGravity(Gravity.CENTER_VERTICAL);
        int pad = ui.dp(3);
        seg.setPadding(pad, pad, pad, pad);
        seg.setBackground(ui.box(night ? 0x14ffffff : 0x14182a38, 0, 14));
        filters[0] = filter(seg, "Todas", R.drawable.ic_tm_list, false);
        filters[1] = filter(seg, "Salvas", R.drawable.ic_sub_star, true);
        head.addView(seg, new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.CENTER_VERTICAL));

        TextView title = new TextView(ui.context);
        title.setText("Viagens");
        title.setTextSize(22);
        title.setTypeface(SEMI);
        title.setTextColor(ui.ink());
        title.setIncludeFontPadding(false);
        title.setGravity(Gravity.CENTER_VERTICAL);
        Drawable icon = ui.context.getDrawable(R.drawable.ic_trips);
        if (icon != null) {
            icon.setBounds(0, 0, ui.dp(32), ui.dp(32));
            title.setCompoundDrawables(icon, null, null, null);
            title.setCompoundDrawablePadding(ui.dp(10));
        }
        head.addView(title, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));

        LinearLayout right = new LinearLayout(ui.context);
        right.setGravity(Gravity.CENTER_VERTICAL);
        name = headText(right, ui.ink());
        meta = headText(right, second);
        ((LinearLayout.LayoutParams) meta.getLayoutParams()).setMarginStart(ui.dp(14));
        FrameLayout.LayoutParams at = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL);
        at.setMarginEnd(ui.dp(6));
        head.addView(right, at);
        styleFilters();
    }

    private TextView filter(LinearLayout seg, String label, int iconId, boolean keptOnly) {
        TextView b = new TextView(ui.context);
        b.setText(label);
        b.setTextSize(22);
        b.setTypeface(SEMI);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        int side = ui.dp(16);
        b.setPadding(side, 0, side, 0);
        b.setCompoundDrawablePadding(ui.dp(8));
        b.setTag(iconId);
        b.setOnClickListener(v -> {
            if (selection.keptOnly == keptOnly) return;
            selection.keptOnly = keptOnly;
            styleFilters();
            refreshList(true);
        });
        seg.addView(b, new LinearLayout.LayoutParams(-2, ui.dp(40)));
        return b;
    }

    private void styleFilters() {
        for (int i = 0; i < filters.length; i++) {
            boolean on = selection.keptOnly == (i == 1);
            int color = on ? readable() : ui.ink();
            filters[i].setTextColor(color);
            filters[i].setSelected(on);
            filters[i].setBackground(on ? ui.box(night ? 0x4d7f91a0 : 0x337f91a0, 0, 11) : null);
            Drawable icon = ui.context.getDrawable((Integer) filters[i].getTag());
            if (icon != null) {
                icon.setTint(color);
                icon.setBounds(0, 0, ui.dp(20), ui.dp(20));
                filters[i].setCompoundDrawables(icon, null, null, null);
            }
        }
    }

    private TextView headText(LinearLayout to, int color) {
        TextView t = new TextView(ui.context);
        t.setTextSize(22);
        t.setTypeface(SEMI);
        t.setTextColor(color);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        to.addView(t, new LinearLayout.LayoutParams(-2, -2));
        return t;
    }

    /** Gives the header back to ENERGIA's tabs (CONSUMO, or the popup moving on). */
    void detachHead() {
        LinearLayout header = w.p.header;
        if (head != null) header.removeView(head);
        head = null;
        for (int i = 1; i < header.getChildCount(); i++) {
            View child = header.getChildAt(i);
            // The DEMO badge is ENERGIA's to show; the back button shows itself.
            if (child != w.demoBadge && !"energy:manager-back".equals(child.getTag())) child.setVisibility(View.VISIBLE);
        }
    }

    // ── Body: the list, and the selected row's map, video, figures and actions ──

    void render() {
        ScrollView scroll = (ScrollView) w.p.body.getParent();
        scroll.setFillViewport(true);
        w.body.setLayoutParams(new LinearLayout.LayoutParams(-1, -1));
        tall(true);
        // The popup's scroll view measures with no height limit first: report none, so that
        // fillViewport then measures the manager at exactly the popup's height.
        LinearLayout root = new LinearLayout(ui.context) {
            @Override protected void onMeasure(int width, int height) {
                if (View.MeasureSpec.getMode(height) == View.MeasureSpec.UNSPECIFIED) {
                    setMeasuredDimension(View.MeasureSpec.getSize(width), 0);
                    return;
                }
                super.onMeasure(width, height);
            }
        };
        root.setTag("trips:manager");
        root.setBaselineAligned(false);
        LinearLayout.LayoutParams rootLp = new LinearLayout.LayoutParams(-1, -1);
        rootLp.topMargin = ui.dp(12);
        w.body.addView(root, rootLp);

        LinearLayout column = new LinearLayout(ui.context);
        column.setOrientation(LinearLayout.VERTICAL);
        root.addView(column, new LinearLayout.LayoutParams(0, -1, .32f));
        NativePanelEnergy.GestureRegion region = new NativePanelEnergy.GestureRegion(ui.context, "trips:rows");
        column.addView(region, new LinearLayout.LayoutParams(-1, -1));
        ScrollView scrollList = new ScrollView(ui.context);
        scrollList.setVerticalScrollBarEnabled(false);
        list = new LinearLayout(ui.context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setTag("trips:list");
        scrollList.addView(list, new ScrollView.LayoutParams(-1, -2));
        empty = new TextView(ui.context);
        empty.setTextSize(22);
        empty.setTextColor(second);
        empty.setPadding(ui.dp(4), ui.dp(12), 0, 0);
        empty.setVisibility(View.GONE);
        region.addView(empty, new LinearLayout.LayoutParams(-1, -2));
        region.addView(scrollList, new LinearLayout.LayoutParams(-1, -1));

        LinearLayout main = new LinearLayout(ui.context);
        main.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams mainLp = new LinearLayout.LayoutParams(0, -1, 1);
        mainLp.setMarginStart(ui.dp(16));
        root.addView(main, mainLp);
        vis = new LinearLayout(ui.context);
        vis.setBaselineAligned(false);
        main.addView(vis, new LinearLayout.LayoutParams(-1, 0, 1));
        mapBox = rounded("trips:map");
        vis.addView(mapBox, new LinearLayout.LayoutParams(0, -1, 1.35f));
        box = rounded("trips:video");
        LinearLayout.LayoutParams boxLp = new LinearLayout.LayoutParams(0, -1, 1);
        boxLp.setMarginStart(ui.dp(12));
        vis.addView(box, boxLp);

        LinearLayout nums = new LinearLayout(ui.context);
        nums.setTag("trips:figures");
        LinearLayout.LayoutParams numsLp = new LinearLayout.LayoutParams(-1, -2);
        numsLp.topMargin = ui.dp(10);
        main.addView(nums, numsLp);
        for (int i = 0; i < 4; i++) {
            LinearLayout tile = new LinearLayout(ui.context);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setPadding(ui.dp(14), ui.dp(10), ui.dp(14), ui.dp(10));
            tile.setBackground(ui.box(TILE, 0, 14));
            figures[i][0] = tileText(tile, 22, second);
            figures[i][1] = tileText(tile, 22, ui.ink());
            figures[i][0].setTypeface(SEMI);
            figures[i][1].setTypeface(SEMI);
            LinearLayout.LayoutParams t = new LinearLayout.LayoutParams(0, -2, 1);
            if (i > 0) t.setMarginStart(ui.dp(10));
            nums.addView(tile, t);
            tiles[i] = tile;
        }
        acts = new LinearLayout(ui.context);
        acts.setTag("trips:actions");
        acts.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actsLp = new LinearLayout.LayoutParams(-1, -2);
        actsLp.topMargin = ui.dp(10);
        main.addView(acts, actsLp);
        load();
        refreshList(true);
    }

    private FrameLayout rounded(String tag) {
        FrameLayout f = new FrameLayout(ui.context);
        f.setTag(tag);
        f.setBackground(ui.box(BOX, 0, 16));
        f.setClipToOutline(true);
        return f;
    }

    private TextView tileText(LinearLayout tile, int size, int color) {
        TextView t = new TextView(ui.context);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setMaxLines(1);
        t.setEllipsize(TextUtils.TruncateAt.END);
        t.setIncludeFontPadding(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (tile.getChildCount() > 0) lp.topMargin = ui.dp(2);
        tile.addView(t, lp);
        return t;
    }

    /** Leaves the body as ENERGIA's other tabs expect it. */
    void leave() {
        stopLapse();
        ScrollView scroll = (ScrollView) w.p.body.getParent();
        scroll.setFillViewport(false);
        tall(false);
        w.body.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        detachHead();
    }

    private void tall(boolean on) {
        if (w.p.tall == on) return;
        w.p.tall = on;
        // Placed again only when the popup is up; the first placement reads the flag.
        if (w.p.isAttachedToWindow()) ui.host.onAction("placePopup");
    }

    /** Each second while shown: the trip being recorded, the recorder's state, the live detail. */
    void update() {
        long t = android.os.SystemClock.elapsedRealtime();
        if (t - stateAt >= STATE_MS) {
            stateAt = t;
            pollState();
        }
        if (!ask.isEmpty() && t > askUntil) {
            ask = "";
            drawActions();
        }
        refreshList(false);
        if (row != null && row.live) {
            JSONObject live = w.currentLive();
            if (live != null) showName(row, live);
            if (w.detailId != 0) w.updateTripDetail();
            fillFigures(row, live);
        }
    }

    // ── Data: the recordings (CameraRecorder) and the trips' video marks, off the main thread ──

    private void load() {
        if (ui.demo()) {
            video = new HashMap<>();
            recordings = DemoVideo.on() ? selection.demoVideo.recordings(ui.energyData.displayTrips(ui), video)
                    : Collections.emptyList();
            revision++;
            return;
        }
        CameraRecorder recorder = ui.host.recorder();
        TripBridge trips = ui.host.trips();
        if (recorder == null) return;
        ui.worker(() -> new Object[]{arr(recorder.listJson(), "recordings"),
                trips == null ? null : NativePanelEnergy.parseArray(trips.getTripVideo("0")), obj(recorder.stateJson())}, r -> {
            if (head == null || r == null) return;
            recordings = TripManagerRows.recordings((JSONArray) r[0]);
            video = TripManagerRows.video((JSONArray) r[1]);
            applyState((JSONObject) r[2]);
            revision++;
            refreshList(true);
        });
    }

    private void pollState() {
        CameraRecorder recorder = ui.host.recorder();
        if (recorder == null) { applyState(null); return; }
        ui.worker(() -> obj(recorder.stateJson()), state -> {
            if (head != null) applyState(state);
        });
    }

    private void applyState(JSONObject state) {
        double gear = NativePanelData.number(ui.read("car.basic.gear_status"));
        TripManagerRows.Now next = TripManagerRows.now(state == null ? "" : state.optString("state"), gear == TripRecorder.GEAR_PARK);
        usbIn = state == null || state.optBoolean("usb", true);
        if (next != now) {
            now = next;
            revision++;
        }
    }

    private static JSONArray arr(String json, String key) {
        JSONObject o = obj(json);
        return o == null ? null : o.optJSONArray(key);
    }

    private static JSONObject obj(String json) {
        try {
            return json == null ? null : new JSONObject(json);
        } catch (org.json.JSONException e) {
            return null;
        }
    }

    // ── The list ──

    private void refreshList(boolean force) {
        JSONArray trips = ui.energyData.displayTrips(ui);
        JSONObject live = w.currentLive();
        if (!force && trips == shownTrips && (live != null) == shownLive && revision == shownRevision) {
            if (live != null) {
                LinearLayout v = views.get("live");
                if (v != null) liveTexts(v, live);
            }
            return;
        }
        if (ui.demo() && trips != shownTrips) load();
        shownTrips = trips;
        shownLive = live != null;
        shownRevision = revision;
        int count = NativePanelTripList.visibleCount(trips, w.olderTrips, 0);
        rows = TripManagerRows.rows(live, trips, count, recordings, video, now, selection.keptOnly);
        list.removeAllViews();
        views.clear();
        for (TripManagerRows.Row r : rows) views.put(r.key(), rowView(r));
        if (trips != null && count < trips.length() && !selection.keptOnly) {
            TextView more = new TextView(ui.context);
            more.setText("Viagens anteriores");
            more.setTextSize(22);
            more.setGravity(Gravity.CENTER);
            more.setTag("trips:older");
            ui.styleButton(more, false, true);
            more.setOnClickListener(v -> {
                w.olderTrips = true;
                refreshList(true);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, ui.dp(56));
            lp.topMargin = ui.dp(10);
            list.addView(more, lp);
        }
        empty.setText(selection.keptOnly ? "Nenhuma viagem salva" : "Nenhuma viagem gravada");
        empty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
        TripManagerRows.Row pick = null;
        for (TripManagerRows.Row r : rows) if (r.key().equals(selection.managerKey)) pick = r;
        if (pick == null && !rows.isEmpty()) pick = rows.get(0);
        // A new list keeps the selected trip's map; only another trip loads one.
        select(pick, row == null || pick == null || !pick.key().equals(row.key()));
    }

    private LinearLayout rowView(TripManagerRows.Row r) {
        LinearLayout v = new LinearLayout(ui.context);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setTag("trips:row:" + r.key());
        int pad = ui.dp(12);
        v.setPadding(pad, ui.dp(11), pad, ui.dp(11));
        v.setOnClickListener(x -> {
            selection.managerKey = r.key();
            select(r, true);
        });
        TextView title = new TextView(ui.context);
        title.setTextSize(24);
        title.setTypeface(SEMI);
        // DM Sans' own line height (1.3 em) gives 1.0.3's rows their height.
        title.setLineHeight(ui.dp(31));
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        title.setIncludeFontPadding(false);
        v.addView(title, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout line = new LinearLayout(ui.context);
        line.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lineLp = new LinearLayout.LayoutParams(-1, -2);
        lineLp.topMargin = ui.dp(4);
        v.addView(line, lineLp);
        TextView sub = new TextView(ui.context);
        sub.setTextSize(22);
        sub.setTypeface(SEMI);
        sub.setLineHeight(ui.dp(29));
        sub.setTextColor(second);
        sub.setMaxLines(1);
        sub.setEllipsize(TextUtils.TruncateAt.END);
        sub.setIncludeFontPadding(false);
        line.addView(sub, new LinearLayout.LayoutParams(0, -2, 1));
        for (TripManagerRows.Mark m : r.marks) line.addView(mark(m), markParams());
        v.setContentDescription(null);
        if (r.live) liveTexts(v, r.trip);
        else if (r.recording != null) {
            title.setText(TripManagerRows.when(r.recording.start, System.currentTimeMillis()));
            sub.setText(TripManagerRows.kind(r.recording) + TripManagerRows.length(r.recording.end - r.recording.start));
        } else {
            String places = places(r.trip);
            title.setText(places.isEmpty() ? TripManagerRows.when(r.start, System.currentTimeMillis()) : places);
            sub.setText((places.isEmpty() ? span(r.trip) : TripManagerRows.when(r.start, System.currentTimeMillis()))
                    + " · " + km(r.trip));
        }
        describe(v, r);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        if (list.getChildCount() > 0) lp.topMargin = ui.dp(10);
        list.addView(v, lp);
        styleRow(v, false);
        return v;
    }

    private void liveTexts(LinearLayout v, JSONObject live) {
        TextView title = (TextView) v.getChildAt(0);
        TextView sub = (TextView) ((LinearLayout) v.getChildAt(1)).getChildAt(0);
        ui.text(title, "Agora · " + span(live));
        ui.text(sub, km(live));
    }

    private void describe(LinearLayout v, TripManagerRows.Row r) {
        StringBuilder d = new StringBuilder(((TextView) v.getChildAt(0)).getText());
        d.append(", ").append(((TextView) ((LinearLayout) v.getChildAt(1)).getChildAt(0)).getText());
        for (TripManagerRows.Mark m : r.marks) d.append(", ").append(markLabel(m));
        v.setContentDescription(d);
    }

    private void styleRow(LinearLayout v, boolean on) {
        int accent = ui.accent();
        v.setSelected(on);
        v.setBackground(on ? ui.box((accent & 0xffffff) | 0x14000000, accent, 14)
                : ui.box(night ? 0x0bffffff : 0x0a000000, 0, 14));
        ((TextView) v.getChildAt(0)).setTextColor(on ? readable() : ui.ink());
    }

    private ImageView mark(TripManagerRows.Mark m) {
        ImageView i = new ImageView(ui.context);
        int id;
        int color;
        switch (m) {
            case REC: id = R.drawable.ic_tm_rec; color = REC; break;
            case PARK: id = R.drawable.ic_tm_park; color = PARK; break;
            case VIDEO: id = R.drawable.ic_tm_cam; color = VIDEO; break;
            case EXPIRED: id = R.drawable.ic_tm_cam_off; color = (ui.muted() & 0xffffff) | 0x99000000; break;
            case USE: id = R.drawable.ic_tm_chart; color = FIGURES; break;
            case LOCAL: id = R.drawable.ic_tm_local; color = ui.muted(); break;
            case USB: id = R.drawable.ic_tm_usb; color = ui.muted(); break;
            default: id = R.drawable.ic_sub_star; color = STAR; break;
        }
        i.setImageResource(id);
        i.setColorFilter(color);
        i.setTag("trips:mark:" + m.name().toLowerCase(java.util.Locale.ROOT));
        i.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return i;
    }

    private LinearLayout.LayoutParams markParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ui.dp(20), ui.dp(20));
        lp.setMarginStart(ui.dp(9));
        return lp;
    }

    private static String markLabel(TripManagerRows.Mark m) {
        switch (m) {
            case REC: return "Gravando";
            case PARK: return "Estacionado";
            case VIDEO: return "Com vídeo";
            case EXPIRED: return "Vídeo expirado";
            case USE: return "Com consumo";
            case LOCAL: return "Na memória do carro";
            case USB: return "No USB";
            default: return "Salva";
        }
    }

    // ── The selected row ──

    private void select(TripManagerRows.Row next, boolean reload) {
        if (row != null) {
            LinearLayout old = views.get(row.key());
            if (old != null) styleRow(old, false);
        }
        String before = row == null ? "" : row.key();
        row = next;
        if (row == null) {
            stopLapse();
            showName(null, null);
            vis.setVisibility(View.INVISIBLE);
            for (LinearLayout t : tiles) t.setVisibility(View.INVISIBLE);
            acts.removeAllViews();
            return;
        }
        vis.setVisibility(View.VISIBLE);
        LinearLayout v = views.get(row.key());
        if (v != null) styleRow(v, true);
        if (!before.equals(row.key())) ask = "";
        showName(row, row.live ? w.currentLive() : row.trip);
        fillFigures(row, row.live ? w.currentLive() : row.trip);
        drawBox();
        drawActions();
        boolean trip = row.recording == null;
        mapBox.setVisibility(trip ? View.VISIBLE : View.GONE);
        if (!trip) {
            mapBox.removeAllViews();
            w.detailId = 0;
            return;
        }
        long id = row.live ? (w.currentLive() == null ? 0 : w.currentLive().optLong("startMs")) : row.start;
        if (reload || id != w.detailId || row.live != w.liveDetail) w.showTrip(id, row.live);
    }

    /** {@link NativePanelEnergy.Workspace#drawDetail}, in the manager: the map of the loaded trip. */
    void drawMap() {
        mapBox.removeAllViews();
        w.routeMap = null;
        if (w.detail == null) {
            mapBox.addView(placeholder(R.drawable.ic_tm_map, "Carregando…", ui.muted()));
            return;
        }
        JSONArray points = w.detail.optJSONArray("points");
        if (points == null || points.length() < 2) {
            mapBox.addView(placeholder(R.drawable.ic_tm_map, "Sem rota", ui.muted()));
            return;
        }
        NativeRouteMap map = new NativeRouteMap(ui.context, w.detail, w.map, w.showHalts);
        map.setLive(w.liveDetail);
        // As in 1.0.3 the map only shows the route; CONSUMO has the one to explore.
        map.setOnTouchListener((v, e) -> true);
        w.routeMap = map;
        w.chooseMapMetric();
        mapBox.addView(map, new FrameLayout.LayoutParams(-1, -1));
    }

    private void showName(TripManagerRows.Row r, JSONObject t) {
        if (name == null) return;
        String demo = ui.demo() ? " · DEMO" : "";
        if (r == null) {
            ui.text(name, "");
            ui.text(meta, "");
        } else if (r.live) {
            ui.text(name, "Viagem atual");
            ui.text(meta, t == null ? "" : km(t) + " · " + span(t) + demo);
        } else if (r.recording != null) {
            ui.text(name, TripManagerRows.when(r.recording.start, System.currentTimeMillis()));
            ui.text(meta, TripManagerRows.kind(r.recording) + TripManagerRows.length(r.recording.end - r.recording.start)
                    + " · " + TripManagerRows.size(r.recording.bytes));
        } else {
            String places = places(t);
            String when = TripManagerRows.when(r.start, System.currentTimeMillis());
            ui.text(name, places.isEmpty() ? when : places);
            ui.text(meta, (places.isEmpty() ? "" : when + " · ") + km(t) + " · " + span(t) + demo);
        }
    }

    private void fillFigures(TripManagerRows.Row r, JSONObject t) {
        String[][] out;
        if (r.recording != null) {
            out = new String[][]{{"Duração", TripManagerRows.length(r.recording.end - r.recording.start)},
                    {"Tamanho", TripManagerRows.size(r.recording.bytes)}};
        } else if (t == null) {
            out = new String[0][];
        } else {
            NativePanelEnergy.Snapshot model = new NativePanelEnergy.Snapshot(ui);
            double fuel = model.tripFuel(t), ev = t.optDouble("kwhPer100Km");
            long drive = t.optLong("driveMs");
            // The total only, as 1.0.3 shows it; the price per km is CONSUMO's.
            String cost = ui.prices.cost(t);
            int per = cost.indexOf(" · ");
            if (per > 0) cost = cost.substring(0, per);
            double average = drive > 0 ? t.optDouble("km") * 3_600_000 / drive : Double.NaN;
            out = new String[][]{
                    {"Tempo", drive > 0 ? NativePanelData.duration(drive) : "—"},
                    {"Combustível", NativePanelData.finite(fuel) ? model.fuel(fuel) + " " + model.fuelUnit().replace("L/100 km", "L/100") : "—"},
                    {"Elétrico", NativePanelData.finite(ev) ? model.electric(ev) + " " + model.evUnit().replace("kWh/100 km", "kWh/100") : "—"},
                    cost.isEmpty() ? new String[]{"Média", NativePanelData.limit(average, 0, " km/h")} : new String[]{"Custo", cost}};
        }
        for (int i = 0; i < tiles.length; i++) {
            boolean shown = i < out.length;
            tiles[i].setVisibility(shown ? View.VISIBLE : r.recording != null ? View.GONE : View.INVISIBLE);
            if (!shown) continue;
            ui.text(figures[i][0], out[i][0]);
            ui.text(figures[i][1], out[i][1].isEmpty() ? "—" : out[i][1]);
            tiles[i].setContentDescription(out[i][0] + ", " + out[i][1]);
        }
    }

    /** The video box: the video's length to open it, or an icon and why there is none. The timelapse is 1.4. */
    private void drawBox() {
        TripManagerRows.Box b = TripManagerRows.box(row, video, now, usbIn);
        String ids = b.open ? ids(row.recordings) : "";
        // The same video keeps its timelapse running through a refresh of the list.
        if (lapse != null && lapse.ids.equals(ids)) return;
        stopLapse();
        box.removeAllViews();
        box.setOnClickListener(b.open ? v -> open() : null);
        box.setClickable(b.open);
        box.setContentDescription(b.open ? "Abrir o vídeo" : "Sem vídeo para abrir");
        if (!b.open) {
            int color = b.picture == TripManagerRows.Picture.REC ? REC : b.picture == TripManagerRows.Picture.PARK ? PARK
                    : (ui.muted() & 0xffffff) | 0x8c000000;
            int icon = b.picture == TripManagerRows.Picture.REC ? R.drawable.ic_tm_rec
                    : b.picture == TripManagerRows.Picture.PARK ? R.drawable.ic_tm_park
                    : b.picture == TripManagerRows.Picture.USB ? R.drawable.ic_tm_usb
                    : b.picture == TripManagerRows.Picture.CAMERA ? R.drawable.ic_tm_cam : R.drawable.ic_tm_cam_off;
            box.addView(placeholder(icon, b.text, color));
            return;
        }
        View icon = placeholder(R.drawable.ic_tm_cam, "", (VIDEO & 0xffffff) | 0xe6000000);
        box.addView(icon);
        lapse = new Lapse(ids, row.recording != null, icon);
        long ms = 0;
        for (TripManagerRows.Recording c : row.recordings) ms += Math.max(0, c.end - c.start);
        if (ms < 60_000) return;
        TextView length = new TextView(ui.context);
        length.setText(TripManagerRows.length(ms));
        length.setTextSize(18);
        length.setTypeface(SEMI);
        length.setTextColor(0xffffffff);
        length.setGravity(Gravity.CENTER_VERTICAL);
        length.setIncludeFontPadding(false);
        length.setPadding(ui.dp(10), ui.dp(6), ui.dp(10), ui.dp(6));
        length.setBackground(ui.box(0xc70a1018, 0, 10));
        Drawable cam = ui.context.getDrawable(R.drawable.ic_tm_cam);
        if (cam != null) {
            cam.setTint(0xffc9a6ff);
            cam.setBounds(0, 0, ui.dp(18), ui.dp(18));
            length.setCompoundDrawables(cam, null, null, null);
            length.setCompoundDrawablePadding(ui.dp(6));
        }
        length.setTag("trips:video-length");
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.START | Gravity.BOTTOM);
        lp.setMargins(ui.dp(10), 0, 0, ui.dp(10));
        box.addView(length, lp);
    }

    private static String ids(List<TripManagerRows.Recording> recordings) {
        StringBuilder b = new StringBuilder();
        for (TripManagerRows.Recording c : recordings) b.append(b.length() > 0 ? "," : "").append(c.id);
        return b.toString();
    }

    private void stopLapse() {
        if (lapse != null) lapse.stop();
        lapse = null;
    }

    /**
     * 1.4, the video box's timelapse: the trip's stills (RecordingFrames, one each 5 s of video) on
     * the trip's clock, the next fading in over the last. It holds the frames RecordingFrames reads,
     * not copies, and decodes one still per change, off the main thread.
     */
    private final class Lapse {
        static final long POLL_MS = 350, TICK_MS = 100, SHOW_MS = 350, FADE_MS = 300;
        final String ids;
        private final List<String> urls = new ArrayList<>();
        private final List<Integer> at = new ArrayList<>();
        private final CoverImage under, over;
        private final View icon;
        private int n, shown = -1;
        private double head;
        private long since = SHOW_MS;
        private boolean stopped, ticking, decoding;
        /** The stills each picture holds: a drawable is never shared, it would carry the other's fade. */
        private android.graphics.Bitmap underStill, overStill;
        private android.animation.ValueAnimator fade;
        private final Runnable poll = this::poll, tick = this::tick;

        Lapse(String ids, boolean solo, View icon) {
            this.ids = ids;
            this.icon = icon;
            under = new CoverImage(ui.context, solo);
            over = new CoverImage(ui.context, solo);
            over.setImageAlpha(0);
            under.setTag("trips:lapse");
            box.addView(under, 0, new FrameLayout.LayoutParams(-1, -1));
            box.addView(over, 1, new FrameLayout.LayoutParams(-1, -1));
            poll();
        }

        private void poll() {
            if (stopped) return;
            int have = urls.size();
            android.content.Context app = ui.context.getApplicationContext();
            ui.worker(() -> RecordingFrames.frames(app, ids, have), page -> {
                if (stopped || page == null) return;
                for (int k = 0; k < page.urls.size(); k++) {
                    // A few over the whole trip come first, then the ones between: each to its place.
                    int place = page.at.get(k), i = 0;
                    while (i < at.size() && at.get(i) <= place) i++;
                    at.add(i, place);
                    urls.add(i, page.urls.get(k));
                }
                if (page.n > 0) n = page.n;
                if (!page.done) box.postDelayed(poll, POLL_MS);
                if (shown < 0 && !urls.isEmpty()) show(0);
                if (urls.size() > 1 && !ticking) {
                    ticking = true;
                    box.postDelayed(tick, TICK_MS);
                }
            });
        }

        /** 1.0.3's playhead: half a second a still, but no trip longer than a minute; a long one skips stills. */
        private void tick() {
            if (stopped) return;
            if (!box.isAttachedToWindow()) {
                stop();
                return;
            }
            int count = Math.max(n, at.get(at.size() - 1) + 1);
            head += TICK_MS * Math.max(1 / 500d, count / 60_000d);
            if (head >= count) head = 0;
            since += TICK_MS;
            int i = 0;
            while (i + 1 < at.size() && at.get(i + 1) <= head) i++;
            if (at.get(i) != shown && since >= SHOW_MS && !decoding) {
                since = 0;
                show(i);
            }
            box.postDelayed(tick, TICK_MS);
        }

        private void show(int i) {
            String url = urls.get(i);
            int place = at.get(i);
            shown = place;
            decoding = true;
            ui.worker(() -> {
                byte[] jpeg = android.util.Base64.decode(url.substring(url.indexOf(',') + 1), android.util.Base64.DEFAULT);
                return android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
            }, bitmap -> {
                decoding = false;
                if (stopped || bitmap == null) return;
                icon.setVisibility(View.GONE);
                if (underStill == null) {
                    underStill = bitmap;
                    under.setImageBitmap(bitmap);
                    return;
                }
                // The still that faded in becomes the picture under the next one.
                boolean faded = fade == null || !fade.isRunning();
                if (fade != null) fade.cancel();
                if (overStill != null && faded) {
                    underStill = overStill;
                    under.setImageBitmap(underStill);
                }
                overStill = bitmap;
                over.setImageAlpha(0);
                over.setImageBitmap(bitmap);
                fade = android.animation.ValueAnimator.ofInt(0, 255).setDuration(FADE_MS);
                fade.addUpdateListener(a -> over.setImageAlpha((Integer) a.getAnimatedValue()));
                fade.start();
            });
        }

        void stop() {
            stopped = true;
            box.removeCallbacks(poll);
            box.removeCallbacks(tick);
            if (fade != null) fade.cancel();
        }
    }

    /** 1.0.3's still: covering the box, its right edge kept (the car's side), or whole when alone. */
    private static final class CoverImage extends ImageView {
        private final boolean contain;

        CoverImage(android.content.Context context, boolean contain) {
            super(context);
            this.contain = contain;
            setScaleType(contain ? ScaleType.FIT_CENTER : ScaleType.MATRIX);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected boolean setFrame(int l, int t, int r, int b) {
            boolean changed = super.setFrame(l, t, r, b);
            fit();
            return changed;
        }

        @Override public void setImageDrawable(Drawable drawable) {
            super.setImageDrawable(drawable);
            fit();
        }

        private void fit() {
            Drawable d = getDrawable();
            if (contain || d == null || getWidth() == 0 || d.getIntrinsicWidth() <= 0) return;
            float w = getWidth(), h = getHeight(), dw = d.getIntrinsicWidth(), dh = d.getIntrinsicHeight();
            float scale = Math.max(w / dw, h / dh);
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setScale(scale, scale);
            m.postTranslate(w - dw * scale, (h - dh * scale) / 2);
            setImageMatrix(m);
        }
    }

    private View placeholder(int iconId, String text, int color) {
        LinearLayout l = new LinearLayout(ui.context);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        ImageView i = new ImageView(ui.context);
        i.setImageResource(iconId);
        i.setColorFilter(color);
        i.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        l.addView(i, new LinearLayout.LayoutParams(ui.dp(52), ui.dp(52)));
        if (!text.isEmpty()) {
            TextView t = new TextView(ui.context);
            t.setText(text);
            t.setTextSize(22);
            t.setTypeface(SEMI);
            t.setTextColor(second);
            t.setIncludeFontPadding(false);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.topMargin = ui.dp(8);
            l.addView(t, lp);
        }
        l.setLayoutParams(new FrameLayout.LayoutParams(-1, -1));
        return l;
    }

    /**
     * ABRIR, CONSUMO, ★ and delete, then where the video is stored at the right, as in 1.0.3. ENVIAR,
     * after the storage, comes with the cloud.
     */
    private void drawActions() {
        acts.removeAllViews();
        if (row == null) return;
        boolean recording = false;
        for (TripManagerRows.Recording c : row.recordings) recording |= c.live;
        boolean hasVideo = !row.recordings.isEmpty() && !recording && !row.live;
        if (hasVideo) {
            TextView open = action("ABRIR", R.drawable.ic_tm_play, true, "trips:open", 0xff170b2b, 0xffb48cff, this::open);
            open.setMinWidth(ui.dp(170));
        }
        if (row.recording == null && !row.live) action("CONSUMO", R.drawable.ic_tm_chart, true, "trips:consumption", 0, ACTION, this::toConsumption);
        if (hasVideo) {
            boolean kept = true;
            for (TripManagerRows.Recording c : row.recordings) kept &= c.kept;
            boolean keep = kept;
            TextView star = action("", R.drawable.ic_sub_star, false, "trips:keep", keep ? STAR : 0, ACTION, () -> keep(!keep));
            star.setContentDescription(keep ? "Não apagar sozinha, ligado" : "Não apagar sozinha");
            boolean asking = !ask.isEmpty() && ask.equals(row.key());
            TextView del = action(asking ? "APAGAR?" : "", R.drawable.ic_tm_delete, false, "trips:delete",
                    asking ? 0xffffffff : 0, asking ? 0xffe5484d : ACTION, this::delete);
            del.setContentDescription(asking ? "Toque de novo para apagar o vídeo" : "Apagar o vídeo");
            View space = new View(ui.context);
            acts.addView(space, new LinearLayout.LayoutParams(0, 1, 1));
            boolean local = false, usb = false;
            for (TripManagerRows.Recording c : row.recordings) {
                if (c.usb) usb = true; else local = true;
            }
            if (local) stored("LOCAL", "Na memória do carro", R.drawable.ic_tm_local, "trips:stored:local");
            if (usb) stored("USB", "No USB", R.drawable.ic_tm_usb, "trips:stored:usb");
        }
        acts.setVisibility(acts.getChildCount() == 0 ? View.GONE : View.VISIBLE);
    }

    private void stored(String label, String description, int iconId, String tag) {
        TextView t = new TextView(ui.context);
        t.setText(label);
        t.setTag(tag);
        t.setContentDescription(description);
        t.setTextSize(22);
        t.setTypeface(SEMI);
        t.setTextColor(second);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setIncludeFontPadding(false);
        t.setPadding(ui.dp(8), 0, ui.dp(8), 0);
        t.setCompoundDrawablePadding(ui.dp(8));
        t.setCompoundDrawables(drawable(iconId, second, 24), null, null, null);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, ui.dp(52));
        lp.setMarginStart(ui.dp(10));
        acts.addView(t, lp);
    }

    private TextView action(String label, int iconId, boolean go, String tag, int tint, int fill, Runnable click) {
        TextView b = new TextView(ui.context);
        b.setText(label);
        b.setTag(tag);
        b.setTextSize(22);
        b.setTypeface(SEMI);
        b.setGravity(Gravity.CENTER);
        b.setIncludeFontPadding(false);
        int color = tint != 0 ? tint : ui.ink();
        b.setTextColor(color);
        int side = ui.dp(label.isEmpty() ? 14 : 18);
        b.setPadding(side, 0, side, 0);
        b.setMinWidth(ui.dp(52));
        b.setBackground(ui.box(fill, 0, 14));
        b.setCompoundDrawablePadding(ui.dp(8));
        Drawable icon = drawable(iconId, color, 24);
        Drawable arrow = go ? drawable(R.drawable.ic_tm_open, (color & 0xffffff) | 0xbf000000, 18) : null;
        b.setCompoundDrawables(icon, null, arrow, null);
        b.setOnClickListener(v -> click.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, ui.dp(52));
        if (acts.getChildCount() > 0) lp.setMarginStart(ui.dp(10));
        acts.addView(b, lp);
        return b;
    }

    private Drawable drawable(int id, int color, int size) {
        Drawable d = ui.context.getDrawable(id);
        if (d == null) return null;
        d = d.mutate();
        d.setTint(color);
        d.setBounds(0, 0, ui.dp(size), ui.dp(size));
        return d;
    }

    private void open() {
        if (row == null || row.recordings.isEmpty()) return;
        if (row.recording != null) {
            ui.host.playRecording(row.recording.id);
            return;
        }
        TripManagerRows.Recording first = row.recordings.get(0);
        if (DemoVideo.isId(first.id)) {
            // As a trip, so the player has its panel, chart and map: the demo trip's samples go along.
            JSONObject detail = ui.energyData.examples().detail(row.trip);
            JSONArray points = detail == null ? null : detail.optJSONArray("points");
            String json = "{}";
            try {
                json = new JSONObject().put("points", points == null ? new JSONArray() : points).toString();
            } catch (org.json.JSONException ignored) {}
            ui.host.playDemoTrip(first.id, json);
            return;
        }
        ui.host.playTrip(row.start);
    }

    private void toConsumption() {
        if (row == null || row.trip == null) return;
        selection.savedTrip = row.start;
        selection.tab = 1;
        selection.managerBack = true;
        w.toTrips();
    }

    private void keep(boolean on) {
        List<TripManagerRows.Recording> mine = new ArrayList<>(row.recordings);
        if (mine.isEmpty()) return;
        if (DemoVideo.isId(mine.get(0).id)) {
            for (TripManagerRows.Recording c : mine) {
                if (on) selection.demoVideo.kept.add(c.trip); else selection.demoVideo.kept.remove(c.trip);
            }
            load();
            refreshList(true);
            return;
        }
        CameraRecorder recorder = ui.host.recorder();
        if (recorder == null) return;
        ui.worker(() -> {
            for (TripManagerRows.Recording c : mine) recorder.keep(c.id, on);
            return Boolean.TRUE;
        }, done -> load());
    }

    /** Hours of footage can go at once, so the first tap only asks. Only the video goes; the trip stays. */
    private void delete() {
        if (row == null) return;
        String key = row.key();
        if (!ask.equals(key) || android.os.SystemClock.elapsedRealtime() > askUntil) {
            ask = key;
            askUntil = android.os.SystemClock.elapsedRealtime() + ASK_MS;
            drawActions();
            return;
        }
        ask = "";
        List<TripManagerRows.Recording> mine = new ArrayList<>(row.recordings);
        if (mine.isEmpty()) return;
        if (DemoVideo.isId(mine.get(0).id)) {
            for (TripManagerRows.Recording c : mine) selection.demoVideo.gone.put(c.trip, System.currentTimeMillis());
            load();
            refreshList(true);
            return;
        }
        CameraRecorder recorder = ui.host.recorder();
        if (recorder == null) return;
        ui.worker(() -> {
            for (TripManagerRows.Recording c : mine) recorder.delete(c.id);
            return Boolean.TRUE;
        }, done -> load());
    }

    // ── Texts ──

    private static String places(JSONObject t) {
        if (t == null) return "";
        String start = NativePanelGlance.string(t, "startPlace"), end = NativePanelGlance.string(t, "endPlace");
        if (start.isEmpty() && end.isEmpty()) return "";
        if (start.equals(end)) return start;
        return (start.isEmpty() ? "—" : start) + " → " + (end.isEmpty() ? "—" : end);
    }

    private static String span(JSONObject t) {
        long ms = t == null ? 0 : t.optLong("driveMs") + t.optLong("idleMs");
        return ms > 0 ? NativePanelData.duration(ms) : "—";
    }

    private static String km(JSONObject t) {
        String v = t == null ? "" : NativePanelData.limit(t.optDouble("km"), 1, " km");
        return v.isEmpty() ? "—" : v;
    }
}
