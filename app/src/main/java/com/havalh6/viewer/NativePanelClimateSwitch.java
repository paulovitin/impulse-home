package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.Gravity;
import android.view.animation.PathInterpolator;
import android.widget.CompoundButton;
import android.widget.Switch;

/** A model-driven switch with a single accessible target for its label and track. */
final class NativePanelClimateSwitch extends CompoundButton {
    private final NativePanels ui;
    private final Track track;
    private ValueAnimator transition;

    NativePanelClimateSwitch(NativePanels ui) {
        super(ui.context, null, 0);
        this.ui = ui;
        track = new Track(ui);
        setButtonDrawable((Drawable) null);
        setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, track, null);
        setCompoundDrawablePadding(ui.dp(12));
        setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        setMinHeight(ui.dp(52));
        setTextSize(12);
        setAllCaps(false);
        setFocusable(true);
    }

    @Override public CharSequence getAccessibilityClassName() { return Switch.class.getName(); }

    @Override public void toggle() {
        // A click requests a new preference. The projected vehicle state controls the thumb.
    }

    void update(boolean available, boolean running, boolean preference) {
        setEnabled(available);
        boolean checked = NativePanelClimateSwitchData.checked(available, running, preference);
        boolean changed = checked != isChecked();
        if (changed) setChecked(checked);
        int ink = available ? ui.ink() : ui.ink() & 0x00ffffff | 0x4d000000;
        if (getCurrentTextColor() != ink) setTextColor(ink);
        track.palette(ui.night(), ui.accent(), available);
        if (!available || !isAttachedToWindow() || !isShown()
                || Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled()) {
            settle();
        } else if (changed) {
            animateTrack();
        }
    }

    private void animateTrack() {
        if (transition == null) {
            transition = new ValueAnimator();
            transition.setDuration(NativePanelClimateSwitchData.DURATION_MS);
            transition.setInterpolator(new PathInterpolator(.25f, .1f, .25f, 1f));
            transition.addUpdateListener(frame -> track.position((float) frame.getAnimatedValue()));
        } else transition.cancel();
        float end = isChecked() ? 1f : 0f;
        if (track.position == end) return;
        transition.setFloatValues(track.position, end);
        transition.start();
    }

    private void settle() {
        if (transition != null) transition.cancel();
        track.position(isChecked() ? 1f : 0f);
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (!visible && track != null) settle();
    }

    @Override protected void onDetachedFromWindow() {
        settle();
        super.onDetachedFromWindow();
    }

    private static final class Track extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int width, height, inset, travel, shadowOffset;
        private final float radius;
        private int accent, alpha = 255;
        private boolean night, available;
        private float position;

        Track(NativePanels ui) {
            width = ui.dp(NativePanelClimateSwitchData.WIDTH);
            height = ui.dp(NativePanelClimateSwitchData.HEIGHT);
            radius = ui.dp(NativePanelClimateSwitchData.THUMB_SIZE) / 2f;
            inset = ui.dp(3);
            travel = ui.dp(NativePanelClimateSwitchData.THUMB_TRAVEL);
            shadowOffset = ui.dp(1);
        }

        void palette(boolean night, int accent, boolean available) {
            if (this.night == night && this.accent == accent && this.available == available) return;
            this.night = night;
            this.accent = accent;
            this.available = available;
            invalidateSelf();
        }

        void position(float position) {
            if (this.position == position) return;
            this.position = position;
            invalidateSelf();
        }

        @Override public void draw(Canvas canvas) {
            Rect area = getBounds();
            float edge = area.height() / 2f;
            float x = area.left + inset + radius + travel * position;
            float y = area.exactCenterY();
            color(NativePanelClimateSwitchData.track(night, accent, position));
            canvas.drawRoundRect(area.left, area.top, area.right, area.bottom, edge, edge, paint);
            color(0x47000000);
            canvas.drawCircle(x, y + shadowOffset, radius, paint);
            color(Color.WHITE);
            canvas.drawCircle(x, y, radius, paint);
        }

        private void color(int color) {
            paint.setColor(color);
            paint.setAlpha(Color.alpha(color) * (available ? alpha : alpha * 3 / 10) / 255);
        }

        @Override public int getIntrinsicWidth() { return width; }
        @Override public int getIntrinsicHeight() { return height; }
        @Override public void setAlpha(int alpha) { this.alpha = alpha; invalidateSelf(); }
        @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @SuppressWarnings("deprecation")
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
