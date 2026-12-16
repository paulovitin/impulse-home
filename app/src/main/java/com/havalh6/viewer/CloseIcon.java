package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.view.View;

/** An X in a dark circle, drawn (not a glyph the car may lack): the player's and the cloud sign-in's close. */
final class CloseIcon extends View {
    private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float density;

    CloseIcon(Context c) {
        super(c);
        density = c.getResources().getDisplayMetrics().density;
        ink.setStyle(Paint.Style.STROKE);
        ink.setStrokeWidth(3 * density);
        ink.setStrokeCap(Paint.Cap.ROUND);
        ink.setColor(Color.WHITE);
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(0x8C000000);
        bg.setStroke(Math.round(density), 0x40FFFFFF);
        setBackground(bg);
        setClickable(true);
        setContentDescription("Fechar");
    }

    @Override
    protected void onDraw(Canvas c) {
        float cx = getWidth() / 2f, cy = getHeight() / 2f, r = 11 * density;
        c.drawLine(cx - r, cy - r, cx + r, cy + r, ink);
        c.drawLine(cx - r, cy + r, cx + r, cy - r, ink);
    }
}
