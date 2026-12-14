package com.havalh6.viewer;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.DrawableWrapper;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.TransitionDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.View;
import android.widget.ImageView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Wallpaper catalogs and sampled decoding, off the UI thread. */
final class NativeDesktopWallpaper {
    interface Result<T> { void accept(T result); }

    static final String FAVORITES_KEY = "h6_wallpaper_favorites_v1";
    private static final String[][] CURATED = {
            {"0151j3", "1920×1080"}, {"0jxevy", "2560×1600"}, {"3kkrj9", "1920×1200"},
            {"3lg189", "5120×2880"}, {"47j39o", "2560×1600"}, {"483k3k", "2560×1600"},
            {"4djkzj", "1920×1080"}, {"4gvpk7", "1920×1080"}, {"737r1v", "1708×805"},
            {"96zqpw", "1920×1080"}, {"d6o77l", "3840×2160"}, {"jxqv85", "5120×2880"},
            {"k81kk6", "3840×2160"}, {"lyyddq", "3000×2003"}, {"mlzl11", "1920×1080"},
            {"n6rv2w", "1920×1080"}, {"nrk7r1", "2200×1375"}, {"nzvyev", "1920×1080"},
            {"yx3vj7", "5120×2880"}, {"zmg7zw", "3840×2160"}
    };
    private static final int MAX_IMAGE_BYTES = 24 * 1024 * 1024;
    private static final int MAX_JSON_BYTES = 1024 * 1024;
    private static final long BING_ROTATION_RECHECK_MS = 30 * 60 * 1000L;

    static final class Entry {
        final String url;
        final String thumbnail;
        final String title;
        final String credit;
        final String sourcePage;
        final String source;
        final String date;

        Entry(String url, String thumbnail, String title, String credit, String sourcePage, String source) {
            this(url, thumbnail, title, credit, sourcePage, source, "");
        }

        Entry(String url, String thumbnail, String title, String credit, String sourcePage, String source, String date) {
            this.url = url;
            this.thumbnail = thumbnail.isEmpty() ? url : thumbnail;
            this.title = title;
            this.credit = credit;
            this.sourcePage = sourcePage;
            this.source = source;
            this.date = date;
        }

        String dateLabel() {
            if (!isDateKey(date)) return "";
            // The legacy Bing strip uses the feed's month/day order.
            return date.substring(4, 6) + "/" + date.substring(6, 8);
        }

        String creditLabel() {
            if (title.isEmpty()) return credit;
            if (credit.isEmpty() || title.equals(credit)) return title;
            return title + " · " + credit;
        }

        JSONObject snapshot() {
            JSONObject item = new JSONObject();
            NativeDesktopStore.put(item, "url", url);
            NativeDesktopStore.put(item, "thumbnail", thumbnail);
            NativeDesktopStore.put(item, "title", title);
            NativeDesktopStore.put(item, "credit", credit);
            NativeDesktopStore.put(item, "sourcePage", sourcePage);
            NativeDesktopStore.put(item, "source", source);
            if (!date.isEmpty()) NativeDesktopStore.put(item, "date", date);
            return item;
        }
    }

    static final class SearchPage {
        final List<Entry> entries;
        final boolean more;

        SearchPage(List<Entry> entries, boolean more) {
            this.entries = Collections.unmodifiableList(entries);
            this.more = more;
        }
    }

    static boolean isBright(int[] pixels) {
        double total = 0;
        for (int color : pixels) total += NativeAppearance.luminance(color);
        return total >= pixels.length * .48;
    }

    private static final class Image {
        final Bitmap bitmap;
        final Bitmap blurred;
        final String url;
        final boolean bright;

        Image(String url, Bitmap bitmap, boolean preview) {
            this.bitmap = bitmap;
            this.url = url;
            blurred = preview ? null : blur(bitmap);
            // Match the Web canvas sample of the entire image before the cover crop.
            int side = 32;
            Bitmap sample = Bitmap.createScaledBitmap(bitmap, side, side, true);
            int[] pixels = new int[side * side];
            sample.getPixels(pixels, 0, side, 0, 0, side, side);
            if (sample != bitmap) sample.recycle();
            bright = isBright(pixels);
        }

