package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.DecelerateInterpolator;

import org.json.JSONObject;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/** An interactive OSM tile map with the recorded route drawn above tiles or its saved snapshot. */
final class NativeRouteMap extends View implements NativeDesktopView.ScrollContainer {
    private static final int TILE = TripMapMath.TILE;
    private static final long MISSING_TTL_MS = 60_000L;
    private static final int ZOOM_IN = 0x01020401;
    private static final int ZOOM_OUT = 0x01020402;
    private static final int FIT_ROUTE = 0x01020403;
    private static final int EXPAND = 0x01020404;
    private static final int MAP_CREDITS = 0x01020405;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final Typeface LABEL = NativeFonts.of("sans-serif-medium", Typeface.NORMAL);
    private static final ThreadPoolExecutor TILE_WORK = new ThreadPoolExecutor(2, 2, 20L, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(32), task -> {
                Thread thread = new Thread(task, "trip-map-tile");
                thread.setPriority(Thread.NORM_PRIORITY - 1);
                return thread;
            });
    private static final LruCache<Long, Bitmap> TILE_CACHE = new LruCache<Long, Bitmap>(12 * 1024 * 1024) {
        @Override protected int sizeOf(Long key, Bitmap tile) { return tile.getAllocationByteCount(); }
    };

    static {
        TILE_WORK.allowCoreThreadTimeOut(true);
    }

    private static final class Tile {
        final Long key;
        final int x;
        final int y;
        final int wrappedX;

        Tile(int zoom, int x, int y) {
            this.x = x;
            this.y = y;
            wrappedX = TripMapMath.wrapTileX(x, zoom);
            key = (long) zoom << 40 | (long) wrappedX << 20 | y;
        }
    }

    private final TripMapRenderer tiles;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF rect = new RectF();
    private final RectF creditBounds = new RectF();
    private final Path casing = new Path();
    private final Path[] colored = new Path[NativeRouteMapData.COLORS.length];
    private final RectF[] buttonBounds = new RectF[]{new RectF(), new RectF(), new RectF(), new RectF()};
    private final Set<Long> requested = new HashSet<>();
    private final Map<Long, Long> unavailable = new HashMap<>();
    private final List<Tile> visibleTiles = new ArrayList<>();
    private final Runnable fetchVisible = this::refreshTiles;
    private final float dp;
    private final int slop;
    private volatile Set<Long> wanted = Collections.emptySet();
    private NativeRouteMapData data;
    private NativeRouteMapData.Camera camera;
    private Bitmap snapshot;
    private String metric = "speed";
    private String[] legend;
    private String[] legendVisible;
    private NativeRouteMapData.LegendLayout legendLayout;
    private float legendTextSize;
    private long tripId;
    private boolean fuelPer100;
    private boolean evByKm;
    private boolean live;
    private boolean simulated;
    private boolean showHalts;
    private boolean expanded;
    private boolean follow = true;
    private boolean pendingTileRefresh;
    private Runnable expandAction;
    private NativeRouteMapData.Mark selectedStop;
    private int pathsAtZoom = -1;
    private double baseX;
    private double baseY;
    private ValueAnimator pan;
    private boolean moving;
    private boolean pinching;
    private float x0;
    private float y0;
    private float pinchX;
    private float pinchY;
    private float pinchDistance;
    private float pinchScale = 1f;
    private float startPinchX;
    private float startPinchY;
    private int pinchFirst = MotionEvent.INVALID_POINTER_ID;
    private int pinchSecond = MotionEvent.INVALID_POINTER_ID;
    private long downAt;
    private int pressedButton = -1;
    // The player (1.3): the car at the video's moment, the road ahead dimmed, the camera on the car.
    private double cursorX = Double.NaN;
    private double cursorY;
    private double cursorHeading = Double.NaN;
    private int aheadFrom = -1;
    private int aheadAtZoom = -1;
    private final Path ahead = new Path();
    private boolean tracking;
    private int trackZoom = -1;
    private RouteTap routeTap;

    /** A tap on the route: where along it, 0 at the start and 1 at the end. */
    interface RouteTap {
        void at(double fraction);
    }

    NativeRouteMap(Context context, JSONObject trip, Bitmap bitmap, boolean showHalts) {
        super(context);
        tiles = new TripMapRenderer(context.getApplicationContext());
        dp = getResources().getDisplayMetrics().density;
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        for (int i = 0; i < colored.length; i++) colored[i] = new Path();
        setFocusable(true);
        setClickable(true);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
        setContentDescription("Mapa do trajeto");
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        setTrip(trip, bitmap, showHalts);
    }

