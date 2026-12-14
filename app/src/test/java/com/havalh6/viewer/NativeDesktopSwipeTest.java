package com.havalh6.viewer;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeDesktopSwipeTest {
    @Test public void drivingChipsKeepTheWidgetHoldWithoutEnablingPageSwipes() {
        assertTrue(NativeDesktopSwipeInput.watchWidgetPress("driving", false));
        assertTrue(NativeDesktopSwipeInput.watchWidgetPress("driving", true));
        assertTrue(NativeDesktopSwipeInput.watchWidgetPress("climate", true));
        assertTrue(NativeDesktopSwipeInput.watchWidgetPress("status", true));
        assertFalse(NativeDesktopSwipeInput.watchWidgetPress("consumption", false));
        assertFalse(NativeDesktopSwipeInput.watchWidgetPress("media", false));
    }

    @Test public void orbitFollowsAnOffsetCarAndLeavesTheBackgroundForPaging() {
        NativeSceneOrbit bounds = new NativeSceneOrbit(4.65, 1.73, 1.92);
        for (int ortho : new int[]{0, 1}) {
            NativeSceneCameraPose pose = NativeSceneCameraPose.decode("134,21,1.6,.123,0,30,.623,.375,9," + ortho);
            assertTrue(bounds.contains(pose,1920,720,1290,240));
            assertTrue(bounds.contains(pose,1920,720,1455,260));
            assertFalse(bounds.contains(pose,1920,720,600,250));
            assertFalse(bounds.contains(pose,1920,720,1820,240));
        }
    }

    @Test public void projectedTargetsRespectMinimumAndMaximumRadii() {
        NativeSceneOrbit bounds = new NativeSceneOrbit(4.65, 1.73, 1.92);
        NativeSceneCameraPose far = NativeSceneCameraPose.decode("90,10,1,0,0,30,.5,.5,90,1");
        NativeSceneCameraPose close = NativeSceneCameraPose.decode("90,10,1,0,0,30,.5,.5,4,1");
        assertTrue(bounds.contains(far,1920,720,1100,360));
        assertFalse(bounds.contains(far,1920,720,1101,360));
        assertTrue(bounds.contains(close,1920,720,1380,360));
        assertFalse(bounds.contains(close,1920,720,1381,360));
    }

    @Test public void orthographicPinchKeepsTheOrbitDiscAtTheProjectedCenter() {
        NativeSceneOrbit bounds = new NativeSceneOrbit(4.65, 1.73, 1.92);
        NativeSceneCameraPose close = NativeSceneCameraPose.decode("45,21,8,0,0,30,.5,.5,.5,1");
        assertTrue(bounds.contains(close,1920,720,960,360));
        assertTrue(bounds.contains(close,1920,720,1380,360));
        assertFalse(bounds.contains(close,1920,720,1381,360));
    }

    @Test public void carPanelThresholdRequiresHorizontalIntent() {
        assertFalse(NativeDesktopView.hasSwipeIntent(17, 0, 1920, 8));
        assertFalse(NativeDesktopView.hasSwipeIntent(24, 23, 1920, 8));
        assertTrue(NativeDesktopView.hasSwipeIntent(-26, 23, 1920, 8));
        assertEquals(480, NativeDesktopView.commitDistance(1920, 100), .001);
        assertEquals(100, NativeDesktopView.commitDistance(300, 100), .001);
    }

    @Test public void releaseCommitsForTravelOrMatchingFlick() {
        assertTrue(NativeDesktopView.shouldReleaseSwipe(-490, 20, -465, 0, -1, 480, 350));
        assertTrue(NativeDesktopView.shouldReleaseSwipe(25, 1, 25, 510, 1, 480, 350));
        assertFalse(NativeDesktopView.shouldReleaseSwipe(25, 1, 25, -510, 1, 480, 350));
        assertFalse(NativeDesktopView.shouldReleaseSwipe(25, 1, 0, 510, -1, 480, 350));
        assertFalse(NativeDesktopView.shouldReleaseSwipe(500, 750, 500, 0, 1, 480, 350));
        assertFalse(NativeDesktopView.shouldReleaseSwipe(-510, 1, 0, 0, 1, 480, 350));
        assertTrue(NativeDesktopView.shouldReleaseSwipe(-25, 1, -25, -510, -1, 480, 350));
    }

    @Test public void releaseCanCrossThresholdUsingTheLastTrackedOffset() {
        // The preceding move (-483, 500) is too diagonal to commit while held.
        assertTrue(NativeDesktopView.shouldReleaseSwipe(-460, 500, -483, 120, -1, 480, 350));
        assertTrue(NativeDesktopView.shouldReleaseSwipe(460, 500, 483, -120, 1, 480, 350));
        assertFalse(NativeDesktopView.shouldReleaseSwipe(-460, 500, -479, 120, -1, 480, 350));
        assertFalse(NativeDesktopView.shouldReleaseSwipe(-460, 550, -483, 120, -1, 480, 350));
        assertFalse(NativeDesktopView.shouldReleaseSwipe(4, 500, -483, -620, -1, 480, 350));
    }

    @Test public void aShortReleaseUsesTheLastMovementRatherThanTheAverageTravel() {
        NativeDesktopSwipeInput input = new NativeDesktopSwipeInput();
        input.start(420f, 1000L);
        input.move(399f, 1100L);
        assertFalse(NativeDesktopView.shouldReleaseSwipe(-21, 0, -21, input.speed(), -1, 480, 350));
        input.move(384f, 1115L);
        assertEquals(-1000f, input.speed(), .0001f);
        assertTrue(NativeDesktopView.shouldReleaseSwipe(-36, 0, -36, input.speed(), -1, 480, 350));
        input.move(384f, 1115L);
        assertEquals(-1000f, input.speed(), .0001f);
        input.move(395f, 1130L);
        assertFalse(NativeDesktopView.shouldReleaseSwipe(-25, 0, -25, input.speed(), -1, 480, 350));
        input.start(440f, 1200L);
        assertEquals(0f, input.speed(), .0001f);
    }

    @Test public void onlyACompletedUnclaimedDragCancelsTheTap() {
        assertTrue(NativeDesktopSwipeInput.cancelTap(true, false, false));
        assertFalse(NativeDesktopSwipeInput.cancelTap(false, false, false));
        assertFalse(NativeDesktopSwipeInput.cancelTap(true, true, false));
        assertFalse(NativeDesktopSwipeInput.cancelTap(true, false, true));
    }

    @Test public void reversingAcrossCenterDoesNotMoveThePreviouslyStagedPageOntoTheWrongSide() {
        assertEquals(0, NativeDesktopView.directedTravel(5, -1, 1920), .001f);
        assertEquals(0, NativeDesktopView.directedTravel(-5, 1, 1920), .001f);
        assertEquals(-1920, NativeDesktopView.directedTravel(-3000, -1, 1920), .001f);
        assertEquals(1920, NativeDesktopView.directedTravel(3000, 1, 1920), .001f);
        assertEquals(-215, NativeDesktopView.directedTravel(-215, -1, 1920), .001f);
        assertFalse(NativeDesktopView.shouldReleaseSwipe(5, 0, 0, 620, -1, 480, 350));
    }

    @Test public void railTracksProgressByTenthsAndDotsReachTheirTargetAtTheCommitThreshold() {
        assertEquals(10, NativeDesktopView.swipeRailStep(NativeDesktopView.swipeProgress(0, 480)));
        assertEquals(8, NativeDesktopView.swipeRailStep(NativeDesktopView.swipeProgress(-95, 480)));
        assertEquals(8, NativeDesktopView.swipeRailStep(NativeDesktopView.swipeProgress(-106, 480)));
        float halfway = NativeDesktopView.swipeProgress(240, 480);
        assertEquals(5, NativeDesktopView.swipeRailStep(halfway));
        assertEquals(.5f, NativeDesktopPagination.activation(0, 0, 1, halfway), .001f);
        assertEquals(.5f, NativeDesktopPagination.activation(1, 0, 1, halfway), .001f);
        float pastThreshold = NativeDesktopView.swipeProgress(-840, 480);
        assertEquals(0, NativeDesktopView.swipeRailStep(pastThreshold));
        assertEquals(1f, NativeDesktopPagination.activation(1, 0, 1, pastThreshold), .001f);
    }

    @Test public void programmaticNavigationUsesTheShortestSideOfTheCarousel() {
        assertEquals(1, NativeDesktopView.desktopSlideDirection(0, 5, 6));
        assertEquals(1, NativeDesktopView.desktopSlideDirection(0, 4, 6));
        assertEquals(-1, NativeDesktopView.desktopSlideDirection(5, 0, 6));
        assertEquals(-1, NativeDesktopView.desktopSlideDirection(4, 0, 6));
        assertEquals(-1, NativeDesktopView.desktopSlideDirection(0, 3, 6));
        assertEquals(0, NativeDesktopView.desktopSlideDirection(2, 2, 6));
    }

    @Test public void directSwitchOnlyWaitsForAnOutgoingCarWhenTheDestinationHidesIt() {
        assertTrue(NativeDesktopView.needsDirectCarFade("car", "wallpaper"));
        assertTrue(NativeDesktopView.needsDirectCarFade("mixed", "wallpaper"));
        assertFalse(NativeDesktopView.needsDirectCarFade("wallpaper", "car"));
        assertFalse(NativeDesktopView.needsDirectCarFade("wallpaper", "wallpaper"));
        assertFalse(NativeDesktopView.needsDirectCarFade("car", "mixed"));
    }
}
