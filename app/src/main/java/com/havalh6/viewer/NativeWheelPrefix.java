package com.havalh6.viewer;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.function.BooleanSupplier;

/** Worker only. Both streams belong to the caller. */
final class NativeWheelPrefix {
    static ByteBuffer read(InputStream index, InputStream body) throws IOException {
        return read(index, body, () -> false);
    }

    static ByteBuffer read(InputStream index, InputStream body, BooleanSupplier cancelled) throws IOException {
        DataInputStream in = new DataInputStream(index);
        if (in.readInt() != 0x57484c31) throw new IOException("Bad wheel recipe");
        int skip = in.readInt(), size = in.readInt(), head = in.readInt();
        if (skip < 28 || skip > 2097152 || size < 4 || size > 8388608 ||
                head < 28 || head > 131072 || ((skip | size | head) & 3) != 0) {
            throw new IOException("Invalid wheel dimensions");
        }
        byte[] expected = new byte[32];
        in.readFully(expected);
        byte[] scratch = new byte[32768];
        ByteBuffer result = ByteBuffer.allocateDirect(head + size).order(ByteOrder.LITTLE_ENDIAN);
        copy(in, result, scratch, head, cancelled);
        if (in.read() != -1 || result.getInt(0) != 0x46546c67 || result.getInt(4) != 2 ||
                result.getInt(8) != head + size || result.getInt(12) != head - 28 ||
                result.getInt(16) != 0x4e4f534a || result.getInt(head-8) != size ||
                result.getInt(head-4) != 0x004e4942) throw new IOException("Invalid wheel GLB");
        DataInputStream source = new DataInputStream(body);
        // Consume only the compressed asset prefix, never seek through its tail.
        source.readFully(scratch, 0, 20);
        ByteBuffer fields = ByteBuffer.wrap(scratch).order(ByteOrder.LITTLE_ENDIAN);
        int length = fields.getInt(8);
        if (fields.getInt(0) != 0x46546c67 || fields.getInt(4) != 2 || length < skip + size ||
                fields.getInt(12) != skip - 28 || fields.getInt(16) != 0x4e4f534a) {
            throw new IOException("Mismatched HEV header");
        }
        copy(source, null, scratch, skip - 28, cancelled);
        source.readFully(scratch, 0, 8);
        if (fields.getInt(0) != length - skip || fields.getInt(4) != 0x004e4942) {
            throw new IOException("Mismatched HEV buffer");
        }
        copy(source, result, scratch, size, cancelled);
        if (cancelled.getAsBoolean()) throw new IOException("Wheel load cancelled");
        result.flip();
        try {
            MessageDigest hash = MessageDigest.getInstance("SHA-256");
            hash.update(result.duplicate());
            if (!MessageDigest.isEqual(hash.digest(), expected)) throw new IOException("Stale wheel data");
        } catch (NoSuchAlgorithmException missing) {
            throw new IOException(missing);
        }
        return result;
    }

    private static void copy(DataInputStream in, ByteBuffer out, byte[] buf, int length,
            BooleanSupplier cancelled) throws IOException {
        while (length > 0) {
            if (cancelled.getAsBoolean()) throw new IOException("Wheel load cancelled");
            int count = Math.min(buf.length, length);
            in.readFully(buf, 0, count);
            if (out != null) out.put(buf, 0, count);
            length -= count;
        }
    }
}