        private static Bitmap blur(Bitmap source) {
            float scale = Math.min(1f, 194f / Math.max(source.getWidth(), source.getHeight()));
            int w = Math.max(1, Math.round(source.getWidth() * scale));
            int h = Math.max(1, Math.round(source.getHeight() * scale));
            Bitmap small = Bitmap.createScaledBitmap(source, w, h, true);
            int[] pixels = new int[w * h];
            small.getPixels(pixels, 0, w, 0, 0, w, h);
            if (small != source) small.recycle();
            NativeWidgetBlur.apply(pixels, w, h);
            return Bitmap.createBitmap(pixels, w, h, Bitmap.Config.ARGB_8888);
        }
    }

    /** Each widget sees the same center crop as the wallpaper underneath the page. */
    static final class WidgetFrame extends NativeFrostSurface {
        private static final int[][] BORDER_STATES = {{android.R.attr.state_pressed}, {}};
        private final View widget;
        private final View page;
        private final Cropped glass;
        private final int stroke, normalBorder;
        private int accent;

        WidgetFrame(View widget, View page, Bitmap background, boolean light, int radius, int stroke, int accent) {
            super(light, false, radius, stroke, light ? 0xdbf7fafc : 0xcc0e141b);
            this.widget = widget;
            this.page = page;
            glass = background == null ? null : new Cropped(background);
            this.stroke = stroke;
            normalBorder = light ? 0x38233140 : 0x29ffffff;
            setAccent(accent);
        }

        void setAccent(int color) {
            if (accent == color) return;
            accent = color;
            setStroke(stroke, new ColorStateList(BORDER_STATES, new int[]{accent, normalBorder}));
        }

        @Override public void draw(Canvas canvas) {
            if (glass != null) {
                canvas.save();
                canvas.clipRect(getBounds());
                canvas.translate(-widget.getLeft(), -widget.getTop());
                glass.setBounds(0, 0, page.getWidth(), page.getHeight());
                glass.draw(canvas);
                canvas.restore();
            }
            super.draw(canvas);
        }
    }

    private static class Cropped extends Drawable {
        private final Bitmap image;
        private final RectF crop = new RectF();
        private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG);

        Cropped(Bitmap image) {
            this.image = image;
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            if (image == null || bounds.isEmpty()) return;
            canvas.save();
            canvas.translate(bounds.left, bounds.top);
            cover(canvas, image, 0, bounds.width(), bounds.height());
            canvas.restore();
        }

        final void cover(Canvas canvas, Bitmap bitmap, float x, float width, float height) {
            float scale = Math.max(width / bitmap.getWidth(), height / bitmap.getHeight());
            float drawWidth = bitmap.getWidth() * scale;
            float drawHeight = bitmap.getHeight() * scale;
            float left = x + (width - drawWidth) * .5f;
            float top = (height - drawHeight) * .5f;
            canvas.save();
            canvas.clipRect(x, 0, x + width, height);
            crop.set(left, top, left + drawWidth, top + drawHeight);
            canvas.drawBitmap(bitmap, null, crop, paint);
            canvas.restore();
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private static final class Stage extends Cropped {
        final Entry entry;
        final Image outgoing;
        Image incoming;
        float offset;

        Stage(Entry entry, Image outgoing) {
            super(null);
            this.entry = entry;
            this.outgoing = outgoing;
        }

        @Override public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            if (bounds.isEmpty()) return;
            float width = bounds.width();
            float height = bounds.height();
            canvas.save();
            canvas.translate(bounds.left, bounds.top);
            canvas.clipRect(0, 0, width, height);
            if (outgoing != null && offset != 0) {
                if (incoming == null) {
                    if (offset < 0) canvas.clipRect(width + offset, 0, width, height);
                    else canvas.clipRect(0, 0, offset, height);
                }
                cover(canvas, outgoing.bitmap, 0, width, height);
            }
            if (incoming != null) cover(canvas, incoming.bitmap, offset, width, height);
            canvas.restore();
        }
    }

