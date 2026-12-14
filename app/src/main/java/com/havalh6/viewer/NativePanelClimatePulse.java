package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.graphics.Rect;
import android.os.Build;
import android.view.View;
import android.view.animation.PathInterpolator;

import com.havalh6.viewer.NativePanelClimatePending.Phase;

/** Opacity feedback following the view's attachment, visibility, and active request. */
final class NativePanelClimatePulse implements View.OnAttachStateChangeListener {
    private static final PathInterpolator EASE = new PathInterpolator(.42f, 0f, .58f, 1f);

    private final View view;
    private final NativePanels ui;
    private final Rect visible = new Rect();
    private Phase phase = Phase.NONE;
    private ValueAnimator animator;

    NativePanelClimatePulse(View view, NativePanels ui) {
        this.view = view;
        this.ui = ui;
        view.addOnAttachStateChangeListener(this);
    }

    void show(Phase value) {
        if (phase != value) {
            phase = value;
            stop();
        }
        if (phase == Phase.NONE || animator != null || !visible()) return;
        if (Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) {
            view.setAlpha(phase == Phase.RETRY ? .65f : .8f);
            return;
        }
        animator = ValueAnimator.ofFloat(phase.alpha);
        animator.setInterpolator(EASE);
        animator.setDuration(phase.duration);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setRepeatMode(phase == Phase.WAITING ? ValueAnimator.REVERSE : ValueAnimator.RESTART);
        animator.addUpdateListener(animation -> {
            if (!visible()) stop();
            else view.setAlpha((Float) animation.getAnimatedValue());
        });
        animator.start();
    }

    private boolean visible() {
        return ui.foreground && view.isAttachedToWindow() && view.isShown()
                && view.getWindowVisibility() == View.VISIBLE && view.getGlobalVisibleRect(visible);
    }

    private void stop() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        if (view.getAlpha() != 1f) view.setAlpha(1f);
    }

    @Override public void onViewAttachedToWindow(View v) { show(phase); }
    @Override public void onViewDetachedFromWindow(View v) { stop(); }
}
