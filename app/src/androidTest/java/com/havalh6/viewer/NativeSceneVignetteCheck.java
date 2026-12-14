package com.havalh6.viewer;

import android.app.Instrumentation;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.View;

final class NativeSceneVignetteCheck {
    private NativeSceneVignetteCheck() {}

    static void verify(Instrumentation runner,NativeHome home) {
        runner.runOnMainSync(() -> {
            int tint = -1;
            for (int i=0;i<home.getChildCount();i++) {
                if (home.getChildAt(i) instanceof NativeSceneVignette) tint = i;
            }
            int controls = home.indexOfChild(home.scene.markers);
            if (tint<=home.indexOfChild(home.scene) || controls<=tint || controls>=home.indexOfChild(home.desktop)) {
                throw new AssertionError("Expected vehicle, vignette, controls and dashboard in that order");
            }
            NativeSceneVignette vignette = new NativeSceneVignette(runner.getTargetContext());
            vignette.layout(0,0,201,101);
            vignette.setTint("#ff0000",50);
            Bitmap bitmap = Bitmap.createBitmap(201,101,Bitmap.Config.ARGB_8888);
            try {
                Canvas canvas = new Canvas(bitmap);
                canvas.drawColor(Color.BLACK);
                Paint body = new Paint();
                body.setColor(Color.WHITE);
                canvas.drawRect(49,24,152,77,body);
                vignette.draw(canvas);
                pixel(bitmap,100,50,Color.WHITE);
                pixel(bitmap,150,50,0xffffbfbf);
                pixel(bitmap,100,75,0xffffbfbf);
                pixel(bitmap,0,0,0xff800000);
                vignette.setTint("#ff0000",0);
                if (vignette.getVisibility() != View.INVISIBLE) {
                    throw new AssertionError("Zero vignette should skip UI drawing");
                }
            } finally {
                bitmap.recycle();
            }
        });
    }

    private static void pixel(Bitmap bitmap,int x,int y,int expected) {
        int pixel = bitmap.getPixel(x,y);
        if (Math.abs(Color.red(pixel)-Color.red(expected)) > 2
                || Math.abs(Color.green(pixel)-Color.green(expected)) > 2
                || Math.abs(Color.blue(pixel)-Color.blue(expected)) > 2 || Color.alpha(pixel) != 255) {
            throw new AssertionError("Vignette pixel ("+x+","+y+") expected "
                    +Integer.toHexString(expected)+" got "+Integer.toHexString(pixel));
        }
    }
}
