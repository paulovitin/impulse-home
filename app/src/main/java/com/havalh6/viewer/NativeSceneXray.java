package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.view.animation.PathInterpolator;

import java.util.function.Supplier;

/** Only active while the engine shortcut or a change of vehicle layers is visible. */
final class NativeSceneXray {
    private static final long FADE_MS = 450;
    private static final long SPIN_MS = 850;
    private static final long LOAD_TIMEOUT_MS = 5000;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint image = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final PathInterpolator easing = new PathInterpolator(.25f,.1f,.25f,1f);
    private final float density;
    private Supplier<Drawable> source;
    private Drawable engine;
    private int tint;
    private Bitmap previous;
    private boolean target, warm, spin, animate;
    private long started, arrived;

    NativeSceneXray(float density) { this.density = density; }

    void setGlyph(Supplier<Drawable> source) { this.source = source; }

    void begin(boolean enabled, Supplier<Bitmap> capture, ColorFilter grade) {
        target = enabled;
        animate = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
        previous = animate ? capture.get() : null;
        image.setColorFilter(grade);
        started = SystemClock.uptimeMillis();
        arrived = 0;
        spin = enabled;
    }

    void clear() {
        previous = null;
        started = arrived = 0;
        spin = false;
    }

    void reset() {
        clear();
        warm = false;
    }

    boolean active() { return started != 0; }
    boolean ringVisible() { return spin; }
    boolean spinning() { return spin && animate; }
    boolean fading() { return arrived != 0 && previous != null; }

    // A submitted frame may still be sitting in the driver's queue. Start the dissolve
    // only when TextureView has latched a complete frame with the requested layers.
    void draw(Canvas canvas, NativeScenePresentedFrames frames, long timestamp,
              int width, int height, float centerX, float centerY) {
        long now = SystemClock.uptimeMillis();
        long elapsed = now - started;
        if (arrived == 0 && elapsed >= LOAD_TIMEOUT_MS) {
            clear();
            return;
        }
        if (arrived == 0 && frames.displays(timestamp,target)) {
            arrived = now;
            if (target) warm = true;
        }
        spin = target && (arrived == 0 || elapsed < FADE_MS);
        if (previous != null && arrived != 0) {
            float progress = (float)(now-arrived)/FADE_MS;
            if (progress >= 1) previous = null;
            else {
                image.setAlpha(Math.round(255 * (1 - easing.getInterpolation(progress))));
                canvas.drawBitmap(previous,0,0,image);
            }
        }
        if (spin && !warm && elapsed >= 100) {
            canvas.save();
            canvas.translate(width * centerX,height * centerY);
            canvas.scale(density,density);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xe51b2630);
            canvas.drawRoundRect(-104,-21,104,21,21,21,paint);
            paint.setColor(0xfff2f5f8);
            paint.setTextSize(13);
            paint.setTextAlign(Paint.Align.CENTER);
            canvas.drawText("CARREGANDO RAIO X",0,5,paint);
            canvas.restore();
        }
        if (arrived != 0 && previous == null && !spin) clear();
    }

    void drawButton(Canvas canvas, float x, float y, float fade, boolean enabled, boolean pressed) {
        if (engine == null && source != null) {
            engine = source.get().mutate();
            engine.setBounds(-9,-9,9,9);
        }
        canvas.save();
        canvas.translate(x,y);
        float scale = density * (pressed ? .92f : 1f);
        canvas.scale(scale,scale);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(enabled ? 0xfff2f5f8 : 0xff10151c);
        paint.setAlpha(Math.round(fade * (enabled ? 246 : 174)));
        canvas.drawCircle(0,0,17,paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        paint.setColor(0xffffffff);
        paint.setAlpha(Math.round(100 * fade));
        canvas.drawCircle(0,0,17,paint);
        if (engine != null) {
            int color = enabled ? 0xff0b1016 : 0xffeaf2f8;
            if (tint != color) engine.setTint(tint = color);
            engine.setAlpha(Math.round(255 * fade));
            engine.draw(canvas);
        }
        if (spin) {
            paint.setStrokeWidth(2);
            paint.setColor(0x50000000);
            canvas.drawCircle(0,0,21,paint);
            paint.setColor(0xffffffff);
            paint.setAlpha(Math.round(242 * fade));
            float angle = animate ? ((SystemClock.uptimeMillis()-started)%SPIN_MS)*360f/SPIN_MS : 0;
            canvas.drawArc(-21,-21,21,21,angle-135,180,false,paint);
        }
        canvas.restore();
    }
}
