package com.havalh6.viewer;

import java.nio.ByteBuffer;

/** Loaded only on the first uncached import with KHR_draco_mesh_compression. */
final class NativeRimDraco {
    static { System.loadLibrary("impulse_rim"); }

    private NativeRimDraco() {}

    static native boolean extract(ByteBuffer bytes, int positionAttribute, float[] positions, int[] indices);
}
