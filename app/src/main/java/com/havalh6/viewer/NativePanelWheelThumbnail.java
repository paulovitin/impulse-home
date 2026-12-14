package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;

import java.util.function.BooleanSupplier;

/** The catalog's square thumbnail and its loading indicator. */
final class NativePanelWheelThumbnail extends Drawable {
    private static final int ACCENT = 0xff4fd6e8;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final BooleanSupplier active;
    private final Runnable frame = this::invalidateSelf;
    private Bitmap image;
    private boolean loadingImage = true;
    private boolean loadingWheel;
    private long wheelStart;

    NativePanelWheelThumbnail(BooleanSupplier active) { this.active = active; }

    void setImage(Bitmap bitmap) {
        image = bitmap;
        loadingImage = false;
        update();
    }

    void setLoadingWheel(boolean loading) {
        if (loadingWheel==loading) return;
        loadingWheel = loading;
        if (loading) wheelStart = SystemClock.uptimeMillis();
        update();
    }

    void stop() { unscheduleSelf(frame); }

    private void update() {
        stop();
        invalidateSelf();
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        long now = SystemClock.uptimeMillis();
        boolean animate = (loadingImage || loadingWheel) && isVisible() && active.getAsBoolean();
        boolean busy = loadingWheel && animate;
        if (image==null) {
            drawPlaceholder(canvas,bounds,animate && loadingImage ? now : 0);
        } else {
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(busy ? 77 : 255);
            canvas.drawBitmap(image,null,bounds,paint);
        }
        if (busy) {
            float x = bounds.exactCenterX(), y = bounds.exactCenterY();
            float radius = bounds.width() * 7f / 62f;
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(bounds.width() * 2f / 62f);
            paint.setColor(0x47000000);
            canvas.drawCircle(x,y,radius,paint);
            paint.setColor(ACCENT);
            float angle = -135 + (now-wheelStart)%900 * .4f;
            canvas.drawArc(x-radius,y-radius,x+radius,y+radius,angle,90,false,paint);
        }
        if (animate && (loadingImage || busy)) {
            stop();
            scheduleSelf(frame,now+16);
        }
    }

    private void drawPlaceholder(Canvas canvas,Rect bounds,long time) {
        canvas.save();
        canvas.translate(bounds.left,bounds.top);
        canvas.scale(bounds.width()/64f,bounds.height()/64f);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2.5f);
        paint.setColor(ACCENT);
        paint.setAlpha(time==0 ? 35 : 35 + (int)(21 * (1-Math.cos(time%1600 * Math.PI / 800))));
        canvas.drawCircle(32,32,26,paint);
        canvas.drawCircle(32,32,7,paint);
        canvas.drawLine(32,10,32,21,paint);
        canvas.drawLine(32,43,32,54,paint);
        canvas.drawLine(10,32,21,32,paint);
        canvas.drawLine(43,32,54,32,paint);
        canvas.restore();
    }

    @Override public void setAlpha(int alpha) {}
    @Override public void setColorFilter(ColorFilter filter) {}
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
