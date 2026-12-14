package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

/** A cached radial blend over the finished scene, below the dashboard controls. */
final class NativeSceneVignette extends View {
    private final Paint paint = new Paint();
    private final Matrix transform = new Matrix();
    private int color;

    NativeSceneVignette(Context context) {
        super(context);
        setVisibility(INVISIBLE);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    void setTint(String rgb,int strength) {
        int next = NativeAppearance.vignetteColor(rgb,strength);
        if (color == next) return;
        color = next;
        Shader gradient = color >>> 24 == 0 ? null : new RadialGradient(0,0,1,
                color & 0x00ffffff,color,Shader.TileMode.CLAMP);
        paint.setShader(gradient);
        sizeGradient(getWidth(),getHeight());
        setVisibility(gradient == null ? INVISIBLE : VISIBLE);
        invalidate();
    }

    void setOverScene(boolean enabled) {
        // In wallpaper-only layouts preserve the gradient below the wallpaper.
        setTranslationZ(enabled ? 0f : -1f);
    }

    @Override protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight) {
        super.onSizeChanged(width,height,oldWidth,oldHeight);
        sizeGradient(width,height);
    }

    private void sizeGradient(int width,int height) {
        Shader gradient = paint.getShader();
        if (gradient == null) return;
        transform.setScale(Math.max(1,width*.5f),Math.max(1,height*.5f));
        transform.postTranslate(width*.5f,height*.5f);
        gradient.setLocalMatrix(transform);
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawRect(0,0,getWidth(),getHeight(),paint);
    }
}
