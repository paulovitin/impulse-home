package com.havalh6.viewer;

import org.json.JSONArray;

import java.util.Arrays;

final class NativeScenePowerPath {
    private static final int ARC_DIVISIONS = 200;
    private final float[] points;
    private final float[] distances;

    private NativeScenePowerPath(float[] points, float[] distances) {
        this.points = points;
        this.distances = distances;
    }

    static NativeScenePowerPath parse(JSONArray points) {
        if (points == null || points.length() < 2) return null;
        float[] controls = new float[points.length() * 3];
        int count = 0;
        for (int i = 0; i < points.length(); i++) {
            JSONArray point = points.optJSONArray(i);
            if (point == null || point.length() != 3) return null;
            int offset = count * 3;
            for (int axis = 0; axis < 3; axis++) {
                float coordinate = (float) point.optDouble(axis);
                if (!Float.isFinite(coordinate)) return null;
                controls[offset + axis] = coordinate;
            }
            if (count == 0 || distance(controls, offset, offset - 3) > 0) count++;
        }
        if (count < 2) return null;
        // Three's centripetal CatmullRomCurve3 uses a 200-step arc length lookup.
        // Bake the shape and the lookup together once so draw-time only interpolates.
        float[] coordinates = new float[(ARC_DIVISIONS + 1) * 3];
        float[] distances = new float[ARC_DIVISIONS + 1];
        for (int i = 0; i <= ARC_DIVISIONS; i++) {
            sample(controls, count, (double) i / ARC_DIVISIONS, coordinates, i * 3);
            if (i > 0) distances[i] = distances[i - 1] + distance(coordinates, i * 3, (i - 1) * 3);
        }
        if (!Float.isFinite(distances[ARC_DIVISIONS]) || distances[ARC_DIVISIONS] < 0.0001f) return null;
        return new NativeScenePowerPath(coordinates, distances);
    }

    private static float distance(float[] points, int a, int b) {
        double x = (double) points[a] - points[b];
        double y = (double) points[a + 1] - points[b + 1];
        double z = (double) points[a + 2] - points[b + 2];
        return (float) Math.sqrt(x * x + y * y + z * z);
    }

    private static void sample(float[] controls, int count, double t, float[] output, int offset) {
        double segment = t * (count - 1);
        int index = Math.min(count - 2, (int) segment);
        double u = segment - index;
        int a = index * 3;
        int b = a + 3;
        double dt = Math.sqrt(distance(controls, a, b));
        if (dt < .0001) dt = 1;
        double dt0 = a == 0 ? dt : Math.sqrt(distance(controls, a - 3, a));
        double dt2 = b == (count - 1) * 3 ? dt : Math.sqrt(distance(controls, b, b + 3));
        if (dt0 < .0001) dt0 = dt;
        if (dt2 < .0001) dt2 = dt;
        for (int axis = 0; axis < 3; axis++) {
            double p1 = controls[a + axis];
            double p2 = controls[b + axis];
            double p0 = a == 0 ? 2 * p1 - p2 : controls[a + axis - 3];
            double p3 = b == (count - 1) * 3 ? 2 * p2 - p1 : controls[b + axis + 3];
            double m1 = ((p1 - p0) / dt0 - (p2 - p0) / (dt0 + dt) + (p2 - p1) / dt) * dt;
            double m2 = ((p2 - p1) / dt - (p3 - p1) / (dt + dt2) + (p3 - p2) / dt2) * dt;
            double c2 = -3 * p1 + 3 * p2 - 2 * m1 - m2;
            double c3 = 2 * p1 - 2 * p2 + m1 + m2;
            output[offset + axis] = (float) (p1 + u * (m1 + u * (c2 + u * c3)));
        }
    }

    void locate(float progress, float[] result) {
        locate(progress, result, null);
    }

    void locate(float progress, float[] result, float[] tangent) {
        float distance = NativeSceneState.clamp(progress, 0, 1) * distances[ARC_DIVISIONS];
        int index = Arrays.binarySearch(distances, distance);
        int end = Math.max(1, index >= 0 ? index : -index - 1);
        int a = (end - 1) * 3;
        int b = end * 3;
        float segment = distances[end] - distances[end - 1];
        float fraction = segment > 0 ? (distance - distances[end - 1]) / segment : 0;
        result[0] = points[a] + (points[b] - points[a]) * fraction;
        result[1] = points[a + 1] + (points[b + 1] - points[a + 1]) * fraction;
        result[2] = points[a + 2] + (points[b + 2] - points[a + 2]) * fraction;
        float x = points[b] - points[a];
        float y = points[b + 1] - points[a + 1];
        float z = points[b + 2] - points[a + 2];
        result[3] = (float) Math.toDegrees(Math.atan2(x, z));
        if (tangent != null) {
            float length = distance(points, a, b);
            tangent[0] = x / length;
            tangent[1] = y / length;
            tangent[2] = z / length;
        }
    }

    static float moduleFill(float soc, int modules, int index) {
        if (!Float.isFinite(soc) || modules <= 0 || index < 0 || index >= modules) return 0;
        return NativeSceneState.clamp(soc * modules / 100f - index, 0, 1);
    }
}
