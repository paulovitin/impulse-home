package com.havalh6.viewer;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

final class NativeSceneHdrHorizon {
    private NativeSceneHdrHorizon() {}

    static ByteBuffer mask(ByteBuffer source) {
        if (source == null) return null;
        ByteBuffer input = source.slice();
        try {
            String signature = readLine(input);
            if (!"#?RADIANCE".equals(signature) && !"#?RGBE".equals(signature)) return source;
            boolean rgbe = false;
            String line;
            while ((line = readLine(input)) != null && !line.isEmpty()) {
                if (line.startsWith("FORMAT=")) {
                    if (!"FORMAT=32-bit_rle_rgbe".equals(line)) return source;
                    rgbe = true;
                }
            }
            if (line == null || !rgbe) return source;
            String resolution = readLine(input);
            if (resolution == null) return source;
            String[] dimensions = resolution.trim().split("\\s+");
            if (dimensions.length != 4 || !"-Y".equals(dimensions[0]) || !"+X".equals(dimensions[2])) {
                return source;
            }
            int height = Integer.parseInt(dimensions[1]);
            int width = Integer.parseInt(dimensions[3]);
            if (width < 8 || width > 32767 || height != width / 2 || width % 2 != 0) return source;

            // A two-byte run covers up to 127 pixels. Literal packets cannot encode a row in fewer bytes.
            int minimumRowBytes = 4 + 8 * ((width + 126) / 127);
            if (input.remaining() < height * minimumRowBytes) return source;
            int pixelData = input.position();
            input.rewind();
            ByteBuffer output = ByteBuffer.allocateDirect(input.remaining());
            output.put(input).position(pixelData);
            for (int row = 0; row < height; row++) {
                if (output.getShort() != 0x0202 || (output.getShort() & 0xffff) != width) return source;
                if (!maskRow(output, width, row, height)) return source;
            }
            output.rewind();
            return output;
        } catch (BufferUnderflowException | NumberFormatException ignored) {
            return source;
        }
    }

    private static boolean maskRow(ByteBuffer data, int width, int row, int height) {
        // Radiance rows start at the zenith. The Web shader's UV starts at the nadir.
        double v = 1 - (row + .5) / height;
        double t = Math.max(0, Math.min(1, (v - .44) / .08));
        double gain = t * t * (3 - 2 * t);
        // Move whole powers of two into the shared exponent to retain precision in the fade.
        int exponentShift = gain > 0 && gain < 1 ? Math.getExponent(gain) + 1 : 0;
        double mantissaScale = Math.scalb(gain, -exponentShift);
        for (int channel = 0; channel < 4; channel++) {
            for (int pixels = 0; pixels < width;) {
                int packet = data.get() & 255;
                int count = packet > 128 ? packet - 128 : packet;
                int bytes = packet > 128 ? 1 : count;
                if (count == 0 || count > width - pixels || bytes > data.remaining()) return false;
                int end = data.position() + bytes;
                // The gain is constant per row, so each planar RLE packet keeps its length.
                if (gain < 1 && (gain > 0 || channel == 3)) {
                    for (int i = data.position(); i < end; i++) {
                        int value = data.get(i) & 255;
                        int masked = channel == 3
                                ? (gain == 0 || value == 0 ? 0 : Math.max(0, value + exponentShift))
                                : (int) ((value + .5) * mantissaScale);
                        data.put(i, (byte) masked);
                    }
                }
                data.position(end);
                pixels += count;
            }
        }
        return true;
    }

    private static String readLine(ByteBuffer data) {
        int start = data.position();
        while (data.hasRemaining() && data.position() - start <= 4096) {
            if (data.get() == '\n') {
                int end = data.position() - 1;
                if (end > start && data.get(end - 1) == '\r') end--;
                byte[] line = new byte[end - start];
                ByteBuffer copy = data.duplicate();
                copy.position(start);
                copy.get(line);
                return new String(line, StandardCharsets.US_ASCII);
            }
        }
        return null;
    }
}
