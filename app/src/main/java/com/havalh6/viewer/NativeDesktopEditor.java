package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.text.InputFilter;
import android.text.InputType;
import android.text.Editable;
import android.text.TextWatcher;
import android.text.TextUtils;
import android.util.LruCache;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import com.havalh6.viewer.NativeDesktopWidgetPlacement.GalleryEntry;
import com.havalh6.viewer.NativeDesktopWidgetPlacement.Mode;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import static com.havalh6.viewer.NativeDesktopStore.CARDS;
import static com.havalh6.viewer.NativeDesktopStore.COLUMNS;
import static com.havalh6.viewer.NativeDesktopStore.MAX_DESKTOPS;
import static com.havalh6.viewer.NativeDesktopStore.ROWS;
import static com.havalh6.viewer.NativeDesktopStore.put;

/** Layout manager, widget placement and the desk strip. */
final class NativeDesktopEditor {
    static final String DESKTOPS = "desktops";
    static final String CARDS_SCREEN = "cards";
    static final String WIDGETS = "widgets";
    static final String APPEARANCE = "appearance";
    private static final String WALLPAPER = "wallpaper";
    private static final String CLOCK = "clock";
    private static final String WIDGET = "widget";
    private static final String PLACE = "place";
    private static final String WIDGET_TYPE = "widgetType";
    private static final String SIZE = "size";
    private static final String[] FACES = {"meridian", "panorama", "split", "date-spine"};
    private static final String[] FACE_LABELS = {"Chronograph", "Órbita", "Monogram", "Painel"};
    private static final String[] FACE_HINTS = {"Mostrador de precisão com hora digital", "Hora em destaque com ponteiro de segundos",
            "Dígitos esculpidos e coluna de data", "Hora larga com a semana à vista"};
    private static final int THUMBNAIL_WIDTH = 224;
    private static final long THUMBNAIL_SETTLE_MS = 920L;
    private static final long STRIP_FOCUS_DELAY_MS = 320L;
    private static final long STRIP_BACKDROP_FADE_MS = 200L;

    private static final class ScenePhoto {
        final String key;
        final NativeDesktopThumbnail crop;
        final Bitmap bitmap;

        ScenePhoto(String key, NativeDesktopThumbnail crop, Bitmap bitmap) {
            this.key = key;
            this.crop = crop;
            this.bitmap = bitmap;
        }
    }

    private final NativeDesktopView desktop;
    private final NativeDesktopStore store;
    private final Runnable capturePreview = this::captureDesktopPreview;
    private final Runnable dragScrollFrame = this::advanceDeskDrag;
    private final Runnable focusAfterScroll = this::showStripFocus;
    private final LruCache<String, ScenePhoto> desktopPhotos = new LruCache<String, ScenePhoto>(512 * 1024) {
        @Override protected int sizeOf(String id, ScenePhoto photo) { return photo.bitmap.getAllocationByteCount(); }
    };
    private DeskPreview activePreview;
    private String requestedPhoto;
    private FrameLayout stripBackdrop;
    private DeskBackdrop focusedBackdrop;
    private String focusedDesk;
    private String pendingFocus;
    private boolean pendingSwipe;
    private FrameLayout layer;
    private FrameLayout exitingEditor;
    private View panel;
    private WidgetOutline outline;
    private View scrim;
    private String screen;
    private boolean stripSession;
    private String returnScreen;
    private NativeDesktopStore.Kind placeKind;
    private NativeDesktopStore.Widget selectedWidget;
    private NativeDesktopStore.Size placementSize;
    private int placeX;
    private int placeY;
    private boolean slotFirst;
    private Mode placementMode = Mode.ADD;
    private boolean clockRail;
    private JSONObject clockUndoWidget;
    private JSONObject clockUndoRail;
    private String wallpaperSource = "bing";
    private String wallpaperQuery = "";
    private int webPage;
    private boolean webLoading;
    private boolean webMore;
    private int webFailedPage;
    private int searchRequest;
    private List<NativeDesktopWallpaper.Entry> webEntries = Collections.emptyList();
    private AlertDialog dialog;
    private AlertDialog colorDialog;
    private DesktopStripView stripScroll;
    private ScrollView panelScroll;
    private ScrollView wallpaperGallery;
    private int rememberedScroll;
    private int rememberedGalleryScroll;
    private int rememberedStripScroll = -1;
    private final List<DeskTile> deskTiles = new ArrayList<>();
    private boolean editingDesks;
    private DeskTile draggedDesk;
    private final int[] stripLocation = new int[2];
    private int editScrollX;
    private boolean deskHeld;
    private int[] deskDragCenters;
    private DeskTile deskDropTarget;
    private float lastDeskDragX;
    private View editTouchSource;
    private final Runnable deskHold = () -> {
        if (editTouchSource != null) enterDeskEditing(editTouchSource);
    };
    private float editTouchX, editTouchY;
    private final int editTouchSlop;
    private int dragScrollDirection;
    private TextView stripHint;
    private ValueAnimator deskWiggle;

    NativeDesktopEditor(NativeDesktopView desktop) {
        this.desktop = desktop;
        store = desktop.store;
        editTouchSlop = ViewConfiguration.get(desktop.getContext()).getScaledTouchSlop();
    }

    boolean isOpen() {
        return screen != null;
    }

    boolean showsWallpaper() {
        return WALLPAPER.equals(screen);
    }

    boolean isDesktopStrip() {
        return DESKTOPS.equals(screen);
    }

    boolean isEditingCards() {
        return CARDS_SCREEN.equals(screen);
    }

    String studioScreen() {
        if (isDesktopStrip()) return "desktops";
        if (APPEARANCE.equals(screen)) return "appearance";
        if (CARDS_SCREEN.equals(screen) || WIDGETS.equals(screen)) return "layout";
        return "";
    }

    void open(String tab) {
        if (desktop.getWidth() == 0) {
            desktop.post(() -> { if (desktop.getWidth() > 0) open(tab); });
            return;
        }
        if ("appsOnly".equals(desktop.activeShellMode())) return;
        if (tab.equals(screen)) return;
        if (DESKTOPS.equals(tab)) stripSession = true;
        show(tab);
    }

    void openClock(boolean rail) {
        clockRail = rail;
        clockUndoWidget = NativeDesktopStore.copy(store.active().widgetClock);
        clockUndoRail = NativeDesktopStore.copy(store.active().bottomClock);
        returnScreen = screen;
        show(CLOCK);
    }

    void openWallpaper() {
        if (WALLPAPER.equals(screen)) return;
        returnScreen = APPEARANCE.equals(screen) || DESKTOPS.equals(screen) ? screen : null;
        wallpaperSource = store.active().wallpaperSource();
        rememberedGalleryScroll = 0;
        wallpaperQuery = "";
        searchRequest++;
        webLoading = false;
        webPage = 0;
        webMore = false;
        webFailedPage = 0;
        webEntries = Collections.emptyList();
        show(WALLPAPER);
    }

    void openWidget(NativeDesktopStore.Widget widget) {
        if (WIDGET.equals(screen) && selectedWidget == widget) return;
        selectedWidget = widget;
        placeKind = NativeDesktopStore.WIDGETS.get(widget.type);
        placementSize = null;
        slotFirst = false;
        placementMode = Mode.ADD;
        show(WIDGET);
    }

    private void show(String next) {
        if (next == null) {
            dismiss();
            return;
        }
        cancelDesktopPreview();
        editingDesks = false;
        focusedDesk = null;
        if (outline != null && (!WIDGET.equals(next) || outline.getTag() != selectedWidget)) hideOutline();
        screen = next;
        rememberedScroll = 0;
        if (DESKTOPS.equals(screen)) rememberedStripScroll = -1;
        draw(true);
        desktop.editorChanged();
        queueDesktopPreview();
    }

    private void startWidgetAdd(NativeDesktopStore.Kind kind) {
        slotFirst = false;
        placeKind = kind;
        placementMode = Mode.ADD;
        placementSize = null;
        selectedWidget = null;
        show(PLACE);
    }

    void openWidgetPlacement() {
        if ("appsOnly".equals(desktop.activeShellMode()) || desktop.getWidth() == 0) return;
        if (slotFirst && (PLACE.equals(screen) || WIDGET_TYPE.equals(screen) || SIZE.equals(screen))) {
            close();
            return;
        }
        slotFirst = true;
        placeKind = null;
        placementMode = Mode.ADD;
        placementSize = null;
        selectedWidget = null;
        stripSession = false;
        show(PLACE);
    }

    private void startWidgetMove() {
        placementMode = Mode.MOVE;
        placementSize = selectedWidget.size;
        show(PLACE);
    }

    private void startWidgetResize(List<NativeDesktopStore.Size> sizes) {
        placementMode = Mode.RESIZE;
        placementSize = sizes.size() == 1 ? sizes.get(0) : null;
        show(placementSize == null ? SIZE : PLACE);
    }

    void close() {
        finishEditorExit();
        cancelDesktopPreview();
        if (colorDialog != null) {
            colorDialog.dismiss();
            colorDialog = null;
        }
        if (dialog != null) {
            dialog.dismiss();
            dialog = null;
        }
        if (screen == null) return;
        searchRequest++;
        hideOutline();
        screen = null;
        stripSession = false;
        editingDesks = false;
        focusedDesk = null;
        returnScreen = null;
        placeKind = null;
        selectedWidget = null;
        slotFirst = false;
        placementMode = Mode.ADD;
        placementSize = null;
        clear();
        desktop.editorChanged();
    }

    private void dismiss() {
        dismiss(null);
    }

    private void dismiss(String next) {
        if ((!isDesktopStrip() && !showsWallpaper()) || layer == null || panel == null
                || !layer.isShown() || layer.getWindowVisibility() != View.VISIBLE
                || !NativeDesktopSlotPulse.animationsEnabled()) {
            if (next == null) close();
            else show(next);
            return;
        }
        FrameLayout previous = layer;
        View closingPanel = panel;
        boolean strip = isDesktopStrip();
        long duration = strip ? 220L : 200L;
        layer = null;
        if (next == null) close();
        else {
            show(next);
            previous.bringToFront();
        }
        exitingEditor = previous;
        previous.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        for (int i = 0; i < previous.getChildCount(); i++) {
            View child = previous.getChildAt(i);
            if (child != closingPanel) child.animate().alpha(0f).setDuration(duration).start();
        }
        closingPanel.animate().alpha(0f).translationY(strip ? 0 : dp(8)).setDuration(duration).withEndAction(() -> {
            if (exitingEditor == previous) finishEditorExit();
        }).start();
    }

    private void finishEditorExit() {
        FrameLayout view = exitingEditor;
        if (view == null) return;
        exitingEditor = null;
        for (int i = 0; i < view.getChildCount(); i++) view.getChildAt(i).animate().cancel();
        desktop.removeView(view);
    }

    boolean back() {
        if (!isOpen()) return false;
        switch (screen) {
            case DESKTOPS:
                if (editingDesks) setDeskEditing(false);
                else dismiss();
                break;
            case SIZE:
                if (placementMode == Mode.RESIZE) show(WIDGET);
                else if (slotFirst) show(WIDGET_TYPE);
                else show(PLACE);
                break;
            case WIDGET_TYPE:
                placeKind = null;
                show(PLACE);
                break;
            case WIDGET:
                close();
                break;
            case PLACE:
                if (slotFirst) close();
                else show(placementMode == Mode.ADD ? WIDGETS : WIDGET);
                break;
            case WALLPAPER:
                String previous = returnScreen;
                returnScreen = null;
                dismiss(previous);
                break;
            case CLOCK:
                String invoker = returnScreen;
                returnScreen = null;
                show(invoker);
                break;
            case CARDS_SCREEN:
            case WIDGETS:
            case APPEARANCE:
                if (stripSession) show(DESKTOPS);
                else close();
                break;
            default:
                close();
                break;
        }
        return true;
    }

    void refresh() {
        if (!isOpen()) return;
        rememberPanelScroll();
        if (stripScroll != null) {
            rememberedStripScroll = activePreview != null && activePreview.desk == store.active()
                    ? stripScroll.getScrollX() : -1;
        }
        draw(false);
        queueDesktopPreview();
    }

    void updateGeometry() {
        if (isOpen()) {
            if (showsWallpaper()) rememberPanelScroll();
            if (isDesktopStrip()) rememberedStripScroll = -1;
            draw(false);
            queueDesktopPreview();
        }
    }

    private void rememberPanelScroll() {
        if (panelScroll != null) rememberedScroll = panelScroll.getScrollY();
        if (wallpaperGallery != null) rememberedGalleryScroll = wallpaperGallery.getScrollY();
    }

    private void clear() {
        finishEditorExit();
        stopDeskWiggle();
        resetDeskDrag();
        if (panel != null) panel.animate().cancel();
        if (scrim != null) scrim.animate().cancel();
        // Keep the 320 ms decision attached to the desktop ID across a strip redraw.
        if (!isDesktopStrip() || !pendingSwipe) cancelStripFocus();
        if (stripBackdrop != null) {
            for (int i = 0; i < stripBackdrop.getChildCount(); i++) stripBackdrop.getChildAt(i).animate().cancel();
        }
        FrameLayout previous = layer;
        layer = null;
        if (previous != null) desktop.removeView(previous);
        stripBackdrop = null;
        focusedBackdrop = null;
        panel = null;
        scrim = null;
        stripScroll = null;
        panelScroll = null;
        wallpaperGallery = null;
        activePreview = null;
        stripHint = null;
        deskTiles.clear();
    }

