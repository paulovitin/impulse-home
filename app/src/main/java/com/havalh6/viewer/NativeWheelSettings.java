package com.havalh6.viewer;

/** Preferences and defaults shared by the wheel catalog and model selection. */
final class NativeWheelSettings {
    private static final int MIN_HEIGHT_MM = -40;
    private static final int HEIGHT_STEP_MM = 2;
    static final int MAX_HEIGHT_STEP = 50;

    private NativeWheelSettings() {}

    static int defaultDiameter(String wheel) {
        return factoryWheel(wheel) ? 19 : 21;
    }

    static float diameterOnInstall(String wheel,float current,boolean adjustedWhileLoading) {
        return adjustedWhileLoading && validDiameter(current) ? current : defaultDiameter(wheel);
    }

    static boolean factoryWheel(String wheel) {
        switch (wheel) {
            case "stock":
            case "haval_gt":
            case "haval_hev":
            case "haval_phev":
            case "haval_phev19":
                return true;
            default:
                return false;
        }
    }

    static final class Selection {
        final String wheel;
        final float diameter;

        Selection(String wheel,float diameter) {
            this.wheel = wheel==null || wheel.isEmpty() || "null".equals(wheel) ? "stock" : wheel;
            this.diameter = validDiameter(diameter) ? diameter : defaultDiameter(this.wheel);
        }

        Selection forOtherTrim(String explicitWheel,float explicitDiameter) {
            if (explicitWheel.isEmpty()) {
                return factoryWheel(wheel) ? new Selection("stock",19) : this;
            }
            float size = !validDiameter(explicitDiameter) && !factoryWheel(wheel) && explicitWheel.equals(wheel)
                    ? diameter : explicitDiameter;
            return new Selection(explicitWheel,size);
        }
    }

    private static boolean validDiameter(float value) { return value>=15 && value<=24; }

    static int heightStep(float meters) {
        return Math.max(0,Math.min(MAX_HEIGHT_STEP,Math.round((meters*1000-MIN_HEIGHT_MM) / HEIGHT_STEP_MM)));
    }

    static int heightMm(int step) { return MIN_HEIGHT_MM + step*HEIGHT_STEP_MM; }

    static float heightMeters(int step) { return heightMm(step)/1000f; }
}
