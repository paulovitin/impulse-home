package com.havalh6.viewer;

final class NativeDesktopEditorGesture {
    private NativeDesktopEditorGesture() {}

    enum End { NONE, RESTORE, SNAP }

    static End end(boolean cancelled, boolean scrolled, float distance, int slop) {
        // CANCEL can arrive at the starting coordinate after the strip has
        // already scrolled. Only a deliberate release may select another tile.
        if (!cancelled && Math.abs(distance) >= slop) return End.SNAP;
        return scrolled ? End.RESTORE : End.NONE;
    }

    static boolean startsDrag(float x, float y, float startX, float startY, int slop) {
        return Math.abs(x - startX) >= slop || Math.abs(y - startY) >= slop;
    }

    // Keep the original grab point under the finger even as the strip auto-scrolls.
    static float dragTranslation(float pointerDelta, int scroll, int startScroll) {
        return pointerDelta + (scroll - startScroll);
    }

    static float wiggle(float fraction, boolean ahead) {
        float phase = 2f * fraction + (ahead ? .5f : 0f);
        if (phase >= 2f) phase -= 2f;
        return phase <= 1f ? phase : 2f - phase;
    }

    static int scrollDirection(float x, int width, int edge) {
        int threshold = Math.min(edge, width / 3);
        if (threshold <= 0) return 0;
        if (x < threshold) return -1;
        return x > width - threshold ? 1 : 0;
    }

    static int centerPadding(int viewportWidth, int edgeTileWidth, int edgeMargin) {
        return Math.max(0, (viewportWidth - edgeTileWidth) / 2 - edgeMargin);
    }

    static int snapIndex(int[] centers, int startCenter, int endCenter, float distance, int velocity,
                         int stepDistance, int stepVelocity) {
        if (centers.length == 0) return -1;
        if (Math.abs(distance) <= stepDistance && Math.abs(velocity) <= stepVelocity) return nearest(centers, endCenter);
        int start = nearest(centers, startCenter);
        // A fast release can trigger a step. The net drag chooses which neighbour.
        int direction = distance > 0 ? 1 : -1;
        return Math.max(0, Math.min(centers.length - 1, start + direction));
    }

    static int nearest(int[] centers, float x) {
        return nearest(centers, x, 0);
    }

    // As in _onDesksPointerMove, a tie with the source is not a reorder.
    static int nearest(int[] centers, float x, int source) {
        if (centers.length == 0) return -1;
        int best = source >= 0 && source < centers.length ? source : 0;
        for (int i = 0; i < centers.length; i++) {
            if (Math.abs(centers[i] - x) < Math.abs(centers[best] - x)) best = i;
        }
        return best;
    }
}
