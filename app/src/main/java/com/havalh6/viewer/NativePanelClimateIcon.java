package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.PathInterpolator;
import android.widget.Button;

/** The climate controls paint a glyph, underline and seat levels in accessible touch targets. */
final class NativePanelClimateIcon extends View {
    private final NativePanels ui;
    private final NativePanelClimateGlyph glyph;
    private final NativePanelClimateGlyph.Kind kind;
    private final int size;
    private final boolean indicator;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int level, maximum, accent;
    private boolean widgetControl;
    private boolean chevronScrubbing;
    private ValueAnimator seatFade;
    private float seatLight, seatTarget = Float.NaN;

    NativePanelClimateIcon(NativePanels ui, NativePanelClimateGlyph.Kind kind, int size, boolean indicator,
                           String description, Runnable action) {
        super(ui.context);
        this.ui = ui;
        this.kind = kind;
        this.size = ui.dp(size);
        this.indicator = indicator;
        glyph = new NativePanelClimateGlyph(ui, kind, size);
        glyph.setCallback(this);
        setContentDescription(description);
        setFocusable(true);
        setOnClickListener(v -> {
            if (!isEnabled()) return;
            if (widgetControl) ui.action("climateWidgetTouch");
            action.run();
        });
    }

    void suppressAutomaticPopupOnTouch() { widgetControl = true; }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (widgetControl && isEnabled() && event.getActionMasked() == MotionEvent.ACTION_DOWN) ui.action("climateWidgetTouch");
        return super.onTouchEvent(event);
    }

    void update(boolean selected, boolean enabled) {
        boolean selectionChanged = isSelected() != selected;
        int nextAccent = kind == NativePanelClimateGlyph.Kind.POWER || kind == NativePanelClimateGlyph.Kind.IONS
                ? NativePanelClimateHalo.tint(ui.night()) : ui.accent();
        if (accent != nextAccent || isEnabled() != enabled || selectionChanged) {
            accent = nextAccent;
            setEnabled(enabled);
            setSelected(selected);
            invalidate();
        }
        if (kind == NativePanelClimateGlyph.Kind.SEAT) {
            updateSeat();
            return;
        }
        glyph.update(selected, enabled);
        updateGlyphAlpha();
    }

    void setChevronScrubbing(boolean active) {
        if (chevronScrubbing == active) return;
        chevronScrubbing = active;
        updateGlyphAlpha();
    }

    private boolean chevron() {
        return kind == NativePanelClimateGlyph.Kind.UP || kind == NativePanelClimateGlyph.Kind.DOWN;
    }

    private boolean fanStep() {
        return kind == NativePanelClimateGlyph.Kind.FAN_LOW || kind == NativePanelClimateGlyph.Kind.FAN_HIGH;
    }

    private void updateGlyphAlpha() {
        if (glyph == null || kind == NativePanelClimateGlyph.Kind.SEAT) return;
        int alpha = !isEnabled() ? 76 : isPressed() || isSelected() ? 255 : 140;
        if (chevron()) alpha = chevronScrubbing ? 31 : isEnabled() && isPressed() ? 217 : 76;
        if (fanStep() && isEnabled() && !isPressed()) alpha = 158;
        glyph.setAlpha(alpha);
    }

    private void updateSeat() {
        float target = isSelected() && isEnabled() ? 1f : 0f;
        boolean animate = !Float.isNaN(seatTarget) && isEnabled() && isAttachedToWindow() && isShown()
                && (Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled());
        if (!animate) {
            if (seatFade != null) seatFade.cancel();
            seatLight = target;
        } else if (seatTarget != target) {
            if (seatFade != null) seatFade.cancel();
            if (seatLight != target) animateSeatTo(target);
        }
        seatTarget = target;
        paintSeat();
    }

    private void animateSeatTo(float target) {
        if (seatFade == null) {
            seatFade = new ValueAnimator();
            seatFade.setDuration(NativePanelClimateData.SEAT_FADE_MS);
            seatFade.setInterpolator(new PathInterpolator(.25f, .1f, .25f, 1f));
            seatFade.addUpdateListener(frame -> {
                seatLight = (float) frame.getAnimatedValue();
                paintSeat();
            });
        }
        seatFade.setFloatValues(seatLight, target);
        seatFade.start();
    }

    private void paintSeat() {
        int dimmed = isSelected() ? accent : ui.muted();
        glyph.tintSeat(isEnabled() ? NativePanelClimateData.seatColor(ui.ink(), accent, seatLight) : dimmed);
        glyph.setAlpha(isEnabled() ? NativePanelClimateData.seatOpacity(seatLight) : 76);
    }

    @Override protected void onDetachedFromWindow() {
        if (seatFade != null) {
            seatFade.cancel();
            seatLight = seatTarget;
            paintSeat();
        }
        super.onDetachedFromWindow();
    }

    void setLevel(int value, int max) {
        if (level == value && maximum == max) return;
        level = value;
        maximum = max;
        invalidate();
    }

    @Override protected boolean verifyDrawable(Drawable who) {
        return who == glyph || super.verifyDrawable(who);
    }

    @Override public CharSequence getAccessibilityClassName() { return Button.class.getName(); }

    @SuppressWarnings("deprecation") // Android 9 exposes the boolean checked value.
    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (indicator) {
            info.setCheckable(true);
            info.setChecked(isSelected());
        }
    }

    @Override protected void drawableStateChanged() {
        super.drawableStateChanged();
        updateGlyphAlpha();
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        int x = getWidth() / 2, y = getHeight() / 2;
        canvas.save();
        if (isPressed() && isEnabled() && !chevron() && !fanStep()) canvas.scale(.94f, .94f, x, y);
        int iconY = y - ui.dp(maximum > 0 ? 8 : indicator ? 4 : 0);
        glyph.setBounds(x - size / 2, iconY - size / 2, x - size / 2 + size, iconY - size / 2 + size);
        glyph.draw(canvas);
        if (indicator && isSelected() && isEnabled()) {
            paint.setColor(accent);
            int bottom = getHeight() - ui.dp(4);
            canvas.drawRoundRect(x - ui.dp(9), bottom - ui.dp(3), x + ui.dp(9), bottom, ui.dp(2), ui.dp(2), paint);
        }
        if (maximum > 0) {
            float pitch = Math.max(0f, Math.min(ui.dp(12), (getWidth() - ui.dp(6)) / (float) maximum));
            float first = x - pitch * (maximum - 1) * .5f;
            float dotY = iconY + size * .5f + ui.dp(9);
            float radius = Math.min(ui.dp(3.5f), pitch * .3f);
            int opacity = kind == NativePanelClimateGlyph.Kind.SEAT
                    ? NativePanelClimateData.seatOpacity(seatLight) : 255;
            // The Web seat keeps its reported LEDs when the whole control is dimmed.
            if (!isEnabled()) opacity = 76;
            for (int i = 0; i < maximum; i++) {
                boolean on = i < level;
                paint.setColor(on ? accent : ui.ink());
                paint.setAlpha(on ? opacity : 56 * opacity / 255);
                canvas.drawCircle(first + i * pitch, dotY, radius, paint);
            }
        }
        canvas.restore();
    }
}
