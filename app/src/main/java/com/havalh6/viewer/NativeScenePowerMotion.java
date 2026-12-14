package com.havalh6.viewer;

/** The schematic and the 3D pack use the same direction and time conventions. */
final class NativeScenePowerMotion {
    static final float CHARGE_RING_TEXTURE_RADIUS = 1.12f;
    private NativeScenePowerMotion() {}

    /** Negative receives energy, positive supplies it. Opposing axle directions have no net result. */
    static int packDirection(int front, int rear, boolean plugged) {
        if (plugged) return -1;
        return front * rear < 0 ? 0 : Integer.signum(front + rear);
    }

    // The 3D pack shares the recovering motor's charge wave even in mixed axle states.
    // The packet can report recovery without attributing it to either visible axle.
    static int xrayPackDirection(int front, int rear, boolean receiving) {
        return receiving || front < 0 || rear < 0 ? -1 : front > 0 || rear > 0 ? 1 : 0;
    }

    static int xrayLitModules(int modules, float soc) {
        float fill = xrayFill(modules, soc);
        return Math.max(0, (int) Math.ceil(fill - .01f));
    }

    static int xrayCellEdge(int modules, float soc) {
        return Math.min(modules - 1, (int) Math.floor(xrayFill(modules, soc)));
    }

    private static float xrayFill(int modules, float soc) {
        return Float.isFinite(soc) ? NativeSceneState.clamp(Math.round(soc), 0f, 100f) * modules / 100f : 0f;
    }

    static float xrayWireEmission(int axleDirection, boolean energized) {
        return energized ? (axleDirection == 0 ? .15f : 1f) * .95f : 0f;
    }

    static float xrayHaloFalloff(float radius) {
        if (radius <= .3f) return 1f - .68f * Math.max(0f, radius) / .3f;
        return .32f * Math.max(0f, 1f - radius) / .7f;
    }

    static boolean plugAllowed(boolean phev, boolean charge, boolean ice, int front, int rear) {
        return phev && charge && !ice && front == 0 && rear == 0;
    }

    static float phase(long timeMs, int periodMs) {
        return (timeMs % periodMs) / (float) periodMs;
    }

    static float breathe(float phase) {
        return .5f - .5f * (float) Math.cos(2 * Math.PI * phase);
    }

    static int boundary(int modules, float soc) {
        if (!(soc > 0) || modules < 1) return -1;
        return Math.min(modules - 1, (int) Math.ceil((double) soc * modules / 100) - 1);
    }

    static float xrayTirePhase(float turns) {
        // The shader mirrors the tread UV on regen. Only the phase wraps here.
        return turns - (float) Math.floor(turns);
    }

    static float xrayTireBandContact(float localY) {
        float height = (localY + 1f) / .95f;
        float across = Math.max(0f, Math.min(1f, (height - .28f) / (.82f - .28f)));
        return across * across * (3f - 2f * across);
    }

    static float xraySupplyChase(float seconds, int module, int lit) {
        float head = (lit - 1) - (seconds * 2.2f) % lit;
        float distance = ((module - head) % lit + lit) % lit;
        float tail = Math.max(0, 1 - distance / 1.25f);
        return .08f + .92f * tail * tail;
    }

    static float xrayChargeWave(float seconds, int module, int lit) {
        float phase = module / (float) lit - seconds * .5f;
        float crest = .5f + .5f * (float) Math.cos(phase * 2 * Math.PI);
        return 1 + 1.35f * crest * crest * crest;
    }

    static float xrayEdgeBlink(float seconds) {
        float pulse = .5f + .5f * (float) Math.sin(seconds * 7);
        return .08f + 2.02f * pulse * pulse * pulse;
    }

    static int xrayTubePixel(float u, int direction) {
        float s = 1f - u;
        float destination = direction > 0 ? s : 1f - s;
        float base = .22f * (.22f + .78f * smoothstep(.04f, .90f, destination));
        float period = s * 36f;
        float cell = period - (float) Math.floor(period);
        float tip = direction > 0 ? cell : 1f - cell;
        float tick = (1f - smoothstep(0, .18f, tip)) * (1f - smoothstep(.22f, .62f, tip));
        float white = tick * .75f;
        int tone = direction > 0 ? 0x2b7fc4 : 0x16a86f;
        int color = Math.round((base + tick * .52f) * .95f * 255f) << 24;
        for (int shift = 0; shift <= 16; shift += 8) {
            int channel = (tone >>> shift) & 255;
            color |= Math.round(channel + (255 - channel) * white) << shift;
        }
        return color;
    }

    private static float smoothstep(float low, float high, float value) {
        float ratio = NativeSceneState.clamp((value - low) / (high - low), 0, 1);
        return ratio * ratio * (3f - 2f * ratio);
    }

    static float xrayRingDiameter(float seconds) {
        return 2 * CHARGE_RING_TEXTURE_RADIUS * 2.85f * (.965f + .035f * xrayPulse(seconds, .26f));
    }

    static float xrayRingOpacity(float seconds) {
        return .5f * (.72f + .28f * xrayPulse(seconds, .48f));
    }

    private static float xrayPulse(float seconds, float rate) {
        return .5f + .5f * (float) Math.sin(seconds * rate * 2 * Math.PI);
    }

    static float hubScale(float phase, int direction) {
        float progress = direction > 0 ? phase : 1 - phase;
        return .45f + progress;
    }
}
