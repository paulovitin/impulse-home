package com.havalh6.viewer;

/** Two visible states of one diagram layer, keeping the on-screen alpha when reversed. */
final class NativePanelStatusLayerMotion<T> {
    static final long DURATION_MS = 240;
    T incoming, outgoing;
    float incomingAlpha, outgoingAlpha;
    private T target;
    private float fromIncoming, fromOutgoing;
    private long began;
    private boolean moving;

    void set(T next, long now, boolean animate) {
        sample(now);
        if (animate && next == target) return;
        target = next;
        if (!animate) {
            incoming = next;
            incomingAlpha = next == null ? 0 : 1;
            outgoing = null;
            outgoingAlpha = 0;
            moving = false;
            return;
        }
        if (next == null) {
            if (outgoing == null) {
                outgoing = incoming;
                outgoingAlpha = incomingAlpha;
                incoming = null;
                incomingAlpha = 0;
            }
        } else if (next == outgoing) {
            T oldIncoming = incoming;
            float oldAlpha = incomingAlpha;
            incoming = outgoing;
            incomingAlpha = outgoingAlpha;
            outgoing = oldIncoming;
            outgoingAlpha = oldAlpha;
        } else if (next != incoming) {
            if (incomingAlpha >= outgoingAlpha) {
                outgoing = incoming;
                outgoingAlpha = incomingAlpha;
            }
            incoming = next;
            incomingAlpha = 0;
        }
        fromIncoming = incomingAlpha;
        fromOutgoing = outgoingAlpha;
        began = now;
        moving = true;
    }

    boolean sample(long now) {
        if (!moving) return false;
        float phase = Math.max(0, Math.min(1, (now - began) / (float) DURATION_MS));
        float eased = phase * phase * (3 - 2 * phase);
        float finish = target == null ? 0 : 1;
        incomingAlpha = incoming == null ? 0 : fromIncoming + (finish - fromIncoming) * eased;
        outgoingAlpha = outgoing == null ? 0 : fromOutgoing * (1 - eased);
        if (phase >= 1) {
            incoming = target;
            outgoing = null;
            moving = false;
        }
        return moving;
    }
}