    private void cancelDesktopPreview() {
        desktop.removeCallbacks(capturePreview);
        requestedPhoto = null;
    }

    private void queueDesktopPreview() {
        DeskPreview preview = activePreview;
        if (editingDesks || preview == null || !preview.captureAllowed()) return;
        String key = preview.photoKey;
        if (key.equals(requestedPhoto)) return;
        requestedPhoto = key;
        desktop.removeCallbacks(capturePreview);
        desktop.postDelayed(capturePreview, THUMBNAIL_SETTLE_MS);
    }

    private void captureDesktopPreview() {
        DeskPreview preview = activePreview;
        if (preview == null || !preview.photoKey.equals(requestedPhoto) || !preview.isAttachedToWindow()
                || !preview.captureAllowed() || desktop.isPaging() || preview.desk != store.active()
                || preview.night != desktop.effectiveNight()) return;
        Rect gap = desktop.carGapBounds();
        if (gap.isEmpty()) return;
        Bitmap texture = desktop.host.captureDesktopThumbnail(THUMBNAIL_WIDTH);
        if (texture == null) return;
        try {
            NativeDesktopThumbnail crop = NativeDesktopThumbnail.crop(gap.left, gap.top, gap.right, gap.bottom,
                    desktop.getWidth(), desktop.getHeight(), texture.getWidth(), texture.getHeight());
            if (crop == null || !hasScenePixels(texture, crop)) return;
            Bitmap image = Bitmap.createBitmap(texture, crop.left, crop.top, crop.right - crop.left, crop.bottom - crop.top);
            if (image == texture) texture = null;
            ScenePhoto photo = new ScenePhoto(preview.photoKey, crop, image);
            desktopPhotos.put(preview.desk.id, photo);
            preview.carPhoto = photo;
            preview.invalidateComposition();
        } finally {
            if (texture != null) texture.recycle();
        }
    }

    /** Skip starting frames that have transparent pixels only or still have an opaque clear color. */
    private static boolean hasScenePixels(Bitmap image, NativeDesktopThumbnail crop) {
        boolean visible = false;
        boolean transparent = false;
        int width = crop.right - crop.left;
        int[] row = new int[width];
        for (int y = crop.top; y < crop.bottom; y++) {
            image.getPixels(row, 0, width, crop.left, y, width, 1);
            for (int pixel : row) {
                int alpha = Color.alpha(pixel);
                if (alpha == 0) transparent = true;
                if (alpha > 0) visible = true;
                if (visible && transparent) return true;
            }
        }
        return false;
    }

