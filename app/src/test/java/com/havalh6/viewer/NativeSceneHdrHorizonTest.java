package com.havalh6.viewer;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class NativeSceneHdrHorizonTest {
    private static final int WIDTH = 256;
    private static final int HEIGHT = 128;
    private static final byte[] HEADER = ("#?RGBE\r\n# fixture\r\nFORMAT=32-bit_rle_rgbe\r\n\r\n-Y "
            + HEIGHT + " +X " + WIDTH + "\r\n").getBytes(StandardCharsets.US_ASCII);
    private static final int ROW_BYTES = 4 + 6 + 258 + 6 + 6;

    @Test public void masksTheGroundAndKeepsTheSkyAndRleLayout() {
        byte[] original = fixture();
        ByteBuffer backing = ByteBuffer.allocateDirect(original.length + 7);
        backing.position(7);
        backing.put(original).flip();
        backing.position(7);
        ByteBuffer source = backing.asReadOnlyBuffer();
        ByteBuffer masked = NativeSceneHdrHorizon.mask(source);

        assertNotSame(source, masked);
        assertTrue(masked.isDirect());
        assertEquals(7, source.position());
        assertEquals(original.length, masked.remaining());
        assertArrayEquals(original, bytes(source));
        int skyEnd = HEADER.length + 61 * ROW_BYTES;
        assertArrayEquals(Arrays.copyOf(original, skyEnd), Arrays.copyOf(bytes(masked), skyEnd));

        for (int column : new int[] {0, 126, 127, 128, 253}) {
            double[] sky = rgb(source, 0, column);
            for (int row : new int[] {62, 66, 70, 71}) {
                double v = 1.0 - (row + .5) / HEIGHT;
                double t = (v - .44) / (.52 - .44);
                double gain = t * t * (3.0 - 2.0 * t);
                double[] shaded = rgb(masked, row, column);
                // One input mantissa step at exponent 129 is 1/128 before applying the gain.
                for (int c = 0; c < 3; c++) assertEquals(sky[c] * gain, shaded[c], gain / 128);
            }
            assertArrayEquals(new double[3], rgb(masked, 72, column), 0);
            assertArrayEquals(new double[3], rgb(masked, 127, column), 0);
        }
        assertArrayEquals(new double[3], rgb(masked, 66, 254), 0);
    }

    @Test public void passesThroughUnknownAndMalformedInputsWithoutMutatingThem() {
        assertNull(NativeSceneHdrHorizon.mask(null));
        byte[] original = fixture();
        checkPassThrough(new byte[0]);
        checkPassThrough(new byte[] {1, 3, 5});
        checkPassThrough(Arrays.copyOf(original, original.length - 1));

        byte[] unsupportedOrientation = original.clone();
        unsupportedOrientation["#?RGBE\r\n# fixture\r\nFORMAT=32-bit_rle_rgbe\r\n\r\n".length()] = '+';
        checkPassThrough(unsupportedOrientation);

        int row = HEADER.length + 74 * ROW_BYTES;
        for (int[] edit : new int[][] {{row, 3}, {row + 3, 4}, {row + 4, 0}, {row + 8, 131}}) {
            byte[] invalid = original.clone();
            invalid[edit[0]] = (byte) edit[1];
            checkPassThrough(invalid);
        }
    }

    private static void checkPassThrough(byte[] data) {
        ByteBuffer buffer = ByteBuffer.wrap(data.clone());
        assertSame(buffer, NativeSceneHdrHorizon.mask(buffer));
        assertArrayEquals(data, bytes(buffer));
    }

    private static byte[] bytes(ByteBuffer data) {
        byte[] bytes = new byte[data.remaining()];
        data.duplicate().get(bytes);
        return bytes;
    }

    private static byte[] fixture() {
        ByteArrayOutputStream output = new ByteArrayOutputStream(HEADER.length + ROW_BYTES * HEIGHT);
        output.write(HEADER, 0, HEADER.length);
        for (int row = 0; row < HEIGHT; row++) {
            for (int value : new int[] {2, 2, 1, 0, 255, 191, 255, 191, 130, 191}) output.write(value);
            for (int start = 0; start < WIDTH; start += 128) {
                output.write(128);
                for (int x = start; x < start + 128; x++) output.write((x % 64) + 64);
            }
            for (int value : new int[] {255, 64, 255, 64, 130, 64, 255, 129, 255, 129, 130, 0}) {
                output.write(value);
            }
        }
        return output.toByteArray();
    }

    private static double[] rgb(ByteBuffer image, int row, int column) {
        ByteBuffer line = image.duplicate();
        line.position(image.position() + HEADER.length + row * ROW_BYTES);
        assertEquals(0x0202, line.getShort());
        assertEquals(WIDTH, line.getShort());
        int[] rgbe = new int[4];
        for (int c = 0; c < 4; c++) {
            int length = 0;
            while (length < WIDTH) {
                int packet = line.get() & 255;
                if (packet > 128) {
                    int value = line.get() & 255;
                    if (column >= length && column < length + packet - 128) rgbe[c] = value;
                    length += packet - 128;
                } else {
                    for (int i = 0; i < packet; i++, length++) {
                        int value = line.get() & 255;
                        if (column == length) rgbe[c] = value;
                    }
                }
            }
        }
        double scale = rgbe[3] > 0 ? Math.scalb(1.0, rgbe[3] - 136) : 0;
        return new double[] {(rgbe[0] + .5) * scale, (rgbe[1] + .5) * scale, (rgbe[2] + .5) * scale};
    }
}
