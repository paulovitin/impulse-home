package com.havalh6.viewer;

/** A badge tap must start in edit mode. The hold that opened the editor may still deliver its UP. */
final class NativeRailPress {
    enum Target { BODY, REMOVE, MENU }
    private Target start;
    private float x, y;

    void down(float x, float y, Target target) {
        this.x = x;
        this.y = y;
        start = target;
    }

    boolean move(float x, float y, int slop) {
        if (Math.abs(x - this.x) > slop || Math.abs(y - this.y) > slop) cancel();
        return start != null;
    }

    boolean arm() {
        boolean held = start != null;
        cancel();
        return held;
    }

    Target up(float x, float y, int slop, Target end) {
        Target tap = move(x, y, slop) && start == end ? end : null;
        cancel();
        return tap;
    }

    void cancel() { start = null; }
}
