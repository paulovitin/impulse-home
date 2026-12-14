package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;
import android.util.LruCache;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Downsampled private dashboard artwork, shared by mounted panels. */
final class NativePanelArt {
    private final NativePanels ui;
    private final LruCache<String, Bitmap> cache = new LruCache<String, Bitmap>(6 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap image) { return image.getAllocationByteCount(); }
    };
    private final Map<String, ArrayList<NativePanels.Result<Bitmap>>> loading = new HashMap<>();
    private final Set<String> missing = new HashSet<>();
    private final LruCache<String, Drawable.ConstantState> appIcons = new LruCache<>(12);

    NativePanelArt(NativePanels ui) { this.ui = ui; }

    Drawable sourceIcon(String packageName, String label) {
        if (packageName.isEmpty() && label.isEmpty()) return null;
        Drawable themeIcon = ui.host.sourceIcon(packageName, label);
        if (themeIcon != null) return themeIcon;
        if (packageName.isEmpty()) return null;
        Drawable.ConstantState saved = appIcons.get(packageName);
        if (saved != null) return saved.newDrawable(ui.context.getResources()).mutate();
        try {
            Drawable icon = ui.context.getPackageManager().getApplicationIcon(packageName);
            Drawable.ConstantState state = icon.getConstantState();
            if (state != null) appIcons.put(packageName, state);
            return icon.mutate();
        } catch (android.content.pm.PackageManager.NameNotFoundException unavailable) {
            return null;
        }
    }

    void load(String path, NativePanels.Result<Bitmap> result) {
        Bitmap ready = cache.get(path);
        if (ready != null || missing.contains(path)) { result.accept(ready); return; }
        ArrayList<NativePanels.Result<Bitmap>> current = loading.get(path);
        if (current != null) { current.add(result); return; }
        ArrayList<NativePanels.Result<Bitmap>> callbacks = new ArrayList<>();
        callbacks.add(result);
        loading.put(path, callbacks);
        ui.worker(() -> open(path), bitmap -> {
            loading.remove(path);
            if (bitmap == null) missing.add(path);
            else cache.put(path, bitmap);
            for (NativePanels.Result<Bitmap> callback : callbacks) callback.accept(bitmap);
        });
    }

    private Bitmap open(String filename) {
        try (InputStream input = ui.context.getAssets().open("www/assets/" + filename)) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 2;
            return BitmapFactory.decodeStream(input, null, options);
        } catch (IOException unavailable) {
            return null;
        }
    }

    void release() {
        cache.evictAll();
        appIcons.evictAll();
        loading.clear();
        missing.clear();
    }
}
