package com.havalh6.viewer;

import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.function.Supplier;

/** Moves only the graph editor frame, using bounds in the frame parent's coordinates. */
final class NativePanelGraphsDrag implements View.OnTouchListener {
    private final View frame;
    private final Supplier<Rect> workspace;
    private final int slop;
    private float downX, downY, frameX, frameY;
    private boolean active, moving;

    private NativePanelGraphsDrag(View handle, View frame, Supplier<Rect> workspace) {
        this.frame = frame;
        this.workspace = workspace;
        slop = ViewConfiguration.get(handle.getContext()).getScaledTouchSlop();
    }

    static void install(View handle, View frame, Supplier<Rect> workspace) {
        handle.setClickable(true);
        handle.setOnTouchListener(new NativePanelGraphsDrag(handle, frame, workspace));
    }

    @Override public boolean onTouch(View handle, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getRawX();
                downY = event.getRawY();
                frameX = frame.getX();
                frameY = frame.getY();
                active = true;
                moving = false;
                handle.getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!active) return false;
                float dx = event.getRawX() - downX, dy = event.getRawY() - downY;
                if (moving || Math.abs(dx) >= slop || Math.abs(dy) >= slop) {
                    moving = true;
                    Rect allowed = workspace.get();
                    if (allowed != null && !allowed.isEmpty()) {
                        frame.setX(fit(frameX + dx, allowed.left, allowed.right, frame.getWidth()));
                        frame.setY(fit(frameY + dy, allowed.top, allowed.bottom, frame.getHeight()));
                    }
                }
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                if (!active) return false;
                handle.getParent().requestDisallowInterceptTouchEvent(false);
                active = false;
                if (!moving && event.getActionMasked() == MotionEvent.ACTION_UP) handle.performClick();
                return true;
            default:
                return active;
        }
    }

    static float fit(float value, float start, float end, float size) {
        return Math.max(start, Math.min(value, end - size));
    }
}
