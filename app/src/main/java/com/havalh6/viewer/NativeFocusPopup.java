package com.havalh6.viewer;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

/** Focused dashboard cards share the desktop grid, including its split-screen insets. */
final class NativeFocusPopup {
    private static final PathInterpolator MOVE = new PathInterpolator(.2f, .75f, .2f, 1);
    private static final PathInterpolator FADE = new PathInterpolator(.25f, .1f, .25f, 1);
    private final NativeHome home;
    private final FrameLayout shade;
    private final FrameLayout frame;
    private TextView resize, inactiveResize;
    private final String preference;
    private final boolean power;
    private boolean expanded;
    private boolean light;
    private ValueAnimator transition;
    private float motion, dim, dragY;
    private float startMotion, startDim, startAlpha, openingFraction;

    NativeFocusPopup(NativeHome home, FrameLayout shade, NativePanels.Panel panel) {
        this(home, shade, panel, panel.type);
        if ("graphs".equals(panel.type)) {
            NativePanelGraphsDrag.install(panel.header, frame, home.activity::popupWorkspaceBounds);
        }
    }

    NativeFocusPopup(NativeHome home, FrameLayout shade, View panel, String type) {
        this.home = home;
        this.shade = shade;
        power = type.equals("power");
        switch (type) {
            case "consumption": preference = "h6_energy_popup_wide"; break;
            case "climate": preference = "h6_climate_popup_wide"; break;
            case "range": preference = "h6_range_popup_wide"; break;
            default: preference = null;
        }
        shade.setOnClickListener(v -> home.closePopup());
        frame = new FrameLayout(home.activity);
        frame.setClickable(true);
        frame.setClipToOutline(true);
        frame.setElevation(home.dp(12));
        frame.setPivotX(0);
        frame.setPivotY(0);
        frame.addView(panel, new FrameLayout.LayoutParams(-1, -1));
        shade.addView(frame);
        if (preference != null) {
            expanded = "1".equals(home.legacyPreference(preference, "0"));
            resize = createResize();
            resize.setContentDescription("Alternar largura");
        }
        theme();
        position();
        shade.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) position();
        });
    }

    void theme() {
        boolean next = home.desktop.isLightTheme();
        View panel = frame.getChildAt(0);
        if (panel instanceof NativeDefaultAppPicker)
            ((NativeDefaultAppPicker) panel).theme(next, home.desktop.accentColor());
        if (frame.getBackground() != null && next == light) return;
        light = next;
        frame.setBackground(new NativeFrostSurface(light, power, home.dp(22), home.dp(1), light ? 0xf7f7fafc : 0xf00e141b));
        if (resize != null) styleResize();
    }

    private TextView createResize() {
        TextView button = new TextView(home.activity);
        button.setGravity(Gravity.CENTER);
        button.setIncludeFontPadding(false);
        button.setOnClickListener(v -> {
            if (v == resize && shade.isEnabled()) toggleWidth();
        });
        shade.addView(button);
        return button;
    }

    private void toggleWidth() {
        expanded = !expanded;
        home.desktop.setLegacyPreference(preference, expanded ? "1" : "0");
        // Populate the climate sidebar before layout, without waiting for the next signal.
        View content = frame.getChildAt(0);
        if (content instanceof NativePanels.Panel && "climate".equals(((NativePanels.Panel) content).type))
            ((NativePanels.Panel) content).paint(false);
        // CSS swaps the frame width immediately, but fades two separate handles.
        TextView outgoing = resize;
        if (inactiveResize == null) {
            inactiveResize = createResize();
            inactiveResize.setAlpha(0);
        }
        resize = inactiveResize;
        inactiveResize = outgoing;
        styleResize();
        position();
        fadeResize(outgoing, false);
        fadeResize(resize, true);
    }

    private static void fadeResize(TextView button, boolean active) {
        button.animate().cancel();
        button.setClickable(active);
        button.setEnabled(active);
        button.setImportantForAccessibility(active ? View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                : View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        button.setContentDescription(active ? "Alternar largura" : null);
        if (active) button.setVisibility(View.VISIBLE);
        float target = active ? 1 : 0;
        int duration = Math.round(200 * Math.abs(target - button.getAlpha()));
        if (duration == 0 || (android.os.Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled())) {
            button.setAlpha(target);
            if (!active) button.setVisibility(View.INVISIBLE);
            return;
        }
        button.animate().alpha(target).setDuration(duration).setInterpolator(FADE)
                .withEndAction(() -> button.setVisibility(active ? View.VISIBLE : View.INVISIBLE)).start();
    }

    private void styleResize() {
        resize.setText(expanded ? "‹  COMPACTO" : "›");
        resize.setTextSize(expanded ? 11 : 26);
        resize.setTypeface(expanded ? NativeFonts.bold() : NativeFonts.regular());
        resize.setLetterSpacing(expanded ? .1f : 0);
        resize.setTextColor(light ? 0xff182a38 : 0xffedf5fa);
        resize.setPadding(expanded ? 0 : home.dp(22), 0, 0, 0);
        resize.setElevation(home.dp(expanded ? 16 : 6));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(light ? 0xf7f7fafc : 0xf00e141b);
        pill.setStroke(home.dp(1), light ? 0x38233140 : 0x29ffffff);
        float r = home.dp(22);
        if (expanded) pill.setCornerRadius(r);
        else pill.setCornerRadii(new float[]{0,0, r,r, r,r, 0,0});
        resize.setBackground(pill);
    }

    void position() {
        Rect area = home.desktop.popupBounds(expanded);
        Rect workspace = home.activity.popupWorkspaceBounds();
        if (!workspace.isEmpty() && !area.intersect(workspace)) area.set(workspace);
        View content = frame.getChildAt(0);
        if (content instanceof NativePanels.Panel && ((NativePanels.Panel) content).tall && !workspace.isEmpty())
            area.bottom = Math.max(area.bottom, workspace.bottom);
        if (area.isEmpty()) return;
        place(frame, area.left, area.top, area.width(), area.height());
        if (resize == null) return;
        // The tall trip manager has no width to toggle, and its bottom edge is the workspace's.
        boolean tall = content instanceof NativePanels.Panel && ((NativePanels.Panel) content).tall;
        resize.setVisibility(tall ? View.GONE : View.VISIBLE);
        if (tall) return;
        if (expanded) {
            int w = Math.min(home.dp(128), area.width()), h = home.dp(36);
            // The handle straddles the frame and extends into the clear gap above the dock.
            int top = Math.min(area.bottom - h / 2, home.getHeight() - h);
            place(resize, area.centerX() - w / 2, top, w, h);
        } else {
            int w = home.dp(54);
            int right = workspace.isEmpty() ? home.getWidth() : workspace.right;
            int left = Math.min(area.right - home.dp(22), right - w);
            // A narrow split can leave no room outside the frame for the handle.
            resize.setElevation(home.dp(left + w - area.right < home.dp(24) ? 16 : 6));
            place(resize, left, area.top, w, area.height());
        }
    }

    private static void place(View v, int x, int y, int w, int h) {
        FrameLayout.LayoutParams old = (FrameLayout.LayoutParams) v.getLayoutParams();
        if (old != null && old.leftMargin == x && old.topMargin == y && old.width == w && old.height == h) return;
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h, Gravity.TOP | Gravity.START);
        lp.leftMargin = x;
        lp.topMargin = y;
        v.setLayoutParams(lp);
    }

    void open(NativeFocusPopup previous) {
        // The Web popup stays open when the user selects a different card.
        float amount = previous == null ? 0 : previous.motion;
        float alpha = previous == null ? 0 : previous.frame.getAlpha();
        apply(amount, alpha, previous == null ? 0 : previous.dim);
        if (amount < 1 || alpha < 1 || dim < 1) animate(true, previous);
    }

    private static void hideResize(TextView button) {
        if (button == null) return;
        button.animate().cancel();
        button.setVisibility(View.INVISIBLE);
        button.setClickable(false);
        button.setContentDescription(null);
    }

    void dismiss(boolean animate, boolean replacing) {
        shade.setEnabled(false);
        // The Web drops the card-specific controls as soon as focus clears.
        // Keep drawing the frame, but retire its input and accessibility subtree.
        shade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
        shade.setDescendantFocusability(FrameLayout.FOCUS_BLOCK_DESCENDANTS);
        if (shade.hasFocus()) shade.clearFocus();
        hideResize(resize);
        hideResize(inactiveResize);
        if (transition != null) {
            ValueAnimator pending = transition;
            transition = null;
            pending.cancel();
            frame.setLayerType(View.LAYER_TYPE_NONE, null);
        }
        if (animate) animate(false, null);
        else finishDismiss(replacing);
    }

    private void finishDismiss(boolean replacing) {
        if (!replacing) home.desktop.dimWidgets(0);
        home.removeView(shade);
        home.focusPopupRemoved(this);
    }

    private void animate(boolean enter, NativeFocusPopup previous) {
        // Swapping content keeps the original transition clock and its starting values.
        openingFraction = previous == null ? 0 : previous.openingFraction;
        startMotion = openingFraction > 0 ? previous.startMotion : motion;
        startDim = openingFraction > 0 ? previous.startDim : dim;
        startAlpha = openingFraction > 0 ? previous.startAlpha : frame.getAlpha();
        if (!enter) dragY = frame.getTranslationY() - home.dp(18) * (1 - startMotion);
        // For two fixed CSS endpoints, the reversal factor equals the distance
        // to the new target. Each easing reaches that target at its own time.
        float target = enter ? 1 : 0;
        float moveMs = 240 * Math.abs(target - startMotion);
        float fadeMs = 200 * Math.abs(target - startAlpha);
        float dimMs = 240 * Math.abs(target - startDim);
        int duration = (int) Math.ceil(Math.max(moveMs, Math.max(fadeMs, dimMs)));
        if (duration == 0 || (android.os.Build.VERSION.SDK_INT >= 26 && !ValueAnimator.areAnimatorsEnabled())) {
            if (enter) apply(1, 1, 1);
            else finishDismiss(false);
            return;
        }
        // Cache the card only while translating it. Replaying all text, gradients and
        // charts on every opacity step is particularly expensive on the API 28 GPU.
        frame.setLayerType(View.LAYER_TYPE_HARDWARE, null);
        transition = ValueAnimator.ofFloat(0, 1);
        transition.setInterpolator(new LinearInterpolator());
        transition.setDuration(duration);
        transition.addUpdateListener(a -> {
            float t = a.getAnimatedFraction();
            if (enter) openingFraction = t;
            float elapsed = t * duration;
            float move = MOVE.getInterpolation(phase(elapsed, moveMs));
            float fade = FADE.getInterpolation(phase(elapsed, fadeMs));
            float darkness = FADE.getInterpolation(phase(elapsed, dimMs));
            apply(startMotion + (target - startMotion) * move,
                    startAlpha + (target - startAlpha) * fade,
                    startDim + (target - startDim) * darkness);
        });
        transition.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                if (transition != animation) return;
                transition = null;
                frame.setLayerType(View.LAYER_TYPE_NONE, null);
                if (!enter) finishDismiss(false);
            }
        });
        if (openingFraction > 0) transition.setCurrentFraction(openingFraction);
        transition.start();
    }

    private static float phase(float elapsed, float duration) {
        return elapsed >= duration ? 1 : elapsed / duration;
    }

    private void apply(float amount, float alpha, float darkness) {
        float scale = .985f + .015f * amount;
        motion = amount;
        frame.setTranslationY(dragY + home.dp(18) * (1 - amount));
        frame.setScaleX(scale);
        frame.setScaleY(scale);
        frame.setAlpha(alpha);
        // Widget opacity and shade share the CSS ease curve.
        dim = darkness;
        home.desktop.dimWidgets(darkness);
        if (resize != null && inactiveResize == null) resize.setAlpha(alpha);
    }
}
