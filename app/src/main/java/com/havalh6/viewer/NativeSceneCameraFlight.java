package com.havalh6.viewer;

import java.util.Map;

final class NativeSceneCameraFlight {
    private static final String[] CUSTOM_SLOTS = {"view0", "view1", "view2", "view3", "view4", "view5"};

    final NativeSceneCameraPose from;
    final NativeSceneCameraPose to;
    private final float degrees;
    private final float duration;
    private final boolean easeInOut;
    private float elapsed;

    NativeSceneCameraFlight(NativeSceneCameraPose from, NativeSceneCameraPose to, float duration,
            boolean easeInOut) {
        this.from = from;
        this.to = to;
        this.duration = duration;
        this.easeInOut = easeInOut;
        degrees = (float) Math.IEEEremainder(to.azimuth - from.azimuth, 360);
    }

    float advance(float seconds) {
        elapsed = Math.min(duration, elapsed + seconds);
        float fraction = elapsed / duration;
        if (easeInOut && fraction < 0.5f) return 4f * fraction * fraction * fraction;
        float remaining = 1f - fraction;
        return 1f - (easeInOut ? 4f : 1f) * remaining * remaining * remaining;
    }

    /** A return from a wallpaper may already display the exact saved camera. */
    boolean alreadyDisplayed(float centerX, float centerY, float fov, boolean orthographic) {
        return from.hasFrame() && to.hasFrame() &&
                from.frameOrthographic == orthographic && to.frameOrthographic == orthographic &&
                from.frameFov == fov && to.frameFov == fov &&
                degrees == 0 && from.elevation == to.elevation && from.zoom == to.zoom &&
                from.frameDistance == to.frameDistance &&
                Math.abs(from.frameX - (centerX + to.panX)) < .000001f &&
                Math.abs(from.frameY - (centerY + to.panY)) < .000001f;
    }

    float azimuth(float fraction) {
        return (from.azimuth + fraction * degrees) % 360f;
    }

    float screenX(float center, float fraction) {
        return blend(from.hasFrame() ? from.frameX : center + from.panX, center + to.panX, fraction);
    }

    float screenY(float center, float fraction) {
        return blend(from.hasFrame() ? from.frameY : center + from.panY, center + to.panY, fraction);
    }

    static NativeSceneCameraPose eventReturnPose(NativeSceneCameraFlight interrupted, NativeSceneCameraPose displayed) {
        return interrupted == null ? displayed : interrupted.to;
    }

    private static float blend(float from, float to, float fraction) {
        return from + (to - from) * fraction;
    }

    /** A gesture owns the view, but the event still blocks cycling until its hold ends. */
    static final class Automation {
        private float cycleElapsed;
        private boolean userOverride;
        private String event;

        void resetCycle() { cycleElapsed = 0; }

        void startGesture() {
            resetCycle();
            if (event != null) userOverride = true;
        }

        boolean inEvent() { return event != null; }

        String dismiss(String wanted) {
            String dismissed = inEvent() ? event : wanted;
            finish(null);
            resetCycle();
            return dismissed;
        }

        boolean enter(String preset) {
            if (preset.equals(event)) return false;
            event = preset;
            userOverride = false;
            return true;
        }

        NativeSceneCameraPose finish(NativeSceneCameraPose previous) {
            if (inEvent()) resetCycle();
            event = null;
            NativeSceneCameraPose restore = userOverride ? null : previous;
            userOverride = false;
            return restore;
        }

        boolean cycleDue(float seconds, boolean driving) {
            if (inEvent()) return false;
            if (!driving) resetCycle();
            else cycleElapsed += seconds;
            if (cycleElapsed < 60f) return false;
            resetCycle();
            return true;
        }
    }

    static String nextSlot(Map<String, NativeSceneCameraPose> slots, String current) {
        int start = -1;
        for (int i = 0; i < CUSTOM_SLOTS.length; i++) {
            if (CUSTOM_SLOTS[i].equals(current) && slots.containsKey(current)) {
                start = i;
                break;
            }
        }
        for (int i = 1; i <= CUSTOM_SLOTS.length; i++) {
            String slot = CUSTOM_SLOTS[(start + i) % CUSTOM_SLOTS.length];
            if (slots.containsKey(slot)) return slot;
        }
        return null;
    }

    static NativeSceneCameraPose preset(String key) {
        switch (key) {
            case "front": return view(1.12, 0, 0.14);
            case "frontSide": return view(0.78, 0.78, 0.22);
            case "side": return view(0.05, 1.18, 0.20);
            case "rearSide": return view(-0.78, 0.78, 0.22);
            case "rear": return view(-1.12, 0, 0.16);
            case "rearSideLeft": return view(-0.78, -0.78, 0.22);
            case "sideLeft": return view(0.05, -1.18, 0.20);
            case "frontSideLeft": return view(0.78, -0.78, 0.22);
            case "frontTopSide": return view(0.66, 0.70, 0.38);
            case "top": return roof(135, 1.10);
            case "rearTopSide": return view(-0.66, 0.70, 0.38);
            case "topSide": return roof(180, 0.79);
            default: return null;
        }
    }

    private static NativeSceneCameraPose view(double forward, double right, double up) {
        return NativeSceneCameraPose.fromLegacy((float) forward, (float) right, (float) up, 0f, 0f);
    }

    private static NativeSceneCameraPose roof(int noseDegrees, double reach) {
        double angle = Math.toRadians(noseDegrees);
        double tilt = Math.toRadians(20);
        double horizontal = reach * Math.sin(tilt);
        return view(-Math.sin(angle) * horizontal, -Math.cos(angle) * horizontal, reach * Math.cos(tilt));
    }
}