    void setTrip(JSONObject trip, Bitmap bitmap, boolean showHalts) {
        if (trip == null) trip = new JSONObject();
        boolean demo = trip.optBoolean(NativePanelDemoTrips.SIMULATED_ROUTE);
        if (demo != simulated) {
            simulated = demo;
            if (demo) {
                removeCallbacks(fetchVisible);
                pendingTileRefresh = false;
                wanted = Collections.emptySet();
                visibleTiles.clear();
                creditBounds.setEmpty();
            }
            setContentDescription(demo ? "Mapa do trajeto simulado" : "Mapa do trajeto");
        }
        long id = trip.optLong("startMs", tripId);
        if (tripId != 0 && id != tripId) {
            selectedStop = null;
            follow = true;
            camera = null;
        }
        tripId = id;
        snapshot = simulated ? null : bitmap;
        this.showHalts = showHalts;
        data = new NativeRouteMapData(trip);
        if (selectedStop != null) selectedStop = data.restoreSelection(selectedStop, expanded, showHalts);
        setLegend();
        pathsAtZoom = -1;
        if (camera == null || follow && !moving && !pinching) {
            setCamera(fitted(), live && camera != null);
        } else {
            refreshTiles();
            invalidate();
        }
    }

    boolean isSimulated() { return simulated; }

    void setHaltsVisible(boolean value) {
        if (showHalts == value) return;
        showHalts = value;
        if (selectedStop != null && !selectedStop.visible(expanded, showHalts)) selectedStop = null;
        invalidate();
    }

    void setLive(boolean live) {
        if (this.live == live) return;
        this.live = live;
        if (follow) setCamera(fitted(), false);
        else invalidate();
    }

    void setMetric(String key, boolean fuelPer100, boolean electricKmPerKwh) {
        String value = "fuel".equals(key) || "ev".equals(key) || "alt".equals(key) ? key : "speed";
        if (value.equals(metric) && this.fuelPer100 == fuelPer100 && evByKm == electricKmPerKwh) return;
        metric = value;
        this.fuelPer100 = fuelPer100;
        this.evByKm = electricKmPerKwh;
        setLegend();
        pathsAtZoom = -1;
        invalidate();
    }

    void setExpanded(boolean expanded) {
        if (this.expanded == expanded) return;
        this.expanded = expanded;
        if (!expanded && selectedStop != null && selectedStop.halt) selectedStop = null;
        invalidate();
    }

    NativeRouteMapData.Camera camera() { return camera; }

    /**
     * The player's map: the camera stays on the car (until the map is dragged, ◎ brings it back),
     * at the zoom that fits the route at first, and a tap on the route says where along it.
     */
    void setTracking(RouteTap tap) {
        tracking = true;
        routeTap = tap;
        setExpanded(true);
    }

    /**
     * The car at this moment; {@code along}, 0..1, how far into the route it is (the road
     * after it is dimmed). NaN lat or lon: no car.
     */
    void setCursor(double lat, double lon, double heading, double along) {
        if (data == null || data.route.isEmpty() || !Double.isFinite(lat) || !Double.isFinite(lon)) {
            if (Double.isNaN(cursorX)) return;
            cursorX = Double.NaN;
            aheadFrom = -1;
            invalidate();
            return;
        }
        double x = TripMapMath.wrapNear(TripMapMath.worldX(lon, 0), data.route.get(0).x);
        double y = TripMapMath.worldY(lat, 0);
        int from = Double.isFinite(along)
                ? (int) Math.round(Math.max(0, Math.min(1, along)) * (data.route.size() - 1)) : -1;
        if (x == cursorX && y == cursorY && from == aheadFrom
                && (heading == cursorHeading || Double.isNaN(heading) && Double.isNaN(cursorHeading))) return;
        cursorX = x;
        cursorY = y;
        cursorHeading = heading;
        if (from != aheadFrom) aheadAtZoom = -1;
        aheadFrom = from;
        if (tracking && follow && !moving && !pinching && getWidth() > 0) setCamera(fitted(), false);
        else invalidate();
    }

    void setExpandAction(Runnable action) {
        expandAction = action;
        invalidate();
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        refreshTiles();
    }

