package com.havalh6.viewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.PathInterpolator;
import android.widget.AbsSeekBar;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static android.view.ViewGroup.LayoutParams.MATCH_PARENT;
import static android.view.ViewGroup.LayoutParams.WRAP_CONTENT;

import static com.havalh6.viewer.NativeDesktopStore.CARDS;
import static com.havalh6.viewer.NativeDesktopStore.COLUMNS;
import static com.havalh6.viewer.NativeDesktopStore.ROWS;
import static com.havalh6.viewer.NativeDesktopStore.WIDGETS;
import static com.havalh6.viewer.NativeDesktopStore.put;

/** The transparent workspace between the native 3D scene and launcher rail. */
final class NativeDesktopView extends FrameLayout {
    interface Host {
        void onCard(String type);
        default void onWidgetPanel(String type) { onCard(type); }
        void onAction(String action);
        void onDesktopChanged(int index, boolean showCar, boolean xray, boolean night);
        void onDesktopSlideCommit(boolean nextShowsCar);
        View createWidget(NativeDesktopStore.Widget widget);
        Boolean orbitHit(float x, float y);
        android.graphics.Bitmap captureDesktopThumbnail(int maxWidth);

        default void onDesktopRailFade(boolean fading, int durationMs) {}
        default void onDesktopRailProgress(float alpha) {}
        default void onDesktopSwipeChrome(boolean fading, int durationMs) {}
        default void onDesktopPopupCommit() { onAction("closePanel"); }
        default void onDesktopSwipeSettled() {}

    }

    static final int HOLD_MS = 500;
    private static final int SLIDE_MS = 180;
    private final PathInterpolator slideEasing = new PathInterpolator(.2f,.7f,.2f,1f);
    private final PathInterpolator fadeEasing = new PathInterpolator(.25f,.1f,.25f,1f);
    private static final int RAIL_FADE_MS = 160;
    private static final int CHROME_RETURN_MS = 220;
    static final int CAR_FADE_MS = 320;
    private static final int DISABLED_BAND = -1;
    private static final String STORE_FILE = "h6_native_desktops";
    private static final String STORE_VALUE = "store";
    private static final String ACTIVE_VALUE = "active_desktop";
    private static final String RESTORE_VALUE = "awaiting_storage";
    private static final String PARTIAL_LEGACY_VALUE = "partial_legacy";

    final Host host;
    final NativeDesktopStore store;
    final NativeDesktopWallpaper wallpaper;
    final NativeDesktopEditor editor;
    private final FrameLayout boardStage;
    private final NativeDesktopPagination pagination;
    private final Point displaySize = new Point();
    private final int[] screenLocation = new int[2];
    private int popupLayers;
    private float focusAmount;
    private final SharedPreferences prefs;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ExecutorService disk = Executors.newSingleThreadExecutor(r -> new Thread(r, "desktop-settings"));
    private final Rect board = new Rect();
    private final Rect testRect = new Rect();
    private final int touchSlop;
    private final int tapSlop;
    private final NativeDesktopSwipeInput swipeInput = new NativeDesktopSwipeInput();
    private final Runnable backup = this::backupSettings;
    private final Runnable saveState = this::saveState;
    private final Runnable warmPage = this::warmPage;
    private final Runnable dragFrame = this::applyDragFrame;
    private final Runnable directCommit = this::finishPendingDirectSwitch;
    private final Runnable clearRailFocus = this::clearRailFocus;
    private final Map<String, Page> parked = new LinkedHashMap<>();
    private boolean stateDirty;
    private boolean positionDirty;
    private final Runnable dailyRefresh = this::refreshDailyWallpaper;
    private final Runnable hold = this::openHold;
    private final Runnable sceneHold = this::openSceneHold;
    private final Runnable firstNotify = this::notifyDesktop;
    private Page page;
    private Page entering;
    private int enteringIndex = -1;
    private int direction;
    private ValueAnimator slide;
    private boolean slideCommitted;
    private boolean finishingSlide;
    private boolean dragFramePending;
    private boolean restoringSlideChrome;
    private int railStep = 10;
    private PopupSwipeLayer activePopup;
    private PopupSwipeLayer slidingPopup;
    private String pendingDirectDesktop;
    private boolean blockedTouch;
    private boolean released;
    private boolean announced;
    private boolean announcedLight, pendingDriveAccent;
    private boolean pendingBackupRestore;
    private boolean dirtyBackup;
    private boolean alive = true;
    private boolean sideBySide;
    private boolean night;
    private String driveMode = "";
    private String railFocus = "";
    private int suppliedLeft = DISABLED_BAND;
    private int suppliedTop;
    private int suppliedBottom;
    private float orbitX;
    private float orbitY;
    private float orbitRadius;
    private boolean maySwipe;
    private boolean tracking;
    private boolean downOnSpace;
    private boolean committed;
    private boolean twoFinger;
    private PopupSwipeLayer touchingPopup;
    private float sceneHoldX;
    private float sceneHoldY;
    private float downX;
    private float downY;
    private float travel;
    private NativeDesktopStore.Widget downWidget;
    private boolean touchMoved;
    private boolean childOwnsTouch;
    private boolean watchWidgetPress;
    private boolean holdArmed;

