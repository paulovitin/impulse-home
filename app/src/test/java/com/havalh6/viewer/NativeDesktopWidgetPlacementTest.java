package com.havalh6.viewer;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import com.havalh6.viewer.NativeDesktopStore.Desktop;
import com.havalh6.viewer.NativeDesktopStore.Kind;
import com.havalh6.viewer.NativeDesktopStore.Size;
import com.havalh6.viewer.NativeDesktopStore.Widget;
import com.havalh6.viewer.NativeDesktopWidgetPlacement.GalleryEntry;
import com.havalh6.viewer.NativeDesktopWidgetPlacement.Mode;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class NativeDesktopWidgetPlacementTest {
    @Test public void slotFirstCatalogKeepsOccupiedCellsAndExistingTypesOutOfThePicker() {
        Desktop desktop = new NativeDesktopStore("", "", "").active();
        desktop.widgets.add(widget("clock", 0, 0, 2, 2));

        assertTrue(NativeDesktopWidgetPlacement.additionsForSlot(desktop, 1, 1).isEmpty());
        assertTrue(NativeDesktopWidgetPlacement.additionsForSlot(desktop, 6, 1).isEmpty());
        List<Kind> choices = NativeDesktopWidgetPlacement.additionsForSlot(desktop, 5, 1);
        assertFalse(choices.contains(NativeDesktopStore.WIDGETS.get("clock")));
        assertTrue(choices.contains(NativeDesktopStore.WIDGETS.get("consumption")));
        assertEquals(NativeDesktopStore.WIDGETS.size() - 1, choices.size());
        assertFalse(NativeDesktopWidgetPlacement.fits(desktop.widgets, null, Mode.ADD, 5, 1, new Size(2, 1)));
    }

    @Test public void studioCatalogOnlyEnablesAdditionsWithAnActualFootprint() {
        Desktop desktop = new NativeDesktopStore("", "", "").active();
        desktop.widgets.clear();
        desktop.widgets.add(widget("consumption", 0, 0, 4, 2));
        desktop.widgets.add(widget("media", 4, 0, 2, 1));
        desktop.widgets.add(widget("range", 4, 1, 1, 1));
        Kind clock = NativeDesktopStore.WIDGETS.get("clock");
        Kind media = NativeDesktopStore.WIDGETS.get("media");
        Kind wide = new Kind("wide", "Wide", new Size(2, 1));

        assertTrue(NativeDesktopWidgetPlacement.canAdd(desktop, clock));
        assertFalse(NativeDesktopWidgetPlacement.canAdd(desktop, wide));
        assertFalse(NativeDesktopWidgetPlacement.canAdd(desktop, media));
        desktop.widgets.add(widget("profile", 5, 1, 1, 1));
        assertFalse(NativeDesktopWidgetPlacement.canAdd(desktop, clock));
    }

    @Test public void slotGalleryDistinguishesInstalledWidgetsFromTypesThatDoNotFitThatCell() {
        Desktop desktop = new NativeDesktopStore("", "", "").active();
        desktop.widgets.clear();
        desktop.widgets.add(widget("clock", 0, 0, 2, 2));
        Kind clock = NativeDesktopStore.WIDGETS.get("clock");
        Kind navigation = NativeDesktopStore.WIDGETS.get("navigation");
        Kind wide = new Kind("wide", "Wide", new Size(2, 1));

        assertEquals(GalleryEntry.ALREADY_ADDED,
                NativeDesktopWidgetPlacement.galleryEntry(desktop, clock, true, 5, 1));
        assertEquals(GalleryEntry.EDIT,
                NativeDesktopWidgetPlacement.galleryEntry(desktop, clock, false, 5, 1));
        assertEquals(GalleryEntry.NO_ROOM,
                NativeDesktopWidgetPlacement.galleryEntry(desktop, wide, true, 5, 1));
        assertEquals(GalleryEntry.ADD,
                NativeDesktopWidgetPlacement.galleryEntry(desktop, wide, false, 5, 1));
        assertEquals(GalleryEntry.ADD,
                NativeDesktopWidgetPlacement.galleryEntry(desktop, navigation, true, 5, 1));
    }

    @Test public void resizeCanChooseABiggerFootprintThatFitsAwayFromTheSource() {
        Widget widget = widget("consumption", 4, 1, 1, 1);
        Widget block = widget("profile", 5, 0, 1, 1);
        List<Widget> board = Arrays.asList(widget, block);
        List<Size> sizes = NativeDesktopStore.WIDGETS.get(widget.type).sizes;
        Size wide = NativeDesktopStore.closestSize(sizes, 4, 2);

        List<Size> choices = NativeDesktopWidgetPlacement.resizeChoices(board, widget, sizes);
        assertTrue(choices.contains(wide));
        assertFalse(NativeDesktopWidgetPlacement.fits(board, widget, Mode.RESIZE, widget.x, widget.y, wide));
        assertTrue(NativeDesktopWidgetPlacement.fits(board, widget, Mode.RESIZE, 0, 0, wide));
        assertFalse(NativeDesktopWidgetPlacement.fits(board, widget, Mode.RESIZE, 2, 0, wide));
    }

    @Test public void moveKeepsTheFootprintAndExcludesTheCurrentSlot() {
        Widget widget = widget("range", 0, 0, 2, 2);
        Widget block = widget("consumption", 2, 0, 4, 2);
        List<Widget> packed = Arrays.asList(widget, block);
        assertFalse(NativeDesktopWidgetPlacement.canMove(packed, widget));
        assertFalse(NativeDesktopWidgetPlacement.fits(packed, widget, Mode.MOVE, 0, 0, widget.size));
        assertFalse(NativeDesktopWidgetPlacement.fits(packed, widget, Mode.MOVE, 1, 1, new Size(1, 1)));

        Widget shiftedBlock = widget("consumption", 3, 0, 3, 2);
        List<Widget> withRoom = Arrays.asList(widget, shiftedBlock);
        assertTrue(NativeDesktopWidgetPlacement.canMove(withRoom, widget));
        assertTrue(NativeDesktopWidgetPlacement.fits(withRoom, widget, Mode.MOVE, 1, 0, widget.size));
    }

    @Test public void resizeChoicesExcludeTheCurrentFootprintAndAnyOccupiedDestination() {
        Widget widget = widget("range", 0, 0, 2, 2);
        Widget block = widget("consumption", 2, 0, 4, 2);
        List<Widget> board = Arrays.asList(widget, block);
        List<Size> sizes = NativeDesktopStore.WIDGETS.get(widget.type).sizes;
        List<Size> choices = NativeDesktopWidgetPlacement.resizeChoices(board, widget, sizes);
        assertFalse(choices.contains(NativeDesktopStore.closestSize(sizes, 2, 2)));
        assertFalse(choices.contains(NativeDesktopStore.closestSize(sizes, 3, 2)));
        assertTrue(choices.contains(NativeDesktopStore.closestSize(sizes, 1, 1)));
        assertTrue(NativeDesktopWidgetPlacement.fits(board, widget, Mode.RESIZE, 0, 0, new Size(1, 1)));
        assertFalse(NativeDesktopWidgetPlacement.fits(board, null, Mode.ADD, 0, 0, new Size(1, 1)));
    }

    private static Widget widget(String type, int x, int y, int columns, int rows) {
        return new Widget("saved-" + type, type, x, y, new Size(columns, rows), null);
    }
}
