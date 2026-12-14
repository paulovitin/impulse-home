package com.havalh6.viewer;

import java.util.ArrayDeque;
import java.util.function.Predicate;

/** FIFO on the main looper. A repeated key can represent a pulse, so retain both edges. */
final class TelemetryBatch {
    /** Broadcasts may originate outside the companion. Local UI flags never travel on this channel. */
    static boolean acceptsBroadcast(String key, String value) {
        return key != null && !key.isEmpty() && key.length() <= 256
                && value != null && value.length() <= 65536
                && !"app.viewer.demo".equals(key) && !"app.viewer.climate_handoff".equals(key);
    }

    interface Sink {
        void accept(String key, String value);
    }

    private enum State { IDLE, QUEUED, DRAINING }
    private enum Event { ADD, FLUSH, SESSION_CHANGED, FINISH, CLEAR }

    private final ArrayDeque<String> entries = new ArrayDeque<>();
    private State state = State.IDLE;

    private boolean transition(Event event) {
        assert entries.size() % 2 == 0 : "incomplete signal";
        switch (event) {
            case ADD:
                // A synchronous echo joins the current drain without posting a callback.
                if (state != State.IDLE) return false;
                state = State.QUEUED;
                return true;
            case FLUSH:
            case SESSION_CHANGED:
                assert state != State.DRAINING : "nested drain";
                state = State.DRAINING;
                break;
            case FINISH:
                assert state == State.DRAINING;
                state = State.IDLE;
                break;
            case CLEAR:
                assert state != State.DRAINING;
                entries.clear();
                state = State.IDLE;
                break;
        }
        return false;
    }

    boolean add(String key, String value) {
        entries.addLast(key);
        entries.addLast(value);
        return transition(Event.ADD);
    }

    void drain(Sink sink) {
        drain(Event.FLUSH, sink, null);
    }

    void changeSession(Predicate<String> vehicleSignal, Sink sink) {
        drain(Event.SESSION_CHANGED, sink, vehicleSignal);
    }

    private void drain(Event event, Sink sink, Predicate<String> drop) {
        assert (event == Event.SESSION_CHANGED) == (drop != null);
        transition(event);
        try {
            while (!entries.isEmpty()) {
                String key = entries.removeFirst();
                String value = entries.removeFirst();
                if (drop == null || !drop.test(key)) sink.accept(key, value);
            }
        } finally {
            transition(Event.FINISH);
        }
    }

    void clear() {
        transition(Event.CLEAR);
    }
}
