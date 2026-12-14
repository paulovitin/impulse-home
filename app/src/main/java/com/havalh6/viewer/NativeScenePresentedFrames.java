package com.havalh6.viewer;

/** Matches TextureView presentation timestamps to completed model frames. */
final class NativeScenePresentedFrames {
    private static final int CAPACITY = 48;
    private static final int VALUES = NativeSceneCameraPose.FRAME_VALUES;
    private final long[] timestamps = new long[CAPACITY];
    private final int[] restoreRequests = new int[CAPACITY];
    private final int[] desktopFlights = new int[CAPACITY];
    private final boolean[] complete = new boolean[CAPACITY];
    private final boolean[] xray = new boolean[CAPACITY];
    private final float[] poses = new float[CAPACITY * VALUES];
    private int next;
    private int count;

    synchronized void reset() {
        count = 0;
        next = 0;
    }

    synchronized void record(long timestamp, int restoreRequest, boolean hasModel, boolean showingXray, float[] pose) {
        record(timestamp, restoreRequest, 0, hasModel, showingXray, pose);
    }

    synchronized void record(long timestamp, int restoreRequest, int desktopFlight,
            boolean hasModel, boolean showingXray, float[] pose) {
        timestamps[next] = timestamp;
        xray[next] = showingXray;
        complete[next] = hasModel;
        restoreRequests[next] = restoreRequest;
        desktopFlights[next] = desktopFlight;
        if (hasModel) System.arraycopy(pose, 0, poses, next * VALUES, VALUES);
        if (++next == CAPACITY) next = 0;
        if (count < CAPACITY) count++;
    }

    private int find(long timestamp) {
        if (timestamp <= 0) return -1;
        int slot = next;
        for (int remaining = count; remaining > 0; remaining--) {
            if (slot == 0) slot = CAPACITY;
            slot--;
            if (timestamps[slot] != timestamp) continue;
            return complete[slot] ? slot : -1;
        }
        return -1;
    }

    synchronized boolean displays(long timestamp, boolean showingXray) {
        int slot = find(timestamp);
        return slot >= 0 && xray[slot] == showingXray;
    }

    synchronized boolean completesDesktopFlight(long timestamp, int request) {
        int slot = find(timestamp);
        return request != 0 && slot >= 0 && desktopFlights[slot] == request;
    }

    boolean restoreInterruptedDrag(long timestamp, NativeOrbitDamping drag, float[] frame) {
        return drag.interrupted() && copyPose(timestamp, frame) >= 0;
    }

    /** Returns -1 for an incomplete frame and 0 for a ready frame outside a restore. */
    synchronized int copyPose(long timestamp, float[] output) {
        int slot = find(timestamp);
        if (slot < 0) return -1;
        System.arraycopy(poses, slot * VALUES, output, 0, VALUES);
        return restoreRequests[slot];
    }
}