    private void draw(boolean animate) {
        clear();
        layer = new FrameLayout(ctx()) {
            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                return layer == this && super.dispatchTouchEvent(event);
            }

            @Override protected void onWindowVisibilityChanged(int visibility) {
                super.onWindowVisibilityChanged(visibility);
                if (exitingEditor == this && visibility != View.VISIBLE) finishEditorExit();
                if (layer != this || !isDesktopStrip()) return;
                if (visibility == View.VISIBLE) {
                    updateDeskEditing();
                    queueDesktopPreview();
                } else {
                    cancelDesktopPreview();
                    cancelStripFocus();
                    stopDeskWiggle();
                    resetDeskDrag();
                }
            }
        };
        desktop.addView(layer, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (PLACE.equals(screen)) {
            placement();
            if (animate) animatePanel();
            return;
        }
        if (isDesktopStrip()) {
            stripBackdrop = new FrameLayout(ctx());
            layer.addView(stripBackdrop, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        scrim = new View(ctx());
        if (!WIDGET.equals(screen)) scrim.setBackgroundColor(isDesktopStrip() ? 0x64081017 : 0x57081017);
        scrim.setContentDescription("Fechar painel");
        scrim.setOnClickListener(v -> closePanel());
        layer.addView(scrim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (isDesktopStrip()) drawStrip();
        else drawFrame();
        if (animate && !WIDGET.equals(screen)) animatePanel();
    }

    private void animatePanel() {
        if (panel == null) return;
        boolean strip = isDesktopStrip();
        boolean wallpaperPicker = showsWallpaper();
        long duration = strip ? 220L : wallpaperPicker ? 200L : 160L;
        if (scrim != null && (strip || wallpaperPicker)) {
            scrim.setAlpha(0f);
            scrim.animate().alpha(1f).setDuration(duration).start();
        }
        panel.setAlpha(0);
        panel.setTranslationY(strip ? 0 : dp(wallpaperPicker ? 8 : 9));
        panel.animate().alpha(1f).translationY(0).setDuration(duration).start();
    }

    private void drawStrip() {
        Rect board = desktop.boardBounds();
        int height = Math.min(board.height(), dp(363));
        int width = Math.min(board.width(), dp(1520));
        int left = board.centerX() - width / 2;
        int top = board.centerY() - height / 2;
        LinearLayout surface = vertical();
        surface.setBackground(desktop.round(fill(), edge(), 19));
        surface.setPadding(dp(18), dp(12), dp(18), dp(15));
        surface.setElevation(dp(7));
        surface.setClickable(true);
        panel = surface;
        layer.addView(surface, at(left, top, width, height));

        LinearLayout controls = horizontal();
        controls.setGravity(Gravity.CENTER_VERTICAL);
        controls.addView(button("×", false, this::dismiss), rowWidth(44, 42));
        TextView title = text("Áreas de trabalho", 20, true);
        LinearLayout.LayoutParams titleWidth = new LinearLayout.LayoutParams(0, dp(42), 1f);
        title.setGravity(Gravity.CENTER_VERTICAL);
        titleWidth.leftMargin = dp(12);
        controls.addView(title, titleWidth);
        addButton(controls, "Cards", false, () -> open(CARDS_SCREEN));
        addButton(controls, "Widgets", false, () -> open(WIDGETS));
        addButton(controls, "Aparência", false, () -> open(APPEARANCE));
        addButton(controls, "Modelo 3D", false, () -> {
            close();
            desktop.host.onAction("openModelSettings");
        });
        surface.addView(controls, matchWrap());
        desktopShortcuts(surface);

        stripScroll = new DesktopStripView();
        stripScroll.setHorizontalScrollBarEnabled(false);
        stripScroll.setMotionEventSplittingEnabled(false);
        LinearLayout strip = horizontal();
        strip.setClipChildren(false);
        strip.setMotionEventSplittingEnabled(false);
        boolean canAdd = store.desktops.size() < MAX_DESKTOPS;
        int viewport = width - surface.getPaddingLeft() - surface.getPaddingRight();
        int edgeWidth = canAdd ? dp(112) : deskCardWidth();
        int padding = NativeDesktopEditorGesture.centerPadding(viewport, edgeWidth, dp(canAdd ? 4 : 5));
        strip.setPadding(padding, dp(12), padding, 0);
        strip.setGravity(Gravity.CENTER);
        stripScroll.addView(strip, new HorizontalScrollView.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        surface.addView(stripScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        if (canAdd) addDesktopTile(strip, true);
        String appearance = photoSignature(store.options.toString());
        for (int i = 0; i < store.desktops.size(); i++) deskTile(strip, i, appearance);
        if (canAdd) addDesktopTile(strip, false);
        stripHint = text("", 12, false);
        stripHint.setTextColor(muted());
        stripHint.setPadding(0, dp(5), 0, 0);
        stripHint.setGravity(Gravity.CENTER);
        surface.addView(stripHint, matchWrap());
        updateDeskEditing();
        DesktopStripView scroll = stripScroll;
        int offset = rememberedStripScroll;
        if (pendingFocus != null && store.find(pendingFocus) >= 0) focusDesk(pendingFocus, false);
        else if (offset < 0) focusDesk(focusedDesk != null && store.find(focusedDesk) >= 0
                ? focusedDesk : store.active().id, false);
        else scroll.post(() -> {
            if (stripScroll == scroll) scroll.scrollTo(offset, 0);
        });
        showBackdrop(focusedDesk, false);
    }

    private void desktopShortcuts(LinearLayout surface) {
        LinearLayout options = horizontal();
        options.setGravity(Gravity.CENTER);
        String theme = store.active().theme();
        String themeLabel = "light".equals(theme) ? "Claro" : "auto".equals(theme) ? "Automático" : "Escuro";
        addButton(options, "Tema · " + themeLabel, "auto".equals(theme), () -> desktop.handleDockCommand("cycleWidgetTheme"));
        String background = desktop.centerFill();
        String fill = "mixed".equals(background) ? "Ambos" : "wallpaper".equals(background) ? "Imagem" : "3D";
        addButton(options, "Fundo · " + fill, !"car".equals(background), () -> desktop.handleDockCommand("toggleCenterFill"));
        if ("car".equals(background)) {
            String mode = desktop.preference("timeMode", "auto");
            String label = "day".equals(mode) ? "Dia" : "night".equals(mode) ? "Noite" : "Automático";
            addButton(options, "Iluminação 3D · " + label, !"auto".equals(mode), desktop::cycleTime);
        }
        surface.addView(options, matchWrap());
    }

    private static String photoSignature(String config) {
        return UUID.nameUUIDFromBytes(config.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private void addDesktopTile(LinearLayout strip, boolean start) {
        TextView add = button("+\nNova área", false, () -> {
            if (store.add(start)) {
                String id = store.desktops.get(start ? 0 : store.desktops.size() - 1).id;
                desktop.changed(false);
                focusDesk(id, true);
            }
        });
        add.setContentDescription(start ? "Nova área no início" : "Nova área no fim");
        add.setSingleLine(false);
        LinearLayout.LayoutParams settings = new LinearLayout.LayoutParams(dp(112), ViewGroup.LayoutParams.MATCH_PARENT);
        settings.setMargins(dp(4), dp(10), dp(4), dp(45));
        strip.addView(add, settings);
    }

    private void deskTile(LinearLayout strip, int index, String appearance) {
        NativeDesktopStore.Desktop desk = store.desktops.get(index);
        boolean active = index == store.index;
        DeskTile tile = new DeskTile(ctx());
        deskTiles.add(tile);
        tile.setTag(desk.id);
        tile.setPadding(dp(7), dp(7), dp(7), dp(3));
        tile.setBackground(desktop.round(active ? tinted() : inset(), active ? desktop.accentColor() : edge(), 13));
        LinearLayout.LayoutParams tileSize = new LinearLayout.LayoutParams(deskCardWidth(), ViewGroup.LayoutParams.MATCH_PARENT);
        tileSize.setMargins(dp(5), 0, dp(5), 0);
        strip.addView(tile, tileSize);
        DeskPreview preview = new DeskPreview(desk, appearance);
        tile.preview = preview;
        if (active) activePreview = preview;
        preview.setContentDescription(active ? "Área atual, " + desk.name : "Abrir área " + desk.name);
        preview.setOnClickListener(v -> selectDesk(desk.id));
        preview.setOnLongClickListener(this::enterDeskEditing);
        preview.setOnTouchListener((v, event) -> editDeskTouch(v, tile, event));
        tile.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout caption = horizontal();
        caption.setGravity(Gravity.CENTER);
        View accent = new DeskAccent(desk);
        LinearLayout.LayoutParams dot = new LinearLayout.LayoutParams(dp(10), dp(10));
        dot.rightMargin = dp(8);
        caption.addView(accent, dot);
        TextView name = text(desk.name, 15, true);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        caption.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        caption.setOnClickListener(v -> selectDesk(desk.id));
        caption.setOnLongClickListener(this::enterDeskEditing);
        caption.setOnTouchListener((v, event) -> editDeskTouch(v, tile, event));
        tile.addView(caption, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));
        LinearLayout tools = horizontal();
        tile.tools = tools;
        tools.setGravity(Gravity.CENTER);
        TextView duplicate = button("⧉", false, () -> {
            if (store.duplicate(index)) {
                String duplicateId = store.desktops.get(index + 1).id;
                desktop.changed(false);
                focusDesk(duplicateId, true);
            }
        });
        duplicate.setEnabled(store.desktops.size() < MAX_DESKTOPS);
        duplicate.setContentDescription("Duplicar " + desk.name);
        TextView edit = button("✎", false, () -> rename(desk));
        edit.setContentDescription("Renomear " + desk.name);
        TextView remove = button("×", false, () -> removeDesk(desk));
        remove.setEnabled(store.desktops.size() > 1);
        remove.setContentDescription("Excluir " + desk.name);
        for (TextView action : new TextView[]{duplicate, edit, remove}) {
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(34), 1f);
            size.setMargins(dp(3), 0, dp(3), 0);
            tools.addView(action, size);
        }
        tile.addView(tools, matchWrap());
    }

    private static final class DeskTile extends LinearLayout {
        View tools;
        DeskPreview preview;

        DeskTile(Context context) {
            super(context);
            setOrientation(VERTICAL);
        }
    }

    private final class DeskAccent extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int dark;
        private final int light;

        DeskAccent(NativeDesktopStore.Desktop desk) {
            super(ctx());
            dark = Color.parseColor(desk.config.optString("accentDark", NativeDesktopStore.ACCENTS[0][2]));
            light = Color.parseColor(desk.config.optString("accentLight", NativeDesktopStore.ACCENTS[0][3]));
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            if (width <= 0 || height <= 0) return;
            paint.setShader(new LinearGradient(0f, 0f, width, height,
                    new int[]{dark, dark, light, light}, new float[]{0f, .5f, .5f, 1f}, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas canvas) {
            canvas.drawCircle(getWidth() / 2f, getHeight() / 2f, Math.min(getWidth(), getHeight()) / 2f, paint);
        }
    }

    private int deskCardWidth() {
        return Math.min(dp(395), Math.max(dp(145), desktop.boardBounds().width() / 4));
    }

    private void selectDesk(String id) {
        if (editingDesks) {
            setDeskEditing(false);
            return;
        }
        int position = store.find(id);
        dismiss();
        if (position >= 0 && position != store.index) desktop.switchDesktopFromStudio(position);
    }

    private void setDeskEditing(boolean editing) {
        if (editingDesks == editing) return;
        editingDesks = editing;
        updateDeskEditing();
        if (editing) {
            cancelDesktopPreview();
            cancelStripFocus();
            showBackdrop(null, true);
        } else {
            resetDeskDrag();
            queueDesktopPreview();
        }
    }

    private void updateDeskEditing() {
        if (stripHint == null) return;
        updateStripHint();
        for (DeskTile tile : deskTiles) tile.tools.setVisibility(editingDesks ? View.VISIBLE : View.INVISIBLE);
        if (!editingDesks) {
            stopDeskWiggle();
        } else if (deskWiggle == null && layer.getWindowVisibility() == View.VISIBLE
                && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled())) {
            // One complete alternate cycle. Even CSS children start 140ms into it.
            boolean leadingAdd = store.desktops.size() < MAX_DESKTOPS;
            android.view.animation.PathInterpolator ease = new android.view.animation.PathInterpolator(.42f, 0, .58f, 1);
            deskWiggle = ValueAnimator.ofFloat(0f, 1f);
            deskWiggle.setDuration(560);
            deskWiggle.setInterpolator(new android.view.animation.LinearInterpolator());
            deskWiggle.setRepeatCount(ValueAnimator.INFINITE);
            deskWiggle.addUpdateListener(animation -> {
                float phase = animation.getAnimatedFraction();
                float normal = -1.1f + 2.2f * ease.getInterpolation(NativeDesktopEditorGesture.wiggle(phase, false));
                float ahead = -1.1f + 2.2f * ease.getInterpolation(NativeDesktopEditorGesture.wiggle(phase, true));
                for (int i = 0; i < deskTiles.size(); i++) {
                    DeskTile tile = deskTiles.get(i);
                    boolean evenChild = (i % 2 == 0) == leadingAdd;
                    tile.setRotation(tile == draggedDesk ? 0 : (evenChild ? ahead : normal));
                }
            });
            deskWiggle.start();
        }
    }

    private void stopDeskWiggle() {
        if (deskWiggle == null) return;
        deskWiggle.cancel();
        deskWiggle = null;
        for (DeskTile tile : deskTiles) tile.setRotation(0f);
    }

    private void focusDesk(String id, boolean smooth) {
        DesktopStripView scroll = stripScroll;
        if (scroll == null) return;
        scroll.post(() -> {
            View child = scroll.findViewWithTag(id);
            if (child == null || stripScroll != scroll) return;
            scroll.centerTile(child, smooth, false);
        });
    }

    private void cancelStripFocus() {
        desktop.removeCallbacks(focusAfterScroll);
        pendingFocus = null;
    }

    void settleStripSwipe() {
        if (pendingSwipe && pendingFocus != null) {
            desktop.removeCallbacks(focusAfterScroll);
            showStripFocus();
        }
    }

    private void showStripFocus() {
        String id = pendingFocus;
        pendingFocus = null;
        if (id != null && stripScroll != null && isDesktopStrip() && !editingDesks
                && stripScroll.getWindowVisibility() == View.VISIBLE) {
            // Like _previewDeskFocus, a settled swipe activates the area while the strip
            // stays open. Centering a newly added or duplicated area only previews it.
            int target = store.find(id);
            if (pendingSwipe && target >= 0 && target != store.index) {
                focusedDesk = null;
                desktop.switchDesktop(target);
            } else showBackdrop(id, true);
        }
    }

    private void updateStripHint() {
        if (stripHint == null) return;
        int position = focusedDesk == null ? -1 : store.find(focusedDesk);
        if (editingDesks) stripHint.setText("Arraste para reordenar · toque fora para concluir");
        else if (position >= 0) stripHint.setText("Prévia de " + store.desktops.get(position).name + " · toque na área para abrir");
        else stripHint.setText("Deslize entre áreas · toque para abrir · segure para editar");
    }

    private void showBackdrop(String id, boolean animate) {
        FrameLayout container = stripBackdrop;
        if (container == null) return;
        DeskPreview tile = null;
        if (id != null && !store.active().id.equals(id) && !editingDesks) {
            View target = stripScroll.findViewWithTag(id);
            if (target instanceof DeskTile) tile = ((DeskTile) target).preview;
        }
        focusedDesk = tile == null ? null : tile.desk.id;
        updateStripHint();
        DeskBackdrop previous = focusedBackdrop;
        if (previous == null ? tile == null : previous.preview == tile) return;
        for (int i = container.getChildCount() - 1; i >= 0; i--) {
            View child = container.getChildAt(i);
            child.animate().cancel();
            if (child != previous) container.removeViewAt(i);
        }
        focusedBackdrop = tile == null ? null : new DeskBackdrop(tile);
        if (focusedBackdrop == null) {
            if (animate) previous.animate().alpha(0f).setDuration(STRIP_BACKDROP_FADE_MS)
                    .withEndAction(() -> container.removeView(previous)).start();
            else container.removeView(previous);
            return;
        }
        DeskBackdrop incoming = focusedBackdrop;
        incoming.setAlpha(animate ? 0f : 1f);
        container.addView(incoming, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (animate) {
            incoming.animate().alpha(1f).setDuration(STRIP_BACKDROP_FADE_MS).withEndAction(() -> {
                if (previous != null) container.removeView(previous);
            }).start();
        } else if (previous != null) container.removeView(previous);
    }

    /** Let Android track the drag, then settle on one tile with the original strip's swipe rule. */
    private final class DesktopStripView extends HorizontalScrollView {
        private float startX;
        private float startY;
        private int startScroll;
        private int releaseVelocity;
        private boolean touching;
        private boolean moved;

        DesktopStripView() { super(ctx()); }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_POINTER_DOWN && editTouchSource != null) resetDeskDrag();
            if (action == MotionEvent.ACTION_DOWN) {
                cancelStripFocus();
                startX = event.getRawX();
                startY = event.getRawY();
                startScroll = getScrollX();
                releaseVelocity = 0;
                touching = true;
                moved = false;
            } else if (action == MotionEvent.ACTION_MOVE && !editingDesks && !moved) {
                moved = NativeDesktopEditorGesture.startsDrag(event.getRawX(), event.getRawY(),
                        startX, startY, dp(10));
            }
            boolean handled = super.dispatchTouchEvent(event);
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                touching = false;
                float distance = startX - event.getRawX();
                if (stripScroll == this && !editingDesks) {
                    switch (NativeDesktopEditorGesture.end(action == MotionEvent.ACTION_CANCEL,
                            getScrollX() != startScroll, distance, editTouchSlop)) {
                        case RESTORE: scrollTo(startScroll, 0); break;
                        case SNAP: snap(distance, releaseVelocity); break;
                        case NONE: break;
                    }
                }
            }
            return handled;
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            boolean scroll = super.onInterceptTouchEvent(event);
            return scroll || !editingDesks && moved && event.getActionMasked() == MotionEvent.ACTION_MOVE;
        }

        @Override public void fling(int velocityX) {
            if (touching && !editingDesks) releaseVelocity = velocityX;
            else super.fling(velocityX);
        }

        @Override public boolean onGenericMotionEvent(MotionEvent event) {
            int before = getScrollX();
            boolean handled = super.onGenericMotionEvent(event);
            int direction = Integer.compare(getScrollX(), before);
            if (handled && direction != 0 && !editingDesks && event.getActionMasked() == MotionEvent.ACTION_SCROLL) {
                startScroll = before;
                snap(direction * (dp(60) + 1), 0);
            }
            return handled;
        }

        private void snap(float distance, int velocity) {
            ViewGroup tiles = (ViewGroup) getChildAt(0);
            int[] centers = new int[tiles.getChildCount()];
            for (int i = 0; i < centers.length; i++) {
                View tile = tiles.getChildAt(i);
                centers[i] = tile.getLeft() + tile.getWidth() / 2;
            }
            int half = getWidth() / 2;
            int index = NativeDesktopEditorGesture.snapIndex(centers, startScroll + half, getScrollX() + half,
                    distance, velocity, dp(60), dp(500));
            if (index >= 0) centerTile(tiles.getChildAt(index), true, true);
        }

        void centerTile(View tile, boolean smooth, boolean swipe) {
            int position = tile.getLeft() + (tile.getWidth() - getWidth()) / 2;
            if (smooth) smoothScrollTo(position, 0);
            else scrollTo(position, 0);
            if (smooth) cancelStripFocus();
            if (smooth && !editingDesks && tile instanceof DeskTile) {
                pendingFocus = ((DeskTile) tile).preview.desk.id;
                pendingSwipe = swipe;
                desktop.postDelayed(focusAfterScroll, STRIP_FOCUS_DELAY_MS);
            }
        }
    }

    /** A passive composition of the centered tile, behind the editor's scrim. */
    private final class DeskBackdrop extends View {
        final DeskPreview preview;

        DeskBackdrop(DeskPreview preview) {
            super(ctx());
            this.preview = preview;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override protected void onDraw(Canvas canvas) {
            RectF source = preview.screenBounds;
            if (source.isEmpty()) return;
            canvas.save();
            canvas.scale(getWidth() / source.width(), getHeight() / source.height());
            canvas.translate(-source.left, -source.top);
            preview.drawPreview(canvas, true);
            canvas.restore();
        }
    }

    private boolean enterDeskEditing(View source) {
        if (stripScroll == null || !source.isShown()) return false;
        if (source == editTouchSource) {
            deskHeld = true;
            source.setPressed(false);
            source.getParent().requestDisallowInterceptTouchEvent(true);
        }
        setDeskEditing(true);
        return true;
    }

    private boolean editDeskTouch(View source, DeskTile tile, MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            editTouchSource = source;
            editTouchX = event.getRawX();
            editTouchY = event.getRawY();
            editScrollX = stripScroll.getScrollX();
            source.setPressed(true);
            if (editingDesks) source.getParent().requestDisallowInterceptTouchEvent(true);
            else desktop.postDelayed(deskHold, NativeDesktopView.HOLD_MS);
            return true;
        }
        if (source != editTouchSource) return true;
        if (action == MotionEvent.ACTION_MOVE) {
            if (draggedDesk == null && NativeDesktopEditorGesture.startsDrag(
                    event.getRawX(), event.getRawY(), editTouchX, editTouchY, dp(10))) {
                if (!editingDesks) {
                    resetDeskDrag();
                    return true;
                }
                beginDrag(tile);
            }
            if (draggedDesk != null) updateDeskDrag(event.getRawX() - stripLocation[0]);
        } else if (action == MotionEvent.ACTION_UP) {
            if (draggedDesk != null) {
                finishDeskDrag();
            } else {
                boolean click = !deskHeld;
                resetDeskDrag();
                if (click) source.performClick();
            }
        } else if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN) {
            resetDeskDrag();
        }
        return true;
    }

    private void beginDrag(DeskTile tile) {
        editTouchSource.setPressed(false);
        draggedDesk = tile;
        stripScroll.getLocationOnScreen(stripLocation);
        deskDragCenters = new int[deskTiles.size()];
        for (int i = 0; i < deskDragCenters.length; i++) {
            DeskTile candidate = deskTiles.get(i);
            deskDragCenters[i] = candidate.getLeft() + candidate.getWidth() / 2;
        }
        tile.setRotation(0f);
        tile.setTranslationZ(dp(5));
        tile.setScaleX(1.03f);
        tile.setScaleY(1.03f);
        tile.setAlpha(.95f);
    }

    private void updateDeskDrag(float x) {
        lastDeskDragX = x;
        draggedDesk.setTranslationX(NativeDesktopEditorGesture.dragTranslation(
                x + stripLocation[0] - editTouchX, stripScroll.getScrollX(), editScrollX));
        DeskTile target = nearestDesk(x);
        setDeskDropTarget(target == draggedDesk ? null : target);
        scrollWhileDragging(x);
    }

    private DeskTile nearestDesk(float x) {
        if (stripScroll == null || deskDragCenters == null) return null;
        int index = NativeDesktopEditorGesture.nearest(deskDragCenters, x + stripScroll.getScrollX(),
                deskTiles.indexOf(draggedDesk));
        return index < 0 ? null : deskTiles.get(index);
    }

    private void setDeskDropTarget(DeskTile target) {
        if (deskDropTarget == target) return;
        if (deskDropTarget != null) {
            boolean active = store.active().id.equals(deskDropTarget.getTag());
            deskDropTarget.setBackground(desktop.round(active ? tinted() : inset(), active ? desktop.accentColor() : edge(), 13));
        }
        deskDropTarget = target;
        if (target != null) target.setBackground(desktop.round(tinted(), desktop.accentColor(), 13));
    }

    private void finishDeskDrag() {
        DeskTile source = draggedDesk;
        // Commit the last visible highlight, including changes from edge scrolling.
        // UP can carry a new coordinate that was never previewed by a MOVE.
        DeskTile target = deskDropTarget;
        resetDeskDrag();
        if (target != null && store.move(store.find((String) source.getTag()), store.find((String) target.getTag()))) {
            desktop.changed(false);
        }
    }

    private void resetDeskDrag() {
        desktop.removeCallbacks(deskHold);
        deskHeld = false;
        if (editTouchSource != null) {
            editTouchSource.setPressed(false);
            if (editTouchSource.getParent() != null) editTouchSource.getParent().requestDisallowInterceptTouchEvent(false);
            editTouchSource = null;
        }
        if (draggedDesk != null) {
            draggedDesk.setTranslationX(0f);
            draggedDesk.setTranslationZ(0f);
            draggedDesk.setScaleX(1f);
            draggedDesk.setScaleY(1f);
            draggedDesk.setAlpha(1f);
            draggedDesk = null;
        }
        deskDragCenters = null;
        setDeskDropTarget(null);
        stopDeskDragScroll();
    }

    private void scrollWhileDragging(float x) {
        if (stripScroll == null) return;
        int direction = NativeDesktopEditorGesture.scrollDirection(x, stripScroll.getWidth(), dp(90));
        if (direction == dragScrollDirection) return;
        stopDeskDragScroll();
        dragScrollDirection = direction;
        if (direction != 0) stripScroll.postOnAnimation(dragScrollFrame);
    }

    private void advanceDeskDrag() {
        HorizontalScrollView scroll = stripScroll;
        if (scroll == null || draggedDesk == null || dragScrollDirection == 0) return;
        int before = scroll.getScrollX();
        scroll.scrollBy(dragScrollDirection * dp(8), 0);
        if (scroll.getScrollX() != before) {
            updateDeskDrag(lastDeskDragX);
            scroll.postOnAnimation(dragScrollFrame);
        }
    }

    private void stopDeskDragScroll() {
        if (stripScroll != null) stripScroll.removeCallbacks(dragScrollFrame);
        dragScrollDirection = 0;
    }

    private void rename(NativeDesktopStore.Desktop desk) {
        EditText name = editText("Nome da área");
        name.setText(desk.name);
        name.selectAll();
        name.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        LinearLayout inputPanel = inputPanel(name);
        dialog = new AlertDialog.Builder(ctx()).setTitle("Nome da área de trabalho").setView(inputPanel)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Salvar", (d, which) -> {
                    desk.name = NativeDesktopStore.cleanName(name.getText().toString(), desk.name);
                    desktop.changed(false);
                }).create();
        dialog.show();
        name.requestFocus();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
    }

