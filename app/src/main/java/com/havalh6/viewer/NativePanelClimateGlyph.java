package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.view.Gravity;
import android.widget.TextView;

/** Climate symbols on a 24-point grid, with the original masked airflow artwork when available. */
final class NativePanelClimateGlyph extends Drawable {
    enum Kind {
        POWER, AC, AUTO, SYNC, RECIRCULATION, FRONT, REAR, IONS, AQS, SEAT,
        FACE, FACE_FEET, FEET, FEET_GLASS, FAN_LOW, FAN_HIGH, AIR_QUALITY, SETTINGS, UP, DOWN
    }

    private static final Path HEAT = new Path();
    static {
        HEAT.moveTo(0, 0);
        HEAT.cubicTo(-3, -3, 2, -4, 0, -8);
        HEAT.moveTo(-2, -6);
        HEAT.lineTo(0, -8);
        HEAT.lineTo(2, -6);
    }

    private final NativePanels ui;
    private final Kind kind;
    private final int size;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF destination = new RectF(1, 1, 23, 23);
    private Bitmap bitmap;
    private String asset = "";
    private ColorFilter filter;
    private int tint, alpha = 255;

    NativePanelClimateGlyph(NativePanels ui, Kind kind, int size) {
        this.ui = ui;
        this.kind = kind;
        this.size = ui.dp(size);
        paint.setStrokeWidth(1.6f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    }

    static Kind toggle(String key) {
        switch (key) {
            case "car.hvac.power_mode": return Kind.POWER;
            case "car.hvac.ac_enable": return Kind.AC;
            case "car.hvac.auto_enable": return Kind.AUTO;
            case "car.hvac.sync_enable": return Kind.SYNC;
            case "car.hvac.cycle_mode": return Kind.RECIRCULATION;
            case "car.hvac.front_defrost_enable": return Kind.FRONT;
            case "car.hvac.rear_defrost_enable": return Kind.REAR;
            case "car.hvac.anion_enable": return Kind.IONS;
            case "car.hvac.aqs_enable": return Kind.AQS;
            default: return null;
        }
    }

    static Kind blower(int mode) {
        switch (mode) {
            case 0: return Kind.FACE;
            case 1: return Kind.FACE_FEET;
            case 2: return Kind.FEET;
            default: return Kind.FEET_GLASS;
        }
    }

    void centerIn(TextView button) {
        button.setForegroundGravity(Gravity.CENTER);
        button.setForeground(this);
    }

    void besideText(TextView button) {
        setBounds(0, 0, size, size);
        button.setCompoundDrawablePadding(ui.dp(5));
        button.setCompoundDrawablesRelative(this, null, null, null);
    }

    void update(boolean selected, boolean enabled) {
        int next = !enabled ? ui.muted()
                : selected && (kind == Kind.IONS || kind == Kind.POWER) ? NativePanelClimateHalo.tint(ui.night())
                : selected ? ui.accent() : ui.ink();
        if (tint != next) {
            tint = next;
            filter = new PorterDuffColorFilter(tint, PorterDuff.Mode.SRC_IN);
            invalidateSelf();
        }
        switch (kind) {
            case FACE: load("blower-face"); break;
            case FACE_FEET: load("blower-facefeet"); break;
            case FEET: load("blower-feet"); break;
            case FEET_GLASS: load("blower-feetglass"); break;
            case RECIRCULATION: load(selected ? "recirc-in" : "recirc-out"); break;
            default: break;
        }
    }

    void tintSeat(int color) {
        if (tint == color) return;
        tint = color;
        invalidateSelf();
    }

    private void load(String name) {
        if (asset.equals(name)) return;
        asset = name;
        bitmap = null;
        invalidateSelf();
        ui.art.load("ui/icons/clima/" + name + ".png", image -> {
            if (!asset.equals(name) || bitmap == image) return;
            bitmap = image;
            invalidateSelf();
        });
    }

    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }

    @Override public void draw(Canvas c) {
        Rect bounds = getBounds();
        float scale = Math.min(bounds.width(), bounds.height()) / 24f;
        c.save();
        c.translate(bounds.exactCenterX() - 12 * scale, bounds.exactCenterY() - 12 * scale);
        c.scale(scale, scale);
        paint.setColor(tint);
        paint.setAlpha(alpha);
        paint.setStyle(Paint.Style.STROKE);
        if (bitmap != null) {
            paint.setColorFilter(filter);
            c.drawBitmap(bitmap, null, destination, paint);
            paint.setColorFilter(null);
        } else {
            vector(c);
        }
        c.restore();
    }

