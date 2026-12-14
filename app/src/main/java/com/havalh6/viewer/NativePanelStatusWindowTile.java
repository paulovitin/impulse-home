package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.Build;
import android.text.TextUtils;
import android.widget.TextView;

/** Shows the three reported glass states without presenting a partial state as a travel measurement. */
final class NativePanelStatusWindowTile extends TextView {
    private final NativePanels ui;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF area = new RectF();
    private final Matrix placement = new Matrix();
    private final int radius;
    private final int horizontal, vertical;
    private final Shader fillGradient = new LinearGradient(0, 0, 0, 1, 0x4d63d9e7, 0x1a63d9e7, Shader.TileMode.CLAMP);
    private ValueAnimator animation;
    private float target = -1, fill;
    private int accent, muted, outline;

    NativePanelStatusWindowTile(NativePanels ui, String direction) {
        super(ui.context);
        this.ui = ui;
        horizontal = "↖↙".contains(direction) ? -1 : 1;
        vertical = "↖↗".contains(direction) ? -1 : 1;
        radius = ui.dp(9);
        setMinHeight(ui.dp(108));
        setTextSize(10);
        setIncludeFontPadding(false);
        setMaxLines(2);
        setEllipsize(TextUtils.TruncateAt.END);
        setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
        paint.setTypeface(Typeface.DEFAULT_BOLD);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setTextAlign(Paint.Align.CENTER);
    }

    void update(double state, String label, String description, boolean enabled, boolean moving) {
        if (isEnabled() != enabled) setEnabled(enabled);
        ui.text(this, label.toUpperCase(java.util.Locale.ROOT));
        if (getContentDescription() == null || !description.contentEquals(getContentDescription())) {
            setContentDescription(description);
        }
        int nextAccent = ui.accent(), nextOutline = ui.outline(), nextMuted = ui.muted();
        float next = displayFill(state, moving, target);
        boolean changed = target != next;
        if (!changed && accent == nextAccent && outline == nextOutline && muted == nextMuted
                && getCurrentTextColor() == (enabled && next > 0 ? nextAccent : nextMuted)) return;
        accent = nextAccent;
        muted = nextMuted;
        outline = nextOutline;
        setTextColor(enabled && next > 0 ? accent : muted);
        if (isSelected() != (next > 0)) setSelected(next > 0);
        if (changed) setFill(next);
        invalidate();
    }

    static float visualFill(double state) { return state == 2 ? 1f : state == 3 ? .45f : 0f; }

    static float displayFill(double state, boolean moving, float lastConfirmed) {
        return moving && state == 0 ? Math.max(0, lastConfirmed) : visualFill(state);
    }

    private void setFill(float next) {
        if (animation != null) animation.cancel();
        boolean animate = target >= 0 && ui.foreground && isAttachedToWindow() && isShown() && hasWindowFocus()
                && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled());
        target = next;
        if (!animate) {
            fill = target;
            return;
        }
        animation = ValueAnimator.ofFloat(fill, target);
        animation.setDuration(220);
        animation.addUpdateListener(frame -> {
            fill = (float) frame.getAnimatedValue();
            invalidate();
        });
        animation.start();
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        float line = ui.dp(1) / 2f;
        area.set(line, line, w - line, h - line);
        clip.rewind();
        clip.addRoundRect(area, radius, radius, Path.Direction.CW);
    }

    @Override protected void onDraw(Canvas canvas) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(ui.night() ? 0x0cffffff : 0x0c233447);
        canvas.drawRoundRect(area, radius, radius, paint);
        if (fill > 0) {
            paint.setColor(isEnabled() ? 0x2163d9e7 : 0x1063d9e7);
            canvas.drawRoundRect(area, radius, radius, paint);
            int save = canvas.save();
            canvas.clipPath(clip);
            float height = area.height() * fill, top = area.bottom - height;
            placement.setScale(1f, height);
            placement.postTranslate(0, top);
            fillGradient.setLocalMatrix(placement);
            paint.setColor(isEnabled() ? 0xffffffff : 0x80ffffff);
            paint.setShader(fillGradient);
            canvas.drawRect(area.left, top, area.right, area.bottom, paint);
            paint.setShader(null);
            canvas.restoreToCount(save);
        }
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(ui.dp(1));
        paint.setColor(isEnabled() && (fill > 0 || isPressed() || isFocused()) ? 0x9963d9e7 : outline);
        canvas.drawRoundRect(area, radius, radius, paint);
        paint.setColor(getCurrentTextColor());
        paint.setStrokeWidth(ui.dp(1));
        float x = area.centerX(), y = area.centerY() - ui.dp(9), half = ui.dp(2.5f);
        float ex = x + half * horizontal, ey = y + half * vertical;
        canvas.drawLine(x - half * horizontal, y - half * vertical, ex, ey, paint);
        canvas.drawLine(ex, ey, ex - half * horizontal, ey, paint);
        canvas.drawLine(ex, ey, ex, ey - half * vertical, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setTextSize(getTextSize());
        CharSequence label = getText();
        canvas.drawText(label, 0, label.length(), x, area.centerY() + ui.dp(12), paint);
    }

    @Override public CharSequence getAccessibilityClassName() { return android.widget.Button.class.getName(); }

    private void settleFill() {
        if (animation != null) {
            animation.cancel();
            animation = null;
        }
        fill = Math.max(0, target);
    }

    @Override public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) {
            settleFill();
            invalidate();
        }
    }

    @Override protected void onDetachedFromWindow() {
        settleFill();
        super.onDetachedFromWindow();
    }
}
