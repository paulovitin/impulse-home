package com.havalh6.viewer;

/** Fits a normalized rim in the unsteered tyre pivot frame. */
final class NativeRimFit {
    private static final int FIRST_DIAMETER = 19;
    private static final int LAST_DIAMETER = 22;
    private static final double DEPTH_RADIUS_METERS = .254;
    private static final double BRAKE_RECESS_METERS = .030;
    static final float BLUR_CLEARANCE_METERS = .003f;

    private NativeRimFit() {}

    static final class WheelProfile {
        final float[] normalization;
        final float outerZ, halfSpan, centerRayZ;

        /**
         * Column-major affine transform from the asset's world coordinates to
         * a radius-one rim in XY with its outward face toward +Z.
         */
        WheelProfile(float[] normalization, float outerZ, float halfSpan, float centerRayZ) {
            if (normalization.length != 16 || normalization[3] != 0 || normalization[7] != 0
                    || normalization[11] != 0 || normalization[15] != 1
                    || !finite(outerZ) || !finite(halfSpan) || halfSpan < 0) {
                throw new IllegalArgumentException("Invalid normalized rim profile");
            }
            for (float entry : normalization) {
                if (!finite(entry)) throw new IllegalArgumentException("Nonfinite rim transform");
            }
            this.normalization = normalization.clone();
            this.outerZ = outerZ;
            this.halfSpan = halfSpan;
            this.centerRayZ = centerRayZ;
        }
    }

    static final class TireProfile {
        final float caliper;
        final float[] radii, outerFaces, halfSpans;

        /**
         * Physical metres. Entries correspond to 19–22 inches with the browser's
         * extra size step already applied. The caliper extent is outward from the pivot.
         */
        TireProfile(float caliper, float[] radii, float[] outerFaces, float[] halfSpans) {
            if (radii.length != 4 || outerFaces.length != 4 || halfSpans.length != 4) {
                throw new IllegalArgumentException("Expected four tyre measurements per table");
            }
            for (int i = 0; i < 4; i++) {
                if (!finite(radii[i]) || radii[i] <= 0 || !finite(outerFaces[i])
                        || !finite(halfSpans[i]) || halfSpans[i] < 0) {
                    throw new IllegalArgumentException("Invalid tyre measurement");
                }
            }
            this.caliper = caliper;
            this.radii = radii.clone();
            this.outerFaces = outerFaces.clone();
            this.halfSpans = halfSpans.clone();
        }
    }

    static final class Result {
        final float[] left, right;
        /** Positive-Z face on the left, reflected on the right. All dimensions use model units. */
        final float rimFace, rimRadius;
        /** Signed outward offset in physical metres. NaN means no brake measurement was available. */
        final float autoDepthMeters;

        Result(float[] left, float[] right, float rimFace, float rimRadius, float autoDepthMeters) {
            this.left = left;
            this.right = right;
            this.rimFace = rimFace;
            this.rimRadius = rimRadius;
            this.autoDepthMeters = autoDepthMeters;
        }
    }

    static Result calculate(WheelProfile wheel, TireProfile tire, float diameter,
            float unitsPerMeter, String catalogKey) {
        if (Float.isNaN(diameter) || !finite(unitsPerMeter) || unitsPerMeter <= 0) {
            throw new IllegalArgumentException("Invalid rim diameter or scene units");
        }
        double sample = Math.max(FIRST_DIAMETER, Math.min(LAST_DIAMETER, diameter)) - FIRST_DIAMETER;
        // All entries in the web catalog currently use the default fitScale of 1.
        double radius = sample(tire.radii, sample);
        double proud = "haval_gt".equals(catalogKey) ? .008 : .003;
        double rimFace = sample(tire.outerFaces, sample) + proud;
        double tireSpan = sample(tire.halfSpans, sample);
        double nativeSpan = wheel.halfSpan * DEPTH_RADIUS_METERS;
        double depth = DEPTH_RADIUS_METERS;
        if (tireSpan > 0 && nativeSpan > 0) depth *= Math.min(1, tireSpan / nativeSpan);

        double outward = rimFace - wheel.outerZ * depth;
        float brakeDepth = Float.NaN;
        if (finite(wheel.centerRayZ) && finite(tire.caliper)) {
            brakeDepth = toFloat(outward + depth * wheel.centerRayZ - tire.caliper - BRAKE_RECESS_METERS);
        }
        double radialUnits = radius * unitsPerMeter;
        double depthUnits = depth * unitsPerMeter;
        double outwardUnits = outward * unitsPerMeter;
        return new Result(place(wheel.normalization, radialUnits, depthUnits, outwardUnits, 1),
                place(wheel.normalization, radialUnits, depthUnits, outwardUnits, -1),
                toFloat(rimFace * unitsPerMeter), toFloat(radialUnits), brakeDepth);
    }

    private static double sample(float[] values, double index) {
        int lo = (int) index;
        if (lo == values.length - 1) return values[lo];
        return values[lo] + (index - lo) * ((double) values[lo + 1] - values[lo]);
    }

    /** T * R * S * N. Right uses a half-turn around Y, retaining handedness and up. */
    private static float[] place(float[] normalization, double radial, double depth,
            double outward, int side) {
        float[] matrix = new float[16];
        for (int column = 0; column < matrix.length; column += 4) {
            matrix[column] = toFloat(side * radial * normalization[column]);
            matrix[column + 1] = toFloat(radial * normalization[column + 1]);
            matrix[column + 2] = toFloat(side * depth * normalization[column + 2]);
        }
        matrix[14] = toFloat(side * (depth * normalization[14] + outward));
        matrix[15] = 1;
        return matrix;
    }

    private static float toFloat(double value) {
        float result = (float) value;
        if (!finite(result)) throw new IllegalArgumentException("Rim fit exceeds float range");
        return result;
    }

    private static boolean finite(float value) {
        return !Float.isNaN(value) && !Float.isInfinite(value);
    }
}