    private void removeDesk(NativeDesktopStore.Desktop desk) {
        dialog = new AlertDialog.Builder(ctx()).setTitle("Excluir " + desk.name + "?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Excluir", (d, which) -> {
                    boolean active = store.active() == desk;
                    if (store.remove(store.find(desk.id))) {
                        desktopPhotos.remove(desk.id);
                        desktop.changed(active);
                        if (active) focusDesk(store.active().id, true);
                    }
                }).create();
        dialog.show();
    }

    private void drawFrame() {
        boolean editingWidget = WIDGET.equals(screen) && selectedWidget != null;
        Rect workspace = editingWidget ? widgetMenuBounds() : desktop.popupBounds();
        LinearLayout container = vertical();
        if (editingWidget) {
            int tint = desktop.isLightTheme() ? 0xe0ffffff : 0xc7080c12;
            container.setBackground(desktop.round(tint, edge(), 12));
            showOutline(workspace);
        } else container.setBackground(desktop.round(fill(), edge(), 18));
        container.setPadding(dp(17), dp(12), dp(17), dp(12));
        container.setClickable(true);
        if (!editingWidget) container.setElevation(dp(7));
        panel = container;
        layer.addView(container, at(workspace.left, workspace.top, workspace.width(), workspace.height()));
        LinearLayout header = horizontal();
        header.setGravity(Gravity.CENTER_VERTICAL);
        TextView close = button("×", false, this::closePanel);
        close.setContentDescription("Fechar " + title());
        header.addView(close, rowWidth(43, 40));
        TextView title = text(title(), 21, true);
        title.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, dp(42), 1f);
        titleParams.leftMargin = dp(13);
        header.addView(title, titleParams);
        if (editingWidget) addButton(header, "Remover", false, this::removeSelectedWidget);
        else {
            TextView name = text(store.active().name, 13, true);
            name.setTextColor(muted());
            name.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
            header.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)));
        }
        container.addView(header, matchWrap());
        if (CARDS_SCREEN.equals(screen) || WIDGETS.equals(screen)) {
            LinearLayout tabs = horizontal();
            addWideButton(tabs, "Cards", CARDS_SCREEN.equals(screen), () -> open(CARDS_SCREEN));
            addWideButton(tabs, "Widgets", WIDGETS.equals(screen), () -> open(WIDGETS));
            container.addView(tabs, matchWrap());
        }
        panelScroll = new ScrollView(ctx());
        panelScroll.setFillViewport(false);
        panelScroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = vertical();
        body.setPadding(0, dp(10), 0, dp(3));
        panelScroll.addView(body, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        container.addView(panelScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        if (WALLPAPER.equals(screen)) wallpaperFooter(container);

        switch (screen) {
            case CARDS_SCREEN: cards(body); break;
            case WIDGETS:
            case WIDGET_TYPE: widgets(body); break;
            case APPEARANCE: appearance(body); break;
            case WALLPAPER: wallpaper(body, workspace.width() - container.getPaddingLeft() - container.getPaddingRight()); break;
            case CLOCK: clocks(body); break;
            case WIDGET: widgetTools(body); break;
            case SIZE: sizes(body); break;
            default: break;
        }
        ScrollView scroll = panelScroll;
        int offset = rememberedScroll;
        if (offset != 0) scroll.post(() -> scroll.scrollTo(0, offset));
    }

    private void showOutline(Rect cell) {
        // Reuse a fading outline when reopening the same widget before its exit ends.
        for (int i = desktop.getChildCount() - 1; i >= 0; i--) {
            View child = desktop.getChildAt(i);
            if (child instanceof WidgetOutline && child.getTag() == selectedWidget) {
                outline = (WidgetOutline) child;
                break;
            }
        }
        if (outline == null) {
            outline = new WidgetOutline(selectedWidget);
            desktop.addView(outline);
        }
        int gap = dp(5);
        outline.setLayoutParams(at(cell.left - gap, cell.top - gap,
                cell.width() + 2 * gap, cell.height() + 2 * gap));
        outline.bringToFront();
        outline.accent = desktop.accentColor();
        outline.select(true);
    }

    private void hideOutline() {
        if (outline == null) return;
        if (!store.active().widgets.contains(outline.getTag())) desktop.removeView(outline);
        else outline.select(false);
        outline = null;
    }

    /** A noninteractive sibling keeps the outside stroke clear of the widget's rounded clip. */
    private final class WidgetOutline extends View {
        private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int gap = dp(5), radius = dp(12), edge = dp(1);
        private final ValueAnimator fade = ValueAnimator.ofFloat(0, 1);
        private int accent;
        private float amount, from, target;

        WidgetOutline(NativeDesktopStore.Widget item) {
            super(NativeDesktopEditor.this.ctx());
            setTag(item);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            stroke.setStyle(Paint.Style.STROKE);
            fade.setInterpolator(new android.view.animation.PathInterpolator(.25f, .1f, .25f, 1));
            fade.addUpdateListener(a -> {
                amount = from + (target - from) * a.getAnimatedFraction();
                invalidate();
            });
            fade.addListener(new android.animation.AnimatorListenerAdapter() {
                private boolean cancelled;
                @Override public void onAnimationStart(android.animation.Animator animation) { cancelled = false; }
                @Override public void onAnimationCancel(android.animation.Animator animation) { cancelled = true; }
                @Override public void onAnimationEnd(android.animation.Animator animation) {
                    if (!cancelled && target == 0 && getParent() == desktop) desktop.removeView(WidgetOutline.this);
                }
            });
        }

        void select(boolean selected) {
            invalidate();
            float next = selected ? 1 : 0;
            if (target == next) return;
            fade.cancel();
            target = next;
            from = amount;
            int duration = Math.round(180 * Math.abs(target - from));
            if (duration == 0 || !isShown() || !NativeDesktopSlotPulse.animationsEnabled()) {
                amount = target;
                if (!selected) desktop.removeView(this);
                return;
            }
            fade.setDuration(duration);
            fade.start();
        }

        @Override protected void onDetachedFromWindow() {
            fade.cancel();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            if (amount <= 0) return;
            float spread = gap * amount;
            stroke.setStrokeWidth(spread);
            stroke.setColor(0x0063d9e7 | (Math.round(25.5f * amount) << 24));
            drawStroke(canvas, -spread / 2);
            // One border pixel and one inset shadow pixel at full selection.
            float width = edge * (1 + amount);
            stroke.setStrokeWidth(width);
            stroke.setColor(accent);
            stroke.setAlpha(Math.round(255 * amount));
            drawStroke(canvas, width / 2);
        }

        private void drawStroke(Canvas canvas, float inset) {
            float pad = gap + inset;
            canvas.drawRoundRect(pad, pad, getWidth() - pad, getHeight() - pad,
                    radius - inset, radius - inset, stroke);
        }
    }

    private Rect widgetMenuBounds() {
        Rect board = desktop.boardBounds();
        Rect cell = new Rect();
        desktop.cellBounds(selectedWidget.x, selectedWidget.y, selectedWidget.size.w, selectedWidget.size.h, cell);
        // Keep enough room for the header and action labels on narrow split screens.
        int width = Math.min(board.width(), Math.max(cell.width(), dp(268)));
        int height = Math.min(board.height(), Math.max(cell.height(), dp(208)));
        int left = NativeDesktopStore.clamp(cell.centerX() - width / 2, board.left, board.right - width);
        int top = NativeDesktopStore.clamp(cell.centerY() - height / 2, board.top, board.bottom - height);
        return new Rect(left, top, left + width, top + height);
    }

    private void closePanel() {
        if (WIDGET_TYPE.equals(screen) || SIZE.equals(screen)) close();
        else back();
    }

    private String title() {
        switch (screen) {
            case CARDS_SCREEN: return "Cards na barra";
            case WIDGETS: return "Widgets";
            case APPEARANCE: return "Aparência";
            case WALLPAPER: return "Papel de parede";
            case CLOCK: return "Relógio";
            case WIDGET: return placeKind == null ? "Widget" : placeKind.name;
            case WIDGET_TYPE: return "Escolher widget";
            case SIZE: return "Tamanho do widget";
            default: return "";
        }
    }

    private void cards(LinearLayout body) {
        note(body, "Adicione um card ou arraste os cards na barra para reorganizar.");
        LinearLayout row = null;
        int i = 0;
        for (NativeDesktopStore.Card card : CARDS.values()) {
            if (store.active().cards.contains(card.id)) continue;
            if (i++ % 3 == 0) row = appendRow(body);
            addWideButton(row, card.name + "  +", false, () -> desktop.addRailCard(card.id));
        }
        if (i == 0) note(body, "Todos os cards estão na barra.");
        else completeRow(row, i);
    }

    private void widgets(LinearLayout body) {
        NativeDesktopStore.Desktop desk = store.active();
        boolean anchored = WIDGET_TYPE.equals(screen);
        LinearLayout row = null;
        int i = 0;
        for (NativeDesktopStore.Kind kind : NativeDesktopStore.WIDGETS.values()) {
            if (i++ % 3 == 0) row = appendRow(body);
            NativeDesktopStore.Widget existing = desk.widget(kind.id);
            GalleryEntry choice = NativeDesktopWidgetPlacement.galleryEntry(desk, kind, anchored, placeX, placeY);
            boolean enabled = choice == GalleryEntry.ADD || choice == GalleryEntry.EDIT;
            String status = choice == GalleryEntry.NO_ROOM ? "Sem espaço"
                    : choice == GalleryEntry.EDIT || choice == GalleryEntry.ALREADY_ADDED ? "Adicionado" : "";
            LinearLayout entry = vertical();
            entry.setContentDescription(enabled ? (choice == GalleryEntry.ADD ? "Adicionar " : "Editar ") + kind.name
                    : kind.name + " · " + status);
            entry.setBackground(desktop.buttonBackground(inset(), edge(), 12));
            entry.setPadding(dp(5), dp(5), dp(5), dp(3));
            entry.setGravity(Gravity.CENTER);
            entry.setFocusable(enabled);
            entry.setEnabled(enabled);
            if (!enabled) entry.setAlpha(.45f);
            else entry.setOnClickListener(v -> {
                if (anchored) {
                    placeKind = kind;
                    pickSlot(placeX, placeY);
                } else if (choice == GalleryEntry.EDIT) openWidget(existing);
                else startWidgetAdd(kind);
            });
            View sample = widgetPreview(kind);
            entry.addView(sample, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            TextView name = text(kind.name, 14, true);
            name.setGravity(Gravity.CENTER);
            entry.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(27)));
            if (!status.isEmpty()) {
                TextView statusLabel = text(status, 11, false);
                statusLabel.setTextColor(muted());
                statusLabel.setGravity(Gravity.CENTER);
                entry.addView(statusLabel, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(17)));
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(124), 1f);
            params.setMargins(dp(3), dp(4), dp(3), dp(4));
            row.addView(entry, params);
        }
        completeRow(row, i);
    }

    private View widgetPreview(NativeDesktopStore.Kind kind) {
        if ("clock".equals(kind.id)) {
            NativeDesktopClock clock = new NativeDesktopClock(ctx(), store.active().widgetClock, false,
                    desktop.isLightTheme(), desktop.accentColor());
            return clock;
        }
        String path = "assets/ui/widget-thumbs/" + kind.id + (desktop.isLightTheme() ? "-light.webp" : "-dark.webp");
        ImageView thumb = new ImageView(ctx());
        thumb.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        thumb.setBackground(desktop.round(tinted(), edge(), 8));
        thumb.post(() -> {
            if (thumb.isAttachedToWindow()) desktop.wallpaper.thumbnail(path, thumb);
        });
        return thumb;
    }

    private void placement() {
        // The web backdrop sits below the widgets, slot buttons and instruction banner.
        layer.setOnTouchListener(new View.OnTouchListener() {
            private float x, y;
            private boolean tap;

            @Override public boolean onTouch(View view, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    x = event.getX();
                    y = event.getY();
                    tap = !desktop.overWidget(x, y);
                } else if (action == MotionEvent.ACTION_CANCEL || action == MotionEvent.ACTION_POINTER_DOWN
                        || NativeDesktopEditorGesture.startsDrag(event.getX(), event.getY(), x, y, editTouchSlop)) {
                    tap = false;
                } else if (action == MotionEvent.ACTION_UP && tap && view == layer) {
                    close();
                }
                return true;
            }
        });
        Rect board = desktop.boardBounds();
        int top = board.top >= dp(51) ? board.top - dp(50) : board.top;
        FrameLayout targets = new FrameLayout(ctx());
        panel = targets;
        layer.addView(targets, at(board.left, top, board.width(), board.bottom - top));
        Rect cell = new Rect();
        if (selectedWidget != null) {
            desktop.cellBounds(selectedWidget.x, selectedWidget.y, selectedWidget.size.w, selectedWidget.size.h, cell);
            View source = new View(ctx());
            source.setBackground(desktop.round(tinted(), desktop.accentColor(), 16));
            if (placementMode == Mode.MOVE) {
                // Destination cells draw above this view and keep their own taps.
                source.setContentDescription("Manter posição do widget");
                source.setOnClickListener(v -> close());
            }
            targets.addView(source, at(cell.left - board.left, cell.top - top, cell.width(), cell.height()));
        }
        NativeDesktopSlotPulse markers = new NativeDesktopSlotPulse(ctx(), placementMode);
        boolean choosingAnchor = placeKind == null;
        boolean hasSlots = false;
        for (int x = 0; x < COLUMNS; x++) {
            for (int y = 0; y < ROWS; y++) {
                if (choosingAnchor ? NativeDesktopWidgetPlacement.additionsForSlot(store.active(), x, y).isEmpty()
                        : slotSizes(x, y).isEmpty()) continue;
                hasSlots = true;
                desktop.cellBounds(x, y, 1, 1, cell);
                int column = x;
                int line = y;
                TextView slot = button("+", true, () -> pickSlot(column, line));
                slot.setTextSize(28);
                int color = desktop.accentColor();
                if (placementMode == Mode.ADD) {
                    GradientDrawable dashed = new GradientDrawable();
                    dashed.setColor((color & 0xffffff) | 0x1f000000);
                    dashed.setCornerRadius(dp(10));
                    dashed.setStroke(dp(1), color, dp(5), dp(4));
                    slot.setBackground(new RippleDrawable(ColorStateList.valueOf((color & 0xffffff) | 0x30000000), dashed, null));
                } else slot.setBackground(desktop.buttonBackground(desktop.isLightTheme() ? 0xe1eff9f8 : 0xd5223841, color, 16));
                slot.setContentDescription("Coluna " + (x + 1) + ", linha " + (y + 1));
                markers.addView(slot, at(cell.left - board.left, cell.top - top, cell.width(), cell.height()));
            }
        }
        targets.addView(markers, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        LinearLayout banner = horizontal();
        banner.setClickable(true);
        banner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPadding(dp(11), dp(3), dp(6), dp(3));
        banner.setBackground(desktop.round(fill(), edge(), 13));
        banner.setElevation(dp(6));
        String verb = placementMode == Mode.MOVE ? "Mover " : placementMode == Mode.RESIZE ? "Redimensionar " : "Posicionar ";
        String messageText = choosingAnchor
                ? (hasSlots ? "Escolher posição do widget" : "A área de trabalho está cheia.")
                : (hasSlots ? verb + placeKind.name : "Sem espaço para " + placeKind.name);
        TextView message = text(messageText, 16, true);
        message.setGravity(Gravity.CENTER_VERTICAL);
        banner.addView(message, new LinearLayout.LayoutParams(0, dp(37), 1f));
        addButton(banner, "Cancelar", false, this::close);
        int width = Math.min(board.width(), dp(346));
        targets.addView(banner, at((board.width() - width) / 2, 0, width, dp(46)));
    }

    private List<NativeDesktopStore.Size> slotSizes(int x, int y) {
        if (placeKind == null) return Collections.emptyList();
        NativeDesktopStore.Desktop desk = store.active();
        if (placementSize != null) {
            return NativeDesktopWidgetPlacement.fits(desk.widgets, selectedWidget, placementMode, x, y, placementSize)
                    ? Collections.singletonList(placementSize) : Collections.emptyList();
        }
        List<NativeDesktopStore.Size> fitting = new ArrayList<>();
        for (NativeDesktopStore.Size size : placeKind.sizes) {
            if (NativeDesktopWidgetPlacement.fits(desk.widgets, selectedWidget, placementMode, x, y, size)) fitting.add(size);
        }
        return fitting;
    }

    private void pickSlot(int x, int y) {
        placeX = x;
        placeY = y;
        if (placeKind == null) {
            show(WIDGET_TYPE);
            return;
        }
        List<NativeDesktopStore.Size> sizes = slotSizes(x, y);
        if (sizes.size() == 1) commit(sizes.get(0));
        else if (!sizes.isEmpty()) show(SIZE);
    }

    private void sizes(LinearLayout body) {
        boolean resize = placementMode == Mode.RESIZE;
        List<NativeDesktopStore.Size> sizes = resize ? resizeChoices() : slotSizes(placeX, placeY);
        int columns = 3;
        for (NativeDesktopStore.Size size : sizes) columns = Math.max(columns, size.w);
        LinearLayout row = null;
        for (int i = 0; i < sizes.size(); i++) {
            if (i % 3 == 0) row = appendRow(body);
            NativeDesktopStore.Size size = sizes.get(i);
            TextView choice = addWideButton(row, size.label(), false, () -> {
                if (resize) {
                    placementSize = size;
                    show(PLACE);
                } else commit(size);
            });
            Footprint icon = new Footprint(size, columns, choice.getCurrentTextColor(), edge());
            choice.setCompoundDrawablesRelative(icon, null, null, null);
            choice.setCompoundDrawablePadding(dp(8));
        }
        completeRow(row, sizes.size());
    }

    private final class Footprint extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final NativeDesktopStore.Size size;
        private final int columns, cell, step, filled, empty;
        private int alpha = 255;

        Footprint(NativeDesktopStore.Size size, int columns, int filled, int empty) {
            this.size = size;
            this.columns = columns;
            this.filled = filled;
            this.empty = empty;
            cell = dp(7);
            step = cell + dp(2);
            setBounds(0, 0, (columns - 1) * step + cell, (ROWS - 1) * step + cell);
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            float corner = dp(1);
            for (int y = 0; y < ROWS; y++) {
                for (int x = 0; x < columns; x++) {
                    int left = bounds.left + x * step, top = bounds.top + y * step;
                    int color = x < size.w && y < size.h ? filled : empty;
                    paint.setColor(color);
                    paint.setAlpha(Color.alpha(color) * alpha / 255);
                    canvas.drawRoundRect(left, top, left + cell, top + cell, corner, corner, paint);
                }
            }
        }

        @Override public void setAlpha(int alpha) {
            this.alpha = alpha;
            invalidateSelf();
        }

        @Override public void setColorFilter(ColorFilter filter) {
            paint.setColorFilter(filter);
            invalidateSelf();
        }

        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private void commit(NativeDesktopStore.Size size) {
        NativeDesktopStore.Desktop desk = store.active();
        if (placeKind == null || !NativeDesktopWidgetPlacement.fits(desk.widgets, selectedWidget,
                placementMode, placeX, placeY, size)) return;
        if (selectedWidget == null) {
            if (desk.widget(placeKind.id) != null) return;
            desk.widgets.add(new NativeDesktopStore.Widget(NativeDesktopStore.newId("w"), placeKind.id, placeX, placeY, size, null));
        } else {
            int current = desk.widgets.indexOf(selectedWidget);
            if (current < 0) return;
            desk.widgets.set(current, selectedWidget.at(placeX, placeY, size));
        }
        desk.widgetsEnabled = true;
        close();
        desktop.changed(true);
    }

    private void widgetTools(LinearLayout body) {
        if (selectedWidget == null) return;
        List<NativeDesktopStore.Size> sizes = resizeChoices();
        boolean canMove = NativeDesktopWidgetPlacement.canMove(store.active().widgets, selectedWidget);
        if (canMove || !sizes.isEmpty()) {
            LinearLayout row = appendRow(body);
            if (canMove) addWideButton(row, "Mover", false, this::startWidgetMove);
            if (!sizes.isEmpty()) addWideButton(row, "Redimensionar", false, () -> startWidgetResize(sizes));
        }
        String type = selectedWidget.type;
        switch (type) {
            case "clock":
                addWideButton(appendRow(body), "Mostrador…", false, () -> openClock(false));
                break;
            case "profile":
                addWideButton(appendRow(body), "Personalizar", false, () -> show(APPEARANCE));
                break;
            case "media":
            case "navigation":
                addWideButton(appendRow(body), "App padrão…", false, () -> desktop.host.onAction("pickDefaultApp:" + type));
                break;
            case "graphs":
                addWideButton(appendRow(body), "Editar gráficos", false, () -> {
                    close();
                    desktop.host.onAction("editGraphs");
                });
                break;
            case "climate":
            case "consumption":
            case "status":
            case "driving":
            case "power":
            case "range":
                addWideButton(appendRow(body), "Abrir", false, () -> {
                    close();
                    desktop.host.onWidgetPanel(type);
                });
                break;
            default:
                break;
        }
        addWideButton(appendRow(body), "Alternar tema", false, () -> desktop.handleDockCommand("cycleWidgetTheme"));
    }

    private void removeSelectedWidget() {
        if (!store.active().widgets.remove(selectedWidget)) return;
        close();
        desktop.changed(true);
    }

    private List<NativeDesktopStore.Size> resizeChoices() {
        if (selectedWidget == null || placeKind == null) return Collections.emptyList();
        return NativeDesktopWidgetPlacement.resizeChoices(store.active().widgets, selectedWidget, placeKind.sizes);
    }

    private void appearance(LinearLayout body) {
        LinearLayout columns = appendRow(body);
        LinearLayout left = vertical();
        LinearLayout right = vertical();
        LinearLayout.LayoutParams leftParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        leftParams.rightMargin = dp(10);
        columns.addView(left, leftParams);
        columns.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        section(left, "Tema");
        String theme = store.active().theme();
        LinearLayout themes = appendRow(left);
        addWideButton(themes, "Escuro", "dark".equals(theme), () -> desktop.setTheme("dark"));
        addWideButton(themes, "Claro", "light".equals(theme), () -> desktop.setTheme("light"));
        addWideButton(themes, "Auto", "auto".equals(theme), () -> desktop.setTheme("auto"));
        section(left, "Cor de destaque");
        LinearLayout swatches = null;
        for (int i = 0; i < NativeDesktopStore.ACCENTS.length; i++) {
            if (i % 4 == 0) swatches = appendRow(left);
            String[] accent = NativeDesktopStore.ACCENTS[i];
            addAccent(swatches, accent[1], Color.parseColor(accent[desktop.isLightTheme() ? 3 : 2]),
                    accent[0].equals(store.active().config.optString("accentKey")), () -> {
                        NativeDesktopStore.setAccent(store.active().config, accent);
                        desktop.changed(true);
                    });
        }
        JSONArray custom = store.customAccents();
        LinearLayout customRow = appendRow(left);
        for (int i = 0; i < 4; i++) {
            final int slot = i;
            JSONObject colors = NativeDesktopStore.object(custom.optJSONObject(i));
            String key = "custom-" + i;
            String hex = colors.optString(desktop.isLightTheme() ? "light" : "dark", "");
            boolean hasColor = NativeDesktopStore.validColor(colors.optString("dark"))
                    && NativeDesktopStore.validColor(colors.optString("light"));
            addAccent(customRow, "Personalizada " + (i + 1), hasColor ? Color.parseColor(hex) : Color.TRANSPARENT,
                    key.equals(store.active().config.optString("accentKey")),
                    () -> {
                        if (hasColor && !key.equals(store.active().config.optString("accentKey"))) {
                            NativeDesktopStore.setAccent(store.active().config,
                                    new String[]{key, "", colors.optString("dark"), colors.optString("light")});
                            desktop.changed(true);
                        } else editAccent(slot, colors);
                    }).setOnLongClickListener(v -> { editAccent(slot, colors); return true; });
        }
        toggle(left, "Cor dinâmica · Esportivo", store.active().config.optBoolean("dynamicColorSport", true), () -> flip("dynamicColorSport"));
        toggle(left, "Cor dinâmica · Eco", store.active().config.optBoolean("dynamicColorEco", true), () -> flip("dynamicColorEco"));
        section(left, "Unidades de consumo");
        preferences(left, "fuelUnit", "kml", new String[]{"km/L", "L/100 km"}, new String[]{"kml", "l100"});
        preferences(left, "evUnit", "kwh100", new String[]{"kWh/100 km", "km/kWh"}, new String[]{"kwh100", "kmkwh"});
        section(left, "Unidades dos pneus");
        preferences(left, "tirePressureUnit", "bar", new String[]{"bar", "kPa", "PSI"}, new String[]{"bar", "kpa", "psi"});
        preferences(left, "tireTemperatureUnit", "c", new String[]{"°C", "°F"}, new String[]{"c", "f"});

        section(right, "Plano de fundo");
        LinearLayout backgrounds = appendRow(right);
        String fill = desktop.centerFill();
        addWideButton(backgrounds, "3D", "car".equals(fill), () -> desktop.setFill("car"));
        addWideButton(backgrounds, "Imagem", "wallpaper".equals(fill), () -> desktop.setFill("wallpaper"));
        addWideButton(backgrounds, "Ambos", "mixed".equals(fill), () -> desktop.setFill("mixed"));
        wallpaperShortcut(right, fill);
        section(right, "Iluminação 3D");
        LinearLayout lights = appendRow(right);
        String time = desktop.preference("timeMode", "auto");
        addWideButton(lights, "Dia", "day".equals(time), () -> desktop.selectTime("day"));
        addWideButton(lights, "Noite", "night".equals(time), () -> desktop.selectTime("night"));
        addWideButton(lights, "Auto", "auto".equals(time), () -> desktop.selectTime("auto"));
        if (!"wallpaper".equals(fill)) {
            toggle(right, "Raio-X", store.active().config.optBoolean("nativeXray"), () -> desktop.handleDockCommand("xray"));
        }
        if (store.desktops.size() > 1) {
            addWideButton(appendRow(right), "Aplicar a todas as telas", false, () -> {
                store.applyAppearance();
                desktop.changed(false);
                noteToast("Aparência aplicada a todas as telas.");
            });
        }
    }

    private void wallpaperShortcut(LinearLayout body, String fill) {
        NativeDesktopWallpaper.Entry entry = "car".equals(fill) ? null : desktop.wallpaperEntry(store.active());
        Runnable open = () -> desktop.handleDockCommand("configureWallpaper");
        if (entry == null) {
            addWideButton(appendRow(body), "Escolher papel de parede…", false, open);
            return;
        }
        FrameLayout tile = new FrameLayout(ctx());
        tile.setBackground(desktop.buttonBackground(inset(), edge(), 10));
        tile.setClipToOutline(true);
        tile.setOnClickListener(v -> open.run());
        tile.setContentDescription("Editar imagem " + entry.title);
        ImageView image = new ImageView(ctx());
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        tile.addView(image, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        TextView label = text("Editar imagem", 12, true);
        label.setTextColor(Color.WHITE);
        label.setPadding(dp(8), dp(4), dp(8), dp(4));
        label.setBackgroundColor(0xb510181d);
        tile.addView(label, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.RIGHT));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(78));
        size.setMargins(dp(4), dp(4), dp(4), dp(6));
        body.addView(tile, size);
        image.post(() -> {
            if (image.isAttachedToWindow()) desktop.wallpaper.thumbnail(entry, image);
        });
    }

    private void preferences(LinearLayout column, String key, String fallback, String[] labels, String[] values) {
        LinearLayout row = appendRow(column);
        String selected = desktop.preference(key, fallback);
        for (int i = 0; i < labels.length; i++) {
            String value = values[i];
            addWideButton(row, labels[i], selected.equals(value), () -> {
                desktop.setPreference(key, value);
                desktop.changed(true);
                desktop.host.onAction("unitsChanged");
            });
        }
    }

    private void editAccent(int at, JSONObject current) {
        EditText dark = editText("Tema escuro · #2aa7b7");
        EditText light = editText("Tema claro · #029eb6");
        dark.setText(current.optString("dark", "#2aa7b7"));
        light.setText(current.optString("light", "#029eb6"));
        LinearLayout choices = inputPanel();
        choices.addView(colorField("Tema escuro", dark), matchWrap());
        choices.addView(colorField("Tema claro", light), matchWrap());
        addWideButton(appendRow(choices), "Gerar par de cores", false, () -> {
            String base = canonicalColor((desktop.isLightTheme() ? light : dark).getText().toString());
            if (!NativeDesktopStore.validColor(base)) return;
            String[] pair = NativeDesktopStore.accentPair(base);
            dark.setText(pair[0]);
            light.setText(pair[1]);
        });
        dialog = new AlertDialog.Builder(ctx()).setTitle("Cor personalizada " + (at + 1))
                .setView(choices).setNegativeButton("Cancelar", null)
                .setNeutralButton("Redefinir", (d, which) -> {
                    store.updateCustomAccent(at, null, null);
                    desktop.changed(true);
                }).setPositiveButton("Salvar", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String a = canonicalColor(dark.getText().toString());
            String b = canonicalColor(light.getText().toString());
            if (!NativeDesktopStore.validColor(a)) { dark.setError("Use #RRGGBB"); return; }
            if (!NativeDesktopStore.validColor(b)) { light.setError("Use #RRGGBB"); return; }
            store.updateCustomAccent(at, a, b);
            dialog.dismiss();
            desktop.changed(true);
        });
    }

    private View colorField(String label, EditText hex) {
        LinearLayout row = horizontal();
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView field = text(label, 14, true);
        row.addView(field, rowWidth(130, 29));
        TextView sample = button("", false, () -> showColorPicker(label, hex));
        sample.setContentDescription("Escolher cor · " + label);
        row.addView(sample, rowWidth(48, 40));
        row.addView(hex, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Runnable update = () -> {
            String value = canonicalColor(hex.getText().toString());
            int color = NativeDesktopStore.validColor(value) ? Color.parseColor(value) : inset();
            sample.setBackground(desktop.buttonBackground(color, edge(), 8));
        };
        hex.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { update.run(); }
            @Override public void afterTextChanged(Editable value) {}
        });
        update.run();
        return row;
    }

    private void showColorPicker(String title, EditText field) {
        String value = canonicalColor(field.getText().toString());
        int color = NativeDesktopStore.validColor(value) ? Color.parseColor(value) : desktop.accentColor();
        int[] channels = {Color.red(color), Color.green(color), Color.blue(color)};
        int[] colors = {0xffdf5559, 0xff35954e, 0xff397fe9};
        String[] names = {"Vermelho", "Verde", "Azul"};
        LinearLayout content = inputPanel();
        View swatch = new View(ctx());
        android.graphics.drawable.GradientDrawable preview =
                (android.graphics.drawable.GradientDrawable) desktop.round(color, edge(), 9);
        swatch.setBackground(preview);
        content.addView(swatch, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
        for (int i = 0; i < names.length; i++) {
            final int channel = i;
            SeekBar bar = new SeekBar(ctx());
            bar.setMax(255);
            bar.setProgress(channels[channel]);
            bar.setContentDescription(names[channel]);
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(colors[channel]));
            bar.setThumbTintList(android.content.res.ColorStateList.valueOf(colors[channel]));
            TextView caption = text(names[channel] + "  " + channels[channel], 14, true);
            content.addView(caption, matchWrap());
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
                @Override public void onProgressChanged(SeekBar seekBar, int value, boolean fromUser) {
                    channels[channel] = value;
                    caption.setText(names[channel] + "  " + value);
                    preview.setColor(Color.rgb(channels[0], channels[1], channels[2]));
                }
            });
            content.addView(bar, matchWrap());
        }
        colorDialog = new AlertDialog.Builder(ctx()).setTitle(title).setView(content).setNegativeButton("Cancelar", null)
                .setPositiveButton("Usar", (dialog, which) -> field.setText(String.format(Locale.ROOT, "#%02x%02x%02x",
                        channels[0], channels[1], channels[2]))).show();
    }

    private static String canonicalColor(String input) {
        String value = input.trim().toLowerCase(Locale.ROOT);
        return value.startsWith("#") ? value : "#" + value;
    }

    private void flip(String key) {
        store.active().set(key, !store.active().config.optBoolean(key, true));
        desktop.changed(true);
    }

    private void wallpaper(LinearLayout body, int usableWidth) {
        LinearLayout tabs = appendRow(body);
        for (String[] source : new String[][]{{"bing", "Bing"}, {"curated", "Selecionados"}, {"web", "Pesquisa"}, {"favorites", "Favoritos"}}) {
            wallpaperTab(tabs, source[0], source[1]);
        }
        if (!store.active().wallpaperUrl("file").isEmpty()) wallpaperTab(tabs, "file", "Meu arquivo");
        if ("file".equals(wallpaperSource)) {
            NativeDesktopWallpaper.Entry local = desktop.savedWallpaper(store.active(), "file");
            if (local != null) {
                ImageView preview = new ImageView(ctx());
                preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
                preview.setBackground(desktop.round(tinted(), edge(), 9));
                preview.setClipToOutline(true);
                preview.setContentDescription("Papel de parede do arquivo local");
                body.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(145)));
                preview.post(() -> {
                    if (preview.isAttachedToWindow()) desktop.wallpaper.thumbnail(local, preview);
                });
            }
            addWideButton(appendRow(body), "Escolher outro arquivo…", false, () -> desktop.host.onAction("openWallpaperFile"));
            return;
        }
        if ("bing".equals(wallpaperSource)) {
            desktop.wallpaper.freshBing();
            LinearLayout options = appendRow(body);
            boolean daily = store.active().config.optBoolean("wallpaperAuto", true);
            if (daily) {
                TextView rotation = text("Rotação diária", 14, false);
                rotation.setTextColor(muted());
                rotation.setGravity(Gravity.CENTER);
                options.addView(rotation, new LinearLayout.LayoutParams(0, dp(44), 1f));
            } else addWideButton(options, "Imagem do dia", false, () -> {
                desktop.wallpaper.retryBing();
                desktop.dailyWallpaper();
            });
            addWideButton(options, "Aleatório ao iniciar", desktop.randomWallpaper(wallpaperSource), () -> desktop.toggleRandomWallpaper(wallpaperSource));
        } else if (!"web".equals(wallpaperSource)) {
            LinearLayout options = appendRow(body);
            addWideButton(options, "Aleatório ao iniciar", desktop.randomWallpaper(wallpaperSource), () -> desktop.toggleRandomWallpaper(wallpaperSource));
            addWideButton(options, "Escolher arquivo…", false, () -> desktop.host.onAction("openWallpaperFile"));
        }
        List<NativeDesktopWallpaper.Entry> entries = desktop.wallpaper.source(wallpaperSource);
        if ("web".equals(wallpaperSource)) {
            searchControls(body);
            if (!wallpaperSource.equals(store.active().wallpaperSource())
                    && desktop.savedWallpaper(store.active(), "web") != null) {
                addWideButton(appendRow(body), "Usar última imagem pesquisada", false,
                        () -> desktop.chooseWallpaperSource("web"));
            }
            entries = webEntries;
        }
        if (entries.isEmpty()) {
            if ("web".equals(wallpaperSource)) {
                if (!webLoading && webFailedPage == 0 && webPage > 0) {
                    note(body, webMore ? "Nenhuma imagem nesta página." : "Nenhum resultado disponível.");
                }
                webPagination(body);
                return;
            }
            if ("bing".equals(wallpaperSource) && desktop.wallpaper.loadingBing()) {
                note(body, "Buscando imagens…");
            } else if ("bing".equals(wallpaperSource)) {
                note(body, "Conecte-se à internet para carregar as imagens do Bing.");
                addWideButton(appendRow(body), "Tentar novamente", false, () -> {
                    desktop.wallpaper.retryBing();
                    refresh();
                });
            } else if ("favorites".equals(wallpaperSource)) note(body, "Toque na estrela de uma imagem para guardá-la aqui.");
            return;
        }
        if ("bing".equals(wallpaperSource) && desktop.wallpaper.loadingBing()) note(body, "Atualizando imagens…");
        final List<NativeDesktopWallpaper.Entry> choices = entries;
        final String source = wallpaperSource;
        String current = desktop.currentWallpaperUrl();
        LinearLayout gallery = createWallpaperGallery(body);
        int gap = dp(NativeDesktopEditorWallpaperGrid.GAP_DP);
        NativeDesktopEditorWallpaperGrid grid = new NativeDesktopEditorWallpaperGrid(
                usableWidth - gallery.getPaddingLeft() - gallery.getPaddingRight(),
                dp(NativeDesktopEditorWallpaperGrid.MIN_TILE_WIDTH_DP), gap);
        LinearLayout row = null;
        for (int i = 0; i < choices.size(); i++) {
            int column = i % grid.columns;
            if (column == 0) row = appendRow(gallery);
            NativeDesktopWallpaper.Entry entry = choices.get(i);
            boolean selected = entry.url.equals(current);
            final int index = i;
            FrameLayout tile = new FrameLayout(ctx());
            tile.setBackground(desktop.round(inset(), selected ? desktop.accentColor() : edge(), 12));
            tile.setPadding(dp(2), dp(2), dp(2), dp(2));
            tile.setClipToOutline(true);
            ImageView preview = new ImageView(ctx()) {
                private final Rect visible = new Rect();
                private final ViewTreeObserver.OnScrollChangedListener scrolled = this::loadVisibleImage;
                private boolean requested;

                @Override protected void onAttachedToWindow() {
                    super.onAttachedToWindow();
                    if (!requested) getViewTreeObserver().addOnScrollChangedListener(scrolled);
                }

                @Override protected void onDetachedFromWindow() {
                    getViewTreeObserver().removeOnScrollChangedListener(scrolled);
                    super.onDetachedFromWindow();
                }

                @Override protected void onDraw(Canvas canvas) {
                    super.onDraw(canvas);
                    loadVisibleImage();
                }

                private void loadVisibleImage() {
                    if (requested || !getLocalVisibleRect(visible)) return;
                    requested = true;
                    getViewTreeObserver().removeOnScrollChangedListener(scrolled);
                    post(() -> {
                        if (isAttachedToWindow()) desktop.wallpaper.thumbnail(entry, this);
                    });
                }
            };
            preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
            preview.setContentDescription(entry.title.isEmpty() ? "Imagem " + (i + 1) : entry.title);
            preview.setSelected(selected);
            preview.setOnClickListener(v -> desktop.useWallpaper(source, choices, index));
            preview.setOnLongClickListener(v -> {
                desktop.favorite(entry);
                return true;
            });
            tile.addView(preview, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            TextView star = button("", false, () -> desktop.favorite(entry));
            star.setTag(favoriteStarTag(entry.url));
            updateFavoriteStar(star, entry.url);
            star.setBackground(desktop.buttonBackground(0xcd10181d, 0x35ffffff, 8));
            FrameLayout.LayoutParams starSize = new FrameLayout.LayoutParams(dp(44), dp(37), Gravity.TOP | Gravity.RIGHT);
            starSize.setMargins(0, dp(5), dp(5), 0);
            tile.addView(star, starSize);
            String date = entry.dateLabel();
            if (!date.isEmpty()) {
                TextView day = text(date, 11, true);
                day.setTextColor(Color.WHITE);
                day.setBackground(desktop.round(0xca10181d, 0x35ffffff, 8));
                day.setGravity(Gravity.CENTER);
                FrameLayout.LayoutParams stamp = new FrameLayout.LayoutParams(dp(56), dp(24), Gravity.TOP | Gravity.LEFT);
                stamp.setMargins(dp(5), dp(5), 0, 0);
                tile.addView(day, stamp);
            }
            if (selected) {
                TextView active = text("Em uso", 10, true);
                active.setTextColor(Color.WHITE);
                active.setBackground(desktop.round(0xca10181d, 0x35ffffff, 8));
                active.setGravity(Gravity.CENTER);
                FrameLayout.LayoutParams pill = new FrameLayout.LayoutParams(dp(56), dp(24), Gravity.BOTTOM | Gravity.LEFT);
                pill.setMargins(dp(5), 0, 0, dp(5));
                tile.addView(active, pill);
            }
            LinearLayout.LayoutParams dims = new LinearLayout.LayoutParams(grid.tileWidth, grid.tileHeight);
            dims.setMargins(column == 0 ? 0 : gap, 0, 0, gap);
            row.addView(tile, dims);
        }
        if ("web".equals(source)) webPagination(body);
    }

    private LinearLayout createWallpaperGallery(LinearLayout body) {
        ScrollView gallery = new ScrollView(ctx()) {
            private final int maximumHeight = dp(NativeDesktopEditorWallpaperGrid.VIEWPORT_HEIGHT_DP);

            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int height = MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED
                        ? maximumHeight : Math.min(maximumHeight, MeasureSpec.getSize(heightSpec));
                super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.AT_MOST));
            }

            @Override public boolean dispatchTouchEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN
                        && (canScrollVertically(-1) || canScrollVertically(1))) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                return super.dispatchTouchEvent(event);
            }
        };
        gallery.setVerticalScrollBarEnabled(false);
        wallpaperGallery = gallery;
        LinearLayout tiles = vertical();
        tiles.setPadding(dp(4), dp(2), dp(4), dp(4));
        gallery.addView(tiles, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        body.addView(gallery, matchWrap());
        int offset = rememberedGalleryScroll;
        if (offset > 0) gallery.post(() -> {
            if (wallpaperGallery == gallery) gallery.scrollTo(0, offset);
        });
        return tiles;
    }

    private void wallpaperTab(LinearLayout row, String source, String label) {
        addWideButton(row, label, source.equals(wallpaperSource), () -> {
            if (wallpaperSource.equals(source)) return;
            wallpaperSource = source;
            rememberedScroll = 0;
            rememberedGalleryScroll = 0;
            if (panelScroll != null) panelScroll.scrollTo(0, 0);
            if (wallpaperGallery != null) wallpaperGallery.scrollTo(0, 0);
            if (source.equals(store.active().wallpaperSource()) || "web".equals(source)) draw(false);
            else desktop.chooseWallpaperSource(source);
        });
    }

    void onLocalWallpaperSelected() {
        if (!showsWallpaper()) return;
        wallpaperSource = "file";
        rememberedScroll = 0;
        rememberedGalleryScroll = 0;
        if (panelScroll != null) panelScroll.scrollTo(0, 0);
        if (wallpaperGallery != null) wallpaperGallery.scrollTo(0, 0);
    }

    private void wallpaperFooter(LinearLayout container) {
        LinearLayout footer = horizontal();
        footer.setGravity(Gravity.CENTER_VERTICAL);
        NativeDesktopWallpaper.Entry current = desktop.wallpaperEntry(store.active());
        String description = current == null ? "" : current.creditLabel();
        if (!description.isEmpty()) {
            TextView attribution = text(description, 12, false);
            attribution.setTextColor(muted());
            attribution.setMaxLines(2);
            attribution.setEllipsize(TextUtils.TruncateAt.END);
            footer.addView(attribution, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        } else footer.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
        footer.addView(button("OK", true, this::back), rowWidth(72, 40));
        container.addView(footer, matchWrap());
    }

    void onFavoriteChanged(String url, boolean activeImageChanged) {
        if (!showsWallpaper()) return;
        if (activeImageChanged || "favorites".equals(wallpaperSource)) refresh();
        else {
            View star = layer.findViewWithTag(favoriteStarTag(url));
            if (star instanceof TextView) updateFavoriteStar((TextView) star, url);
        }
    }

    private static String favoriteStarTag(String url) { return "wallpaper-star:" + url; }

    private void updateFavoriteStar(TextView star, String url) {
        boolean favorite = desktop.wallpaper.favorite(url);
        star.setText(favorite ? "★" : "☆");
        star.setTextColor(favorite ? 0xfff6d082 : Color.WHITE);
        star.setContentDescription(favorite ? "Remover dos favoritos" : "Adicionar aos favoritos");
    }

    private void webPagination(LinearLayout body) {
        if (webLoading) note(body, "Buscando imagens…");
        else if (webFailedPage > 0) {
            note(body, "Não foi possível carregar os resultados do Wallhaven.");
            addWideButton(appendRow(body), "Tentar novamente", false, () -> search(wallpaperQuery, webFailedPage));
        } else if (webMore) {
            addWideButton(appendRow(body), "Mais imagens", false, () -> search(wallpaperQuery, webPage + 1));
        }
    }

    void onBingFeedChanged() {
        if (isDesktopStrip() || APPEARANCE.equals(screen) || showsWallpaper() && "bing".equals(wallpaperSource)) refresh();
    }

    private void searchControls(LinearLayout body) {
        LinearLayout line = appendRow(body);
        EditText query = editText("Buscar no Wallhaven");
        query.setText(wallpaperQuery);
        query.setSingleLine(true);
        query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        query.setPadding(dp(10), 0, dp(10), 0);
        query.setTextColor(ink());
        query.setHintTextColor(muted());
        query.setBackground(desktop.round(inset(), edge(), 9));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(43), 1f);
        size.setMargins(dp(4), dp(4), dp(4), dp(4));
        line.addView(query, size);
        Runnable submit = () -> {
            String value = query.getText().toString().trim();
            InputMethodManager ime = (InputMethodManager) ctx().getSystemService(Context.INPUT_METHOD_SERVICE);
            if (ime != null) ime.hideSoftInputFromWindow(query.getWindowToken(), 0);
            search(value, 1);
        };
        query.setOnEditorActionListener((v, action, event) -> {
            if (action != EditorInfo.IME_ACTION_SEARCH) return false;
            submit.run();
            return true;
        });
        addButton(line, "Buscar", false, submit).setEnabled(!webLoading);
    }

    private void search(String query, int page) {
        if (webLoading) return;
        wallpaperQuery = query;
        if (page == 1) {
            rememberedScroll = 0;
            rememberedGalleryScroll = 0;
            webPage = 0;
            webMore = false;
            webEntries = Collections.emptyList();
        } else rememberPanelScroll();
        webFailedPage = 0;
        webLoading = true;
        int request = ++searchRequest;
        draw(false);
        desktop.wallpaper.find(query, page, result -> {
            if (request != searchRequest || !WALLPAPER.equals(screen)) return;
            webLoading = false;
            if (result == null) webFailedPage = page;
            else {
                webPage = page;
                webMore = result.more;
                webEntries = NativeDesktopWallpaper.appendSearchEntries(webEntries, result.entries);
            }
            if ("web".equals(wallpaperSource)) refresh();
        });
    }

    private void clocks(LinearLayout body) {
        LinearLayout scope = appendRow(body);
        addWideButton(scope, "Widget", !clockRail, () -> { clockRail = false; refresh(); });
        addWideButton(scope, "Card inferior", clockRail, () -> { clockRail = true; refresh(); });
        JSONObject config = clockRail ? store.active().bottomClock : store.active().widgetClock;
        String faceKey = clockRail ? "face" : "style";
        LinearLayout gallery = appendRow(body);
        for (int i = 0; i < FACES.length; i++) {
            String face = FACES[i];
            boolean selected = face.equals(config.optString(faceKey));
            JSONObject sample = NativeDesktopStore.copy(config);
            put(sample, faceKey, face);
            LinearLayout entry = vertical();
            entry.setBackground(desktop.buttonBackground(selected ? tinted() : inset(), selected ? desktop.accentColor() : edge(), 12));
            entry.setPadding(dp(4), dp(4), dp(4), dp(2));
            entry.setFocusable(true);
            entry.setSelected(selected);
            entry.setOnClickListener(v -> {
                put(config, faceKey, face);
                close();
                desktop.changed(!clockRail);
            });
            NativeDesktopClock clock = new NativeDesktopClock(ctx(), sample, clockRail, desktop.isLightTheme(), desktop.accentColor());
            entry.addView(clock, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
            TextView label = text(FACE_LABELS[i], 12, true);
            label.setGravity(Gravity.CENTER);
            entry.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(22)));
            TextView hint = text(FACE_HINTS[i], 10, false);
            hint.setGravity(Gravity.CENTER);
            hint.setTextColor(muted());
            hint.setMaxLines(2);
            hint.setEllipsize(TextUtils.TruncateAt.END);
            entry.addView(hint, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(30)));
            LinearLayout.LayoutParams dims = new LinearLayout.LayoutParams(0, dp(144), 1f);
            dims.setMargins(dp(3), dp(4), dp(3), dp(4));
            gallery.addView(entry, dims);
        }
        section(body, "Formato da hora");
        clockChoice(body, config, "hourFormat", new String[]{"Sistema", "24 h", "12 h"}, new String[]{"system", "24", "12"});
        if (clockRail) {
            String face = config.optString("face");
            switch (face) {
                case "meridian":
                    section(body, "Marcas do mostrador");
                    clockChoice(body, config, "dialMarks", new String[]{"Índices", "Simples"}, new String[]{"index", "plain"});
                    break;
                case "split":
                    section(body, "Placas dos dígitos");
                    clockChoice(body, config, "splitPlates", new String[]{"Fosco", "Liso"}, new String[]{"frost", "flat"});
                    break;
                case "date-spine":
                    section(body, "Formato da data");
                    clockChoice(body, config, "dateSpineFormat", new String[]{"Nome do mês", "Numérico"}, new String[]{"month-name", "numeric"});
                    break;
                default:
                    section(body, "Texto da data");
                    clockChoice(body, config, "dateWording", new String[]{"Curto", "Longo"}, new String[]{"short", "long"});
                    break;
            }
        }
        note(body, java.util.TimeZone.getDefault().getDisplayName());
        LinearLayout actions = appendRow(body);
        addWideButton(actions, "Desfazer alterações", false, () -> {
            restoreClock(store.active().widgetClock, clockUndoWidget);
            restoreClock(store.active().bottomClock, clockUndoRail);
            desktop.changed(true);
        });
        addWideButton(actions, "Concluído", true, this::close);
    }

    private void restoreClock(JSONObject target, JSONObject undo) {
        if (undo == null) return;
        java.util.Iterator<String> keys = undo.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            put(target, key, undo.opt(key));
        }
    }

    private void clockChoice(LinearLayout body, JSONObject config, String key, String[] labels, String[] choices) {
        LinearLayout row = appendRow(body);
        for (int i = 0; i < choices.length; i++) {
            String choice = choices[i];
            addWideButton(row, labels[i], choice.equals(config.optString(key)), () -> clockOption(config, key, choice));
        }
    }

    private void clockOption(JSONObject config, String key, String value) {
        put(config, key, value);
        desktop.changed(!clockRail);
    }

    private void toggle(LinearLayout column, String label, boolean on, Runnable action) {
        TextView value = addWideButton(appendRow(column), label + (on ? "   ●" : "   ○"), on, action);
        value.setContentDescription(label + (on ? ", ativado" : ", desativado"));
        value.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
    }

    private TextView addAccent(LinearLayout row, String label, int color, boolean selected, Runnable action) {
        TextView swatch = addWideButton(row, color == Color.TRANSPARENT ? "+" : selected ? "✓" : "", selected, action);
        int channel = (Color.red(color) * 21 + Color.green(color) * 72 + Color.blue(color) * 7) / 100;
        swatch.setContentDescription(label);
        swatch.setTextColor(color == Color.TRANSPARENT ? ink() : channel > 148 ? 0xff10202a : Color.WHITE);
        if (color != Color.TRANSPARENT) swatch.setBackground(desktop.buttonBackground(color, selected ? ink() : edge(), 10));
        return swatch;
    }

    private final class DeskPreview extends View {
        private final NativeDesktopStore.Desktop desk;
        private final boolean light;
        private final boolean night;
        private final int background;
        private final int vignette;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF screenBounds = new RectF();
        private final RectF rect = new RectF();
        private final Path clip = new Path();
        private final Rect source = new Rect();
        private final Rect board = desktop.boardBounds();
        private final int viewportWidth = Math.max(1, desktop.getWidth());
        private final int viewportHeight = Math.max(1, desktop.getHeight());
        private final int[] gap;
        private final String photoKey;
        private Bitmap wallpaperImage;
        private Bitmap stockCar;
        private ScenePhoto carPhoto;
        private Shader backdrop;

        DeskPreview(NativeDesktopStore.Desktop desk, String appearance) {
            super(ctx());
            this.desk = desk;
            night = desktop.effectiveNight();
            gap = NativeDesktopStore.carColumns(desk.widgetsEnabled ? desk.widgets : Collections.emptyList());
            NativeDesktopWallpaper.Entry wallpaper = desktop.wallpaperEntry(desk);
            Boolean bright = "auto".equals(desk.theme()) && "wallpaper".equals(desk.fill())
                    ? desktop.wallpaper.bright(wallpaper) : null;
            light = store.lightTheme(desk.theme(), desk.fill(), night, bright);
            JSONObject shading = store.options.optJSONObject("vignette");
            background = NativeAppearance.background(desktop.preference(night ? "nightBg" : "dayBg", ""), night);
            vignette = NativeAppearance.edge(background, shading == null ? "#000000" : shading.optString("color", "#000000"),
                    shading == null ? 30 : shading.optInt("intensity", 30));
            photoKey = photoSignature(desk.id + '|' + appearance + '|' + desk.config + '|' + board.toShortString()
                    + '|' + night + '|' + viewportWidth + 'x' + viewportHeight + '|' + gap[0] + '/' + gap[1]);
            ScenePhoto cached = desktopPhotos.get(desk.id);
            carPhoto = captureAllowed() && cached != null && photoKey.equals(cached.key) ? cached : null;
            paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            paint.setFilterBitmap(true);
            post(() -> {
                if (!isAttachedToWindow()) return;
                if (!"car".equals(desk.fill()) && wallpaper != null) {
                    desktop.wallpaper.previewBitmap(wallpaper.thumbnail, image -> {
                        wallpaperImage = image;
                        if (isAttachedToWindow()) invalidateComposition();
                    });
                }
                if (carPhoto == null && !"wallpaper".equals(desk.fill())) {
                    desktop.wallpaper.previewBitmap("assets/power/car.webp", image -> {
                        stockCar = image;
                        if (isAttachedToWindow()) invalidateComposition();
                    });
                }
            });
        }

        boolean captureAllowed() {
            return !"wallpaper".equals(desk.fill()) && !"true".equals(desktop.preference("camOrbitEnabled", "false"))
                    && !"true".equals(desktop.preference("camCycleEnabled", "false"));
        }

        void invalidateComposition() {
            invalidate();
            if (focusedBackdrop != null && focusedBackdrop.preview == this) focusedBackdrop.invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
            if (w <= 0 || h <= 0) return;
            float scale = Math.min(w / (float) viewportWidth, h / (float) viewportHeight);
            float fittedWidth = viewportWidth * scale;
            float fittedHeight = viewportHeight * scale;
            screenBounds.set((w - fittedWidth) / 2, (h - fittedHeight) / 2,
                    (w + fittedWidth) / 2, (h + fittedHeight) / 2);
            clip.reset();
            clip.addRoundRect(screenBounds, dp(9), dp(9), Path.Direction.CW);
            backdrop = new RadialGradient(0, 0, 1, background, vignette, Shader.TileMode.CLAMP);
            Matrix transform = new Matrix();
            transform.setScale(fittedWidth * .5f, fittedHeight * .5f);
            transform.postTranslate(screenBounds.centerX(), screenBounds.centerY());
            backdrop.setLocalMatrix(transform);
        }

        @Override protected void onDraw(Canvas canvas) {
            if (screenBounds.isEmpty()) return;
            canvas.save();
            canvas.clipPath(clip);
            drawPreview(canvas, false);
            canvas.restore();
        }

        private void drawPreview(Canvas canvas, boolean large) {
            float w = screenBounds.width();
            float h = screenBounds.height();
            paint.setColor(Color.WHITE);
            paint.setShader(backdrop);
            canvas.drawRect(screenBounds, paint);
            paint.setShader(null);
            if (wallpaperImage != null) {
                int width = wallpaperImage.getWidth();
                int height = wallpaperImage.getHeight();
                int cropW = Math.min(width, Math.round(height * w / h));
                int cropH = Math.min(height, Math.round(width * h / w));
                source.set((width - cropW) / 2, (height - cropH) / 2, (width + cropW) / 2, (height + cropH) / 2);
                paint.setColor(Color.WHITE);
                canvas.drawBitmap(wallpaperImage, source, screenBounds, paint);
            }
            if (carPhoto != null) {
                NativeDesktopThumbnail crop = carPhoto.crop;
                rect.set(screenBounds.left + w * crop.relativeLeft, screenBounds.top + h * crop.relativeTop,
                        screenBounds.left + w * crop.relativeRight, screenBounds.top + h * crop.relativeBottom);
                paint.setColor(Color.WHITE);
                canvas.drawBitmap(carPhoto.bitmap, null, rect, paint);
            } else if (!"wallpaper".equals(desk.fill()) && (!large || stockCar != null)) {
                drawStockCar(canvas);
            }
            if (desk.widgetsEnabled) for (NativeDesktopStore.Widget widget : desk.widgets) {
                desktop.cellBounds(widget.x, widget.y, widget.size.w, widget.size.h, source);
                rect.set(mapX(source.left), mapY(source.top), mapX(source.right), mapY(source.bottom));
                paint.setColor(light ? 0xe0f8fafc : 0xcc0e141b);
                canvas.drawRoundRect(rect, dp(3), dp(3), paint);
                NativeDesktopStore.Kind kind = NativeDesktopStore.WIDGETS.get(widget.type);
                if (kind != null && !large) drawWidgetLabel(canvas, kind.name);
            }
            float railW = Math.min(w * .85f, desk.cards.size() * w * .07f);
            if (railW > 0) {
                float left = screenBounds.left + w * .04f;
                paint.setColor(light ? 0xa0f8fafc : 0xa00e141b);
                canvas.drawRoundRect(left, screenBounds.top + h * .88f, left + railW, screenBounds.top + h * .94f,
                        dp(2), dp(2), paint);
            }
        }

        private float mapX(float x) { return screenBounds.left + x * screenBounds.width() / viewportWidth; }
        private float mapY(float y) { return screenBounds.top + y * screenBounds.height() / viewportHeight; }

        private void drawStockCar(Canvas canvas) {
            float stepX = (board.width() + dp(8)) / (float) COLUMNS;
            float left = gap[0] == 0 ? 0 : board.left + gap[0] * stepX - dp(4);
            float right = gap[1] == COLUMNS ? viewportWidth : board.left + gap[1] * stepX - dp(4);
            float width = Math.min(Math.max(dp(30), right - left) * .8f, board.height() * .62f * 2.3f);
            float cx = (left + right) / 2f;
            float cy = board.top + board.height() * .55f;
            float height = width * (stockCar == null ? 1 / 2.3f : stockCar.getHeight() / (float) stockCar.getWidth());
            rect.set(mapX(cx - width / 2f), mapY(cy - height / 2f), mapX(cx + width / 2f), mapY(cy + height / 2f));
            if (stockCar == null) {
                paint.setColor(0xff728493);
                canvas.drawRoundRect(rect, dp(3), dp(3), paint);
            } else {
                paint.setColor(Color.WHITE);
                canvas.drawBitmap(stockCar, null, rect, paint);
            }
        }

        private void drawWidgetLabel(Canvas canvas, String label) {
            float textSize = Math.min(dp(8), rect.height() * .29f);
            if (textSize < dp(5) || rect.width() < dp(15)) return;
            paint.setColor(light ? 0xff1c2733 : 0xffe8eef3);
            paint.setTextSize(textSize);
            int length = paint.breakText(label, true, rect.width() - dp(5), null);
            canvas.drawText(label, 0, length, rect.left + dp(3), rect.bottom - dp(2), paint);
        }
    }

    private Context ctx() { return desktop.getContext(); }
    private int dp(float value) { return desktop.dp(value); }
    private int ink() { return desktop.isLightTheme() ? 0xff172632 : 0xffeaf2f8; }
    private int muted() { return desktop.isLightTheme() ? 0xff4e6170 : 0xffa5b5c2; }
    private int fill() { return desktop.isLightTheme() ? 0xfff2f6f8 : 0xff17212b; }
    private int edge() { return desktop.isLightTheme() ? 0x32202c40 : 0x2dffffff; }
    private int inset() { return desktop.isLightTheme() ? 0xffe6edf1 : 0xff202d38; }
    private int tinted() { return (desktop.accentColor() & 0x00ffffff) | 0x40000000; }

    private void noteToast(CharSequence content) {
        Toast.makeText(ctx(), content, Toast.LENGTH_SHORT).show();
    }

    private void note(LinearLayout body, String value) {
        TextView note = text(value, 14, false);
        note.setTextColor(muted());
        note.setPadding(dp(4), dp(7), dp(4), dp(7));
        body.addView(note, matchWrap());
    }

    private void section(LinearLayout body, String value) {
        TextView header = text(value, 14, true);
        header.setTextColor(muted());
        header.setPadding(dp(4), dp(9), dp(4), dp(1));
        body.addView(header, matchWrap());
    }

    private LinearLayout inputPanel(EditText... fields) {
        LinearLayout panel = vertical();
        panel.setPadding(dp(22), dp(6), dp(22), dp(4));
        for (EditText field : fields) panel.addView(field, matchWrap());
        return panel;
    }

    private EditText editText(String hint) {
        EditText text = new EditText(ctx());
        text.setHint(hint);
        text.setTextSize(16);
        text.setSingleLine(true);
        text.setInputType(InputType.TYPE_CLASS_TEXT);
        return text;
    }

    private TextView text(String value, float size, boolean bold) {
        TextView text = new TextView(ctx());
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(ink());
        text.setIncludeFontPadding(false);
        text.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", Typeface.NORMAL));
        return text;
    }

    private TextView button(String value, boolean selected, Runnable action) {
        TextView button = text(value, 14, true);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(8), dp(3), dp(8), dp(3));
        button.setBackground(desktop.buttonBackground(selected ? tinted() : inset(), selected ? desktop.accentColor() : edge(), 10));
        button.setOnClickListener(v -> action.run());
        button.setFocusable(true);
        return button;
    }

    private TextView addButton(LinearLayout row, String label, boolean selected, Runnable action) {
        TextView button = button(label, selected, action);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(37));
        size.setMargins(dp(4), dp(3), dp(4), dp(3));
        row.addView(button, size);
        return button;
    }

    private TextView addWideButton(LinearLayout row, String label, boolean selected, Runnable action) {
        TextView button = button(label, selected, action);
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(44), 1f);
        size.setMargins(dp(3), dp(4), dp(3), dp(4));
        row.addView(button, size);
        return button;
    }

    private void completeRow(LinearLayout row, int items) {
        int remainder = items % 3;
        if (row == null || remainder == 0) return;
        for (int i = remainder; i < 3; i++) {
            LinearLayout.LayoutParams cell = new LinearLayout.LayoutParams(0, 1, 1);
            cell.setMargins(dp(3), 0, dp(3), 0);
            row.addView(new View(ctx()), cell);
        }
    }

    private LinearLayout appendRow(LinearLayout container) {
        LinearLayout row = horizontal();
        container.addView(row, matchWrap());
        return row;
    }

    private LinearLayout horizontal() {
        LinearLayout row = new LinearLayout(ctx());
        row.setOrientation(LinearLayout.HORIZONTAL);
        return row;
    }

    private LinearLayout vertical() {
        LinearLayout column = new LinearLayout(ctx());
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private FrameLayout.LayoutParams at(int left, int top, int width, int height) {
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(Math.max(1, width), Math.max(1, height));
        params.leftMargin = left;
        params.topMargin = top;
        return params;
    }

    private LinearLayout.LayoutParams matchWrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    private LinearLayout.LayoutParams rowWidth(int width, int height) {
        return new LinearLayout.LayoutParams(dp(width), dp(height));
    }
}
