package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeDesktopEditorGestureTest {
    @Test public void cancellationRestoresScrolledStripEvenAfterReturningToTheOrigin() {
        for (float dx : new float[]{-12, 0, 12}) {
            assertEquals(NativeDesktopEditorGesture.End.RESTORE,
                    NativeDesktopEditorGesture.end(true, true, dx, 8));
            assertEquals(NativeDesktopEditorGesture.End.NONE,
                    NativeDesktopEditorGesture.end(true, false, dx, 8));
        }
        assertEquals(NativeDesktopEditorGesture.End.SNAP, NativeDesktopEditorGesture.end(false, true, -8, 8));
        assertEquals(NativeDesktopEditorGesture.End.RESTORE, NativeDesktopEditorGesture.end(false, true, 7, 8));
        assertEquals(NativeDesktopEditorGesture.End.NONE, NativeDesktopEditorGesture.end(false, false, 0, 8));
    }

    @Test public void aClickOrSmallMotionDoesNotDragAnEditedDesktop() {
        assertFalse(NativeDesktopEditorGesture.startsDrag(742, 360, 742, 360, 8));
        assertFalse(NativeDesktopEditorGesture.startsDrag(747, 367, 742, 360, 8));
    }

    @Test public void movementPastEitherAxisStartsDragInBothDirections() {
        assertTrue(NativeDesktopEditorGesture.startsDrag(734, 360, 742, 360, 8));
        assertTrue(NativeDesktopEditorGesture.startsDrag(750, 360, 742, 360, 8));
        assertTrue(NativeDesktopEditorGesture.startsDrag(742, 368, 742, 360, 8));
    }

    @Test public void dragKeepsTheOriginalTouchPointThroughScrollAndReversal() {
        assertEquals(130f, NativeDesktopEditorGesture.dragTranslation(100, 430, 400), .001f);
        assertEquals(-152f, NativeDesktopEditorGesture.dragTranslation(-100, 348, 400), .001f);
        assertEquals(0f, NativeDesktopEditorGesture.dragTranslation(-30, 430, 400), .001f);
        assertFalse(NativeDesktopEditorGesture.startsDrag(9, 9, 0, 0, 10));
        assertTrue(NativeDesktopEditorGesture.startsDrag(0, -10, 0, 0, 10));
    }

    @Test public void evenChildrenLeadTheWiggleByHalfAnAlternateLeg() {
        float[] normal = {0, .5f, 1, .5f, 0};
        float[] ahead = {.5f, 1, .5f, 0, .5f};
        for (int i = 0; i < normal.length; i++) {
            assertEquals(normal[i], NativeDesktopEditorGesture.wiggle(i / 4f, false), .001f);
            assertEquals(ahead[i], NativeDesktopEditorGesture.wiggle(i / 4f, true), .001f);
        }
    }

    @Test public void stripAutoScrollsOnlyAtTheApproachedEdge() {
        assertEquals(-1, NativeDesktopEditorGesture.scrollDirection(20, 1920, 48));
        assertEquals(0, NativeDesktopEditorGesture.scrollDirection(48, 1920, 48));
        assertEquals(0, NativeDesktopEditorGesture.scrollDirection(1872, 1920, 48));
        assertEquals(1, NativeDesktopEditorGesture.scrollDirection(1890, 1920, 48));
        assertEquals(0, NativeDesktopEditorGesture.scrollDirection(20, 40, 48));
        assertEquals(0, NativeDesktopEditorGesture.scrollDirection(0, 0, 48));
    }

    @Test public void everyDesktopCanBeCenteredIncludingTheFirstAndLastTile() {
        assertEquals(640, NativeDesktopEditorGesture.centerPadding(1400, 112, 4));
        assertEquals(495, NativeDesktopEditorGesture.centerPadding(1400, 400, 5));
        assertEquals(0, NativeDesktopEditorGesture.centerPadding(200, 400, 5));
    }

    @Test public void slowMovementSettlesOnTheNearestTile() {
        int[] centers = {200, 500, 800};
        assertEquals(1, NativeDesktopEditorGesture.snapIndex(centers, 800, 520, 25, 100, 60, 500));
        assertEquals(-1, NativeDesktopEditorGesture.snapIndex(new int[0], 0, 0, 0, 0, 60, 500));
    }

    @Test public void fastOrLongMovementStepsOneTileAndStopsAtEitherEnd() {
        int[] centers = {200, 500, 800, 1100};
        assertEquals(1, NativeDesktopEditorGesture.snapIndex(centers, 200, 1080, 880, 100, 60, 500));
        assertEquals(3, NativeDesktopEditorGesture.snapIndex(centers, 800, 805, 5, -600, 60, 500));
        assertEquals(1, NativeDesktopEditorGesture.snapIndex(centers, 800, 775, -25, -600, 60, 500));
        assertEquals(0, NativeDesktopEditorGesture.snapIndex(centers, 200, 160, -40, -500, 60, 500));
        assertEquals(3, NativeDesktopEditorGesture.snapIndex(centers, 1100, 1300, 120, 100, 60, 500));
    }

    @Test public void liftingDuringAShortReversalKeepsTheNetDragDirection() {
        int[] centers = {200, 500, 800};
        assertEquals(2, NativeDesktopEditorGesture.snapIndex(centers, 500, 580, 80, -700, 60, 500));
        assertEquals(0, NativeDesktopEditorGesture.snapIndex(centers, 500, 475, -25, 700, 60, 500));
        assertEquals(1, NativeDesktopEditorGesture.snapIndex(centers, 500, 560, 60, 500, 60, 500));
        assertEquals(1, NativeDesktopEditorGesture.snapIndex(centers, 500, 440, -60, -500, 60, 500));
    }

    @Test public void anAreaDroppedInTheGutterUsesTheNearestDesktopCenter() {
        int[] centers = {180, 420, 700};
        assertEquals(1, NativeDesktopEditorGesture.nearest(centers, 559.5f));
        assertEquals(2, NativeDesktopEditorGesture.nearest(centers, 560.5f));
        assertEquals(0, NativeDesktopEditorGesture.nearest(centers, 0));
        assertEquals(2, NativeDesktopEditorGesture.nearest(centers, 950));
        assertEquals(-1, NativeDesktopEditorGesture.nearest(new int[0], 0));
    }

    @Test public void dragDoesNotSelectANeighbourUntilItBeatsTheSource() {
        int[] centers = {180, 420, 700};
        assertEquals(1, NativeDesktopEditorGesture.nearest(centers, 300f, 1));
        assertEquals(1, NativeDesktopEditorGesture.nearest(centers, 560f, 1));
        assertEquals(0, NativeDesktopEditorGesture.nearest(centers, 299.5f, 1));
        assertEquals(2, NativeDesktopEditorGesture.nearest(centers, 560.5f, 1));
        assertEquals(0, NativeDesktopEditorGesture.nearest(centers, 300f));
        assertEquals(-1, NativeDesktopEditorGesture.nearest(new int[0], 300f, 1));
    }
}
