package com.havalh6.viewer;

import android.Manifest;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.Uri;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.function.BooleanSupplier;

/** Exercises the real desktop against local fixtures in a window on the preview activity. */
final class NativeWallpaperCheck implements NativeDesktopView.Host {
    private static final String TODAY = "assets/backgrounds/wallhaven-3kkrj9.jpg";
    private static final String ARCHIVE = "assets/backgrounds/wallhaven-0jxevy.jpg";
    private static final String FAVORITE = "assets/backgrounds/wallhaven-47j39o.jpg";
    private static final String CONTRAST = "assets/backgrounds/wallhaven-4gvpk7.jpg";
    private static final String SEARCH = "assets/backgrounds/wallhaven-483k3k.jpg";
    private static final Uri LOCAL = Uri.parse("content://com.havalh6.viewer.test.wallpaper/document/local");

    private final NativeBenchmark test;
    private final MainActivity activity;
    private final String prefName = "wallpaper-check-" + UUID.randomUUID();
    private final SharedPreferences prefs;
    private FrameLayout window;
    private NativeDesktopView desktop;
    private ImageView background;
    private int commits;
    private boolean railHidden;

    private NativeWallpaperCheck(NativeBenchmark test, MainActivity activity) {
        this.test = test;
        this.activity = activity;
        prefs = activity.getSharedPreferences(prefName, Context.MODE_PRIVATE);
    }

    static void verify(NativeBenchmark test, MainActivity activity, NativeHome home) throws Exception {
        NativeWallpaperCheck check = new NativeWallpaperCheck(test, activity);
        String liveDesktop = check.ui(() -> home.desktop.store.active().id);
        try {
            check.seed();
            check.mount();
            check.wallpaperPicker();
            check.desktopNavigation();
        } finally {
            check.close();
            require(liveDesktop.equals(check.ui(() -> home.desktop.store.active().id)), "Fixture changed the live desktop");
        }
    }