    /** Read the previous WebView store once on in-place upgrades. */
    static boolean importPreviousInstall(Context context,Runnable done) {
        Context app = context.getApplicationContext();
        SharedPreferences prefs = app.getSharedPreferences(STORE_FILE, Context.MODE_PRIVATE);
        if (prefs.contains(STORE_VALUE)) return false;
        java.io.File source = new java.io.File(app.getApplicationInfo().dataDir,
                "app_webview/Default/Local Storage/leveldb");
        if (!new java.io.File(source,"CURRENT").isFile()) return false;
        Handler handler = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                String data = LegacyViewerSettings.read(source);
                if (!data.isEmpty() && !prefs.contains(STORE_VALUE)) {
                    String widgets = app.getSharedPreferences("h6_shell", Context.MODE_PRIVATE).getString("widgets","");
                    NativeDesktopStore imported = new NativeDesktopStore("",data,widgets);
                    SharedPreferences.Editor write = prefs.edit().putString(STORE_VALUE,imported.nativeSnapshot());
                    if (NativeDesktopStore.hasLegacySettings(data)) {
                        write.remove(RESTORE_VALUE).remove(PARTIAL_LEGACY_VALUE);
                    } else {
                        write.putBoolean(RESTORE_VALUE,true).putString(PARTIAL_LEGACY_VALUE,data);
                    }
                    write.apply();
                }
            } catch (java.io.IOException | org.json.JSONException | RuntimeException | LinkageError error) {
                android.util.Log.w("H6Native","Previous settings could not be imported",error);
            } finally {
                handler.post(done);
            }
        },"home-upgrade").start();
        return true;
    }

    NativeDesktopView(Context context, Host host) {
        super(context);
        this.host = host;
        setClipChildren(true);
        setClipToPadding(false);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        tapSlop = dp(10);
        prefs = context.getSharedPreferences(STORE_FILE, Context.MODE_PRIVATE);
        String nativeValue = prefs.getString(STORE_VALUE, "");
        boolean storageReady = PersistBackup.hasPermission(context);
        boolean provisional = prefs.getBoolean(RESTORE_VALUE, false);
        String partialLegacy = prefs.getString(PARTIAL_LEGACY_VALUE, "");
        String legacyBackup = storageReady && (nativeValue.isEmpty() || provisional)
                ? NativeDesktopStore.restoreLegacyBackup(partialLegacy, PersistBackup.readSettings(context)) : "";
        boolean importBackup = provisional && !legacyBackup.isEmpty();
        pendingBackupRestore = !storageReady && (nativeValue.isEmpty() || provisional);
        String legacyWidgets = context.getSharedPreferences("h6_shell", Context.MODE_PRIVATE).getString("widgets", "");
        store = new NativeDesktopStore(importBackup ? "" : nativeValue, legacyBackup, legacyWidgets);
        if (!importBackup && !nativeValue.isEmpty()) store.restorePosition(prefs.getInt(ACTIVE_VALUE, -1));
        wallpaper = new NativeDesktopWallpaper(context, prefs,
                legacyPreference(NativeDesktopWallpaper.FAVORITES_KEY, ""), this::wallpaperBrightness, this::onWallpaperFeed);
        editor = new NativeDesktopEditor(this);
        boardStage = new FrameLayout(context);
        boardStage.setClipChildren(false);
        addView(boardStage, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        pagination = new NativeDesktopPagination(this);
        addView(pagination, new FrameLayout.LayoutParams(WRAP_CONTENT, dp(22),
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL));
        applyWallpaperRotation();
        if (wallpaper.source("bing").isEmpty()) store.awaitInitialBingRotation();
        if (nativeValue.isEmpty() || provisional != pendingBackupRestore) {
            SharedPreferences.Editor write = prefs.edit().putBoolean(RESTORE_VALUE, pendingBackupRestore)
                    .putString(STORE_VALUE, store.nativeSnapshot()).remove(ACTIVE_VALUE);
            if (!pendingBackupRestore) write.remove(PARTIAL_LEGACY_VALUE);
            write.apply();
        }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!announced) post(firstNotify);
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (oldWidth != 0 && width != oldWidth) settleDesktopMotion();
        if (width <= 0 || height <= 0) return;
        updateBoard(width, height);
        if (page == null) rebuild();
        editor.updateGeometry();
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (getDisplay() != null) getDisplay().getRealSize(displaySize);
        getLocationOnScreen(screenLocation);
        pagination.setTranslationY(-NativeDesktopPagination.bottomOffset(dp(60), displaySize.y,
                screenLocation[1] + getHeight()));
    }

    boolean paginationContains(float rawX, float rawY) {
        return pagination.contains(rawX, rawY);
    }

    void setBoardBand(int left, int top, int bottom) {
        if (suppliedLeft == left && suppliedTop == top && suppliedBottom == bottom) return;
        suppliedLeft = left;
        suppliedTop = top;
        suppliedBottom = bottom;
        if (getWidth() <= 0 || getHeight() <= 0) return;
        updateBoard(getWidth(), getHeight());
        for (int i = 0; i < boardStage.getChildCount(); i++) boardStage.getChildAt(i).requestLayout();
        requestLayout();
        editor.updateGeometry();
    }

    private void updateBoard(int width, int height) {
        int left = suppliedLeft == DISABLED_BAND ? Math.round(width * .016f) : suppliedLeft;
        int top = suppliedLeft == DISABLED_BAND ? Math.round(height * 64f / 720f) : suppliedTop;
        int bottom = suppliedLeft == DISABLED_BAND ? Math.round(height * 504f / 720f) : suppliedBottom;
        left = NativeDesktopStore.clamp(left, 0, Math.max(0, (width - 1) / 2));
        top = NativeDesktopStore.clamp(top, 0, height - 1);
        bottom = NativeDesktopStore.clamp(bottom, top + 1, height);
        board.set(left, top, width - left, bottom);
    }

    int dp(float value) {
        return Math.max(1, Math.round(getResources().getDisplayMetrics().density * value));
    }

    Rect boardBounds() {
        return new Rect(board);
    }

    boolean overWidget(float x, float y) {
        return page != null && page.widgetAt(x, y) != null;
    }

    Rect popupBounds() {
        return popupBounds(false);
    }

    Rect popupBounds(boolean expanded) {
        Rect result = new Rect();
        cellBounds(0, 0, expanded ? COLUMNS : 3, ROWS, result);
        return result;
    }

    Rect carGapBounds() {
        int[] gap = NativeDesktopStore.carColumns(visibleWidgets(store.active()));
        int left = gap[0] == 0 ? 0 : board.left + Math.round(gap[0] * stepX() - gridGap() * .5f);
        int right = gap[1] == COLUMNS ? getWidth() : board.left + Math.round(gap[1] * stepX() - gridGap() * .5f);
        return new Rect(left, board.top, right, board.bottom);
    }

    void setOrbitBounds(float cx, float cy, float radius) {
        orbitX = cx;
        orbitY = cy;
        orbitRadius = Math.max(0, radius);
    }

    private boolean inOrbit(float x, float y) {
        if ("wallpaper".equals(centerFill()) || sideBySide) return false;
        Boolean hit = host.orbitHit(x, y);
        if (hit != null) return hit;
        float cx = orbitX;
        float cy = orbitY;
        float radius = orbitRadius;
        if (radius <= 0) {
            Rect gap = carGapBounds();
            cx = gap.exactCenterX();
            cy = gap.exactCenterY();
            radius = Math.min(getWidth() * .19f, Math.max(dp(100), gap.width() * .34f));
            if ("desk-focus".equals(store.active().id)) cx = getWidth() * .63f;
        }
        return (cx - x) * (cx - x) + (cy - y) * (cy - y) <= radius * radius;
    }

    private int gridGap() {
        return dp(8);
    }

    private float stepX() {
        return (board.width() + gridGap()) / (float) COLUMNS;
    }

    private float stepY() {
        return (board.height() + gridGap()) / (float) ROWS;
    }

    void cellBounds(int x, int y, int width, int height, Rect result) {
        float stepX = stepX();
        float stepY = stepY();
        int gap = gridGap();
        int left = board.left + Math.round(x * stepX);
        int top = board.top + Math.round(y * stepY);
        int right = board.left + Math.round((x + width) * stepX) - gap;
        int bottom = board.top + Math.round((y + height) * stepY) - gap;
        result.set(left, top, Math.max(left + 1, right), Math.max(top + 1, bottom));
    }

    @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        // Pages derive their children's exact sizes in onMeasure, before onLayout.
        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = MeasureSpec.getSize(heightMeasureSpec);
        if (width > 0 && height > 0 && (width != getWidth() || height != getHeight())) updateBoard(width, height);
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
    }

    boolean isPaging() {
        return entering != null || pendingDirectDesktop != null;
    }

    private boolean settlingDesktop() {
        return slide != null || pendingDirectDesktop != null;
    }

    void prepareAdjacentDesktops() {
        scheduleWarm(680L);
    }

    int currentIndex() {
        return store.index;
    }

    String activeShellMode() {
        return sideBySide ? "appsOnly" : "appCar";
    }

    void setSideBySide(boolean enabled) {
        if (sideBySide == enabled) return;
        sideBySide = enabled;
        if (enabled) {
            interruptGesture();
            settleDesktopMotion();
            editor.close();
            clearParked();
            handler.removeCallbacks(warmPage);
        } else scheduleWarm(430L);
        boardStage.setVisibility(enabled ? GONE : VISIBLE);
        refreshWallpaper();
        notifyDesktop();
    }

    String centerFill() {
        return store.active().fill();
    }

    String preference(String key, String fallback) {
        return store.options.optString(key, fallback);
    }

    void setPreference(String key, Object value) {
        if (java.util.Objects.equals(store.options.opt(key), value)) return;
        put(store.options, key, value);
        persist();
        if (("dayBg".equals(key) || "nightBg".equals(key)) && announced
                && entering == null && !finishingSlide && announcedLight != isLightTheme()) {
            refreshTheme();
        }
    }

    String legacyPreference(String key, String fallback) {
        return store.legacyKeys.optString(key, fallback);
    }

    void setLegacyPreference(String key, String value) {
        if (java.util.Objects.equals(store.legacyKeys.opt(key), value)) return;
        put(store.legacyKeys, key, value);
        persist();
    }

    JSONObject cameraConfig() {
        return NativeCameraSettings.resolve(store);
    }

    void setCameraConfig(JSONObject camera) {
        JSONObject modes = NativeDesktopStore.copy(store.active().config.optJSONObject("cameras"));
        put(modes, "appCar", NativeDesktopStore.copy(camera));
        store.active().set("cameras", modes);
        persist();
    }

    boolean isLightTheme() {
        return isLight(store.active());
    }

    private boolean isLight(NativeDesktopStore.Desktop desk) {
        String theme = desk.theme(), fill = desk.fill();
        Boolean bright = "auto".equals(theme) && "wallpaper".equals(fill)
                ? wallpaper.bright(wallpaperEntry(desk)) : null;
        return store.lightTheme(theme, fill, effectiveNight(), bright);
    }

    int accentColor() {
        return accentColor(store.active());
    }

    private int accentColor(NativeDesktopStore.Desktop desk) {
        boolean light = isLight(desk);
        String key = light ? "accentLight" : "accentDark";
        int variant = light ? 3 : 2;
        int color;
        if ("1".equals(driveMode) && desk.config.optBoolean("dynamicColorSport", true)) {
            color = Color.parseColor(NativeDesktopStore.ACCENTS[3][variant]);
        } else if ("2".equals(driveMode) && desk.config.optBoolean("dynamicColorEco", true)) {
            color = Color.parseColor(NativeDesktopStore.ACCENTS[1][variant]);
        } else {
            color = Color.parseColor(desk.config.optString(key, NativeDesktopStore.ACCENTS[0][variant]));
        }
        return light ? color : NativeDesktopStore.readableAccent(color);
    }

    void setDriveMode(String mode) {
        if (mode == null || driveMode.equals(mode)) return;
        int before = accentColor();
        driveMode = mode;
        if (accentColor() == before) return;
        if (entering == null) refreshTheme();
        else pendingDriveAccent = true;
    }

    void setNight(boolean value) {
        if (night == value) return;
        boolean before = effectiveNight();
        night = value;
        if (before == effectiveNight()) return;
        if ("auto".equals(store.active().theme()) && entering == null) retintActivePage();
        if (editor.isDesktopStrip()) editor.refresh();
        notifyDesktop();
    }

    boolean effectiveNight() {
        String time = preference("timeMode", "auto");
        if ("night".equals(time)) return true;
        if ("day".equals(time)) return false;
        return night;
    }

    void setXray(boolean enabled) {
        if (store.active().config.optBoolean("nativeXray", false) == enabled) return;
        store.active().set("nativeXray", enabled);
        store.active().set("powertrainOn", enabled);
        changed(false);
    }

    void setDockMode(String mode) {
        final String next = "launcher".equals(mode) ? "launcher" : "cards";
        if (next.equals(store.active().config.optString("dockMode"))) return;
        store.active().set("dockMode", next);
        persist();
        notifyDesktop();
    }

    void openLayout() {
        editor.open(NativeDesktopEditor.DESKTOPS);
    }

    void openLayout(String tab) {
        editor.open(tab);
    }

    void switchDesktop(int index) {
        switchDesktop(index, false);
    }

    void switchDesktopFromStudio(int index) {
        switchDesktop(index, true);
    }

    private void switchDesktop(int index, boolean studioDismissal) {
        if (sideBySide || settlingDesktop()) return;
        int target = store.wrap(index);
        if (target == store.index) return;
        boolean keepEditor = editor.isDesktopStrip();
        if (!keepEditor && !studioDismissal) editor.close();
        if (getWidth() == 0 || page == null || keepEditor || studioDismissal) {
            switchDesktopDirect(target);
            return;
        }
        interruptGesture();
        cancelSlide();
        int direction = desktopSlideDirection(store.index, target, store.desktops.size());
        prepareSlide(target, direction);
        // The animator schedules its own first frame from the nudge.
        completeSlide(target, direction, direction * Math.min(dp(28), getWidth()));
    }

    private void switchDesktopDirect(int target) {
        interruptGesture();
        cancelSlide();
        NativeDesktopStore.Desktop destination = store.desktops.get(target);
        boolean showNextCar = !"wallpaper".equals(destination.fill());
        host.onDesktopSlideCommit(showNextCar);
        boolean animations = android.os.Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
        if (animations && alive && isShown() && page != null && getWidth() > 0
                && needsDirectCarFade(centerFill(), destination.fill())) {
            pendingDirectDesktop = destination.id;
            handler.postDelayed(directCommit, CAR_FADE_MS);
        } else finishDirectSwitch(target);
    }

    static boolean needsDirectCarFade(String sourceFill, String targetFill) {
        return !"wallpaper".equals(sourceFill) && "wallpaper".equals(targetFill);
    }

    private void finishPendingDirectSwitch() {
        String id = pendingDirectDesktop;
        if (id == null) return;
        handler.removeCallbacks(directCommit);
        pendingDirectDesktop = null;
        int target = store.find(id);
        if (target >= 0 && target != store.index) finishDirectSwitch(target);
        else notifyDesktop();
    }

    private void finishDirectSwitch(int target) {
        closeCommittedPopup(activePopup);
        store.index = target;
        finishingSlide = true;
        wallpaper.showPage(!sideBySide && !"car".equals(centerFill()) ? wallpaperEntry(store.active()) : null, getWidth());
        finishingSlide = false;
        changed(true);
    }

    static int desktopSlideDirection(int from, int to, int count) {
        int forward = (to - from + count) % count;
        int backward = (from - to + count) % count;
        return forward == 0 ? 0 : forward <= backward ? -1 : 1;
    }

    boolean onBack() {
        return editor.back();
    }

    void onResume() {
        if (released) return;
        alive = true;
        scheduleWarm(780L);
        setClocksTicking(page, true);
        refreshWallpaper();
        if (dirtyBackup) notifyStorageAvailable();
        if (!announced) notifyDesktop();
    }

    void onPause() {
        alive = false;
        cancelHold();
        handler.removeCallbacks(dailyRefresh);
        handler.removeCallbacks(warmPage);
        interruptGesture();
        settleDesktopMotion();
        editor.settleStripSwipe();
        saveState();
        setClocksTicking(page, false);
    }

    void release() {
        if (released) return;
        editor.close();
        cancelHold();
        settleDesktopMotion();
        saveState();
        released = true;
        clearParked();
        handler.removeCallbacksAndMessages(null);
        removeCallbacks(firstNotify);
        removeCallbacks(sceneHold);
        removeCallbacks(dragFrame);
        wallpaper.release();
        backupSettings();
        disk.shutdown();
    }

    void setWallpaperTarget(ImageView view) {
        wallpaper.setTarget(view);
        refreshWallpaper();
    }

    void setWallpaperUri(Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme())) return;
        NativeDesktopStore.Desktop active = store.active();
        active.selectWallpaperSource("file");
        active.setWallpaperUrl("file", uri.toString());
        if ("car".equals(active.fill())) active.set("centerFill", "wallpaper");
        editor.onLocalWallpaperSelected();
        changed(false);
    }

    void chooseWallpaperSource(String source) {
        NativeDesktopStore.Desktop active = store.active();
        if (source.equals(active.wallpaperSource())) return;
        if (NativeDesktopStore.wallpaperIndexKey(source) == null
                && !(("file".equals(source) || "web".equals(source)) && savedWallpaper(active, source) != null)) return;
        active.selectWallpaperSource(source);
        changed(false);
    }

    void useWallpaper(String source, List<NativeDesktopWallpaper.Entry> entries, int index) {
        if (index < 0 || index >= entries.size()) return;
        if (NativeDesktopStore.wallpaperIndexKey(source) == null && !"web".equals(source)) return;
        NativeDesktopStore.Desktop active = store.active();
        if ("bing".equals(source)) store.cancelInitialBingRotation(active);
        active.useWallpaper(source, entries.get(index), index);
        changed(false);
    }

    String currentWallpaperUrl() {
        NativeDesktopWallpaper.Entry entry = wallpaperEntry(store.active());
        return entry == null ? "" : entry.url;
    }

    void favorite(NativeDesktopWallpaper.Entry item) {
        boolean showingFavorite = "favorites".equals(store.active().config.optString("wallpaperSource"));
        String previous = showingFavorite ? currentWallpaperUrl() : "";
        List<NativeDesktopWallpaper.Entry> before = new ArrayList<>(wallpaper.source("favorites"));
        wallpaper.toggleFavorite(item);
        store.preserveFavoriteSelections(before, wallpaper.source("favorites"));
        setLegacyPreference(NativeDesktopWallpaper.FAVORITES_KEY, wallpaper.favoritesSnapshot());
        if (showingFavorite) refreshWallpaper();
        editor.onFavoriteChanged(item.url, showingFavorite && !previous.equals(currentWallpaperUrl()));
    }

    void dailyWallpaper() {
        NativeDesktopStore.Desktop active = store.active();
        active.selectWallpaperSource("bing");
        store.cancelInitialBingRotation(active);
        active.set("wallpaperIdx", 0);
        active.set("wallpaperAuto", true);
        active.setWallpaperUrl("bing", null);
        changed(false);
    }

    private static String randomKey(String source) {
        switch (source) {
            case "curated": return "wallpaperRandomCurated";
            case "favorites": return "wallpaperRandomFavorites";
            default: return "wallpaperRandomBing";
        }
    }

    boolean randomWallpaper(String source) {
        return store.options.optBoolean(randomKey(source), false);
    }

    void toggleRandomWallpaper(String source) {
        setPreference(randomKey(source), !randomWallpaper(source));
        editor.refresh();
    }

    private void applyWallpaperRotation() {
        for (NativeDesktopStore.Desktop desk : store.desktops) {
            String source = desk.wallpaperSource();
            String indexKey = NativeDesktopStore.wallpaperIndexKey(source);
            if (indexKey == null) continue;
            if (!randomWallpaper(source)) continue;
            List<NativeDesktopWallpaper.Entry> list = wallpaper.source(source);
            if (list.isEmpty()) continue;
            int index = new java.util.Random().nextInt(list.size());
            desk.set(indexKey, index);
            desk.setWallpaperUrl(source, list.get(index).url);
            if ("bing".equals(source)) desk.set("wallpaperAuto", false);
        }
    }

    NativeDesktopWallpaper.Entry wallpaperEntry(NativeDesktopStore.Desktop desk) {
        String source = desk.wallpaperSource();
        if ("file".equals(source) || "web".equals(source)) {
            return savedWallpaper(desk, source);
        }
        List<NativeDesktopWallpaper.Entry> entries = wallpaper.source(source);
        boolean daily = "bing".equals(source) && desk.config.optBoolean("wallpaperAuto", true);
        String chosen = desk.wallpaperUrl(source);
        if (!daily && !chosen.isEmpty()) {
            for (NativeDesktopWallpaper.Entry entry : entries) if (entry.url.equals(chosen)) return entry;
            if (!"favorites".equals(source)) return new NativeDesktopWallpaper.Entry(chosen, chosen, "", "", "", source);
        }
        if (entries.isEmpty()) return null;
        int index = daily ? 0 : desk.config.optInt(NativeDesktopStore.wallpaperIndexKey(source));
        return entries.get(NativeDesktopStore.clamp(index, 0, entries.size() - 1));
    }

    NativeDesktopWallpaper.Entry savedWallpaper(NativeDesktopStore.Desktop desk, String source) {
        String url = desk.wallpaperUrl(source);
        if ("file".equals(source)) {
            return url.isEmpty() ? null : new NativeDesktopWallpaper.Entry(url, url, "Arquivo local", "", "", source);
        }
        if (url.isEmpty()) url = desk.config.optString("wallpaperCustomUrl");
        return url.isEmpty() ? null : new NativeDesktopWallpaper.Entry(url, url,
                desk.config.optString("wallpaperWebTitle"), desk.config.optString("wallpaperWebCredit"),
                desk.config.optString("wallpaperWebSourcePage"), source);
    }

    private void onWallpaperFeed() {
        store.applyInitialBingRotation(wallpaper.source("bing"));
        updateWallpaperImage();
        scheduleDailyWallpaper();
        editor.onBingFeedChanged();
    }

    private void updateWallpaperImage() {
        wallpaper.show(!"car".equals(centerFill()) && !sideBySide ? wallpaperEntry(store.active()) : null, getWidth());
    }

    private void refreshDailyWallpaper() {
        if (!alive || released) return;
        refreshWallpaper();
    }

    private void scheduleDailyWallpaper() {
        handler.removeCallbacks(dailyRefresh);
        JSONObject config = store.active().config;
        if (alive && "bing".equals(config.optString("wallpaperSource", "bing"))
                && !"car".equals(centerFill())) {
            long now = System.currentTimeMillis();
            java.util.Calendar midnight = java.util.Calendar.getInstance();
            midnight.add(java.util.Calendar.DATE, 1);
            midnight.set(java.util.Calendar.HOUR_OF_DAY, 0);
            midnight.set(java.util.Calendar.MINUTE, 1);
            midnight.set(java.util.Calendar.SECOND, 0);
            midnight.set(java.util.Calendar.MILLISECOND, 0);
            long delay = midnight.getTimeInMillis() - now;
            if (!sideBySide && config.optBoolean("wallpaperAuto", true)) delay = Math.min(delay, wallpaper.bingRotationDelay(now));
            handler.postDelayed(dailyRefresh, Math.max(1000L, delay));
        }
    }

    private void refreshWallpaper() {
        updateWallpaperImage();
        if (!sideBySide && !"car".equals(centerFill())
                && "bing".equals(store.active().config.optString("wallpaperSource", "bing"))) {
            wallpaper.freshBing();
        }
        scheduleDailyWallpaper();
    }

    private void wallpaperBrightness() {
        if (!announced || entering != null || finishingSlide) return;
        // A cached wallpaper can finish before the first layout creates the page.
        // Its clock already knows the brightness while the panel host still needs it.
        boolean light = isLightTheme();
        if (announcedLight != light || (page != null && page.light != light)) refreshTheme();
        else retintActivePage();
    }

    private void refreshTheme() {
        retintActivePage();
        editor.refresh();
        notifyDesktop();
    }

    private void retintActivePage() {
        if (page != null) page.retint(store.active());
    }

    void changed(boolean widgets) {
        persist();
        if (widgets) rebuild();
        refreshWallpaper();
        editor.refresh();
        notifyDesktop();
    }

    void editorChanged() {
        if (!editor.isEditingCards()) railFocus = "";
        if (editor.isOpen()) handler.removeCallbacks(warmPage);
        else scheduleWarm(360L);
        notifyDesktop();
    }

    void persist() {
        if (released) return;
        stateDirty = true;
        scheduleSave();
    }

    private void persistDesktopSwitch() {
        if (released) return;
        positionDirty = true;
        scheduleSave();
    }

    private void scheduleSave() {
        dirtyBackup = true;
        handler.removeCallbacks(saveState);
        handler.postDelayed(saveState, 240L);
        handler.removeCallbacks(backup);
        handler.postDelayed(backup, 3000L);
    }

    void saveState() {
        if (!stateDirty && !positionDirty) return;
        handler.removeCallbacks(saveState);
        SharedPreferences.Editor write = prefs.edit();
        if (stateDirty) write.putString(STORE_VALUE, store.nativeSnapshot()).remove(ACTIVE_VALUE);
        else write.putInt(ACTIVE_VALUE, store.index);
        write.apply();
        stateDirty = false;
        positionDirty = false;
    }

    void notifyStorageAvailable() {
        handler.removeCallbacks(backup);
        handler.postDelayed(backup, 1800L);
    }

    boolean hasPendingSettingsRestore() {
        return pendingBackupRestore && !NativeDesktopStore.restoreLegacyBackup(
                prefs.getString(PARTIAL_LEGACY_VALUE, ""), PersistBackup.readSettings(getContext())).isEmpty();
    }

    private void backupSettings() {
        if (!dirtyBackup || !PersistBackup.armed(getContext())) return;
        // The activity restarts after a grant when a shared backup already exists.
        // Preserve that file until the new activity can import it.
        if (hasPendingSettingsRestore()) return;
        if (pendingBackupRestore) {
            pendingBackupRestore = false;
            prefs.edit().remove(RESTORE_VALUE).remove(PARTIAL_LEGACY_VALUE).apply();
        }
        dirtyBackup = false;
        final String snapshot = store.backupSnapshot();
        disk.execute(() -> PersistBackup.writeSettings(getContext(), snapshot));
    }

    private void notifyDesktop() {
        if (released) return;
        announced = true;
        pendingDriveAccent = false;
        announcedLight = isLightTheme();
        refreshPagination();
        host.onDesktopChanged(store.index, !sideBySide && !"wallpaper".equals(centerFill()),
                store.active().config.optBoolean("nativeXray", false), effectiveNight());
    }

    private void refreshPagination() {
        boolean visible = !released && !sideBySide && !editor.isOpen() && popupLayers == 0;
        pagination.update(store.desktops, store.index, visible, visible && isLightTheme(),
                visible ? accentColor() : Color.TRANSPARENT);
    }

    NativeDesktopClock createRailClock() {
        return new NativeDesktopClock(getContext(), store.active().bottomClock, true, isLightTheme(), accentColor());
    }

    void updateRailClock(NativeDesktopClock clock) {
        clock.updateConfig(store.active().bottomClock, isLightTheme(), accentColor());
    }

    JSONObject railCards() {
        NativeDesktopStore.Desktop active = store.active();
        JSONObject dock = new JSONObject();
        put(dock, "dockMode", active.config.optString("dockMode", "cards"));
        put(dock, "activeDesktopName", active.name);
        put(dock, "activeDesktopIndex", store.index);
        put(dock, "desktopCount", store.desktops.size());
        put(dock, "desktopStudioOpen", editor.isOpen());
        put(dock, "studioScreen", editor.studioScreen());
        put(dock, "railEdit", editor.isEditingCards());
        put(dock, "railFocus", editor.isEditingCards() ? railFocus : "");
        put(dock, "accent", String.format(Locale.ROOT, "#%06x", 0xffffff & accentColor()));
        put(dock, "widgetThemeMode", active.theme());
        put(dock, "widgetTheme", isLightTheme() ? "light" : "dark");
        put(dock, "uiTheme", isLightTheme() ? "light" : "dark");
        put(dock, "time", preference("timeMode", "auto"));
        put(dock, "xray", active.config.optBoolean("nativeXray", false));
        put(dock, "clockFace", active.bottomClock.optString("face", "panorama"));
        put(dock, "clockFormat", "12".equals(active.bottomClock.optString("hourFormat")) ? "12h" : "24h");
        JSONArray cards = new JSONArray();
        for (String id : active.cards) {
            NativeDesktopStore.Card card = CARDS.get(id);
            if (card == null) continue;
            JSONObject entry = new JSONObject();
            put(entry, "id", id);
            put(entry, "title", card.name);
            put(entry, "action", card.action);
            put(entry, "iconAction", card.iconAction);
            put(entry, "longAction", card.longAction);
            if ("clock".equals(id)) {
                put(entry, "clockFace", active.bottomClock.optString("face"));
                put(entry, "clockHourFormat", active.bottomClock.optString("hourFormat"));
                for (String key : new String[]{"dialMarks", "splitPlates", "dateSpineFormat", "dateWording"}) {
                    put(entry, key, active.bottomClock.optString(key));
                }
            }
            if ("wallpaper".equals(id)) {
                String fill = centerFill();
                boolean car = "car".equals(fill);
                boolean image = "wallpaper".equals(fill);
                put(entry, "state", fill);
                put(entry, "primary", car ? "Modelo 3D" : image ? "Papel de Parede" : "Ambos");
                put(entry, "secondary", car ? "Clique no modelo e arraste para mudar o ângulo de visão"
                        : "Clique para selecionar o fundo de tela");
                put(entry, "progress", car ? 33 : image ? 66 : 100);
            }
            put(entry, "editMenu", cardMenu(card));
            cards.put(entry);
        }
        put(dock, "bottomCards", cards);
        put(dock, "bottomCardLimit", cards.length());
        return dock;
    }

    private JSONArray cardMenu(NativeDesktopStore.Card card) {
        JSONArray rows = new JSONArray();
        if ("media".equals(card.id) || "navigation".equals(card.id)) {
            JSONObject apps = NativeDefaultApps.load(legacyPreference("h6_default_apps", ""));
            JSONObject saved = apps.optJSONObject(card.id);
            String label = "App padrão…";
            if (saved != null) {
                String value = saved.optString("label", saved.optString("packageName"));
                label = "Padrão: " + (value.length() > 20 ? value.substring(0, 19) + "…" : value);
            }
            rows.put(menu(label, "pickDefaultApp:" + card.id, saved != null));
        }
        if (!card.workspace.isEmpty()) {
            String prefix = "cardAction:" + card.id + ":";
            String target = store.active().destinations.get(card.workspace);
            rows.put(menu("Abrir como popup", prefix + "popup", store.find(target) < 0 || store.active().id.equals(target)));
            for (NativeDesktopStore.Desktop desk : store.desktops) {
                if (desk == store.active()) continue;
                rows.put(menu("Abrir em " + desk.name, prefix + "desktop:" + desk.id, desk.id.equals(target)));
            }
            if (store.desktops.size() < NativeDesktopStore.MAX_DESKTOPS) {
                rows.put(menu("Nova área para este card", prefix + "new", false));
            }
        }
        if ("clock".equals(card.id)) rows.put(menu("Mostrador…", "openClockSettings", false));
        return rows;
    }

    private JSONObject menu(String label, String command, boolean selected) {
        JSONObject row = new JSONObject();
        put(row, "label", label);
        put(row, "command", command);
        put(row, "selected", selected);
        return row;
    }

    void addRailCard(String id) {
        List<String> cards = store.active().cards;
        if (!CARDS.containsKey(id) || cards.contains(id)) return;
        cards.add(id);
        railFocus = id;
        handler.removeCallbacks(clearRailFocus);
        handler.postDelayed(clearRailFocus, 5000L);
        changed(false);
    }

    private void clearRailFocus() {
        if (railFocus.isEmpty()) return;
        railFocus = "";
        notifyDesktop();
    }

    boolean openRailAction(String action) {
        if (handleDockCommand(action)) return true;
        for (NativeDesktopStore.Card card : CARDS.values()) {
            if (!card.action.equals(action) || card.workspace.isEmpty()) continue;
            return openWidgetDestination(card.workspace);
        }
        return false;
    }

    boolean openWidgetDestination(String type) {
        String destination = store.active().destinations.get(type);
        if (destination == null || sideBySide || settlingDesktop()) return false;
        int target = store.find(destination);
        if (target < 0 || target == store.index) {
            store.active().destinations.remove(type);
            persist();
            return false;
        }
        if (!editor.isDesktopStrip()) editor.close();
        switchDesktopDirect(target);
        return true;
    }

    boolean handleDockCommand(String action) {
        if (action == null) return false;
        switch (action) {
            case "openDesktopStudio":
            case "layout": openLayout(); return true;
            case "openLayoutDesktops":
                if (editor.isOpen()) editor.close();
                else openLayout();
                return true;
            case "openRailEdit":
            case "openLayoutCards": openLayout(NativeDesktopEditor.CARDS_SCREEN); return true;
            case "openLayoutAppearance": openLayout(NativeDesktopEditor.APPEARANCE); return true;
            case "closeDesktopStudio":
            case "railEditDone": editor.close(); return true;
            case "addWidget": editor.openWidgetPlacement(); return true;
            case "openClockSettings":
            case "openClockCardSettings": editor.openClock(true); return true;
            case "previousDesktop": switchDesktop(store.index - 1); return true;
            case "nextDesktop": switchDesktop(store.index + 1); return true;
            case "showCards": setDockMode("cards"); return true;
            case "showLauncher": setDockMode("launcher"); return true;
            case "toggleDockMode":
                setDockMode("launcher".equals(store.active().config.optString("dockMode")) ? "cards" : "launcher");
                return true;
            case "toggleCenterFill": cycleFill(); return true;
            case "configureWallpaper":
                if ("car".equals(centerFill())) setFill("wallpaper");
                editor.openWallpaper();
                return true;
            case "cycleWidgetTheme": cycleTheme(); return true;
            case "xray":
            case "cycleXray": setXray(!store.active().config.optBoolean("nativeXray", false)); return true;
            case "time":
            case "cycleDayNight": cycleTime(); return true;
            case "closePanel": return onBack();
            default: break;
        }
        String[] parts = action.split(":", -1);
        if (parts.length == 2 && "railRemoveCard".equals(parts[0])) {
            List<String> cards = store.active().cards;
            if (cards.size() == 1 && cards.contains(parts[1])) {
                android.widget.Toast.makeText(getContext(), "Mantenha ao menos um card na barra.", android.widget.Toast.LENGTH_SHORT).show();
            } else if (cards.remove(parts[1])) {
                railFocus = "";
                changed(false);
            }
            return true;
        }
        if (parts.length == 3 && "railMoveCard".equals(parts[0])) {
            List<String> cards = store.active().cards;
            int from = cards.indexOf(parts[1]);
            try {
                int to = Integer.parseInt(parts[2]);
                if (from >= 0 && to >= 0 && to < cards.size() && from != to) {
                    cards.add(to, cards.remove(from));
                    changed(false);
                }
            } catch (NumberFormatException ignored) {}
            return true;
        }
        if (parts.length >= 3 && "cardAction".equals(parts[0])) {
            NativeDesktopStore.Card card = CARDS.get(parts[1]);
            if (card == null || card.workspace.isEmpty() || settlingDesktop()) return true;
            if ("popup".equals(parts[2]) && parts.length == 3) {
                store.active().destinations.remove(card.workspace);
                changed(false);
            } else if ("new".equals(parts[2]) && parts.length == 3) {
                int next = store.addWorkspace(card.workspace);
                if (next >= 0) switchDesktop(next);
            } else if ("desktop".equals(parts[2]) && parts.length == 4 && store.find(parts[3]) >= 0) {
                store.active().destinations.put(card.workspace, parts[3]);
                changed(false);
            }
            return true;
        }
        return false;
    }

    void setFill(String fill) {
        if (centerFill().equals(fill)) return;
        store.active().set("centerFill", fill);
        if ("car".equals(fill) && editor.showsWallpaper()) editor.back();
        changed(true);
    }

    private void cycleFill() {
        switch (centerFill()) {
            case "car": setFill("wallpaper"); editor.openWallpaper(); break;
            case "wallpaper": setFill("mixed"); editor.openWallpaper(); break;
            default: setFill("car"); break;
        }
    }

    private void cycleTheme() {
        switch (store.active().theme()) {
            case "dark": setTheme("light"); break;
            case "light": setTheme("auto"); break;
            default: setTheme("dark"); break;
        }
    }

    void setTheme(String theme) {
        if (store.active().theme().equals(theme)) return;
        store.active().set("widgetThemeMode", theme);
        changed(true);
    }

    void cycleTime() {
        String time = preference("timeMode", "auto");
        selectTime("auto".equals(time) ? "day" : "day".equals(time) ? "night" : "auto");
    }

    void selectTime(String mode) {
        setPreference("timeMode", mode);
        changed("auto".equals(store.active().theme()));
    }

    private List<NativeDesktopStore.Widget> visibleWidgets(NativeDesktopStore.Desktop desk) {
        return desk.widgetsEnabled ? desk.widgets : Collections.emptyList();
    }

    private void openWidget(NativeDesktopStore.Widget widget, View content) {
        if ("clock".equals(widget.type)) editor.openClock(false);
        else if (content.hasOnClickListeners()) {
            // The accessible outer card must use the same action as its content.
            if (content.isEnabled() && content.isClickable()) content.performClick();
        } else if (!openWidgetDestination(widget.type)) host.onCard(widget.type);
    }

    private void rebuild() {
        if (released || getWidth() <= 0) return;
        cancelSlide();
        boardStage.removeAllViews();
        parked.clear();
        page = new Page(store.active());
        page.dimWidgets(focusAmount);
        boardStage.addView(page, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        setClocksTicking(page, alive);
        scheduleWarm(480L);
    }

    private void scheduleWarm(long delay) {
        handler.removeCallbacks(warmPage);
        if (alive && !released && !sideBySide && store.desktops.size() > 1) handler.postDelayed(warmPage, delay);
    }

    private void warmPage() {
        if (released || !alive || sideBySide || editor.isOpen() || isPaging() || tracking
                || getWidth() == 0 || getHeight() == 0 || getAlpha() < .95f) return;
        NativeDesktopStore.Desktop previous = store.desktops.get(store.wrap(store.index - 1));
        NativeDesktopStore.Desktop next = store.desktops.get(store.wrap(store.index + 1));
        NativeDesktopStore.Desktop target = parked.containsKey(next.id) ? previous : next;
        if (parked.containsKey(target.id)) return;
        Page prepared = new Page(target);
        prepared.measure(MeasureSpec.makeMeasureSpec(getWidth(), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(getHeight(), MeasureSpec.EXACTLY));
        prepared.layout(0, 0, getWidth(), getHeight());
        park(prepared);
        boardStage.addView(prepared, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        if (!"car".equals(target.fill())) wallpaper.primeLocal(wallpaperEntry(target), getWidth());
        if (previous != next && !parked.containsKey(previous.id)) scheduleWarm(240L);
    }

    private void park(Page parkedPage) {
        if (parkedPage == null) return;
        parkedPage.dimWidgets(0);
        setClocksTicking(parkedPage, false);
        parkedPage.setVisibility(INVISIBLE);
        parkedPage.setTranslationX(0);
        parkedPage.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        Page previous = parked.put(parkedPage.id, parkedPage);
        if (previous != null && previous != parkedPage) boardStage.removeView(previous);
        if (parked.size() > 2) {
            Page evicted = parked.remove(parked.keySet().iterator().next());
            boardStage.removeView(evicted);
        }
    }

    private void clearParked() {
        for (Page parkedPage : parked.values()) boardStage.removeView(parkedPage);
        parked.clear();
    }

    void dimWidgets(float progress) {
        focusAmount = progress;
        if (page != null) page.dimWidgets(progress);
    }

    private static final class WidgetSlot extends FrameLayout {
        private static final PathInterpolator PRESS = new PathInterpolator(.2f, .75f, .2f, 1f);
        private final ColorDrawable shade = new ColorDrawable(0xff02060a);

        WidgetSlot(Context context) {
            super(context);
            setClipToOutline(true);
            shade.setAlpha(0);
            setForeground(shade);
        }

        @Override public void setPressed(boolean pressed) {
            if (isPressed() == pressed) return;
            super.setPressed(pressed);
            float scale = pressed ? .987f : 1f;
            animate().scaleX(scale).scaleY(scale).setInterpolator(PRESS).setDuration(180).start();
        }

        void dim(float progress) {
            setAlpha(1 - .55f * progress);
            shade.setAlpha(Math.round(148 * progress));
        }
    }

    private final class Page extends ViewGroup {
        private final Rect cell = new Rect();
        private final List<NativeDesktopStore.Widget> widgets;
        private final ArrayList<NativeDesktopClock> clocks = new ArrayList<>();
        private final String id;
        private Bitmap glass;
        private boolean light;
        private int accent;

        Page(NativeDesktopStore.Desktop desk) {
            super(NativeDesktopView.this.getContext());
            setClipChildren(false);
            id = desk.id;
            light = isLight(desk);
            glass = backgroundFor(desk);
            accent = accentColor(desk);
            int ink = light ? 0xff111b27 : 0xffeaf2f8;
            widgets = new ArrayList<>(visibleWidgets(desk));
            for (NativeDesktopStore.Widget widget : widgets) {
                WidgetSlot wrapper = new WidgetSlot(getContext());
                wrapper.setContentDescription(WIDGETS.get(widget.type).name);
                setFrame(wrapper);
                View child = "clock".equals(widget.type)
                        ? new NativeDesktopClock(getContext(), desk.widgetClock, false, light, accent, widget.size.w, widget.size.h)
                        : host.createWidget(widget);
                if (child == null) {
                    TextView title = new TextView(getContext());
                    title.setPadding(dp(20), dp(15), dp(20), dp(15));
                    title.setText(WIDGETS.get(widget.type).name);
                    title.setTextColor(ink);
                    title.setTextSize(20);
                    child = title;
                }
                wrapper.addView(child, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
                wrapper.setElevation(dp(2));
                wrapper.setOnClickListener(v -> openWidget(widget, wrapper.getChildAt(0)));
                wrapper.setOnLongClickListener(v -> {
                    // Touch belongs to the desktop timer, including after a move cancels it.
                    // Keep keyboard and accessibility long clicks available without a pointer.
                    if (downWidget == widget) return false;
                    editor.openWidget(widget);
                    return true;
                });
                collectClocks(child);
                addView(wrapper);
            }
        }

        // Widget clocks are created with the page and survive parking and retinting.
        private void collectClocks(View view) {
            if (view instanceof NativeDesktopClock) clocks.add((NativeDesktopClock) view);
            else if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) collectClocks(group.getChildAt(i));
            }
        }

        void dimWidgets(float progress) {
            for (int i = 0; i < getChildCount(); i++) ((WidgetSlot) getChildAt(i)).dim(progress);
        }

        private Bitmap backgroundFor(NativeDesktopStore.Desktop desk) {
            return sideBySide || "car".equals(desk.fill()) ? null
                    : wallpaper.blurred(wallpaperEntry(desk), NativeDesktopView.this.getWidth());
        }

        private void setFrame(FrameLayout wrapper) {
            wrapper.setBackground(new NativeDesktopWallpaper.WidgetFrame(
                    wrapper, this, glass, light, dp(12), dp(1), accent));
        }

        boolean matches(NativeDesktopStore.Desktop desk) {
            return widgets.equals(visibleWidgets(desk));
        }

        void retint(NativeDesktopStore.Desktop desk) {
            boolean nextLight = isLight(desk);
            Bitmap nextGlass = backgroundFor(desk);
            boolean updateBackground = nextLight != light || nextGlass != glass;
            int nextAccent = accentColor(desk);
            boolean updateAccent = nextAccent != accent;
            glass = nextGlass;
            light = nextLight;
            accent = nextAccent;
            for (int i = 0; i < getChildCount(); i++) {
                FrameLayout wrapper = (FrameLayout) getChildAt(i);
                if (updateBackground) setFrame(wrapper);
                else if (updateAccent) ((NativeDesktopWallpaper.WidgetFrame) wrapper.getBackground()).setAccent(accent);
                View child = wrapper.getChildAt(0);
                if (child instanceof NativeDesktopClock) {
                    ((NativeDesktopClock) child).updateConfig(desk.widgetClock, light, accent);
                }
            }
        }

        NativeDesktopStore.Widget widgetAt(float x, float y) {
            for (int i = 0; i < getChildCount(); i++) {
                View child = getChildAt(i);
                if (x >= child.getLeft() && x < child.getRight()
                        && y >= child.getTop() && y < child.getBottom()) return widgets.get(i);
            }
            return null;
        }

        boolean controlAt(float x, float y) {
            for (int i = 0; i < getChildCount(); i++) {
                FrameLayout wrapper = (FrameLayout) getChildAt(i);
                if (x >= wrapper.getLeft() && x < wrapper.getRight()
                        && y >= wrapper.getTop() && y < wrapper.getBottom()) {
                    return interactiveChild(wrapper.getChildAt(0), x - wrapper.getLeft(), y - wrapper.getTop(), false);
                }
            }
            return false;
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            setMeasuredDimension(MeasureSpec.getSize(widthSpec), MeasureSpec.getSize(heightSpec));
            for (int i = 0; i < getChildCount(); i++) {
                NativeDesktopStore.Widget item = widgets.get(i);
                cellBounds(item.x, item.y, item.size.w, item.size.h, cell);
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cell.width(), MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(cell.height(), MeasureSpec.EXACTLY));
            }
        }

        @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
            for (int i = 0; i < getChildCount(); i++) {
                NativeDesktopStore.Widget item = widgets.get(i);
                cellBounds(item.x, item.y, item.size.w, item.size.h, cell);
                getChildAt(i).layout(cell.left, cell.top, cell.right, cell.bottom);
            }
        }
    }

    static boolean interactiveChild(View view, float x, float y, boolean allowOwnClick) {
        if (view == null || view.getVisibility() != VISIBLE || !view.isEnabled()
                || x < 0 || y < 0 || x >= view.getWidth() || y >= view.getHeight()) return false;
        // SeekBar waits for touch slop in a ScrollView and may be neither clickable nor scrollable.
        if (view instanceof AbsSeekBar || view instanceof ScrollContainer
                || view.canScrollHorizontally(1) || view.canScrollHorizontally(-1)) return true;
        if (allowOwnClick && (view.isClickable() || view.isLongClickable())) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                if (interactiveChild(child, x - child.getX() + group.getScrollX(),
                        y - child.getY() + group.getScrollY(), true)) return true;
            }
        }
        return false;
    }

    /** Allows a host widget with a local drag surface to keep gesture ownership. */
    interface ScrollContainer {}

    private void setClocksTicking(Page target, boolean ticking) {
        if (target == null) return;
        for (int i = 0; i < target.clocks.size(); i++) target.clocks.get(i).setTicking(ticking);
    }

    android.graphics.drawable.Drawable round(int fill, int stroke, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        if (stroke != Color.TRANSPARENT) shape.setStroke(dp(1), stroke);
        return shape;
    }

    android.graphics.drawable.Drawable buttonBackground(int fill, int stroke, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(isLightTheme() ? 0x232a414d : 0x40eaf2f8),
                round(fill, stroke, radius), round(Color.WHITE, Color.TRANSPARENT, radius));
    }

    boolean handleDesktopKey(KeyEvent event) {
        if (!event.isCtrlPressed() || event.isAltPressed() || event.isMetaPressed() || sideBySide) return false;
        int key = event.getKeyCode();
        if (key != KeyEvent.KEYCODE_DPAD_LEFT && key != KeyEvent.KEYCODE_DPAD_RIGHT) return false;
        View focus = findFocus();
        if (focus instanceof android.widget.EditText) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && !isPaging()) {
            switchDesktop(store.index + (key == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1));
        }
        return true;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        return handleDesktopKey(event) || super.dispatchKeyEvent(event);
    }

    /** Modal content keeps its controls, while its open space can switch desktops. */
    FrameLayout createSwipeOverlay() {
        return new PopupSwipeLayer();
    }

    private final class PopupSwipeLayer extends FrameLayout {
        PopupSwipeLayer() {
            super(NativeDesktopView.this.getContext());
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            popupLayers++;
            activePopup = this;
            refreshPagination();
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            if (!isEnabled()) return false;
            observeTouch(event, this, event.getActionMasked() == MotionEvent.ACTION_DOWN
                    && popupControlAt(event.getX(), event.getY()));
            if (twoFinger) return dispatchPair(event, super::dispatchTouchEvent);
            if (cancelPassiveTap(event)) {
                event.setAction(MotionEvent.ACTION_CANCEL);
                try { return super.dispatchTouchEvent(event); }
                finally {
                    event.setAction(MotionEvent.ACTION_UP);
                    finishDispatch(event);
                }
            }
            boolean handled = super.dispatchTouchEvent(event);
            finishDispatch(event);
            return handled;
        }

        @Override public void requestDisallowInterceptTouchEvent(boolean disallowIntercept) {
            if (touchingPopup == this) childOwnsTouch = disallowIntercept;
            super.requestDisallowInterceptTouchEvent(disallowIntercept);
        }

        private boolean popupControlAt(float x, float y) {
            for (int i = getChildCount() - 1; i >= 0; i--) {
                View view = getChildAt(i);
                // The frame has a click listener to keep taps off the backdrop.
                // Standalone controls such as the expand button own their touch.
                if (interactiveChild(view, x - view.getX(), y - view.getY(), !(view instanceof ViewGroup))) return true;
            }
            return false;
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            return interceptSwipe(event) || super.onInterceptTouchEvent(event);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            if (blockedTouch || tracking || committed || (maySwipe && event.getActionMasked() == MotionEvent.ACTION_MOVE
                    && intent(x(event) - downX, y(event) - downY))) {
                return consumeSwipe(event);
            }
            return super.onTouchEvent(event);
        }

        @Override protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            if (activePopup == this) activePopup = null;
            if (touchingPopup == this) {
                if (entering != null && slide == null && !slideCommitted) animateSlide(travel, 0, false);
                endTracking();
            }
            popupLayers--;
            refreshPagination();
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        observeTouch(event, null, false);
        if (twoFinger) return dispatchPair(event, super::dispatchTouchEvent);
        if (cancelPassiveTap(event)) {
            event.setAction(MotionEvent.ACTION_CANCEL);
            try { return super.dispatchTouchEvent(event); }
            finally {
                event.setAction(MotionEvent.ACTION_UP);
                finishDispatch(event);
            }
        }
        boolean handled = super.dispatchTouchEvent(event);
        finishDispatch(event);
        return handled;
    }

    @Override public void requestDisallowInterceptTouchEvent(boolean disallowIntercept) {
        if (touchingPopup == null && maySwipe) childOwnsTouch = disallowIntercept;
        super.requestDisallowInterceptTouchEvent(disallowIntercept);
    }

    private interface TouchDispatch { boolean send(MotionEvent event); }

    // Cancel before Android splits the second pointer into another child's DOWN.
    // Once either finger lifts, swallow the remaining finger until the final UP.
    private boolean dispatchPair(MotionEvent event, TouchDispatch children) {
        if (event.getActionMasked() == MotionEvent.ACTION_POINTER_DOWN) {
            MotionEvent cancel = MotionEvent.obtain(event);
            try {
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                children.send(cancel);
            } finally {
                cancel.recycle();
            }
        } else {
            consumeSwipe(event);
            finishDispatch(event);
        }
        return true;
    }

    private boolean cancelPassiveTap(MotionEvent event) {
        return event.getAction() == MotionEvent.ACTION_UP && (maySwipe || watchWidgetPress)
                && NativeDesktopSwipeInput.cancelTap(touchMoved || twoFinger, childOwnsTouch, tracking || committed || blockedTouch);
    }

    private void observeTouch(MotionEvent event, PopupSwipeLayer popup, boolean popupControl) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            endTracking();
            blockedTouch = settlingDesktop();
            if (!sideBySide && !editor.isOpen() && !blockedTouch && getAlpha() > .05f) {
                touchingPopup = popup;
                downX = event.getX();
                downY = event.getY();
                downWidget = popup != null || page == null ? null : page.widgetAt(downX, downY);
                downOnSpace = popup == null && downWidget == null && downY >= dp(8)
                        && downY <= board.bottom && downX >= dp(16) && downX <= getWidth() - dp(16)
                        && !inOrbit(downX, downY);
                // Climate widgets share the initial gesture with the desktop. A vertical
                // temperature change or a slow fan adjustment claims it after movement.
                maySwipe = popup != null ? !popupControl : downOnSpace || downWidget != null
                        && ("climate".equals(downWidget.type) || !page.controlAt(downX, downY));
                watchWidgetPress = downWidget != null
                        && NativeDesktopSwipeInput.watchWidgetPress(downWidget.type, maySwipe);
                if (downOnSpace && board.contains((int) downX, (int) downY) || watchWidgetPress) {
                    holdArmed = true;
                    postDelayed(hold, HOLD_MS);
                }
                if (maySwipe) swipeInput.start(downX, event.getEventTime());
            }
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            cancelHold();
            if (!twoFinger && !blockedTouch && !committed && !tracking && event.getPointerCount() == 2
                    && (maySwipe || downWidget != null || popup != null && touchingPopup == popup)) {
                maySwipe = popup != null || !inOrbit(midX(event), midY(event));
                if (maySwipe) {
                    twoFinger = true;
                    downX = midX(event);
                    downY = midY(event);
                    swipeInput.start(downX, event.getEventTime());
                }
            }
        } else if (action == MotionEvent.ACTION_MOVE && (maySwipe || watchWidgetPress) && !committed) {
            float x = x(event);
            float dx = Math.abs(x - downX);
            float dy = Math.abs(y(event) - downY);
            if (!touchMoved && (dx > tapSlop || dy > tapSlop)) touchMoved = true;
            if (holdArmed && touchMoved) cancelHold();
            if (maySwipe) swipeInput.move(x, event.getEventTime());
        }
    }

    private void finishDispatch(MotionEvent event) {
        final int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) endTracking();
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        return interceptSwipe(event);
    }

    private boolean interceptSwipe(MotionEvent event) {
        if (blockedTouch || tracking || committed) return true;
        if (event.getActionMasked() != MotionEvent.ACTION_MOVE || !maySwipe) return false;
        if (!intent(x(event) - downX, y(event) - downY)) return false;
        cancelHold();
        tracking = true;
        updateSlide(x(event) - downX, y(event) - downY);
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        return consumeSwipe(event);
    }

    private boolean consumeSwipe(MotionEvent event) {
        if (blockedTouch) return true;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: return downOnSpace;
            case MotionEvent.ACTION_MOVE:
                float dx = x(event) - downX;
                float dy = y(event) - downY;
                if (maySwipe && !committed && (tracking || intent(dx, dy))) {
                    tracking = true;
                    updateSlide(dx, dy);
                }
                return touchingPopup != null || downOnSpace || tracking || committed;
            case MotionEvent.ACTION_POINTER_UP:
                if (!twoFinger) return downOnSpace || tracking || committed;
                finishGesture(event, false);
                tracking = false;
                maySwipe = false;
                return true;
            case MotionEvent.ACTION_UP:
                finishGesture(event, false);
                return touchingPopup != null || downOnSpace || tracking || committed;
            case MotionEvent.ACTION_CANCEL:
                finishGesture(event, true);
                return touchingPopup != null || downOnSpace || tracking || committed;
            default: return downOnSpace || tracking || committed;
        }
    }

    private float midX(MotionEvent event) {
        return (event.getX(0) + event.getX(1)) * .5f;
    }

    private float midY(MotionEvent event) {
        return (event.getY(0) + event.getY(1)) * .5f;
    }

    private float x(MotionEvent event) {
        return twoFinger && event.getPointerCount() > 1 ? midX(event) : event.getX();
    }

    private float y(MotionEvent event) {
        return twoFinger && event.getPointerCount() > 1 ? midY(event) : event.getY();
    }

    private boolean intent(float dx, float dy) {
        return store.desktops.size() > 1 && hasSwipeIntent(dx, dy, getWidth(), touchSlop);
    }

    /** Watch only a stationary scene press. The scene still receives every event. */
    boolean observeSceneTouch(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                removeCallbacks(sceneHold);
                sceneHoldX = event.getX();
                sceneHoldY = event.getY();
                if (alive && !sideBySide && getAlpha() > .05f && !editor.isOpen() && !settlingDesktop()
                        && board.contains((int) sceneHoldX, (int) sceneHoldY)) postDelayed(sceneHold, HOLD_MS);
                break;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(event.getX() - sceneHoldX) > touchSlop
                        || Math.abs(event.getY() - sceneHoldY) > touchSlop) removeCallbacks(sceneHold);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(sceneHold);
                break;
            default:
                break;
        }
        return false;
    }

    private void openSceneHold() {
        if (!released && alive && !editor.isOpen()) openHeldPlacement();
    }

    private void openHold() {
        holdArmed = false;
        if ((!maySwipe && !watchWidgetPress) || released || editor.isOpen()) return;
        maySwipe = false;
        blockedTouch = true;
        if (downWidget != null) editor.openWidget(downWidget);
        else if (downOnSpace) openHeldPlacement();
    }

    private void cancelHold() {
        if (!holdArmed) return;
        holdArmed = false;
        removeCallbacks(hold);
    }

    private void openHeldPlacement() {
        editor.openWidgetPlacement();
        if (editor.isOpen()) host.onAction("closePanel");
    }

    private void updateSlide(float dx, float dy) {
        if (slide != null) return;
        int dir = dx < 0 ? -1 : 1;
        int target = store.wrap(store.index - dir);
        if (entering == null || (direction != dir && Math.abs(dx) > dp(8))) prepareSlide(target, dir);
        travel = directedTravel(dx, direction, getWidth());
        if (!dragFramePending) {
            dragFramePending = true;
            postOnAnimation(dragFrame);
        }
        if (Math.abs(travel) >= commitDistance(getWidth(), dp(100)) && Math.abs(dx) >= Math.abs(dy)) {
            committed = true;
            completeSlide(enteringIndex, direction, travel);
        }
    }

    static boolean hasSwipeIntent(float dx, float dy, float width, int slop) {
        return Math.abs(dx) >= Math.max(slop, width * 18f / 1920f)
                && Math.abs(dx) >= Math.abs(dy) * 1.1f;
    }

    static float commitDistance(float width, int minimum) {
        return Math.max(width * .25f, minimum);
    }

    static float directedTravel(float dx, int direction, float width) {
        float distance = Math.max(0f, Math.min(width, dx * direction));
        return distance == 0f ? 0f : distance * direction;
    }

    static float swipeProgress(float travel, float distance) {
        return Math.min(1f, Math.abs(travel) / distance);
    }

    static int swipeRailStep(float progress) {
        return Math.round((1f - progress) * 10f);
    }

    static boolean shouldReleaseSwipe(float dx, float dy, float travel, float velocityPxPerSecond, int direction,
            float distance, int flickSpeed) {
        if (dx * direction <= 0f) return false;
        boolean flick = velocityPxPerSecond * direction > flickSpeed;
        boolean farEnough = Math.max(dx * direction, travel * direction) >= distance
                && Math.abs(dx) >= Math.abs(dy) * .85f;
        return flick || farEnough;
    }

    private void finishGesture(MotionEvent event, boolean cancelled) {
        if (committed || !tracking || entering == null || slide != null) return;
        // Lifting either finger ends the swipe at the last tracked horizontal midpoint.
        float dx = twoFinger ? travel : event.getX() - downX;
        float dy = twoFinger ? 0f : event.getY() - downY;
        if (!cancelled && shouldReleaseSwipe(dx, dy, travel, swipeInput.speed(), direction,
                commitDistance(getWidth(), dp(100)), dp(350))) {
            committed = true;
            completeSlide(enteringIndex, direction, travel);
        } else animateSlide(travel, 0, false);
    }

    private void endTracking() {
        cancelHold();
        maySwipe = false;
        tracking = false;
        blockedTouch = false;
        downOnSpace = false;
        committed = false;
        twoFinger = false;
        touchingPopup = null;
        downWidget = null;
        watchWidgetPress = false;
        touchMoved = false;
        childOwnsTouch = false;
    }

    private void interruptGesture() {
        // A scene press runs on its own timer, even when the board never claimed a swipe.
        removeCallbacks(sceneHold);
        if (!maySwipe && !watchWidgetPress && !tracking && !committed) return;
        endTracking();
        blockedTouch = true;
    }

    private void prepareSlide(int target, int direction) {
        removeCallbacks(sceneHold);
        handler.removeCallbacks(warmPage);
        if (entering != null) park(entering);
        else {
            restoringSlideChrome = false;
            railStep = 10;
            slidingPopup = activePopup != null && activePopup.isEnabled() ? activePopup : null;
            if (slidingPopup != null) fadeSwipePopup(slidingPopup, 0f, RAIL_FADE_MS);
            host.onDesktopSwipeChrome(true, RAIL_FADE_MS);
        }
        this.direction = direction;
        enteringIndex = target;
        NativeDesktopStore.Desktop incoming = store.desktops.get(target);
        entering = parked.remove(incoming.id);
        if (entering != null && !entering.matches(incoming)) {
            boardStage.removeView(entering);
            entering = null;
        }
        if (entering == null) {
            entering = new Page(incoming);
            boardStage.addView(entering, new FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT));
        } else entering.retint(incoming);
        entering.setTranslationX(-direction * getWidth());
        entering.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        setClocksTicking(entering, false);
        entering.setVisibility(VISIBLE);
        wallpaper.prepareSwipe("car".equals(incoming.fill()) ? null : wallpaperEntry(incoming),
                getWidth(), -direction * getWidth());
    }

    private void applyDragFrame() {
        dragFramePending = false;
        if (entering == null || slide != null) return;
        translateSlide(travel);
        float progress = updateSwipeIndicators(travel);
        int step = swipeRailStep(progress);
        if (step != railStep) {
            railStep = step;
            host.onDesktopRailProgress(step / 10f);
        }
    }

    private void stopDragFrame() {
        if (!dragFramePending) return;
        dragFramePending = false;
        removeCallbacks(dragFrame);
    }

    private void translateSlide(float dx) {
        float incomingX = dx - direction * getWidth();
        if (page != null) page.setTranslationX(dx);
        if (entering != null) entering.setTranslationX(incomingX);
        wallpaper.moveSwipe(incomingX);
    }

    private float updateSwipeIndicators(float dx) {
        float progress = swipeProgress(dx, commitDistance(getWidth(), dp(100)));
        pagination.swipe(enteringIndex, progress);
        return progress;
    }

    private void completeSlide(int target, int direction, float offset) {
        if (target < 0 || entering == null) return;
        slideCommitted = true;
        host.onDesktopSlideCommit(!"wallpaper".equals(store.desktops.get(target).fill()));
        host.onDesktopRailFade(true, RAIL_FADE_MS);
        animateSlide(offset, direction * getWidth(), true);
    }

    private void animateSlide(float from, float to, boolean swap) {
        stopDragFrame();
        if (!swap) restoreSlideChrome();
        translateSlide(from);
        // The dots hold the release position until the page has changed or snapped back.
        updateSwipeIndicators(from);
        ValueAnimator next = ValueAnimator.ofFloat(from, to);
        slide = next;
        next.setDuration(swap ? SLIDE_MS : RAIL_FADE_MS);
        next.setInterpolator(slideEasing);
        next.addUpdateListener(value -> translateSlide((float) value.getAnimatedValue()));
        next.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animator) {
                if (slide != next) return;
                slide = null;
                finishSlide(swap);
            }
        });
        next.start();
    }

    private void fadeSwipePopup(PopupSwipeLayer popup, float alpha, int duration) {
        popup.animate().alpha(alpha).setInterpolator(fadeEasing).setDuration(duration).start();
    }

    private void closeCommittedPopup(PopupSwipeLayer popup) {
        if (!released && popup != null && popup == activePopup && popup.isAttachedToWindow() && popup.isEnabled()) {
            popup.animate().cancel();
            host.onDesktopPopupCommit();
        }
    }

    private void restoreSlideChrome() {
        if (restoringSlideChrome) return;
        restoringSlideChrome = true;
        if (slidingPopup != null && !slideCommitted && slidingPopup == activePopup && slidingPopup.isEnabled()
                && slidingPopup.isAttachedToWindow()) {
            fadeSwipePopup(slidingPopup, 1f, CHROME_RETURN_MS);
        }
        slidingPopup = null;
        host.onDesktopRailFade(false, RAIL_FADE_MS);
        host.onDesktopSwipeChrome(false, CHROME_RETURN_MS);
    }

    private void finishSlide(boolean swap) {
        if (entering == null) return;
        Page previous = page;
        if (swap) {
            closeCommittedPopup(slidingPopup);
            store.index = enteringIndex;
            railFocus = "";
            persistDesktopSwitch();
            page = entering;
            page.dimWidgets(focusAmount);
            page.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_AUTO);
            setClocksTicking(page, alive);
            park(previous);
        } else park(entering);
        if (page != null) page.setTranslationX(0);
        entering = null;
        enteringIndex = -1;
        pagination.swipe(-1, 0f);
        finishingSlide = true;
        wallpaper.finishSwipe(swap, getWidth());
        refreshWallpaper();
        finishingSlide = false;
        if (page != null) retintActivePage();
        // A cancelled swipe keeps the page, but the drive mode can change under the finger.
        if (swap || pendingDriveAccent || announcedLight != isLightTheme()) notifyDesktop();
        restoreSlideChrome();
        slideCommitted = false;
        host.onDesktopSwipeSettled();
        scheduleWarm(360L);
    }

    private void cancelSlide() {
        stopDragFrame();
        if (entering != null) interruptGesture();
        if (slide != null) {
            ValueAnimator previous = slide;
            slide = null;
            previous.cancel();
        }
        if (entering != null) finishSlide(slideCommitted);
    }

    private void settleDesktopMotion() {
        cancelSlide();
        finishPendingDirectSwitch();
    }
}
