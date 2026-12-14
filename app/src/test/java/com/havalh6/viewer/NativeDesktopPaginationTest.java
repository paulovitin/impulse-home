package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class NativeDesktopPaginationTest {
    @Test public void footerKeepsItsScreenPositionWithOverscan() {
        assertEquals(60, NativeDesktopPagination.bottomOffset(60, 720, 720));
        assertEquals(40, NativeDesktopPagination.bottomOffset(60, 720, 700));
        assertEquals(0, NativeDesktopPagination.bottomOffset(60, 720, 635));
        assertEquals(60, NativeDesktopPagination.bottomOffset(60, 0, 700));
    }

    @Test public void swipeMorphsOnlyTheOutgoingAndIncomingMarkersAndRestoresAfterCancel() {
        assertEquals(.75f, NativeDesktopPagination.activation(1, 1, 0, .25f), 0f);
        assertEquals(.25f, NativeDesktopPagination.activation(0, 1, 0, .25f), 0f);
        assertEquals(0f, NativeDesktopPagination.activation(2, 1, 0, .25f), 0f);
        assertEquals(1f, NativeDesktopPagination.activation(0, 1, 0, 1f), 0f);
        assertEquals(0f, NativeDesktopPagination.activation(1, 1, 0, 1f), 0f);
        assertEquals(1f, NativeDesktopPagination.activation(1, 1, -1, 0f), 0f);
        assertEquals(1f, NativeDesktopPagination.activation(1, 1, 1, .75f), 0f);
    }

    @Test public void reversingTheDotRetargetsItsCurrentWidthWithoutJumping() {
        NativeDesktopPagination.Transition dot = new NativeDesktopPagination.Transition();
        android.animation.TimeInterpolator linear = x -> x;
        assertEquals(0f, dot.sample(0f, 10, true, linear), 0f);
        assertEquals(0f, dot.sample(1f, 20, true, linear), 0f);
        assertEquals(.5f, dot.sample(0f, 100, true, linear), 0f);
        assertEquals(.25f, dot.sample(0f, 180, true, linear), 0f);
        assertEquals(0f, dot.sample(0f, 260, true, linear), 0f);
    }

    @Test public void highlightCanFinishWhileTheWidthTracksMoreSwipeSamples() {
        NativeDesktopPagination.Transition tint = new NativeDesktopPagination.Transition();
        android.animation.TimeInterpolator ease = x -> x * x;
        tint.sample(0f, 100, true, ease);
        tint.sample(1f, 120, true, ease);
        assertEquals(.25f, tint.sample(1f, 200, true, ease), 0f);
        assertEquals(1f, tint.sample(1f, 280, true, ease), 0f);
        assertEquals(0xff804020, NativeDesktopPagination.blend(0xff000000, 0xffff8040, .5f));
    }

    @Test public void firstPaintAndDisabledAnimationsApplyTheTargetImmediately() {
        NativeDesktopPagination.Transition dot = new NativeDesktopPagination.Transition();
        assertEquals(1f, dot.sample(1f, 10, true, null), 0f);
        assertEquals(1f, dot.sample(0f, 20, true, null), 0f);
        assertEquals(0f, dot.sample(0f, 30, false, null), 0f);
        assertEquals(0f, dot.sample(0f, 40, true, null), 0f);
    }
}
