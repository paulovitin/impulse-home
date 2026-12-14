package com.havalh6.viewer;

import org.junit.Test;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativePanelStatusTest {
    @Test public void windowTogglePreservesDisplayedDirectionAcrossReports() {
        double[] closed = {1,1,1,1}, partial = {3,1,1,1}, open = {2,1,1,1}, incomplete = {1,1,1};
        assertFalse(NativePanelStatus.sameWindowAction(closed, open, -1));
        assertFalse(NativePanelStatus.sameWindowAction(partial, closed, 0));
        assertTrue(NativePanelStatus.sameWindowAction(partial, open, 0));
        assertTrue(NativePanelStatus.sameWindowAction(closed, open, 1));
        assertTrue(NativePanelStatus.sameWindowAction(closed, open, -2));
        assertFalse(NativePanelStatus.sameWindowAction(incomplete, closed, 0));
        assertFalse(NativePanelStatus.sameWindowAction(closed, incomplete, -2));
    }

    @Test public void hatchReportRequiresWellFormedNeighbors() {
        for (String invalid : new String[]{"{bad,0,0,0,0,0}", "{0,,0,0,0,1}", "[0,0,0,0,0,1}"})
            assertEquals(0, NativePanelStatus.doorReadings(invalid).length);
        assertEquals(5, NativePanelStatus.doorReadings("{-1,0,0,0,0,5}")[5], 0);
    }

    @Test public void groupDirectionFollowsActiveSliderThenPendingCommandThenVehicle() {
        NativePanelRoofGesture.Owner owner = new NativePanelRoofGesture.Owner();
        NativePanelRoofGesture drag = new NativePanelRoofGesture();
        Runnable release = () -> {};
        int status = NativePanelRoofGesture.closedThrough("status");
        int settings = NativePanelRoofGesture.closedThrough("vehicleOpenings");
        assertTrue(owner.open(-1, 1, settings));
        assertFalse(owner.open(-1, 1, status));
        assertFalse(owner.open(0, 1, settings));
        drag.begin(0);
        owner.start(release, drag);
        drag.preview = 80;
        assertTrue(owner.open(-1, 0, status));
        drag.preview = 2;
        assertFalse(owner.open(80, 100, status));
        assertTrue(owner.open(80, 100, settings));
        owner.release(release);
        assertTrue(owner.open(80, 0, status));
        assertFalse(owner.open(0, 100, status));
        assertTrue(owner.open(-1, 100, status));
        owner.start(release, drag);
        owner.replace(null);
        assertTrue(owner.open(-1, 100, status));
    }

    @Test public void roofGroupNeedsBothReportsAndPresetSupersedesOnlyItsSlider() {
        assertFalse(NativePanelRoofGesture.groupAvailable(false, false));
        assertFalse(NativePanelRoofGesture.groupAvailable(false, true));
        assertFalse(NativePanelRoofGesture.groupAvailable(true, false));
        assertTrue(NativePanelRoofGesture.groupAvailable(true, true));
        NativePanelRoofGesture.Owner glass = new NativePanelRoofGesture.Owner();
        NativePanelRoofGesture.Owner shade = new NativePanelRoofGesture.Owner();
        int[] cancelled = new int[3];
        Runnable first = () -> cancelled[0]++;
        glass.replace(first);
        shade.replace(() -> cancelled[1]++);
        glass.replace(() -> cancelled[2]++);
        glass.release(first);
        glass.replace(null);
        glass.replace(null);
        org.junit.Assert.assertArrayEquals(new int[]{1,0,1}, cancelled);
        shade.replace(null);
        org.junit.Assert.assertArrayEquals(new int[]{1,1,1}, cancelled);
    }

    @Test public void doorMasksMatchEverySlotAndPartialVectorsStayPartial() {
        for (int mask = 0; mask < 64; mask++) {
            double[] slots = NativePanelStatus.doorReadings(" " + mask + " ");
            assertEquals(6, slots.length);
            for (int i=0;i<6;i++) assertEquals((mask >> i) & 1, slots[i], 0);
        }
        assertEquals(1, NativePanelStatus.doorReadings("{1}").length);
        assertEquals(-1, NativePanelStatus.doorReadings("0,-1,1")[1], 0);
        assertEquals(5, NativePanelStatus.doorReadings("[0,0,0,0,0,5]")[5], 0);
        for (String invalid : new String[]{null, "", "bad", "-1", "1.5"})
            assertEquals(0, NativePanelStatus.doorReadings(invalid).length);
    }

    @Test public void tpmsLampsReadTheFirstSlotWithoutFlaggingACorner() {
        assertTrue(NativePanelStatus.tireLamp("{1,0}", "0"));
        assertTrue(NativePanelStatus.tireLamp("0", " { true, 0 } "));
        assertTrue(NativePanelStatus.tireLamp(null, " 1 "));
        assertFalse(NativePanelStatus.tireLamp("{0,1}", "false"));
        assertFalse(NativePanelStatus.tireLamp(null, ""));
        assertEquals(0, NativePanelStatus.tireCornerFlags("{1,0}"));
    }

    @Test public void tpmsNormalizesTheThreeDisjointPressureRanges() {
        assertEquals(2.4, NativePanelStatus.pressureBar(2.4), .0001);
        assertEquals(2.413, NativePanelStatus.pressureBar(35), .001);
        assertEquals(2.4, NativePanelStatus.pressureBar(240), .0001);
        for (double invalid : new double[]{0, .5, 5.1, 14.9, 72.1, 99.9, 500.1, Double.NaN}) {
            assertTrue(Double.isNaN(NativePanelStatus.pressureBar(invalid)));
        }
    }

    @Test public void tpmsFlagsRequireFourCornersAndPreserveTheirOrder() {
        assertEquals(4, NativePanelStatus.tireCornerFlags("{0,0,1,0}"));
        assertEquals(10, NativePanelStatus.tireCornerFlags("[0, true, 0, TRUE]"));
        assertEquals(8, NativePanelStatus.tireCornerFlags("{0,2,,1}"));
        assertEquals(0, NativePanelStatus.tireCornerFlags("{1}"));
        assertEquals(0, NativePanelStatus.tireCornerFlags("{1,0,1}"));
    }

    @Test public void roofLiftsBeforeItSlidesAndWarnsOnlyDuringTheAnimatedInterval() {
        assertEquals(0, NativeStatusMotion.slide(25), 0);
        assertEquals(1, NativeStatusMotion.lift(25), 0);
        assertEquals(.5, NativeStatusMotion.slide(62.5f), .001);
        assertEquals(0, NativeStatusMotion.lift(100), 0);
        NativeStatusMotion glass = new NativeStatusMotion(true);
        glass.set(0, 1, true);
        assertFalse(glass.moving(1));
        glass.set(100, 2, true);
        glass.set(100, 230, true);
        assertTrue(glass.moving(721));
        assertFalse(glass.moving(722));
        assertEquals(100, glass.at(722), 0);
        glass.set(0, 724, false);
        assertEquals(0, glass.at(724), 0);
    }

    @Test public void reversingShadeStartsFromTheDisplayedPosition() {
        NativeStatusMotion shade = new NativeStatusMotion(false);
        shade.set(0, 1, true);
        shade.set(100, 100, true);
        assertTrue(shade.moving(659));
        assertFalse(shade.moving(660));
        float interrupted = shade.at(200);
        assertTrue(interrupted>0 && interrupted<100);
        shade.set(0, 200, true);
        assertEquals(interrupted, shade.at(200), 0);
        assertTrue(shade.at(210)<interrupted);
        assertEquals(0,shade.at(540),0);
    }

    @Test public void seatBeltWarningHasA900msCycleAndNeverDisappears() {
        assertEquals(255, NativeStatusMotion.beltAlpha(0));
        assertEquals(71, NativeStatusMotion.beltAlpha(450));
        assertEquals(255, NativeStatusMotion.beltAlpha(900));
        assertEquals(NativeStatusMotion.beltAlpha(200), NativeStatusMotion.beltAlpha(700));
    }

    @Test public void openingSlidersSnapOnlyNearTheirOwnDetents() {
        for (boolean roof : new boolean[]{true, false}) {
            int target = roof ? 25 : 50;
            for (int direction : new int[]{-1,1}) {
                assertEquals(target, NativePanelStatus.snapLevel(roof,target+direction*3,false));
                assertEquals(target+direction*4, NativePanelStatus.snapLevel(roof,target+direction*4,false));
                assertEquals(target, NativePanelStatus.snapLevel(roof,target+direction*6,true));
                assertEquals(target+direction*7, NativePanelStatus.snapLevel(roof,target+direction*7,true));
            }
        }
        assertEquals(50, NativePanelStatus.snapLevel(true,50,true));
        assertEquals(25, NativePanelStatus.snapLevel(false,25,true));
    }

    @Test public void windowCommandsRequireFourSlotsAndAConfirmedTarget() {
        for (String raw : new String[]{"1", "{2,1}", "{3,1,1}", "{1,2,3,1,1}"}) {
            double[] readings = NativePanelData.vector(raw);
            assertFalse(NativePanelStatus.windowsConfirmed(readings));
            for (int corner = 0; corner < 4; corner++) assertFalse(NativePanelStatus.windowConfirmed(readings, corner));
        }
        double[] readings = NativePanelData.vector("{0,1,2,3}");
        assertFalse(NativePanelStatus.windowsConfirmed(readings));
        assertFalse(NativePanelStatus.windowConfirmed(readings, 0));
        for (int corner = 1; corner < 4; corner++) assertTrue(NativePanelStatus.windowConfirmed(readings, corner));
    }

    @Test public void collectiveWindowsRequireEveryCornerToBeKnownAndAtRest() {
        assertTrue(NativePanelStatus.windowsConfirmed(new double[]{1, 2, 3, 1}));
        assertFalse(NativePanelStatus.windowsConfirmed(new double[]{1, 1, 1}));
        assertFalse(NativePanelStatus.windowsConfirmed(new double[]{1, 0, 1, 1}));
        assertFalse(NativePanelStatus.windowsConfirmed(new double[]{1, Double.NaN, 1, 1}));
        assertFalse(NativePanelStatus.windowsConfirmed(new double[]{1, 1.5, 1, 1}));
        assertFalse(NativePanelStatus.windowsConfirmed(new double[]{1, 2, 3, 4}));
    }

    @Test public void demoRoofKeepsSeparateTiltAndSlideSignalRepresentations() {
        assertEquals(0, NativePanelStatus.previewRoofSignal(true, 0), 0);
        assertEquals(0, NativePanelStatus.previewRoofSignal(true, 15), 0);
        assertEquals(200, NativePanelStatus.previewRoofSignal(true, 25), 0);
        assertEquals(40, NativePanelStatus.previewRoofSignal(true, 55), 0);
        assertEquals(100, NativePanelStatus.previewRoofSignal(true, 100), 0);
        assertEquals(50, NativePanelStatus.previewRoofSignal(false, 50), 0);
    }

    @Test public void windowTilesAndCountsDistinguishPartlyOpenClosedAndUnreported() {
        assertEquals(1, NativePanelStatusWindowTile.visualFill(2), 0);
        assertEquals(.45f, NativePanelStatusWindowTile.visualFill(3), 0);
        for (double unavailableOrClosed : new double[]{0, 1, 2.5, 4, Double.NaN}) {
            assertEquals(0, NativePanelStatusWindowTile.visualFill(unavailableOrClosed), 0);
        }
        double[] readings = {1, 3, 2.5, Double.NaN, 2};
        assertEquals(2, NativePanelStatus.reportedWindows(readings, false));
        assertEquals(1, NativePanelStatus.reportedWindows(readings, true));
        assertEquals(0, NativePanelStatus.reportedWindows(new double[0], false));
    }

    @Test public void demoRunsAClosedPhaseBetweenEachOpeningAndNeverUsesTheHoodSlot() {
        String[] states = {"{0,0,0,0,0,0}", "{1,0,0,0,0,0}", "{0,0,0,0,0,0}", "{0,1,0,0,0,0}",
                "{0,0,0,0,0,0}", "{0,0,1,0,0,0}", "{0,0,0,0,0,0}", "{0,0,0,1,0,0}",
                "{0,0,0,0,0,0}", "{0,0,0,0,0,1}"};
        for (int i = 0; i < states.length; i++) {
            assertEquals(states[i], NativePanelStatusDemo.doors(i));
            assertEquals(states[i], NativePanelStatusDemo.doors(i + states.length));
        }
        assertEquals(states[0], NativePanelStatusDemo.doors(-1));
        assertEquals(46, NativePanelStatusDemo.ROOF_PERCENT);
        assertEquals(25, NativePanelStatusDemo.SHADE_PERCENT);
    }

    @Test public void fullRoofMovesThroughTheVentBeforeSlidingAndReversesFromTheDisplayedPosition() {
        NativeStatusMotion roof = new NativeStatusMotion(true);
        roof.set(0, 0, true);
        roof.set(100, 10, true);
        assertEquals(0, NativeStatusMotion.slide(roof.at(60)), 0);
        assertTrue(NativeStatusMotion.lift(roof.at(60)) > .5);
        assertTrue(NativeStatusMotion.slide(roof.at(350)) > .5);
        float current = roof.at(360);
        roof.set(0, 360, true);
        assertEquals(current, roof.at(360), .03);
        assertEquals(0, roof.at(1080), 0);
        assertEquals(0f, NativeStatusMotion.ease(0), 0);
        assertEquals(1f, NativeStatusMotion.ease(1), 0);
    }

    @Test public void squareStatusDiagramFillsTheStageWithRoomForTireReadings() {
        assertEquals(300f / 106, NativePanelStatus.squareWidgetArtScale(520, 337, 37), .001);
        assertTrue(NativePanelStatus.squareWidgetArtScale(320, 337, 37) < 300f / 106);
        assertEquals(0, NativePanelStatus.squareWidgetArtScale(520, 20, 37), 0);
    }

    @Test public void roofPreviewOnlySendsAChangedTargetAndCanReverseAnAlreadySentValue() {
        NativePanelRoofGesture gesture = new NativePanelRoofGesture();
        gesture.begin(22);
        assertEquals(22, gesture.settledLevel(true), 0);
        assertFalse(gesture.needsSend(22));
        gesture.preview = 80;
        assertTrue(gesture.needsSend(80));
        assertEquals(22, gesture.lastCommanded());
        gesture.sent(80);
        assertFalse(gesture.needsSend(80));
        gesture.preview = 22;
        assertEquals(80, gesture.lastCommanded());
        assertEquals(25, gesture.settledLevel(true));
        assertTrue(gesture.needsSend(25));
    }

    @Test public void theRoofDiagramAndSliderUseTheCommandTargetOnlyWhileAvailable() {
        assertEquals(100, NativePanelRoofGesture.displayLevel(0, 100, true), 0);
        assertEquals(40, NativePanelRoofGesture.displayLevel(80, 40, true), 0);
        assertEquals(60, NativePanelRoofGesture.displayLevel(60, -1, true), 0);
        assertEquals(60, NativePanelRoofGesture.displayLevel(60, 80, false), 0);
        assertTrue(Double.isNaN(NativePanelRoofGesture.displayLevel(Double.NaN, 80, false)));
    }

    @Test public void movingWindowsKeepTheLastConfirmedSymbolicFillUntilTheReply() {
        assertEquals(.45f, NativePanelStatusWindowTile.displayFill(0, true, .45f), 0);
        assertEquals(1f, NativePanelStatusWindowTile.displayFill(0, true, 1f), 0);
        assertEquals(0f, NativePanelStatusWindowTile.displayFill(1, false, 1f), 0);
        assertEquals(0f, NativePanelStatusWindowTile.displayFill(0, true, -1f), 0);
        assertEquals(0f, NativePanelStatusWindowTile.displayFill(0, false, 1f), 0);
    }

    @Test public void openingLayersFadeOutAndReverseFromTheirVisibleOpacity() {
        NativePanelStatusLayerMotion<String> motion = new NativePanelStatusLayerMotion<>();
        motion.set("open", 0, false);
        motion.set(null, 1, true);
        assertEquals("open", motion.outgoing);
        assertEquals(1, motion.outgoingAlpha, 0);
        assertTrue(motion.sample(121));
        assertEquals(.5, motion.outgoingAlpha, .001);
        motion.set("open", 121, true);
        assertEquals(.5, motion.incomingAlpha, .001);
        assertTrue(motion.sample(241));
        assertEquals(.75, motion.incomingAlpha, .001);
        assertFalse(motion.sample(361));
        assertEquals(1, motion.incomingAlpha, 0);
        motion.set(null, 370, true);
        assertFalse(motion.sample(610));
        assertEquals(null, motion.outgoing);
        assertEquals(0, motion.outgoingAlpha, 0);
    }

    @Test public void switchingPartialAndFullPreservesBothOnReversalAndSnapsWithReducedMotion() {
        NativePanelStatusLayerMotion<String> motion = new NativePanelStatusLayerMotion<>();
        motion.set("partial", 0, false);
        motion.set("open", 1, true);
        motion.sample(61);
        float open = motion.incomingAlpha, partial = motion.outgoingAlpha;
        motion.set("partial", 61, true);
        assertEquals(open, motion.outgoingAlpha, 0);
        assertEquals(partial, motion.incomingAlpha, 0);
        motion.set(null, 62, false);
        assertFalse(motion.sample(63));
        assertEquals(null, motion.incoming);
        assertEquals(null, motion.outgoing);
    }

    @Test public void closingMidTransitionKeepsBothVisiblePartsUntilTheFadeCompletes() {
        NativePanelStatusLayerMotion<String> motion = new NativePanelStatusLayerMotion<>();
        motion.set("partial", 0, false);
        motion.set("open", 1, true);
        motion.sample(121);
        motion.set(null, 121, true);
        assertEquals(.5, motion.incomingAlpha, 0);
        assertEquals(.5, motion.outgoingAlpha, 0);
        motion.sample(241);
        assertEquals(.25, motion.incomingAlpha, 0);
        assertEquals(.25, motion.outgoingAlpha, 0);
        assertFalse(motion.sample(361));
        assertEquals(null, motion.incoming);
        assertEquals(null, motion.outgoing);
    }
}
