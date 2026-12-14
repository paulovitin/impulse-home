package com.havalh6.viewer;

import java.util.ArrayDeque;

/** FIFO on the main looper. A repeated key can represent a pulse, so retain both edges. */
final class TelemetryBatch {
    interface Sink {
        void accept(String key, String value);
    }

    private final ArrayDeque<String> entries = new ArrayDeque<>();
    private boolean scheduled;

    boolean add(String key, String value) {
        entries.addLast(key);
        entries.addLast(value);
        if (scheduled) return false;
        scheduled = true;
        return true;
    }

    void drain(Sink sink) {
        try {
            while (!entries.isEmpty()) sink.accept(entries.removeFirst(), entries.removeFirst());
        } finally {
            scheduled = false;
        }
    }

    void clear() {
        entries.clear();
        scheduled = false;
    }
}
