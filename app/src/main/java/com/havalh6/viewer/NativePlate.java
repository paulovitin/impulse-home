package com.havalh6.viewer;

import android.content.res.AssetManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;

/** Drawn only when a plate is enabled or edited. Both sides share the texture. */
final class NativePlate {
    static final String FONT = "fonts/gl-nummernschild-mtl.ttf";
    private final AssetManager assets;
    private Typeface letters;

    // The long edge of each placeholder runs across the car (world Z).
    static float width(float hostSpan) {
        return hostSpan * .94f;
    }

    NativePlate(AssetManager assets) {
        this.assets = assets;
    }

    void draw(Canvas canvas, String text) {
        int saved = canvas.save();
        canvas.scale(canvas.getWidth() / 256f, canvas.getHeight() / 84f);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        paint.setColor(0xfff7f7f5);
        canvas.drawRoundRect(0, 0, 256, 84, 6, 6, paint);
        paint.setColor(0xff0b3d91);
        canvas.drawRoundRect(0, 0, 256, 21, 6, 6, paint);
        canvas.drawRect(0, 12, 256, 21, paint);
        paint.setColor(Color.WHITE);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        paint.setTextSize(13);
        paint.setLetterSpacing(.06f);
        canvas.drawText("BRASIL", 128, 16, paint);
        paint.setLetterSpacing(0);
        drawEmblems(canvas, paint);
        paint.setColor(0xff8a8a8a);
        for (int x = 0; x < 6; x++) {
            for (int y = 0; y < 6; y++) {
                if ((x * 7 + y * 3 + x * y) % 3 != 0)
                    canvas.drawRect(8 + x * 2.5f, 26 + y * 2.5f, 10.5f + x * 2.5f, 28.5f + y * 2.5f, paint);
            }
        }
        paint.setColor(0xff111111);
        paint.setTextSize(12);
        paint.setTextAlign(Paint.Align.LEFT);
        canvas.drawText("BR", 8, 79, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2);
        canvas.drawRoundRect(2.5f, 2.5f, 253.5f, 81.5f, 4.5f, 4.5f, paint);
        if (!text.isEmpty()) drawLetters(canvas, paint, text);
        canvas.restoreToCount(saved);
    }

    private static void drawEmblems(Canvas canvas, Paint paint) {
        Path path = new Path();
        for (int i = 0; i < 4; i++) {
            float offset = (i - 1.5f) / 1.5f;
            float x = 24.32f + offset * 7.25f, y = 6.3f + Math.abs(offset) * 1.89f;
            path.rewind();
            path.moveTo(x, y - 1.58f);
            for (int j = 1; j < 10; j++) {
                double angle = j * Math.PI / 5;
                float radius = (j % 2 == 0) ? 1.58f : .71f;
                path.lineTo(x + (float) Math.sin(angle) * radius, y - (float) Math.cos(angle) * radius);
            }
            path.close();
            canvas.drawPath(path, paint);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        canvas.drawArc(16.45f, 5.04f, 32.2f, 20.79f, 219.6f, 100.8f, false, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(6);
        canvas.drawText("MERCOSUL", 24.32f, 17, paint);
        paint.setColor(0xff009c3b);
        canvas.drawRect(215.5f, 3, 247, 18, paint);
        paint.setColor(0xffffdf00);
        path.rewind();
        path.moveTo(231.25f, 4);
        path.lineTo(244.5f, 10.5f);
        path.lineTo(231.25f, 17);
        path.lineTo(218, 10.5f);
        path.close();
        canvas.drawPath(path, paint);
        paint.setColor(0xff002776);
        canvas.drawCircle(231.25f, 10.5f, 4, paint);
        paint.setColor(Color.WHITE);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawArc(226, 7.3f, 236.5f, 17.8f, 219.6f, 100.8f, false, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private void drawLetters(Canvas canvas, Paint paint, String text) {
        if (letters == null) letters = Typeface.createFromAsset(assets, FONT);
        paint.setTypeface(letters);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(100);
        float widest = 20;
        for (int i = 0; i < text.length(); i++) widest = Math.max(widest, paint.measureText(text, i, i + 1));
        // The FE-Mittelschrift caps occupy 60% of the em. Size the whole line
        // from the widest glyph and preserve the seven slots during editing.
        float pitch = 256 * .8f / Math.max(7, text.length());
        float size = (float) Math.floor(Math.min(63 * .64f / .60f, pitch * 92 / widest));
        paint.setTextSize(size);
        float baseline = 21 + 63 * .52f + size * .30f;
        for (int i = 0; i < text.length(); i++)
            canvas.drawText(text, i, i + 1, 128 + (i - (text.length() - 1) * .5f) * pitch, baseline, paint);
    }
}
