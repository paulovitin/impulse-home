package com.havalh6.viewer;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;

/** Bake the gradient coordinates on resize. No bitmap capture or per-frame blur. */
class NativeFrostSurface extends GradientDrawable {
    private final Paint sheen = new Paint();
    private final Paint glow = new Paint();
    private final boolean light, power;

    NativeFrostSurface(boolean light, boolean power, int radius, int stroke, int fill) {
        this.light = light;
        this.power = power;
        setColor(power ? (light ? 0xfff1f5f7 : 0xff172129) : fill);
        setStroke(stroke, light ? 0x38233140 : 0x29ffffff);
        setCornerRadius(radius);
    }

    @Override public void getOutline(Outline outline) {
        super.getOutline(outline);
        outline.setAlpha(light ? .55f : .9f);
    }

    @Override protected void onBoundsChange(Rect rect) {
        super.onBoundsChange(rect);
        if (power || rect.isEmpty()) return;
        float dx = .92718f, dy = .37461f; // CSS 112 degrees
        float length = (rect.width() * dx + rect.height() * dy) * (light ? .42f : .36f);
        sheen.setShader(new LinearGradient(0, 0, length * dx, length * dy,
                light ? 0x47ffffff : 0x11ffffff, 0x00ffffff, Shader.TileMode.CLAMP));
        if (!light) glow.setShader(new RadialGradient(rect.width() * .18f, 0,
                (float) Math.hypot(rect.width() * .82f, rect.height()) * .44f,
                0x12ffffff, 0x00ffffff, Shader.TileMode.CLAMP));
    }

    @Override public void draw(Canvas canvas) {
        super.draw(canvas);
        if (power) return;
        canvas.drawRect(getBounds(), sheen);
        if (!light) canvas.drawRect(getBounds(), glow);
    }
}
