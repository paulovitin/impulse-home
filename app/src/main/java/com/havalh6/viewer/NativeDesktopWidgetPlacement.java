package com.havalh6.viewer;

import java.util.ArrayList;
import java.util.List;

import com.havalh6.viewer.NativeDesktopStore.Kind;
import com.havalh6.viewer.NativeDesktopStore.Size;
import com.havalh6.viewer.NativeDesktopStore.Widget;

import static com.havalh6.viewer.NativeDesktopStore.COLUMNS;
import static com.havalh6.viewer.NativeDesktopStore.ROWS;

/** Fit checks shared by the widget menu, size picker and position targets. */
final class NativeDesktopWidgetPlacement {
    enum Mode { ADD, MOVE, RESIZE }
    enum GalleryEntry { ADD, EDIT, ALREADY_ADDED, NO_ROOM }

    private NativeDesktopWidgetPlacement() {}

    static boolean fits(List<Widget> widgets, Widget selected, Mode mode, int x, int y, Size size) {
        if (mode != Mode.ADD) {
            if (selected == null) return false;
            boolean sameSize = size.w == selected.size.w && size.h == selected.size.h;
            if (mode == Mode.RESIZE && sameSize) return false;
            if (mode == Mode.MOVE && (!sameSize || (x == selected.x && y == selected.y))) return false;
        }
        return NativeDesktopStore.fits(widgets, x, y, size, mode == Mode.ADD ? null : selected);
    }

    static boolean canMove(List<Widget> widgets, Widget selected) {
        return fitsAnywhere(widgets, selected, Mode.MOVE, selected.size);
    }

    static boolean canAdd(NativeDesktopStore.Desktop desktop, Kind kind) {
        if (desktop.widget(kind.id) != null) return false;
        for (Size size : kind.sizes) {
            if (fitsAnywhere(desktop.widgets, null, Mode.ADD, size)) return true;
        }
        return false;
    }

    static List<Kind> additionsForSlot(NativeDesktopStore.Desktop desktop, int x, int y) {
        List<Kind> choices = new ArrayList<>();
        for (Kind kind : NativeDesktopStore.WIDGETS.values()) {
            if (galleryEntry(desktop, kind, true, x, y) == GalleryEntry.ADD) choices.add(kind);
        }
        return choices;
    }

    static GalleryEntry galleryEntry(NativeDesktopStore.Desktop desktop, Kind kind,
            boolean anchored, int x, int y) {
        if (desktop.widget(kind.id) != null) return anchored ? GalleryEntry.ALREADY_ADDED : GalleryEntry.EDIT;
        if (anchored) {
            for (Size size : kind.sizes) {
                if (fits(desktop.widgets, null, Mode.ADD, x, y, size)) return GalleryEntry.ADD;
            }
            return GalleryEntry.NO_ROOM;
        }
        return canAdd(desktop, kind) ? GalleryEntry.ADD : GalleryEntry.NO_ROOM;
    }

    static List<Size> resizeChoices(List<Widget> widgets, Widget selected, List<Size> allowed) {
        List<Size> choices = new ArrayList<>();
        for (Size size : allowed) {
            if (fitsAnywhere(widgets, selected, Mode.RESIZE, size)) choices.add(size);
        }
        return choices;
    }

    private static boolean fitsAnywhere(List<Widget> widgets, Widget selected, Mode mode, Size size) {
        for (int y = 0; y <= ROWS - size.h; y++) {
            for (int x = 0; x <= COLUMNS - size.w; x++) {
                if (fits(widgets, selected, mode, x, y, size)) return true;
            }
        }
        return false;
    }
}
