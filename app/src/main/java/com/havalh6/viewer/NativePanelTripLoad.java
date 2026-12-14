package com.havalh6.viewer;

import org.json.JSONObject;

/** State of the bounded readback after a trip is finalized or selected. */
final class NativePanelTripLoad {
    static final long RETRY_MS = 500;
    private static final int MAX_RETRIES = 3;

    enum Result { SAVED, RETRY, LIST }

    private NativePanelTripLoad() {}

    static Result result(long requested, JSONObject saved, int retries) {
        if (requested > 0 && saved != null && saved.optLong("startMs") == requested) return Result.SAVED;
        return retries < MAX_RETRIES ? Result.RETRY : Result.LIST;
    }
}
