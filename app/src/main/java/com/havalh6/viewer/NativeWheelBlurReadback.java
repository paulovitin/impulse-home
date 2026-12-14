package com.havalh6.viewer;

/** Render-thread state for the two GPU reads and the subsequent model I/O job. */
final class NativeWheelBlurReadback {
    private enum Phase { IDLE, READING, LATE, FILTERING }
    private Phase phase = Phase.IDLE;
    private int revision, capturedRevision, ticket;
    private boolean dirty, retried;

    void invalidate() {
        revision++;
        dirty = true;
        retried = false;
    }

    boolean busy() { return phase == Phase.READING || phase == Phase.FILTERING; }
    boolean ready() { return dirty && !busy(); }

    int begin() {
        dirty = false;
        capturedRevision = revision;
        phase = Phase.READING;
        return ++ticket;
    }

    boolean timeout() {
        if (phase != Phase.READING) return false;
        // A late pair is still useful until a newer attempt actually starts.
        phase = Phase.LATE;
        if (capturedRevision == revision && !retried) {
            retried = true;
            dirty = true;
        }
        return ready();
    }

    boolean waitingFor(int id) {
        return id == ticket && (phase == Phase.READING || phase == Phase.LATE);
    }

    boolean startFilter(int id) {
        if (!waitingFor(id)) return false;
        if (capturedRevision != revision) {
            phase = Phase.IDLE;
            return false;
        }
        dirty = false;
        phase = Phase.FILTERING;
        return true;
    }

    boolean finish(int id) {
        if (id != ticket || phase != Phase.FILTERING) return false;
        phase = Phase.IDLE;
        return capturedRevision == revision;
    }

    void cancel() {
        phase = Phase.IDLE;
        dirty = false;
    }
}
