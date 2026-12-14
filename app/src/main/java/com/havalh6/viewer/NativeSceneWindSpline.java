package com.havalh6.viewer;

/** Reuses working arrays for the centripetal Catmull-Rom and relaxation passes. */
final class NativeSceneWindSpline {
    static final int CONTROLS = 9;
    private final float[] controls = new float[CONTROLS * 3];
    private final float[] relaxed;
    final float[] points;

    NativeSceneWindSpline(int count) {
        points = new float[count * 3];
        relaxed = new float[points.length];
    }

    void set(int index, float x, float y, float z) {
        controls[index * 3] = x;
        controls[index * 3 + 1] = y;
        controls[index * 3 + 2] = z;
    }

    void sample() {
        int count = points.length / 3;
        for (int i = 0; i < count; i++) {
            float parameter = (float) i * (CONTROLS - 1) / (count - 1);
            int edge = Math.min(CONTROLS - 2, (int) parameter);
            float t = parameter - edge;
            float dt0 = interval(edge - 1, edge);
            float dt1 = interval(edge, edge + 1);
            float dt2 = interval(edge + 1, edge + 2);
            if (dt1 < .0001f) dt1 = 1f;
            if (dt0 < .0001f) dt0 = dt1;
            if (dt2 < .0001f) dt2 = dt1;
            for (int axis = 0; axis < 3; axis++) {
                float p0 = control(edge - 1, axis), p1 = control(edge, axis);
                float p2 = control(edge + 1, axis), p3 = control(edge + 2, axis);
                float m1 = ((p1 - p0) / dt0 - (p2 - p0) / (dt0 + dt1) + (p2 - p1) / dt1) * dt1;
                float m2 = ((p2 - p1) / dt1 - (p3 - p1) / (dt1 + dt2) + (p3 - p2) / dt2) * dt1;
                float t2 = t * t;
                points[i * 3 + axis] = p1 + m1 * t + (3 * (p2 - p1) - 2 * m1 - m2) * t2
                        + (2 * (p1 - p2) + m1 + m2) * t2 * t;
            }
        }
        for (int pass = 0; pass < 4; pass++) {
            System.arraycopy(points, 0, relaxed, 0, points.length);
            for (int i = 3; i < points.length - 3; i++) {
                points[i] = relaxed[i] * .5f + (relaxed[i - 3] + relaxed[i + 3]) * .25f;
            }
        }
    }

    private float interval(int first, int second) {
        float dx = control(first, 0) - control(second, 0);
        float dy = control(first, 1) - control(second, 1);
        float dz = control(first, 2) - control(second, 2);
        return (float) Math.sqrt(Math.sqrt(dx * dx + dy * dy + dz * dz));
    }

    private float control(int index, int axis) {
        if (index < 0) return 2 * controls[axis] - controls[3 + axis];
        if (index >= CONTROLS) return 2 * controls[controls.length - 3 + axis] - controls[controls.length - 6 + axis];
        return controls[index * 3 + axis];
    }
}
