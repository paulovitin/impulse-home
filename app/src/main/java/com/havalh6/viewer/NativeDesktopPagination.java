package com.havalh6.viewer;

import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.os.Build;
import android.view.animation.PathInterpolator;
import android.graphics.Paint;
import android.view.View;
import android.widget.LinearLayout;

import java.util.List;

/** The desktop footer. Only the individual 16 × 22 dp markers accept input. */
final class NativeDesktopPagination extends LinearLayout {
    private final NativeDesktopView desktop;
    private final TimeInterpolator ease = new PathInterpolator(.25f, .1f, .25f, 1f);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int[] location = new int[2];
    private final float density;
    private int active;
    private int incoming = -1;
    private float progress;
    private int accent;
    private int foreground;

    NativeDesktopPagination(NativeDesktopView desktop) {
        super(desktop.getContext());
        this.desktop = desktop;
        density = getResources().getDisplayMetrics().density;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setOrientation(HORIZONTAL);
    }

    void update(List<NativeDesktopStore.Desktop> areas, int selected, boolean visible, boolean light, int color) {
        if (!visible) {
            setVisibility(GONE);
            return;
        }
        while (getChildCount() > areas.size()) removeViewAt(getChildCount() - 1);
        boolean recolor = accent != color || foreground != (light ? 0xff111b27 : 0xffeaf2f8);
        accent = color;
        foreground = light ? 0xff111b27 : 0xffeaf2f8;
        boolean selectionChanged = active != selected;
        active = selected;
        for (int i = 0; i < areas.size(); i++) {
            Dot dot = (Dot) getChildAt(i);
            if (dot == null) {
                dot = new Dot(i);
                addView(dot, new LayoutParams(desktop.dp(16), desktop.dp(22)));
            }
            String name = areas.get(i).name;
            if (!name.contentEquals(dot.getContentDescription() == null ? "" : dot.getContentDescription())) {
                dot.setContentDescription(name);
            }
            dot.setSelected(i == active);
            if (selectionChanged || recolor) dot.invalidate();
        }
        setVisibility(VISIBLE);
    }

    void swipe(int target, float fraction) {
        if (incoming == target && progress == fraction) return;
        int previous = incoming;
        incoming = target;
        progress = fraction;
        invalidateDot(active);
        if (previous != active) invalidateDot(previous);
        if (target != active && target != previous) invalidateDot(target);
    }

    private void invalidateDot(int index) {
        View dot = getChildAt(index);
        if (dot != null) dot.invalidate();
    }

    boolean contains(float rawX, float rawY) {
        if (!isShown() || desktop.getAlpha() <= .05f || getWidth() == 0) return false;
        getLocationOnScreen(location);
        return rawX >= location[0] && rawX < location[0] + getWidth()
                && rawY >= location[1] && rawY < location[1] + getHeight();
    }

    static int bottomOffset(int designGap, int displayHeight, int windowBottom) {
        return displayHeight <= 0 ? designGap : Math.max(0, designGap - Math.max(0, displayHeight - windowBottom));
    }

    static float activation(int dot, int active, int incoming, float progress) {
        if (dot == active) return incoming >= 0 && incoming != active ? 1f - progress : 1f;
        return dot == incoming ? progress : 0f;
    }

    // Like the CSS dot, retarget from the current presentation. Width and opacity
    // follow the drag together, while the accent changes only on entry or exit.
    static final class Transition {
        private long start;
        private float from, target = Float.NaN;

        float sample(float next, long now, boolean animate, TimeInterpolator ease) {
            if (!animate || Float.isNaN(target)) {
                from = target = next;
                return next;
            }
            float current = target;
            if (from != target && now - start < 160L) {
                current = from + (target - from) * ease.getInterpolation((now - start) / 160f);
            }
            if (next != target) {
                from = current;
                target = next;
                start = now;
            }
            return current;
        }
    }

    static int blend(int base, int accent, float fraction) {
        if (fraction == 0) return base;
        if (fraction == 1) return accent;
        int color = 0xff000000;
        for (int shift = 0; shift <= 16; shift += 8) {
            int a = (base >> shift) & 255, b = (accent >> shift) & 255;
            color |= Math.round(a + (b - a) * fraction) << shift;
        }
        return color;
    }

    private final class Dot extends View {
        private final Transition size = new Transition();
        private final Transition tint = new Transition();
        final int index;

        Dot(int index) {
            super(NativeDesktopPagination.this.getContext());
            this.index = index;
            setFocusable(true);
            setOnClickListener(v -> desktop.switchDesktop(index));
        }

        @Override public CharSequence getAccessibilityClassName() {
            return android.widget.Button.class.getName();
        }

        @Override protected void onDraw(Canvas canvas) {
            long now = android.view.animation.AnimationUtils.currentAnimationTimeMillis();
            boolean animate = Build.VERSION.SDK_INT < 26 || ValueAnimator.areAnimatorsEnabled();
            float desired = activation(index, active, incoming, progress);
            float highlight = index == active || index == incoming && progress > 0f ? 1f : 0f;
            float level = size.sample(desired, now, animate, ease);
            float color = tint.sample(highlight, now, animate, ease);
            if (level != desired || color != highlight) postInvalidateOnAnimation();
            float half = (5f + 9f * level) * density * .5f;
            float radius = 2.5f * density;
            float x = getWidth() * .5f;
            float y = getHeight() * .5f;
            paint.setColor(blend(foreground, accent, color));
            paint.setAlpha(Math.round((.28f + .72f * level) * 255));
            canvas.drawRoundRect(x - half, y - radius, x + half, y + radius, radius, radius, paint);
        }
    }
}