    @Override protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        cancelPan();
        resetTouch();
        removeCallbacks(fetchVisible);
        pendingTileRefresh = false;
        wanted = Collections.emptySet();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (data == null) return;
        if (visibility == VISIBLE) refreshTiles();
        else wanted = Collections.emptySet();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        legendLayout = null;
        if (follow || camera == null) setCamera(fitted(), false);
        else refreshTiles();
    }

    private boolean hasMap() {
        return !data.route.isEmpty() || snapshot != null && data.snapshot != null;
    }

    private NativeRouteMapData.Camera fitted() {
        if (data.route.isEmpty() && snapshot != null && data.snapshot != null) {
            TripMapMath.Frame frame = data.snapshot;
            return new NativeRouteMapData.Camera(frame.zoom, frame.x + snapshot.getWidth() * .5,
                    frame.y + snapshot.getHeight() * .5);
        }
        float limit = Math.min(32 * dp, Math.min(getWidth(), getHeight()) * .22f);
        NativeRouteMapData.Camera fit = data.fit(getWidth(), getHeight(), limit, live);
        if (!tracking || Double.isNaN(cursorX)) return fit;
        if (trackZoom < 0) trackZoom = fit.zoom;
        return new NativeRouteMapData.Camera(trackZoom, Math.scalb(cursorX, trackZoom), Math.scalb(cursorY, trackZoom));
    }

    private void reset() {
        follow = true;
        selectedStop = null;
        setCamera(fitted(), true);
    }

    private void setCamera(NativeRouteMapData.Camera next, boolean animate) {
        cancelPan();
        NativeRouteMapData.Camera start = camera;
        camera = next;
        refreshTiles();
        invalidate();
        double displacement = start == null ? 0 : Math.hypot(start.x - next.x, start.y - next.y);
        if (animate && start != null && start.zoom == next.zoom
                && displacement >= .75 && displacement < getWidth() * .6f) {
            ValueAnimator animator = ValueAnimator.ofFloat(0, 1);
            animator.setDuration(210);
            animator.setInterpolator(new DecelerateInterpolator());
            animator.addUpdateListener(value -> {
                float progress = (float) value.getAnimatedValue();
                camera = new NativeRouteMapData.Camera(next.zoom,
                        start.x + (next.x - start.x) * progress, start.y + (next.y - start.y) * progress);
                postInvalidateOnAnimation();
            });
            pan = animator;
            animator.start();
        }
    }

    private void cancelPan() {
        if (pan != null) pan.cancel();
        pan = null;
    }

    private double left() { return camera.x - getWidth() * .5; }
    private double top() { return camera.y - getHeight() * .5; }

    private void scheduleTiles() {
        if (simulated || pendingTileRefresh) return;
        pendingTileRefresh = true;
        postDelayed(fetchVisible, 75);
    }

    private void refreshTiles() {
        pendingTileRefresh = false;
        if (simulated || camera == null || !isAttachedToWindow() || getWindowVisibility() != VISIBLE
                || !hasMap() || getWidth() == 0 || getHeight() == 0) return;
        int z = camera.zoom;
        int count = 1 << z;
        double ox = left();
        double oy = top();
        int xl = floorTile(ox);
        int xr = floorTile(ox + getWidth() - 1);
        int yt = Math.max(0, floorTile(oy));
        int yb = Math.min(count - 1, floorTile(oy + getHeight() - 1));
        HashSet<Long> target = new HashSet<>();
        visibleTiles.clear();
        for (int y = yt; y <= yb; y++) for (int x = xl; x <= xr; x++) {
            Tile tile = new Tile(z, x, y);
            visibleTiles.add(tile);
            target.add(tile.key);
        }
        wanted = target;
        long now = SystemClock.uptimeMillis();
        java.util.Iterator<Long> retry = unavailable.values().iterator();
        while (retry.hasNext()) {
            if (retry.next() <= now) retry.remove();
        }
        for (Tile tile : visibleTiles) {
            if (TILE_CACHE.get(tile.key) != null || unavailable.containsKey(tile.key) || !requested.add(tile.key)) continue;
            WeakReference<NativeRouteMap> owner = new WeakReference<>(this);
            try {
                TILE_WORK.execute(() -> loadTile(owner, z, tile));
            } catch (RejectedExecutionException ignore) {
                requested.remove(tile.key);
            }
        }
        postInvalidateOnAnimation();
    }

    private static void loadTile(WeakReference<NativeRouteMap> owner, int zoom, Tile tile) {
        NativeRouteMap view = owner.get();
        if (view == null) return;
        if (!view.wanted.contains(tile.key)) {
            MAIN.post(() -> view.requested.remove(tile.key));
            return;
        }
        Bitmap loaded = TILE_CACHE.get(tile.key);
        if (loaded == null) {
            loaded = view.tiles.tile(zoom, tile.wrappedX, tile.y);
            if (loaded != null) TILE_CACHE.put(tile.key, loaded);
        }
        boolean missing = loaded == null;
        MAIN.post(() -> {
            view.requested.remove(tile.key);
            if (missing) view.unavailable.put(tile.key, SystemClock.uptimeMillis() + MISSING_TTL_MS);
            if (view.isAttachedToWindow() && view.wanted.contains(tile.key)) view.postInvalidateOnAnimation();
        });
    }

    private static int floorTile(double value) {
        return (int) Math.floor(value / TILE);
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(0xffe2e6e3);
        if (camera == null || !hasMap()) {
            paint.setColor(0xff4b5a66);
            paint.setTypeface(LABEL);
            paint.setTextSize(14 * dp);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText(live ? "À espera do GPS" : "Nenhuma posição de GPS foi gravada",
                    getWidth() * .5f, getHeight() * .5f, paint);
            paint.setTextAlign(Paint.Align.LEFT);
            return;
        }
        canvas.save();
        if (pinching) {
            canvas.translate(pinchX, pinchY);
            canvas.scale(pinchScale, pinchScale);
            canvas.translate(-startPinchX, -startPinchY);
        }
        if (simulated) drawDemoGrid(canvas);
        else drawTiles(canvas);
        double routeOffset = 0;
        if (!data.route.isEmpty()) {
            routeOffset = data.worldOffset(camera);
            drawRoute(canvas, routeOffset);
            drawAhead(canvas, routeOffset);
            drawMarks(canvas, routeOffset);
            drawCursor(canvas, routeOffset);
        }
        canvas.restore();
        drawControls(canvas);
        if (!data.route.isEmpty()) drawLegend(canvas);
        drawCredit(canvas);
        drawStopInfo(canvas, routeOffset);
    }

    private void drawDemoGrid(Canvas canvas) {
        float step = 72 * dp;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xffcbd4ce);
        paint.setStrokeWidth(dp);
        float x0 = (float) (-left() % step), y0 = (float) (-top() % step);
        for (float x = x0; x <= getWidth(); x += step) canvas.drawLine(x, 0, x, getHeight(), paint);
        for (float y = y0; y <= getHeight(); y += step) canvas.drawLine(0, y, getWidth(), y, paint);
    }

    private void drawTiles(Canvas canvas) {
        double ox = left();
        double oy = top();
        if (snapshot != null && data.snapshot != null) {
            TripMapMath.Frame frame = data.snapshot;
            double factor = Math.scalb(1d, camera.zoom - frame.zoom);
            double viewWorld = Math.scalb((double) TILE, camera.zoom);
            double savedX = frame.x * factor;
            double savedCenter = savedX + snapshot.getWidth() * factor * .5;
            savedX += Math.rint((camera.x - savedCenter) / viewWorld) * viewWorld;
            float l = (float) (savedX - ox);
            float t = (float) (frame.y * factor - oy);
            rect.set(l, t, l + (float) (snapshot.getWidth() * factor), t + (float) (snapshot.getHeight() * factor));
            paint.setColor(Color.WHITE);
            canvas.drawBitmap(snapshot, null, rect, paint);
        }
        for (Tile tile : visibleTiles) {
            Bitmap image = TILE_CACHE.get(tile.key);
            if (image == null) continue;
            float x = (float) ((double) tile.x * TILE - ox);
            float y = (float) ((double) tile.y * TILE - oy);
            rect.set(x, y, x + TILE, y + TILE);
            paint.setColor(Color.WHITE);
            canvas.drawBitmap(image, null, rect, paint);
        }
    }

    private void rebuildRoute() {
        casing.rewind();
        for (Path path : colored) path.rewind();
        int zoom = camera.zoom;
        NativeRouteMapData.Fix start = data.route.get(0);
        baseX = start.x;
        baseY = start.y;
        int previousBand = -1;
        float px = 0;
        float py = 0;
        casing.moveTo(0, 0);
        for (int i = 1; i < data.route.size(); i++) {
            NativeRouteMapData.Fix point = data.route.get(i);
            float x = (float) Math.scalb(point.x - baseX, zoom);
            float y = (float) Math.scalb(point.y - baseY, zoom);
            casing.lineTo(x, y);
            int band = data.band(point, metric);
            if (band >= 0) {
                Path color = colored[band];
                if (previousBand != band) color.moveTo(px, py);
                color.lineTo(x, y);
            }
            px = x;
            py = y;
            previousBand = band;
        }
        pathsAtZoom = zoom;
    }

    private void drawRoute(Canvas canvas, double routeOffset) {
        if (pathsAtZoom != camera.zoom) rebuildRoute();
        canvas.save();
        canvas.translate(screenX(baseX, routeOffset), screenY(baseY));
        paint.setStyle(Paint.Style.STROKE);
        float pathScale = pinching ? 1f / pinchScale : 1f;
        paint.setStrokeWidth(7 * dp * pathScale);
        paint.setColor(0xff40505c);
        canvas.drawPath(casing, paint);
        paint.setStrokeWidth(5 * dp * pathScale);
        paint.setColor(0xfff6fafb);
        canvas.drawPath(casing, paint);
        paint.setStrokeWidth(3.2f * dp * pathScale);
        for (int i = 0; i < colored.length; i++) {
            paint.setColor(NativeRouteMapData.COLORS[i]);
            canvas.drawPath(colored[i], paint);
        }
        paint.setStyle(Paint.Style.FILL);
        canvas.restore();
    }

    /** 1.0.3's player map: what is still ahead is dimmed over the colours. */
    private void drawAhead(Canvas canvas, double routeOffset) {
        if (aheadFrom < 0 || aheadFrom >= data.route.size() - 1) return;
        if (aheadAtZoom != camera.zoom) {
            ahead.rewind();
            int zoom = camera.zoom;
            for (int i = aheadFrom; i < data.route.size(); i++) {
                NativeRouteMapData.Fix point = data.route.get(i);
                float x = (float) Math.scalb(point.x - baseX, zoom);
                float y = (float) Math.scalb(point.y - baseY, zoom);
                if (i == aheadFrom) ahead.moveTo(x, y);
                else ahead.lineTo(x, y);
            }
            aheadAtZoom = zoom;
        }
        canvas.save();
        canvas.translate(screenX(baseX, routeOffset), screenY(baseY));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(7 * dp * (pinching ? 1f / pinchScale : 1f));
        paint.setColor(0x8c0f141a);
        canvas.drawPath(ahead, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.restore();
    }

    private void drawCursor(Canvas canvas, double routeOffset) {
        if (Double.isNaN(cursorX)) return;
        float x = screenX(cursorX, routeOffset), y = screenY(cursorY);
        canvas.save();
        if (Double.isFinite(cursorHeading)) canvas.rotate((float) cursorHeading, x, y);
        marker(canvas, x, y, 0xff33bfd1, 0xff092b34, "▲", 11);
        canvas.restore();
    }

    private float screenX(double x, double routeOffset) { return (float) (Math.scalb(x, camera.zoom) + routeOffset - left()); }
    private float screenY(double y) { return (float) (Math.scalb(y, camera.zoom) - top()); }

    private void drawMarks(Canvas canvas, double routeOffset) {
        NativeRouteMapData.Fix first = data.route.get(0);
        NativeRouteMapData.Fix last = data.route.get(data.route.size() - 1);
        marker(canvas, screenX(first.x, routeOffset), screenY(first.y), 0xfff6fafc, 0xff23465a, "⚑", 9);
        marker(canvas, screenX(last.x, routeOffset), screenY(last.y), live ? 0xff33bfd1 : 0xff162b3b,
                live ? 0xff092b34 : Color.WHITE, live ? "▲" : "⚑", live ? 11 : 9);
        for (NativeRouteMapData.Mark stop : data.marks) {
            if (stop.halt && stop.visible(expanded, showHalts)) {
                marker(canvas, screenX(stop.x, routeOffset), screenY(stop.y), stop.color, 0xff21323a, stop.glyph, 4);
            }
        }
        for (NativeRouteMapData.Mark stop : data.marks) {
            if (!stop.halt) marker(canvas, screenX(stop.x, routeOffset), screenY(stop.y), stop.color, 0xff21323a, stop.glyph, 10);
        }
    }

    private void marker(Canvas canvas, float x, float y, int ground, int ink, String glyph, float size) {
        float scale = pinching ? dp / pinchScale : dp;
        float shownX = pinching ? pinchX + (x - startPinchX) * pinchScale : x;
        float shownY = pinching ? pinchY + (y - startPinchY) * pinchScale : y;
        float margin = 18 * dp;
        if (shownX < -margin || shownY < -margin || shownX > getWidth() + margin || shownY > getHeight() + margin) return;
        paint.setColor(0xff263741);
        canvas.drawCircle(x, y, (size + 1.25f) * scale, paint);
        paint.setColor(ground);
        canvas.drawCircle(x, y, size * scale, paint);
        if (!glyph.isEmpty()) {
            paint.setTypeface(LABEL);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize((size + 2) * scale);
            paint.setColor(ink);
            canvas.drawText(glyph, x, y + size * .37f * scale, paint);
            paint.setTextAlign(Paint.Align.LEFT);
        }
    }

    private void drawControls(Canvas canvas) {
        // The player's map keeps 1.0.3's buttons on the right, away from the car's start.
        float left = tracking ? getWidth() - 8 * dp - Math.min(39 * dp, getHeight() / (expanded ? 5.3f : 3.7f)) : 8 * dp;
        float top = 8 * dp;
        float size = Math.min(39 * dp, getHeight() / (expanded ? 5.3f : 3.7f));
        for (RectF button : buttonBounds) button.setEmpty();
        if (size < 16 * dp) return;
        if (expandAction != null) {
            drawButton(canvas, 0, left, top, size, expanded ? "⤡" : "⤢");
            top += size + 5 * dp;
        }
        if (!follow) {
            drawButton(canvas, 1, left, top, size, "◎");
            top += size + 5 * dp;
        }
        if (expanded) {
            drawButton(canvas, 2, left, top, size, "+");
            drawButton(canvas, 3, left, top + size + 5 * dp, size, "−");
        }
    }

    private void drawButton(Canvas canvas, int index, float left, float top, float size, String label) {
        RectF bounds = buttonBounds[index];
        bounds.set(left, top, left + size, top + size);
        paint.setColor(pressedButton == index ? 0xff2f5364 : 0xe91a2b36);
        canvas.drawRoundRect(bounds, 7 * dp, 7 * dp, paint);
        paint.setColor(0xffeaf7fa);
        paint.setTypeface(LABEL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(size * .63f);
        canvas.drawText(label, bounds.centerX(), bounds.centerY() + size * .20f, paint);
        paint.setTextAlign(Paint.Align.LEFT);
    }

    private void drawLegend(Canvas canvas) {
        if (getWidth() < 75 * dp || getHeight() < 76 * dp) return;
        if (legendLayout == null) layoutLegend();
        if (legendLayout == null || legendLayout.count == 0) return;
        float line = 16 * dp;
        float bottom = getHeight() - 20 * dp;
        float top = bottom - legendLayout.count * line;
        if (top < 6 * dp) return;
        float total = legendLayout.width + 10 * dp;
        float start = (getWidth() - total) * .5f;
        paint.setTypeface(LABEL);
        paint.setTextSize(legendTextSize);
        paint.setTextAlign(Paint.Align.LEFT);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xea192b34);
        rect.set(start, top, start + total, bottom);
        canvas.drawRoundRect(rect, 6 * dp, 6 * dp, paint);
        for (int i = 0; i < legend.length; i++) {
            String label = legendVisible[i];
            if (label == null) continue;
            float x = start + 5 * dp + legendLayout.x[i];
            float y = top + (legendLayout.row[i] * 16 + 11) * dp;
            paint.setColor("Sem altitude".equals(label) ? 0xffd4dde1 : NativeRouteMapData.COLORS[i]);
            canvas.drawCircle(x + 2 * dp, y - 4 * dp, 3 * dp, paint);
            paint.setColor(Color.WHITE);
            canvas.drawText(label, x + 8 * dp, y, paint);
        }
    }

    private void setLegend() {
        String[] next = data.legend(metric, fuelPer100, evByKm);
        if (Arrays.equals(legend, next)) return;
        legend = next;
        legendLayout = null;
    }

    private void layoutLegend() {
        float available = getWidth() - 18 * dp;
        legendTextSize = (getWidth() < 380 * dp ? 9 : 11) * dp;
        paint.setTypeface(LABEL);
        paint.setTextSize(legendTextSize);
        android.text.TextPaint labels = new android.text.TextPaint(paint);
        legendVisible = new String[legend.length];
        float[] widths = new float[legend.length];
        for (int i = 0; i < legend.length; i++) {
            if (legend[i] == null) continue;
            String label = android.text.TextUtils.ellipsize(legend[i], labels, available - 14 * dp,
                    android.text.TextUtils.TruncateAt.END).toString();
            legendVisible[i] = label;
            widths[i] = paint.measureText(label) + 14 * dp;
        }
        legendLayout = new NativeRouteMapData.LegendLayout(widths, available);
    }

    private void drawCredit(Canvas canvas) {
        paint.setTypeface(NativeFonts.regular());
        paint.setTextSize(10.5f * dp);
        String label = simulated ? "DEMO · trajeto simulado" : TripMapRenderer.ATTRIBUTION;
        float w = paint.measureText(label);
        float x = getWidth() - w - 5 * dp;
        float y = getHeight() - 4 * dp;
        paint.setColor(0xedf8fbfb);
        canvas.drawRect(x - 5 * dp, y - 13 * dp, getWidth(), getHeight(), paint);
        if (!simulated) creditBounds.set(x - 5 * dp, y - 13 * dp, getWidth(), getHeight());
        paint.setColor(0xff203241);
        canvas.drawText(label, x, y, paint);
    }

    private void drawStopInfo(Canvas canvas, double routeOffset) {
        if (selectedStop == null || pinching) return;
        paint.setTypeface(LABEL);
        paint.setTextSize(12 * dp);
        float max = Math.max(40, getWidth() - 105 * dp);
        String label = selectedStop.text;
        int length = paint.breakText(label, true, max, null);
        float measured = paint.measureText(label, 0, length);
        float width = measured + 20 * dp;
        if (length < label.length()) width += 10 * dp;
        float x = Math.max(49 * dp, Math.min(getWidth() - width - 6 * dp, screenX(selectedStop.x, routeOffset) - width * .5f));
        float y = Math.max(11 * dp, screenY(selectedStop.y) - 45 * dp);
        rect.set(x, y, x + width, y + 25 * dp);
        paint.setColor(0xf31c303b);
        canvas.drawRoundRect(rect, 8 * dp, 8 * dp, paint);
        paint.setColor(Color.WHITE);
        canvas.drawText(label, 0, length, x + 10 * dp, y + 17 * dp, paint);
        if (length < label.length()) canvas.drawText("…", x + 10 * dp + measured, y + 17 * dp, paint);
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!hasMap() || camera == null) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                cancelPan();
                getParent().requestDisallowInterceptTouchEvent(true);
                moving = false;
                x0 = event.getX();
                y0 = event.getY();
                downAt = event.getEventTime();
                pressedButton = buttonAt(x0, y0);
                invalidate();
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (event.getPointerCount() == 2 && pressedButton < 0) beginPinch(event, 0, 1);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (pinching && event.getPointerCount() > 1) {
                    trackPinch(event);
                } else if (pressedButton < 0) {
                    float x = event.getX(), y = event.getY();
                    float dx = x - x0, dy = y - y0;
                    if (moving || Math.abs(dx) + Math.abs(dy) > slop) {
                        camera = limit(camera.recenter(-dx, -dy));
                        x0 = x;
                        y0 = y;
                        follow = false;
                        moving = true;
                        scheduleTiles();
                        postInvalidateOnAnimation();
                    }
                }
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                int lifted = event.getActionIndex();
                int liftedId = event.getPointerId(lifted);
                if (pinching && (liftedId == pinchFirst || liftedId == pinchSecond)) {
                    int remaining = event.findPointerIndex(liftedId == pinchFirst ? pinchSecond : pinchFirst);
                    trackPinch(event);
                    endPinch();
                    x0 = event.getX(remaining);
                    y0 = event.getY(remaining);
                    if (event.getPointerCount() > 2) {
                        for (int i = 0; i < event.getPointerCount(); i++) {
                            if (i != lifted && i != remaining) {
                                beginPinch(event, remaining, i);
                                break;
                            }
                        }
                    }
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                resetTouch();
                getParent().requestDisallowInterceptTouchEvent(false);
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
                boolean tap = !moving && event.getEventTime() - downAt < 500L;
                if (pinching) endPinch();
                if (tap) {
                    int button = buttonAt(event.getX(), event.getY());
                    if (button >= 0 && button == pressedButton) press(button);
                    else if (pressedButton < 0) tap(event.getX(), event.getY());
                }
                pressedButton = -1;
                moving = false;
                getParent().requestDisallowInterceptTouchEvent(false);
                invalidate();
                return true;
            default:
                return true;
        }
    }

    private void resetTouch() {
        moving = false;
        pinching = false;
        pinchScale = 1f;
        pinchFirst = MotionEvent.INVALID_POINTER_ID;
        pinchSecond = MotionEvent.INVALID_POINTER_ID;
        pressedButton = -1;
    }

    private int buttonAt(float x, float y) {
        for (int i = 0; i < buttonBounds.length; i++) if (buttonBounds[i].contains(x, y)) return i;
        return creditBounds.contains(x, y) ? 4 : -1;
    }

    private void press(int button) {
        switch (button) {
            case 0: performClick(); break;
            case 1: reset(); break;
            case 2: zoomBy(1, getWidth() * .5f, getHeight() * .5f); break;
            case 3: zoomBy(-1, getWidth() * .5f, getHeight() * .5f); break;
            case 4: openCredits(); break;
            default: break;
        }
    }

    private void openCredits() {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright"));
        try {
            getContext().startActivity(intent);
        } catch (ActivityNotFoundException ignored) {
            new android.app.AlertDialog.Builder(getContext()).setTitle("Licença do mapa")
                    .setMessage("Dados do OpenStreetMap · Open Database License (ODbL)\n\n"
                            + "https://www.openstreetmap.org/copyright")
                    .setPositiveButton(android.R.string.ok, null).show();
        }
    }

    private void tap(float x, float y) {
        if (routeTap != null && camera != null) {
            double along = data.alongAt(camera, getWidth(), getHeight(), x, y, 24 * dp);
            if (Double.isFinite(along)) {
                routeTap.at(along);
                return;
            }
        }
        NativeRouteMapData.Mark mark = data.markAt(camera, getWidth(), getHeight(), x, y, 18 * dp, expanded, showHalts);
        if (mark != null) {
            boolean same = mark == selectedStop;
            selectedStop = same ? null : mark;
            if (!same) announceForAccessibility(mark.text);
            return;
        }
        if (selectedStop != null) selectedStop = null;
        else if (!expanded) performClick();
    }

    @Override public boolean performClick() {
        super.performClick();
        if (expandAction == null) return false;
        expandAction.run();
        return true;
    }

    @Override public boolean onGenericMotionEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_SCROLL && camera != null) {
            float direction = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
            if (direction != 0) {
                zoomBy(direction > 0 ? 1 : -1, event.getX(), event.getY());
                return true;
            }
        }
        return super.onGenericMotionEvent(event);
    }

    private void beginPinch(MotionEvent event, int first, int second) {
        pinching = true;
        moving = true;
        pinchScale = 1f;
        pinchFirst = event.getPointerId(first);
        pinchSecond = event.getPointerId(second);
        pinchDistance = Math.max(1f, distance(event, first, second));
        startPinchX = (event.getX(first) + event.getX(second)) / 2f;
        startPinchY = (event.getY(first) + event.getY(second)) / 2f;
        pinchX = startPinchX;
        pinchY = startPinchY;
    }

    private void trackPinch(MotionEvent event) {
        int first = event.findPointerIndex(pinchFirst);
        int second = event.findPointerIndex(pinchSecond);
        if (first < 0 || second < 0) return;
        pinchX = (event.getX(first) + event.getX(second)) / 2f;
        pinchY = (event.getY(first) + event.getY(second)) / 2f;
        float lo = Math.scalb(1f, NativeRouteMapData.MIN_ZOOM - camera.zoom);
        float hi = Math.scalb(1f, NativeRouteMapData.MAX_ZOOM - camera.zoom);
        pinchScale = Math.max(lo, Math.min(hi, distance(event, first, second) / pinchDistance));
        postInvalidateOnAnimation();
    }

    private float distance(MotionEvent event, int first, int second) {
        return (float) Math.hypot(event.getX(second) - event.getX(first), event.getY(second) - event.getY(first));
    }

    private void endPinch() {
        pinching = false;
        int next = NativeRouteMapData.pinchZoom(camera.zoom, pinchScale);
        NativeRouteMapData.Camera target = limit(camera.anchored(next, getWidth(), getHeight(),
                startPinchX, startPinchY, pinchX, pinchY));
        if (follow && camera.movedTo(target)) follow = false;
        setCamera(follow ? fitted() : target, false);
    }

    private void zoomBy(int delta, float x, float y) {
        if (camera == null) return;
        int zoom = Math.max(NativeRouteMapData.MIN_ZOOM, Math.min(NativeRouteMapData.MAX_ZOOM, camera.zoom + delta));
        if (zoom == camera.zoom) return;
        if (tracking && follow && !Double.isNaN(cursorX)) {
            // The buttons zoom on the car and keep following it, as 1.0.3's map did.
            trackZoom = zoom;
            setCamera(fitted(), false);
            return;
        }
        follow = false;
        setCamera(limit(camera.anchored(zoom, getWidth(), getHeight(), x, y, x, y)), false);
    }

    private NativeRouteMapData.Camera limit(NativeRouteMapData.Camera camera) {
        double height = Math.scalb((double) TILE, camera.zoom);
        return new NativeRouteMapData.Camera(camera.zoom, camera.x, Math.max(0, Math.min(height, camera.y)));
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (expandAction != null) info.addAction(new AccessibilityNodeInfo.AccessibilityAction(EXPAND, expanded ? "Recolher mapa" : "Expandir mapa"));
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(FIT_ROUTE, live ? "Seguir o carro" : "Enquadrar a rota"));
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(ZOOM_IN, "Ampliar"));
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(ZOOM_OUT, "Reduzir"));
        info.addAction(new AccessibilityNodeInfo.AccessibilityAction(MAP_CREDITS, "Licença do mapa"));
    }

    @Override public boolean performAccessibilityAction(int action, Bundle arguments) {
        switch (action) {
            case EXPAND: return performClick();
            case FIT_ROUTE: reset(); return true;
            case ZOOM_IN: press(2); return true;
            case ZOOM_OUT: press(3); return true;
            case MAP_CREDITS: openCredits(); return true;
            default: return super.performAccessibilityAction(action, arguments);
        }
    }
}