    private final Context context;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService fullWorker = Executors.newSingleThreadExecutor(r -> new Thread(r, "desktop-wallpaper"));
    private final ExecutorService networkWorker = Executors.newSingleThreadExecutor(r -> new Thread(r, "desktop-wallpaper-feed"));
    private final ExecutorService previewWorkers = Executors.newFixedThreadPool(2, r -> new Thread(r, "desktop-wallpaper-preview"));
    private final LruCache<String, Image> pictures = new LruCache<String, Image>(12 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Image value) {
            return value.bitmap.getAllocationByteCount()
                    + (value.blurred == null ? 0 : value.blurred.getAllocationByteCount());
        }
    };
    private final Runnable brightness;
    private final Runnable bingChanged;
    private final LruCache<String, Boolean> brightnessByUrl = new LruCache<>(60);
    private final Map<String, List<Result<Image>>> pending = new HashMap<>();
    private ImageView target;
    private final DrawableWrapper surface = new DrawableWrapper(null) {
        @Override public int getIntrinsicWidth() { return -1; }
        @Override public int getIntrinsicHeight() { return -1; }
    };
    private Entry displayed;
    private Drawable current;
    private Image currentImage;
    private Stage stage;
    private boolean released;
    private boolean loadingFeed;
    private long nextFeedAttempt;
    private String currentDay = "";
    private long fetchedAt;
    private List<Entry> bing;
    final List<Entry> curated;
    final List<Entry> favorites;
    NativeDesktopWallpaper(Context context, SharedPreferences prefs, String savedFavorites, Runnable brightness, Runnable bingChanged) {
        this.context = context.getApplicationContext();
        this.prefs = prefs;
        this.brightness = brightness;
        this.bingChanged = bingChanged;
        curated = curated();
        favorites = parseEntries(savedFavorites, "favorites");
        bing = parseEntries(prefs.getString("wallpaperFeed", ""), "bing");
        currentDay = prefs.getString("wallpaperFeedDay", "");
        fetchedAt = prefs.getLong("wallpaperFeedTimestamp", 0L);
    }

    void setTarget(ImageView view) {
        if (target == view) return;
        if (target != null) {
            target.animate().cancel();
            target.setImageDrawable(null);
        }
        surface.setDrawable(null);
        target = view;
        displayed = null;
        current = null;
        currentImage = null;
        stage = null;
        if (view != null) {
            view.setScaleType(ImageView.ScaleType.FIT_XY);
            view.setImageDrawable(surface);
            view.setVisibility(ImageView.INVISIBLE);
        }
    }

    Boolean bright(Entry entry) {
        return entry == null ? null : brightnessByUrl.get(entry.url);
    }

    Bitmap blurred(Entry entry, int width) {
        if (entry == null) return null;
        Image image = pictures.get(cacheKey(entry.url, sampleWidth(width)));
        if (image == null && currentImage != null && currentImage.url.equals(entry.url)) image = currentImage;
        return image == null ? null : image.blurred;
    }

    void show(Entry entry, int width) {
        show(entry, width, false);
    }

    void showPage(Entry entry, int width) {
        show(entry, width, true);
    }

    private void show(Entry entry, int width, boolean pageSwitch) {
        if (released || target == null || stage != null) return;
        boolean replacing = pageSwitch && currentImage != null && entry != null && !entry.url.equals(currentImage.url);
        Entry previous = displayed;
        if (!replacing && previous != null && entry != null && previous.url.equals(entry.url)) return;
        if (entry == null && previous == null && current == null) return;
        if (replacing) hide(false);
        displayed = entry;
        if (entry == null) {
            hide(true);
            brightness.run();
            return;
        }
        load(entry.url, sampleWidth(width), false, image -> {
            if (released || displayed != entry || target == null || stage != null) return;
            if (image == null) {
                displayed = null;
                hide(true);
                brightness.run();
                return;
            }
            present(image, !replacing);
        });
    }

    void prepareSwipe(Entry entry, int width, float offset) {
        if (released || target == null) return;
        if (entry == null && currentImage == null && displayed == null) {
            finishSwipe(false, width);
            return;
        }
        Stage next = new Stage(entry, currentImage);
        next.offset = offset;
        stage = next;
        if (entry != null) next.incoming = pictures.get(cacheKey(entry.url, sampleWidth(width)));
        target.animate().cancel();
        target.setAlpha(1f);
        surface.setDrawable(next);
        target.setVisibility(ImageView.VISIBLE);
        if (entry != null && next.incoming == null) {
            load(entry.url, sampleWidth(width), false, image -> {
                if (stage == next && image != null) {
                    next.incoming = image;
                    next.invalidateSelf();
                }
            });
        }
    }

    void moveSwipe(float offset) {
        if (stage == null || stage.offset == offset) return;
        stage.offset = offset;
        stage.invalidateSelf();
    }

    void finishSwipe(boolean commit, int width) {
        if (stage == null || target == null) return;
        Stage finished = stage;
        stage = null;
        if (!commit) {
            restoreCurrent();
            if (displayed != null && (currentImage == null || !displayed.url.equals(currentImage.url))
                    && !pending.containsKey(cacheKey(displayed.url, sampleWidth(width)))) {
                Entry pending = displayed;
                displayed = null;
                show(pending, width);
            }
            return;
        }
        Entry entry = finished.entry;
        Image incoming = finished.incoming;
        if (incoming == null && entry != null) incoming = pictures.get(cacheKey(entry.url, sampleWidth(width)));
        if (incoming != null) {
            displayed = entry;
            present(incoming, false);
        } else {
            // The revealed area already shows the fallback background. Keep it
            // through a cold decode instead of bringing back the previous page.
            displayed = null;
            hide(false);
            brightness.run();
            show(entry, width);
        }
    }

    void primeLocal(Entry entry, int width) {
        if (released || entry == null || !entry.url.startsWith("assets/backgrounds/")) return;
        int sample = sampleWidth(width);
        if (pictures.get(cacheKey(entry.url, sample)) == null) load(entry.url, sample, false, image -> {});
    }

    private void hide(boolean animate) {
        if (target == null) return;
        target.animate().cancel();
        if (animate && current != null) {
            target.animate().alpha(0f).setDuration(240L).withEndAction(() -> {
                if (displayed == null && stage == null) hide(false);
            }).start();
            return;
        }
        current = null;
        currentImage = null;
        target.setVisibility(ImageView.INVISIBLE);
        surface.setDrawable(null);
        target.setAlpha(1f);
    }

    private void restoreCurrent() {
        surface.setDrawable(current);
        target.setVisibility(current == null ? ImageView.INVISIBLE : ImageView.VISIBLE);
        target.setAlpha(1f);
    }

    private void present(Image image, boolean animate) {
        target.animate().cancel();
        Drawable next = new Cropped(image.bitmap);
        if (!animate) {
            surface.setDrawable(next);
            target.setAlpha(1f);
            target.setVisibility(ImageView.VISIBLE);
        } else if (current == null || target.getVisibility() != ImageView.VISIBLE) {
            surface.setDrawable(next);
            target.setAlpha(0f);
            target.setVisibility(ImageView.VISIBLE);
            target.animate().alpha(1f).setDuration(230L).start();
        } else {
            target.setAlpha(1f);
            TransitionDrawable transition = new TransitionDrawable(new Drawable[]{current, next});
            transition.setCrossFadeEnabled(true);
            surface.setDrawable(transition);
            transition.startTransition(300);
        }
        current = next;
        currentImage = image;
        brightness.run();
    }

    private static int sampleWidth(int width) {
        return width <= 0 ? 1920 : Math.max(960, Math.min(1920, width));
    }

    private static String cacheKey(String url, int width) {
        return width + ":" + url;
    }

    void thumbnail(Entry entry, ImageView thumbnail) {
        thumbnail(entry.thumbnail, thumbnail);
    }

    void thumbnail(String url, ImageView thumbnail) {
        thumbnail.setTag(url);
        load(url, 320, true, image -> {
            if (thumbnail.isAttachedToWindow() && url.equals(thumbnail.getTag()) && image != null) {
                thumbnail.setImageBitmap(image.bitmap);
            }
        });
    }

    void previewBitmap(String url, Result<Bitmap> result) {
        load(url, 320, true, image -> result.accept(image == null ? null : image.bitmap));
    }

    List<Entry> source(String source) {
        if ("curated".equals(source)) return curated;
        if ("favorites".equals(source)) return favorites;
        if ("bing".equals(source)) return bing;
        return Collections.emptyList();
    }

    boolean loadingBing() {
        return loadingFeed;
    }

    void retryBing() {
        nextFeedAttempt = 0;
        freshBing(true);
    }

    void freshBing() {
        freshBing(false);
    }

    private void freshBing(boolean force) {
        if (released || loadingFeed || android.os.SystemClock.uptimeMillis() < nextFeedAttempt) return;
        long now = System.currentTimeMillis();
        String day = dateKey(now);
        if (!force && !bingRefreshDue(bing, day, currentDay, fetchedAt, now)) return;
        loadingFeed = true;
        networkWorker.execute(() -> {
            List<Entry> entries = bingFeed();
            main.post(() -> {
                if (released) return;
                loadingFeed = false;
                nextFeedAttempt = entries.isEmpty() ? android.os.SystemClock.uptimeMillis() + 30_000L : 0;
                if (!entries.isEmpty()) {
                    bing = entries;
                    currentDay = day;
                    fetchedAt = System.currentTimeMillis();
                    prefs.edit().putString("wallpaperFeed", serialize(entries))
                            .putString("wallpaperFeedDay", day).putLong("wallpaperFeedTimestamp", fetchedAt).apply();
                }
                bingChanged.run();
            });
        });
    }

    static boolean bingRefreshDue(List<Entry> entries, String today, String fetchedDay, long fetchedAt, long now) {
        return entries.isEmpty() || !today.equals(fetchedDay) || bingRotationDelay(entries, today, fetchedAt, now) == 0L;
    }

    long bingRotationDelay(long now) {
        if (released || loadingFeed || nextFeedAttempt != 0 || bing.isEmpty()) return Long.MAX_VALUE;
        return bingRotationDelay(bing, dateKey(now), fetchedAt, now);
    }

    static long bingRotationDelay(List<Entry> entries, String today, long fetchedAt, long now) {
        if (entries.isEmpty()) return Long.MAX_VALUE;
        String newest = entries.get(0).date;
        if (!isDateKey(newest) || newest.compareTo(today) >= 0) return Long.MAX_VALUE;
        return Math.max(0L, BING_ROTATION_RECHECK_MS - Math.max(0L, now - fetchedAt));
    }

    private static String dateKey(long now) {
        return new SimpleDateFormat("yyyyMMdd", Locale.ROOT).format(new Date(now));
    }

    private static boolean isDateKey(String value) {
        if (value.length() != 8) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    void find(String query, int page, Result<SearchPage> complete) {
        if (released) return;
        networkWorker.execute(() -> {
            SearchPage result = null;
            try {
                Uri.Builder url = Uri.parse("https://wallhaven.cc/api/v1/search").buildUpon()
                        .appendQueryParameter("categories", "100")
                        .appendQueryParameter("purity", "100")
                        .appendQueryParameter("atleast", "1280x600")
                        .appendQueryParameter("order", "desc")
                        .appendQueryParameter("page", String.valueOf(Math.max(1, page)));
                if (query.isEmpty()) url.appendQueryParameter("sorting", "toplist").appendQueryParameter("topRange", "1M");
                else url.appendQueryParameter("sorting", "relevance").appendQueryParameter("q", query);
                result = parseSearchPage(NativeDesktopStore.parse(readJson(url.build().toString())), page);
            } catch (IOException ignored) {
                // The picker keeps its source controls when the connection goes away.
            }
            SearchPage loaded = result;
            main.post(() -> { if (!released) complete.accept(loaded); });
        });
    }

    static SearchPage parseSearchPage(JSONObject root, int requestedPage) {
        JSONArray data = root.optJSONArray("data");
        if (data == null) return null;
        List<Entry> found = new ArrayList<>();
        for (int i = 0; i < data.length(); i++) {
            JSONObject item = data.optJSONObject(i);
            if (item == null) continue;
            String path = item.optString("path");
            if (!path.startsWith("https://w.wallhaven.cc/")) continue;
            JSONObject thumbs = NativeDesktopStore.object(item.optJSONObject("thumbs"));
            String thumbnail = thumbs.optString("large");
            if (thumbnail.isEmpty()) thumbnail = thumbs.optString("small");
            found.add(new Entry(path, thumbnail,
                    item.optString("resolution", item.optString("id")), "Wallhaven", item.optString("url"), "web"));
        }
        JSONObject meta = NativeDesktopStore.object(root.optJSONObject("meta"));
        int page = meta.optInt("current_page", requestedPage);
        return new SearchPage(found, page < meta.optInt("last_page", page));
    }

    static List<Entry> appendSearchEntries(List<Entry> previous, List<Entry> page) {
        List<Entry> result = new ArrayList<>(previous);
        Set<String> seen = new HashSet<>();
        for (Entry entry : previous) seen.add(entry.url);
        for (Entry entry : page) if (seen.add(entry.url)) result.add(entry);
        return result;
    }

    boolean favorite(String url) {
        return indexOfUrl(favorites, url) >= 0;
    }

    void toggleFavorite(Entry entry) {
        int index = indexOfUrl(favorites, entry.url);
        if (index >= 0) favorites.remove(index);
        else favorites.add(entry);
    }

    static int indexOfUrl(List<Entry> entries, String url) {
        for (int i = 0; i < entries.size(); i++) if (entries.get(i).url.equals(url)) return i;
        return -1;
    }

    String favoritesSnapshot() {
        return serialize(favorites);
    }

    void release() {
        released = true;
        displayed = null;
        stage = null;
        currentImage = null;
        if (target != null) {
            target.animate().cancel();
            target.setImageDrawable(null);
        }
        target = null;
        surface.setDrawable(null);
        current = null;
        fullWorker.shutdownNow();
        networkWorker.shutdownNow();
        previewWorkers.shutdownNow();
        pictures.evictAll();
        brightnessByUrl.evictAll();
        pending.clear();
        main.removeCallbacksAndMessages(null);
    }

    private void rememberBrightness(Image image, boolean preview) {
        // The gallery and full wallpaper can finish in either order.
        if (!preview || brightnessByUrl.get(image.url) == null) brightnessByUrl.put(image.url, image.bright);
    }

    private void load(String url, int width, boolean preview, Result<Image> accept) {
        final String key = cacheKey(url, width);
        Image cached = pictures.get(key);
        if (cached != null) {
            rememberBrightness(cached, preview);
            accept.accept(cached);
            return;
        }
        if (!allowed(url)) {
            main.post(() -> { if (!released) accept.accept(null); });
            return;
        }
        List<Result<Image>> listeners = pending.get(key);
        if (listeners != null) {
            listeners.add(accept);
            return;
        }
        listeners = new ArrayList<>();
        listeners.add(accept);
        pending.put(key, listeners);
        ExecutorService executor = preview ? previewWorkers : fullWorker;
        executor.execute(() -> {
            Image result = pictures.get(key);
            if (result == null) {
                try {
                    Bitmap bitmap = decode(url, width);
                    if (bitmap != null) {
                        result = new Image(url, bitmap, preview);
                        pictures.put(key, result);
                    }
                } catch (IOException | RuntimeException ignored) {
                    // Keep the scene usable with a missing asset or revoked file permission.
                }
            }
            final Image loaded = result;
            main.post(() -> {
                List<Result<Image>> waiting = pending.remove(key);
                if (released || waiting == null) return;
                if (loaded != null) rememberBrightness(loaded, preview);
                for (Result<Image> listener : waiting) listener.accept(loaded);
            });
        });
    }

    private Bitmap decode(String url, int width) throws IOException {
        // Cache the downloaded bytes so a daily background keeps working offline.
        // The curated bundle and user-provided content URIs already live on disk.
        if (url.startsWith("https://")) {
            File directory = new File(context.getCacheDir(), "native-wallpaper");
            if (!directory.isDirectory() && !directory.mkdirs()) return null;
            File image = new File(directory, hash(url));
            if (!image.isFile()) cacheRemote(url, image, directory);
            try (InputStream boundsStream = new FileInputStream(image)) {
                BitmapFactory.Options options = bitmapOptions(boundsStream, width);
                try (InputStream bitmapStream = new FileInputStream(image)) {
                    Bitmap decoded = BitmapFactory.decodeStream(bitmapStream, null, options);
                    if (decoded == null) image.delete();
                    return decoded;
                }
            }
        }
        try (InputStream boundsStream = openLocal(url)) {
            BitmapFactory.Options options = bitmapOptions(boundsStream, width);
            if ("assets/power/car.webp".equals(url)) options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            try (InputStream bitmapStream = openLocal(url)) {
                return BitmapFactory.decodeStream(bitmapStream, null, options);
            }
        }
    }

    private InputStream openLocal(String url) throws IOException {
        if (url.startsWith("assets/")) return context.getAssets().open("www/" + url);
        InputStream stream = context.getContentResolver().openInputStream(Uri.parse(url));
        if (stream == null) throw new IOException("Wallpaper is unavailable");
        return stream;
    }

    private static BitmapFactory.Options bitmapOptions(InputStream stream, int width) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeStream(stream, null, options);
        if (options.outWidth < 1 || options.outHeight < 1) throw new IOException("Wallpaper is not an image");
        int sample = 1;
        while (options.outWidth / sample > width * 1.5f || options.outHeight / sample > width * 1.5f) {
            sample *= 2;
        }
        options.inSampleSize = sample;
        options.inJustDecodeBounds = false;
        options.inPreferredConfig = Bitmap.Config.RGB_565;
        return options;
    }

    private void cacheRemote(String url, File image, File directory) throws IOException {
        HttpURLConnection connection = connection(url);
        File temporary = File.createTempFile("image-", ".tmp", directory);
        try {
            try (InputStream in = connection.getInputStream(); FileOutputStream out = new FileOutputStream(temporary)) {
                byte[] buffer = new byte[16384];
                int total = 0;
                for (int n; (n = in.read(buffer)) != -1; ) {
                    total += n;
                    if (total > MAX_IMAGE_BYTES) throw new IOException("Wallpaper is too large");
                    out.write(buffer, 0, n);
                }
            }
            if (!temporary.renameTo(image)) throw new IOException("Could not save wallpaper");
            File[] images = directory.listFiles((file, name) -> !name.endsWith(".tmp"));
            if (images == null || images.length <= 1) return;
            java.util.Arrays.sort(images, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            long total = 0;
            for (File file : images) total += file.length();
            for (File file : images) {
                if (total < 56L * 1024 * 1024) break;
                if (file.equals(image)) continue;
                long length = file.length();
                if (file.delete()) total -= length;
            }
        } finally {
            connection.disconnect();
            temporary.delete();
        }
    }

    private static List<Entry> bingFeed() {
        List<Entry> entries = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int page = 0; page < 2; page++) {
            try {
                JSONObject root = NativeDesktopStore.parse(readJson("https://www.bing.com/HPImageArchive.aspx?format=js&idx="
                        + page * 8 + "&n=8&mkt=pt-BR"));
                JSONArray images = root.optJSONArray("images");
                if (images == null) continue;
                for (int i = 0; i < images.length(); i++) {
                    JSONObject item = images.optJSONObject(i);
                    if (item == null) continue;
                    String path = item.optString("url");
                    if (!path.startsWith("/")) continue;
                    String url = "https://www.bing.com" + path;
                    if (!seen.add(url)) continue;
                    String thumbnail = url.replace("_1920x1080", "_400x240");
                    entries.add(new Entry(url, thumbnail, item.optString("title"), item.optString("copyright"),
                            item.optString("copyrightlink"), "bing", item.optString("enddate", item.optString("startdate"))));
                }
            } catch (IOException ignored) {
                // An older cached list is retained if both pages fail.
            }
        }
        return entries;
    }

    private static String readJson(String url) throws IOException {
        HttpURLConnection connection = connection(url);
        try (InputStream stream = connection.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            for (int read; (read = stream.read(buffer)) != -1; ) {
                total += read;
                if (total > MAX_JSON_BYTES) throw new IOException("Wallpaper response is too large");
                out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            connection.disconnect();
        }
    }

    private static HttpURLConnection connection(String url) throws IOException {
        if (!allowed(url) || !url.startsWith("https://")) throw new IOException("Unsupported wallpaper source");
        HttpURLConnection result = (HttpURLConnection) new URL(url).openConnection();
        result.setInstanceFollowRedirects(false);
        result.setConnectTimeout(5000);
        result.setReadTimeout(5000);
        result.setRequestProperty("User-Agent", "Impulse Launcher");
        return result;
    }

    private static boolean allowed(String url) {
        if (url.startsWith("assets/backgrounds/") || url.startsWith("assets/ui/widget-thumbs/")
                || "assets/power/car.webp".equals(url)) {
            return !url.contains("..");
        }
        Uri uri = Uri.parse(url);
        String scheme = uri.getScheme();
        if ("content".equals(scheme)) return true;
        if (!"https".equals(scheme)) return false;
        String host = uri.getHost();
        return "www.bing.com".equals(host) || "bing.com".equals(host)
                || "wallhaven.cc".equals(host) || "w.wallhaven.cc".equals(host)
                || "th.wallhaven.cc".equals(host);
    }

    private static String hash(String url) {
        try {
            byte[] sha = MessageDigest.getInstance("SHA-256").digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder(64);
            for (byte b : sha) {
                name.append(Character.forDigit((b >> 4) & 0xf, 16));
                name.append(Character.forDigit(b & 0xf, 16));
            }
            return name.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    private static List<Entry> curated() {
        List<Entry> entries = new ArrayList<>(CURATED.length);
        for (String[] curated : CURATED) {
            String id = curated[0];
            String path = "assets/backgrounds/wallhaven-" + id + ".jpg";
            entries.add(new Entry(path, path, curated[1], "Wallhaven", "https://wallhaven.cc/w/" + id, "curated"));
        }
        return Collections.unmodifiableList(entries);
    }

    private static List<Entry> parseEntries(String value, String source) {
        List<Entry> items = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(value);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String url = item.optString("url");
                if (url.isEmpty()) continue;
                items.add(new Entry(url, item.optString("thumbnail"), item.optString("title"),
                        item.optString("credit", item.optString("copyright")), item.optString("sourcePage"),
                        item.optString("source", source), item.optString("date")));
            }
        } catch (org.json.JSONException ignored) {
            // A blank or malformed catalog is rebuilt on demand.
        }
        return items;
    }

    private static String serialize(List<Entry> items) {
        JSONArray value = new JSONArray();
        for (Entry item : items) value.put(item.snapshot());
        return value.toString();
    }
}
