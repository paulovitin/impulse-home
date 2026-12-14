package android.view.animation;

import android.animation.TimeInterpolator;

public final class PathInterpolator implements TimeInterpolator {
    public final float[] points;

    public PathInterpolator(float x1, float y1, float x2, float y2) {
        points = new float[]{x1, y1, x2, y2};
    }
}
