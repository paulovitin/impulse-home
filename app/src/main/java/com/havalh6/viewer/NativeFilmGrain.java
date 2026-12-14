package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;

import java.util.Random;

/** Only created for dashboards that have the legacy animated grain option enabled. */
final class NativeFilmGrain extends View {
    private static final int[] X = {0,-2,3,-1,4,-3,2,-4,1,3};
    private static final int[] Y = {0,-3,2,4,-1,3,-4,1,3,-2};
    private final Paint paint = new Paint();

    NativeFilmGrain(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        Random random = new Random(81);
        int[] pixels = new int[256 * 256];
        for (int i=0;i<pixels.length;i++) pixels[i] = 0xff000000 | random.nextInt(256)*0x010101;
        Bitmap tile = Bitmap.createBitmap(pixels,256,256,Bitmap.Config.ARGB_8888);
        paint.setShader(new BitmapShader(tile,Shader.TileMode.REPEAT,Shader.TileMode.REPEAT));
        paint.setAlpha(7);
    }

    @Override protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        int step = (int)(now / 50 % X.length);
        int save = canvas.save();
        canvas.translate(Math.round(X[step]*getWidth()*.02f),Math.round(Y[step]*getHeight()*.02f));
        canvas.drawPaint(paint);
        canvas.restoreToCount(save);
        if (getWindowVisibility()==VISIBLE && isShown()) postInvalidateDelayed(50-now%50);
    }
}
