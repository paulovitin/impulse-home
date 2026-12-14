package com.havalh6.viewer;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/** Limits apply to the stream the app receives, including chunked or inflated responses. */
final class NetworkInput {
    static final int ART_BYTES = 8 * 1024 * 1024;
    static final int TILE_BYTES = 1024 * 1024;
    static final int GEOCODE_BYTES = 256 * 1024;
    static final int ART_PIXELS = 4 * 1024 * 1024;
    static final int TILE_PIXELS = 1024 * 1024;

    private NetworkInput() {}

    static byte[] read(InputStream in, int limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] chunk = new byte[8192];
        while (out.size() < limit) {
            int count = in.read(chunk, 0, Math.min(chunk.length, limit - out.size()));
            if (count < 0) return out.toByteArray();
            if (count == 0) throw new IOException("stalled response");
            out.write(chunk, 0, count);
        }
        if (in.read() != -1) throw new IOException("response too large");
        return out.toByteArray();
    }

    static boolean fits(int width, int height, int pixels) {
        return width > 0 && height > 0 && width <= 4096 && height <= 4096
                && (long) width * height <= pixels;
    }

    static Bitmap image(byte[] data, int pixels) {
        BitmapFactory.Options size = new BitmapFactory.Options();
        size.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, size);
        if (!fits(size.outWidth, size.outHeight, pixels)) return null;
        return BitmapFactory.decodeByteArray(data, 0, data.length);
    }
}
