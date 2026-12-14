package com.havalh6.viewer;

import android.animation.ValueAnimator;
import android.os.Build;
import android.view.View;
import android.view.animation.PathInterpolator;

import com.havalh6.viewer.NativePanelClimatePending.Phase;
import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

// In this isolated JVM the indicator needs only this one field of its host.
final class NativePanels {
    boolean foreground = true;
}

public class ClimateIndicatorTest {
    private final View view = new View();
    private final NativePanels host = new NativePanels();
    private final NativePanelClimatePulse pulse = new NativePanelClimatePulse(view, host);

    @Before public void reset() {
        Build.VERSION.SDK_INT = 28;
        ValueAnimator.enabled = true;
        ValueAnimator.latest = null;
    }

    @Test public void eachVisibilityGatePreventsStartAndStopsTheNextFrame() {
        for (int hidden = 0; hidden < 5; hidden++) {
            pulse.show(Phase.WAITING);
            ValueAnimator animator = ValueAnimator.latest;
            animator.frame(.7f);
            assertEquals(.7f, view.getAlpha(), 0);
            host.foreground = hidden != 0;
            view.attached = hidden != 1;
            view.shown = hidden != 2;
            view.windowVisibility = hidden == 3 ? 4 : 0;
            view.visibleRect = hidden != 4;

            animator.frame(.5f);
            assertFalse(animator.running);
            assertEquals(1, view.getAlpha(), 0);
            pulse.show(Phase.RETRY);
            assertSame(animator, ValueAnimator.latest);
            host.foreground = view.attached = view.shown = view.visibleRect = true;
            view.windowVisibility = 0;
        }
    }

    @Test public void repeatsKeepOneAnimatorAndDetachRetainsOnlyTheCurrentPhase() {
        for (Phase phase : new Phase[]{Phase.WAITING, Phase.RETRY}) {
            ValueAnimator previous = ValueAnimator.latest;
            pulse.show(phase);
            if (previous != null) assertFalse(previous.running);
            ValueAnimator animator = ValueAnimator.latest;
            pulse.show(phase);
            assertSame(animator, ValueAnimator.latest);
            assertTrue(animator.running);
            assertArrayEquals(phase.alpha, animator.values, 0);
            assertEquals(phase.duration, animator.duration);
            assertEquals(-1, animator.repeatCount);
            assertEquals(phase == Phase.WAITING ? 2 : 1, animator.repeatMode);
            assertArrayEquals(new float[]{.42f, 0, .58f, 1},
                    ((PathInterpolator) animator.interpolator).points, 0);

            animator.frame(.6f);
            view.attached = false;
            view.listener.onViewDetachedFromWindow(view);
            assertFalse(animator.running);
            assertEquals(1, view.getAlpha(), 0);
            view.attached = true;
            view.listener.onViewAttachedToWindow(view);
            assertTrue(ValueAnimator.latest.running);
            assertArrayEquals(phase.alpha, ValueAnimator.latest.values, 0);
        }
        ValueAnimator last = ValueAnimator.latest;
        pulse.show(Phase.NONE);
        assertFalse(last.running);
        assertSame(last, ValueAnimator.latest);
    }

    @Test public void disabledAnimationsUseStaticFeedbackStartingAtApi26() {
        ValueAnimator.enabled = false;
        for (int sdk : new int[]{25, 26, 28}) {
            Build.VERSION.SDK_INT = sdk;
            for (Phase phase : new Phase[]{Phase.WAITING, Phase.RETRY}) {
                ValueAnimator.latest = null;
                pulse.show(phase);
                if (sdk < 26) {
                    assertTrue(ValueAnimator.latest.running);
                } else {
                    assertNull(ValueAnimator.latest);
                    assertEquals(phase == Phase.RETRY ? .65f : .8f, view.getAlpha(), 0);
                }
                pulse.show(Phase.NONE);
                assertEquals(1, view.getAlpha(), 0);
            }
        }
    }
}