    private void vector(Canvas c) {
        switch (kind) {
            case POWER:
                c.drawArc(4, 4, 20, 20, -52, 284, false, paint);
                c.drawLine(12, 2, 12, 11, paint);
                break;
            case AC: case AUTO: case FAN_LOW: case FAN_HIGH:
                fan(c);
                break;
            case SYNC:
                c.save();
                c.rotate(-40, 12, 10);
                c.drawRoundRect(2, 7, 13, 12, 2.5f, 2.5f, paint);
                c.drawRoundRect(11, 7, 22, 12, 2.5f, 2.5f, paint);
                c.restore();
                caption(c, "SYNC");
                break;
            case FRONT: case REAR:
                defrost(c);
                break;
            case IONS:
                c.drawCircle(11, 11, 4, paint);
                c.drawCircle(19, 5, 2, paint);
                c.drawCircle(18, 17, 2.5f, paint);
                c.drawCircle(5, 19, 1.7f, paint);
                c.drawCircle(4, 5, 1.4f, paint);
                break;
            case UP: case DOWN:
                int tip = kind == Kind.UP ? 9 : 15;
                int flank = kind == Kind.UP ? 14 : 10;
                c.drawLine(7, flank, 12, tip, paint);
                c.drawLine(12, tip, 17, flank, paint);
                break;
            case SEAT:
                paint.setStyle(Paint.Style.FILL);
                c.scale(24f / 33, 24f / 33);
                c.drawPath(NativePanelClimatePaths.SEAT, paint);
                break;
            case AIR_QUALITY:
                c.drawRoundRect(6, 3, 19, 21, 3, 3, paint);
                for (int y = 8; y <= 16; y += 4) {
                    c.drawLine(2, y, 6, y, paint);
                    c.drawLine(9, y, 16, y, paint);
                }
                break;
            case SETTINGS:
                for (int y = 5; y <= 19; y += 7) {
                    int x = y == 12 ? 16 : 8;
                    c.drawLine(2, y, x - 2.5f, y, paint);
                    c.drawCircle(x, y, 2.5f, paint);
                    c.drawLine(x + 2.5f, y, 22, y, paint);
                }
                break;
            case AQS: case RECIRCULATION:
                c.drawArc(4, 4, 20, 20, -105, 306, false, paint);
                arrow(c, 20, 15, 16, 18);
                if (kind == Kind.AQS) caption(c, "AQS");
                else c.drawLine(6, 11, 18, 11, paint);
                break;
            default:
                c.drawCircle(5, 9, 2.4f, paint);
                c.drawLine(5, 12, 5, 18, paint);
                if (kind == Kind.FACE || kind == Kind.FACE_FEET) arrow(c, 8, 8, 21, 8);
                if (kind != Kind.FACE) arrow(c, 9, 15, 21, 19);
                if (kind == Kind.FEET_GLASS) arrow(c, 12, 10, 20, 4);
                break;
        }
    }

    private void fan(Canvas c) {
        boolean automatic = kind == Kind.AC || kind == Kind.AUTO;
        paint.setStyle(Paint.Style.FILL);
        if (automatic) {
            c.save();
            c.translate(12, 8);
            c.scale(.72f, .72f);
            c.translate(-12, -12);
        }
        c.drawPath(NativePanelClimatePaths.FAN, paint);
        if (automatic) {
            c.restore();
            caption(c, kind == Kind.AC ? "A/C" : "AUTO");
        }
    }

    private void defrost(Canvas c) {
        if (kind == Kind.FRONT) {
            c.drawArc(1, 3, 23, 10, 195, 150, false, paint);
            c.drawLine(2, 6, 4, 17, paint);
            c.drawLine(22, 6, 20, 17, paint);
        } else {
            c.drawRoundRect(2, 4, 22, 19, 2, 2, paint);
        }
        c.save();
        c.translate(7, 16);
        for (int i = 0; i < 3; i++) {
            c.drawPath(HEAT, paint);
            c.translate(5, 0);
        }
        c.restore();
    }

    private void arrow(Canvas c, float x, float y, float tx, float ty) {
        c.drawLine(x, y, tx, ty, paint);
        float angle = (float) Math.atan2(y - ty, x - tx);
        c.drawLine(tx, ty, tx + 3 * (float) Math.cos(angle + .5), ty + 3 * (float) Math.sin(angle + .5), paint);
        c.drawLine(tx, ty, tx + 3 * (float) Math.cos(angle - .5), ty + 3 * (float) Math.sin(angle - .5), paint);
    }

    private void caption(Canvas c, String label) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(7.5f);
        c.drawText(label, 12, 22, paint);
    }

    @Override public void setAlpha(int value) {
        if (alpha != value) {
            alpha = value;
            invalidateSelf();
        }
    }
    @Override public void setColorFilter(ColorFilter filter) {}
    @SuppressWarnings("deprecation")
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
