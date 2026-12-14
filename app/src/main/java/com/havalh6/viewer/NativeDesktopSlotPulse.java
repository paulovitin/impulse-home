package com.havalh6.viewer;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.os.Build;
import android.view.View;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;

/** One property animation for the nonoverlapping add-widget targets. */
final class NativeDesktopSlotPulse extends FrameLayout {
    static final long HALF_PERIOD_MS = 700L;
    static final float DIM_ALPHA = .72f;

    private final NativeDesktopWidgetPlacement.Mode mode;
    private ObjectAnimator pulse;

    NativeDesktopSlotPulse(Context context, NativeDesktopWidgetPlacement.Mode mode) {
        super(context);
        this.mode = mode;
    }

    @Override public boolean hasOverlappingRendering() { return false; }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncPlayback();
    }

    @Override protected void onDetachedFromWindow() {
        stopPulse();
        super.onDetachedFromWindow();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        syncPlayback();
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        syncPlayback();
    }

    @Override public void onWindowFocusChanged(boolean hasWindowFocus) {
        super.onWindowFocusChanged(hasWindowFocus);
        syncPlayback();
    }

    private void syncPlayback() {
        boolean visible = isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE && hasWindowFocus();
        if (!shouldPulse(mode, visible, animationsEnabled(), getChildCount())) {
            stopPulse();
        } else if (pulse == null) {
            pulse = ObjectAnimator.ofFloat(this, View.ALPHA, DIM_ALPHA, 1f);
            pulse.setDuration(HALF_PERIOD_MS);
            pulse.setInterpolator(new PathInterpolator(.42f, 0f, .58f, 1f));
            pulse.setRepeatCount(ValueAnimator.INFINITE);
            pulse.setRepeatMode(ValueAnimator.REVERSE);
            pulse.start();
        }
    }

    private void stopPulse() {
        if (pulse == null) return;
        pulse.cancel();
        pulse = null;
        setAlpha(1f);
    }

    static boolean shouldPulse(NativeDesktopWidgetPlacement.Mode mode, boolean visible, boolean animations, int slots) {
        return mode == NativeDesktopWidgetPlacement.Mode.ADD && visible && animations && slots > 0;
    }

    static boolean animationsEnabled() {
        return Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
    }
}
