package com.havalh6.viewer;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.LayerDrawable;

/** Static ionizer highlight beneath the climate controls. */
final class NativePanelClimateHalo extends Drawable {
    private static final int NIGHT_TINT = 0xff3ccf91;
    private static final int DAY_TINT = 0xff1f9d6a;
    private static final int[] NIGHT_STOPS = {0x663ccf91, 0x1f3ccf91, 0x003ccf91};
    private static final int[] DAY_STOPS = {0x521f9d6a, 0x1a1f9d6a, 0x001f9d6a};
    private static final float[] STOPS = {0f, .48f, .74f};

    private final float radius;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix transform = new Matrix();
    private RadialGradient gradient;
    private Drawable installed;
    private boolean active;
    private boolean night;
    private boolean gradientNight;

    private NativePanelClimateHalo(float radius) { this.radius = radius; }

    static int tint(boolean night) { return night ? NIGHT_TINT : DAY_TINT; }

    static void bind(NativePanels.Panel panel, NativePanelClimate.Climate climate) {
        NativePanelClimateHalo halo = new NativePanelClimateHalo(panel.ui.dp(panel.popup ? 24 : 16));
        panel.bind(() -> {
            halo.install(panel);
            halo.update(climate.ionsOn(), panel.ui.night());
        });
    }

    private void install(NativePanels.Panel panel) {
        Drawable base = panel.getBackground();
        if (installed != null && base == installed) return;
        int start = panel.getPaddingStart(), top = panel.getPaddingTop();
        int end = panel.getPaddingEnd(), bottom = panel.getPaddingBottom();
        if (base == null) {
            installed = this;
            panel.setBackground(this);
        } else {
            // Keep any existing panel decoration below the ionizer highlight.
            LayerDrawable layers = new LayerDrawable(new Drawable[]{base, this});
            installed = layers;
            panel.setBackground(layers);
            base.setCallback(layers);
        }
        if (panel.getPaddingStart() != start || panel.getPaddingTop() != top
                || panel.getPaddingEnd() != end || panel.getPaddingBottom() != bottom) {
            panel.setPaddingRelative(start, top, end, bottom);
        }
    }

    private void update(boolean enabled, boolean nightTheme) {
        if (active == enabled && (!enabled || night == nightTheme)) return;
        active = enabled;
        night = nightTheme;
        if (active) configureGradient(getBounds());
        invalidateSelf();
    }

    @Override protected void onBoundsChange(Rect bounds) {
        if (active) configureGradient(bounds);
    }

    private void configureGradient(Rect bounds) {
        if (bounds.isEmpty()) return;
        if (gradient == null || gradientNight != night) {
            gradient = new RadialGradient(0, 0, 1, night ? NIGHT_STOPS : DAY_STOPS, STOPS, Shader.TileMode.CLAMP);
            gradientNight = night;
            paint.setShader(gradient);
        }
        transform.setScale(bounds.width() * .58f, bounds.height() * .72f);
        transform.postTranslate(bounds.left + bounds.width() * .22f, bounds.top + bounds.height() * .34f);
        gradient.setLocalMatrix(transform);
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (!active || bounds.isEmpty()) return;
        canvas.drawRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom, radius, radius, paint);
    }

    @Override public void setAlpha(int alpha) {
        if (paint.getAlpha() == alpha) return;
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        if (paint.getColorFilter() == filter) return;
        paint.setColorFilter(filter);
        invalidateSelf();
    }

    @SuppressWarnings("deprecation")
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
