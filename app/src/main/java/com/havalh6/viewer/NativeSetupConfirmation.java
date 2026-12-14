package com.havalh6.viewer;

/** A tap during model loading belongs to the most recent trim. A failure consumes it. */
final class NativeSetupConfirmation {
    private boolean waiting;

    boolean request(boolean loading, boolean failed) {
        waiting = loading || failed;
        return !waiting;
    }

    boolean waiting() { return waiting; }

    boolean loaded(boolean success) {
        boolean confirmed = waiting && success;
        waiting = false;
        return confirmed;
    }
}