    private void seed() throws Exception {
        String today = new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date());
        JSONArray feed = new JSONArray().put(image(TODAY, "Fixture Bing Hoje", today))
                .put(image(ARCHIVE, "Fixture Bing Histórico", ""));
        JSONArray favorites = new JSONArray().put(image(ARCHIVE, "Favorito A", ""))
                .put(image(FAVORITE, "Favorito B", ""));
        JSONObject focus = area("fix-0", "Área Inicial").put("wallpaperSource", "bing")
                .put("wallpaperIdx", 1).put("wallpaperAuto", false).put("nativeWallpaperUrl", ARCHIVE)
                .put("wallpaperFavoritesIdx", 1).put("wallpaperWebUrl", SEARCH)
                .put("nativeWallpaperCuratedUrl", CONTRAST).put("widgetThemeMode", "auto");
        JSONObject clock = new JSONObject().put("type", "clock").put("id", "fixture-clock")
                .put("x", 0).put("y", 0).put("w", 1).put("h", 1);
        JSONObject left = new JSONObject().put("use", "widgets").put("items", new JSONArray().put(clock));
        JSONObject last = area("fix-3", "Área Oeste").put("widgetLayout", new JSONObject().put("version", 2)
                .put("appCar", new JSONObject().put("left", left)));
        JSONObject store = new JSONObject().put("version", 5).put("activeIndex", 0)
                .put("desktops", new JSONArray().put(focus).put(area("fix-1", "Área Norte"))
                        .put(area("fix-2", "Área Leste")).put(last))
                .put("legacyKeys", new JSONObject().put("h6_wallpaper_favorites_v1", favorites.toString()));
        require(prefs.edit().putString("store", store.toString()).putString("wallpaperFeed", feed.toString())
                .putString("wallpaperFeedDay", today).putLong("wallpaperFeedTimestamp", System.currentTimeMillis()).commit(),
                "Could not seed isolated wallpaper settings");
    }

    private static JSONObject area(String id, String name) throws Exception {
        return new JSONObject().put("id", id).put("name", name).put("centerFill", "wallpaper")
                .put("wallpaperSource", "curated");
    }

    private static JSONObject image(String url, String title, String date) throws Exception {
        return new JSONObject().put("url", url).put("thumbnail", url).put("title", title).put("date", date);
    }

    private void mount() {
        ui(() -> {
            Context context = new ContextWrapper(activity) {
                @Override public SharedPreferences getSharedPreferences(String name, int mode) {
                    return prefs;
                }
                @Override public int checkSelfPermission(String permission) {
                    return Manifest.permission.WRITE_EXTERNAL_STORAGE.equals(permission)
                            ? PackageManager.PERMISSION_DENIED : super.checkSelfPermission(permission);
                }
            };
            window = new FrameLayout(context);
            window.setBackgroundColor(Color.BLACK);
            background = new ImageView(context);
            desktop = new NativeDesktopView(context, this);
            window.addView(background, full());
            window.addView(desktop, full());
            activity.getWindow().addContentView(window, full());
            return null;
        });
        await("Desktop was not laid out", () -> desktop.getWidth() > 0 && desktop.isShown());
        ui(() -> {
            desktop.setWallpaperTarget(background);
            desktop.onResume();
            return null;
        });
    }

    private void wallpaperPicker() throws Exception {
        await("Cached archive wallpaper did not draw", () -> wallpaperFingerprint() != 0);
        int archived = ui(this::wallpaperFingerprint);
        ui(() -> desktop.handleDockCommand("configureWallpaper"));
        click("Selecionados");
        expectWallpaper("curated", CONTRAST);
        await("The curated wallpaper should use the light widget theme", () -> {
            NativeDesktopWallpaper.Entry selected = desktop.wallpaperEntry(desktop.store.active());
            return desktop.wallpaper.blurred(selected, desktop.getWidth()) != null
                    && Boolean.FALSE.equals(desktop.wallpaper.bright(selected)) && desktop.isLightTheme();
        });
        click("Bing");
        expectWallpaper("bing", ARCHIVE);
        await("Returning to Bing did not repaint the archived image", () -> wallpaperFingerprint() == archived);

        click("Fixture Bing Hoje");
        expectWallpaper("bing", TODAY);
        await("The current wallpaper did not draw", () -> {
            int pixels = wallpaperFingerprint();
            return pixels != 0 && pixels != archived;
        });
        require(ui(() -> desktop.store.active().config.optBoolean("wallpaperAuto")
                        && desktop.store.active().wallpaperUrl("bing").isEmpty()
                        && label(desktop, "Rotação diária", false) != null),
                "Choosing Hoje pinned the current image instead of enabling daily rotation");

        click("Favoritos");
        expectWallpaper("favorites", FAVORITE);
        click("Bing");
        hold("Fixture Bing Histórico");
        click("Favoritos");
        expectWallpaper("favorites", FAVORITE);
        require(ui(() -> label(desktop, "Favorito A", true) == null), "Removed favorite is still in the gallery");

        click("Pesquisa");
        click("Usar última imagem pesquisada");
        expectWallpaper("web", SEARCH);
        ui(() -> {
            desktop.setWallpaperUri(LOCAL);
            return null;
        });
        expectWallpaper("file", LOCAL.toString());
        require(ui(() -> label(desktop, "Papel de parede do arquivo local", false) != null),
                "The selected document did not open in the file tab");
        click("Selecionados");
        expectSource("curated");
        click("Meu arquivo");
        expectWallpaper("file", LOCAL.toString());

        ui(() -> {
            desktop.saveState();
            return null;
        });
        NativeDesktopStore restored = new NativeDesktopStore(prefs.getString("store", ""), "", "");
        require(LOCAL.toString().equals(restored.active().wallpaperUrl("file"))
                        && SEARCH.equals(restored.active().wallpaperUrl("web"))
                        && FAVORITE.equals(restored.active().wallpaperUrl("favorites"))
                        && restored.active().config.optBoolean("wallpaperAuto"),
                "Saved settings lost a source selection");
        ui(() -> desktop.handleDockCommand("closeDesktopStudio"));
    }

    private void desktopNavigation() {
        ui(() -> desktop.handleDockCommand("openDesktopStudio"));
        click("Abrir área Área Norte");
        await("Studio did not open the selected area", () -> desktop.currentIndex() == 1 && !desktop.isPaging());

        ui(() -> desktop.handleDockCommand("previousDesktop"));
        await("Previous did not return to the first area", () -> desktop.currentIndex() == 0 && !desktop.isPaging());
        ui(() -> {
            int before = commits;
            desktop.switchDesktop(3);
            if (ValueAnimator.areAnimatorsEnabled()) {
                View incoming = label(desktop, "Relógio", true);
                require(desktop.isPaging() && incoming != null
                                && ((View) incoming.getParent()).getTranslationX() < 0,
                        "The last area did not enter from the previous (shortest) side");
                desktop.switchDesktop(1);
                require(commits == before + 1, "A second command interrupted the running animation");
            }
            return null;
        });
        await("Slide did not finish on the last area", () -> desktop.currentIndex() == 3 && !desktop.isPaging());
        checkWidgetFeedback();

        swipe(true);
        await("Canceled drag selected another desktop", () -> desktop.currentIndex() == 3 && !desktop.isPaging());
        swipe(false);
        await("Leftward drag did not wrap from the last to the first area",
                () -> desktop.currentIndex() == 0 && !desktop.isPaging());
        require(!ui(() -> railHidden), "Desktop switch left the rail hidden");
    }

    private void checkWidgetFeedback() {
        View clock = ui(() -> label(desktop, "Relógio", true));
        require(clock != null, "Clock was detached from its desktop");
        ui(() -> {
            require(clock.getBackground() instanceof NativeDesktopWallpaper.WidgetFrame && clock.getClipToOutline(),
                    "Clock lost its rounded wallpaper layer");
            desktop.dimWidgets(1);
            require(Math.abs(clock.getAlpha() - .45f) < .01f && clock.getForeground().getAlpha() == 148,
                    "Focus did not shade the clock");
            desktop.dimWidgets(0);
            require(clock.getAlpha() == 1 && clock.getForeground().getAlpha() == 0,
                    "Dismissal left the clock shaded");
            int border = borderPixel(clock);
            clock.setPressed(true);
            require(borderPixel(clock) != border, "Press did not highlight the widget border");
            return null;
        });
        await("Clock did not react to press", () -> Math.abs(clock.getScaleX() - .987f) < .001f);
        ui(() -> {
            int pressedBorder = borderPixel(clock);
            clock.setPressed(false);
            require(borderPixel(clock) != pressedBorder, "Release left the widget border highlighted");
            return null;
        });
        await("Clock stayed pressed", () -> clock.getScaleX() == 1 && clock.getScaleY() == 1);
    }

    private static int borderPixel(View widget) {
        Bitmap pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(pixel);
            canvas.translate(-widget.getWidth() / 2f, 0f);
            widget.getBackground().draw(canvas);
            return pixel.getPixel(0, 0);
        } finally {
            pixel.recycle();
        }
    }

    private void swipe(boolean cancel) {
        ui(() -> {
            long down = SystemClock.uptimeMillis();
            float width = desktop.getWidth();
            float x = width * .76f;
            float y = desktop.boardBounds().exactCenterY();
            pointer(down, MotionEvent.ACTION_DOWN, x, y);
            pointer(down, MotionEvent.ACTION_MOVE, x - width * .12f, y);
            require(desktop.isPaging(), "Horizontal drag did not arm paging");
            if (cancel) pointer(down, MotionEvent.ACTION_CANCEL, x - width * .12f, y);
            else {
                pointer(down, MotionEvent.ACTION_MOVE, x - width * .42f, y);
                pointer(down, MotionEvent.ACTION_UP, x - width * .42f, y);
            }
            return null;
        });
    }

    private void pointer(long down, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0);
        try { window.dispatchTouchEvent(event); }
        finally { event.recycle(); }
    }

    private int wallpaperFingerprint() {
        if (!background.isShown() || background.getAlpha() < .99f || background.getWidth() == 0) return 0;
        Bitmap bitmap = Bitmap.createBitmap(32, 16, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap);
            canvas.scale(32f / background.getWidth(), 16f / background.getHeight());
            background.draw(canvas);
            if (Color.alpha(bitmap.getPixel(16, 8)) == 0) return 0;
            int hash = 1;
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 32; x++) hash = hash * 31 + bitmap.getPixel(x, y);
            }
            return hash;
        } finally {
            bitmap.recycle();
        }
    }

    private void expectWallpaper(String source, String url) {
        expectSource(source);
        require(url.equals(ui(() -> desktop.currentWallpaperUrl())), "Wrong wallpaper after selecting " + source);
    }

    private void expectSource(String source) {
        require(source.equals(ui(() -> desktop.store.active().wallpaperSource())), "Wrong wallpaper source " + source);
    }

    private void click(String title) { press(title, false); }
    private void hold(String title) { press(title, true); }

    private void press(String title, boolean longClick) {
        await("Missing action " + title, () -> label(desktop, title, true) != null);
        require(ui(() -> {
            View view = label(desktop, title, true);
            return view != null && (longClick ? view.performLongClick() : view.performClick());
        }), "Could not activate " + title);
    }

    private static View label(View root, String title, boolean clickable) {
        if (!root.isShown()) return null;
        if ((!clickable || root.isClickable()) && (title.contentEquals(root.getContentDescription() == null
                ? "" : root.getContentDescription()) || root instanceof TextView
                && title.contentEquals(((TextView) root).getText()))) return root;
        if (root instanceof ViewGroup) {
            ViewGroup children = (ViewGroup) root;
            for (int i = children.getChildCount() - 1; i >= 0; i--) {
                View found = label(children.getChildAt(i), title, clickable);
                if (found != null) return found;
            }
        }
        return null;
    }

    private void close() {
        try {
            ui(() -> {
                try {
                    if (desktop != null) desktop.release();
                } finally {
                    if (window != null && window.getParent() instanceof ViewGroup) {
                        ((ViewGroup) window.getParent()).removeView(window);
                    }
                }
                return null;
            });
        } finally {
            boolean flushed = prefs.edit().commit();
            boolean removed = activity.deleteSharedPreferences(prefName);
            require(flushed && removed, "Could not remove the isolated wallpaper preferences");
        }
    }

    private void await(String message, BooleanSupplier condition) {
        long deadline = SystemClock.uptimeMillis() + 5000L;
        do {
            // A bound reference adds a second, partial j$.util.Objects to the
            // test APK on API 28, shadowing the app's equals() and hash().
            if (ui(() -> condition.getAsBoolean())) return;
            SystemClock.sleep(60L);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError(message);
    }

    private <T> T ui(Callable<T> action) {
        FutureTask<T> task = new FutureTask<>(action);
        test.runOnMainSync(task);
        try {
            return task.get();
        } catch (ExecutionException error) {
            throw new AssertionError(error.getCause());
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new AssertionError(error);
        }
    }

    private static FrameLayout.LayoutParams full() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    @Override public void onCard(String type) {}
    @Override public void onAction(String action) {}
    @Override public void onDesktopChanged(int index, boolean showCar, boolean xray, boolean night) {}
    @Override public void onDesktopSlideCommit(boolean nextShowsCar) { commits++; }
    @Override public void onDesktopRailFade(boolean fading, int durationMs) { railHidden = fading; }
    @Override public void onDesktopRailProgress(float alpha) {}
    @Override public void onDesktopSwipeChrome(boolean fading, int durationMs) {}
    @Override public void onDesktopPopupCommit() {}
    @Override public void onDesktopSwipeSettled() {}
    @Override public View createWidget(NativeDesktopStore.Widget widget) {
        // Production hosts always return a view. R8 can remove the null fallback.
        return new View(window.getContext());
    }
    @Override public Boolean orbitHit(float x, float y) { return false; }
    @Override public Bitmap captureDesktopThumbnail(int maxWidth) { return null; }
}
