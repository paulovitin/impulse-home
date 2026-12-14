package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Build;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.SeekBar;

/** Discrete fan levels with a held touch preview and the standard Android range actions. */
final class NativePanelClimateFan extends SeekBar implements SeekBar.OnSeekBarChangeListener {
    private final NativePanelClimate.Climate climate;
    private final NativePanels ui;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final boolean popup;
    private boolean touching, dragged;
    private float startX, startY;
    private float emphasis;
    private ValueAnimator lift;
    private int activePointer, session;
    private boolean wake;
    private int accent, idle;
    private View pressedStep;

    NativePanelClimateFan(NativePanelClimate.Climate climate, boolean popup) {
        super(climate.ui.context);
        this.climate = climate;
        this.popup = popup;
        ui = climate.ui;
        setContentDescription("Nível de ventilação");
        setMinimumHeight(ui.dp(popup ? 40 : 32));
        setPadding(0, 0, 0, 0);
        setOnSeekBarChangeListener(this);
    }

    void refresh() {
        boolean enabled = climate.enabled();
        if (isEnabled() != enabled) setEnabled(enabled);
        if (touching && (!enabled || session != ui.vehicleSession())) finishTouch();
        // A held gesture owns the level, but its next move uses the latest reported scale.
        int max = climate.maxFan();
        if (getMax() != max) setMax(max);
        if (!touching) {
            int level = shownLevel();
            if (getProgress() != level) setProgress(level);
        }
        int newAccent = climate.ionsOn() ? NativePanelClimateHalo.tint(ui.night()) : ui.accent();
        int newIdle = popup ? (ui.night() ? 0x24ffffff : 0x24182a38)
                : ui.night() ? 0xff3b4955 : 0xffc7d6e0;
        if (newAccent != accent || newIdle != idle) {
            accent = newAccent;
            idle = newIdle;
            invalidate();
        }
    }

    @Override protected synchronized void onDraw(Canvas canvas) {
        int max = getMax();
        int level = getProgress();
        if (max == 0) return;
        float pitch = (float) getWidth() / max;
        float gap = Math.min(ui.dp(7), pitch / 3);
        float ordinaryHeight = ui.dp(9);
        float pressedHeight = ui.dp(14);
        float center = getHeight() / 2f;
        for (int i = 0; i < max; i++) {
            boolean filled = i < level;
            float half = (ordinaryHeight + (filled ? (pressedHeight - ordinaryHeight) * emphasis : 0f)) / 2f;
            float left = i * pitch;
            paint.setColor(filled ? accent : idle);
            if (!isEnabled()) paint.setAlpha(paint.getAlpha() * 100 / 255);
            canvas.drawRoundRect(left, center - half, left + pitch - gap, center + half, half, half, paint);
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        return touchStrip(this, event);
    }

    boolean touchStrip(View source, MotionEvent event) {
        if (touching && session != ui.vehicleSession()) {
            finishTouch();
            if (event.getActionMasked() != MotionEvent.ACTION_DOWN) return true;
        }
        boolean gap = source == getParent();
        float barOffset = (gap ? 0 : source.getLeft()) - getLeft();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (!isEnabled()) return false;
                if (!popup) ui.action("climateWidgetTouch");
                touching = true;
                session = ui.vehicleSession();
                activePointer = event.getPointerId(0);
                startX = event.getX() + barOffset;
                startY = event.getY();
                pressedStep = !gap && source != this ? source : null;
                if (pressedStep != null) pressedStep.setPressed(true);
                if (popup && getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!touching) return false;
                int pointer = event.findPointerIndex(activePointer);
                if (pointer < 0) {
                    finishTouch();
                    return true;
                }
                float x = event.getX(pointer) + barOffset;
                if (!popup && !dragged && NativePanelClimateData.yieldControlToDesktop(
                        x - startX, event.getY(pointer) - startY, ui.dp(10))) {
                    finishTouch();
                    return true;
                }
                if (!dragged && Math.abs(x - startX) >= ui.dp(NativePanelClimateData.SCRUB_THRESHOLD)) {
                    if (!popup && getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                    dragged = true;
                    wake = !climate.power();
                    ui.supersedeClimateAdjustment(NativePanelClimate.FAN);
                    clearPressedStep();
                    setEmphasis(true);
                }
                if (dragged) {
                    int next = level(x);
                    if (next != getProgress()) wake = !climate.power();
                    setProgress(next);
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (!touching) return false;
                boolean scrubbed = dragged;
                View clicked = pressedStep;
                boolean inBounds = event.getX() >= 0 && event.getX() < source.getWidth()
                        && event.getY() >= 0 && event.getY() < source.getHeight();
                int target = scrubbed ? getProgress() : level(event.getX() + barOffset);
                finishTouch();
                if (scrubbed) climate.fan(target, false, wake);
                else if (inBounds && clicked != null) clicked.performClick();
                else if (inBounds && !gap) {
                    performClick();
                    climate.fan(Math.max(1, target), true);
                }
                refresh();
                return true;
            case MotionEvent.ACTION_POINTER_UP:
                if (touching && event.getPointerId(event.getActionIndex()) == activePointer) finishTouch();
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (touching) finishTouch();
                return true;
            default:
                return touching;
        }
    }

    private int level(float x) {
        return NativePanelClimateData.fanLevel(x, getWidth(), getMax());
    }

    private int shownLevel() { return climate.running() ? climate.fan() : 0; }

    private void finishTouch() {
        touching = false;
        clearPressedStep();
        if (dragged) setEmphasis(false);
        dragged = false;
        if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(false);
        setProgress(shownLevel());
        invalidate();
    }

    private void clearPressedStep() {
        if (pressedStep == null) return;
        pressedStep.setPressed(false);
        pressedStep = null;
    }

    private void setEmphasis(boolean active) {
        float target = active ? 1f : 0f;
        if (lift != null) lift.cancel();
        if (!isAttachedToWindow() || !isShown() || (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled())) {
            emphasis = target;
            invalidate();
            return;
        }
        if (emphasis == target) return;
        if (lift == null) {
            lift = new ValueAnimator();
            lift.setDuration(NativePanelClimateData.FAN_LIFT_MS);
            lift.setInterpolator(new PathInterpolator(.25f, .1f, .25f, 1f));
            lift.addUpdateListener(animation -> {
                emphasis = (float) animation.getAnimatedValue();
                invalidate();
            });
        }
        lift.setFloatValues(emphasis, target);
        lift.start();
    }

    @Override protected void onDetachedFromWindow() {
        if (lift != null) lift.cancel();
        touching = dragged = false;
        clearPressedStep();
        emphasis = 0f;
        super.onDetachedFromWindow();
    }

    @Override public void onProgressChanged(SeekBar bar, int level, boolean fromUser) {
        if (fromUser && !touching) climate.fan(level, true);
    }
    @Override public void onStartTrackingTouch(SeekBar bar) {}
    @Override public void onStopTrackingTouch(SeekBar bar) {}
}
