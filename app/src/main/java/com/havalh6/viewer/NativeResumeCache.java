package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.zip.CRC32;
import java.util.zip.CheckedInputStream;
import java.util.zip.CheckedOutputStream;

/** One previous scene frame, saved with the exact camera pose that produced it. */
final class NativeResumeCache {
    private static final int MAGIC = 0x48365250;
    private static final int VERSION = 1;
    private static final int MAX_SIGNATURE = 16 * 1024;
    private static final int MAX_POSE = 256;
    private static final int MAX_DIMENSION = 4096;
    private static final long MAX_PIXELS = 8L * 1024 * 1024;
    private static final long MAX_RECORD_BYTES = 32L * 1024 * 1024;
    private static final int PREFIX_BYTES = 24;
    private static final byte[] PNG_MAGIC = {(byte) 137, 80, 78, 71, 13, 10, 26, 10};
    private static final Executor IO = Executors.newSingleThreadExecutor(task -> {
        Thread worker = new Thread(task, "native-resume-cache");
        worker.setPriority(Thread.NORM_PRIORITY - 1);
        return worker;
    });

    static final class Entry {
        final Bitmap bitmap;
        final NativeSceneCameraPose pose;

        Entry(Bitmap bitmap, NativeSceneCameraPose pose) {
            this.bitmap = bitmap;
            this.pose = pose;
        }
    }

    interface PayloadWriter {
        boolean write(OutputStream stream) throws IOException;
    }

    // All instances share one IO queue. A successful save by a departing
    // Activity invalidates even a matching signature (the camera may have moved).
    private static long publication;
    private final Prefetch<Entry> preview = new Prefetch<>(NativeResumeCache::recycle);

    static final class Prefetch<T> {
        private final Consumer<T> discard;
        private T value;
        private String signature;
        private long revision;

        Prefetch(Consumer<T> discard) { this.discard = discard; }

        void put(String key, long generation, T decoded) {
            clear();
            signature = key;
            revision = generation;
            value = decoded;
        }

        T take(String key, long generation, java.util.function.Supplier<T> read) {
            if (key.equals(signature) && generation == revision) {
                T result = value;
                signature = null;
                value = null;
                return result;
            }
            clear();
            return read.get();
        }

        void clear() {
            if (value != null) discard.accept(value);
            value = null;
            signature = null;
        }
    }

    void prefetch(String signature) {
        IO.execute(() -> {
            if (!released) preview.put(signature, publication, read(signature));
        });
    }

    void discardPrefetch() { IO.execute(preview::clear); }

    private final File file;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Object deliveriesLock = new Object();
    private final Set<Delivery> deliveries = new HashSet<>();
    private volatile boolean released;

    NativeResumeCache(Context context) {
        File directory = context.getCacheDir();
        file = directory == null ? null : new File(directory, "native-scene-resume");
    }

    /** A non-null result transfers ownership of its bitmap to the callback. */
    void load(String signature, Consumer<Entry> onMain) {
        if (released) return;
        IO.execute(() -> {
            if (!released) postResult(preview.take(signature, publication, () -> read(signature)), onMain);
        });
    }

    /** The caller gives up the bitmap as soon as it calls this method. */
    void save(String signature, String pose, Bitmap bitmap) {
        if (bitmap == null) return;
        if (released || file == null) {
            bitmap.recycle();
            return;
        }
        IO.execute(() -> {
            try {
                if (!bitmap.isRecycled()) {
                    if (writeRecord(file, signature, pose, bitmap.getWidth(), bitmap.getHeight(),
                            stream -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))) publication++;
                }
            } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
                // A failed capture must leave the previous complete frame available.
            } finally {
                bitmap.recycle();
            }
        });
    }

    void release() {
        synchronized (deliveriesLock) {
            if (released) return;
            released = true;
            discardPrefetch();
            for (Delivery delivery : deliveries) {
                main.removeCallbacks(delivery);
                recycle(delivery.entry);
            }
            deliveries.clear();
        }
    }

    private Entry read(String signature) {
        Bitmap image = null;
        try (Record record = openRecord(file, signature)) {
            if (record == null || released) return null;
            byte[] prefix = new byte[PREFIX_BYTES];
            new DataInputStream(record.payload).readFully(prefix);
            if (!pngMatches(prefix, record.width, record.height)) return null;

            // The checksum has already seen these bytes. Push them in front
            // of the same bounded stream for BitmapFactory to decode.
            PushbackInputStream pixels = new PushbackInputStream(record.payload, PREFIX_BYTES);
            pixels.unread(prefix);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inPreferredConfig = Bitmap.Config.ARGB_8888;
            options.inScaled = false;
            image = BitmapFactory.decodeStream(pixels, null, options);
            if (image == null || image.getWidth() != record.width || image.getHeight() != record.height
                    || released || !record.finish()) {
                if (image != null) image.recycle();
                return null;
            }
            return new Entry(image, record.pose);
        } catch (IOException | RuntimeException | OutOfMemoryError ignored) {
            if (image != null) image.recycle();
            return null;
        }
    }

    private void postResult(Entry entry, Consumer<Entry> callback) {
        synchronized (deliveriesLock) {
            if (released) {
                recycle(entry);
                return;
            }
            Delivery delivery = new Delivery(entry, callback);
            deliveries.add(delivery);
            if (!main.post(delivery)) {
                deliveries.remove(delivery);
                recycle(entry);
            }
        }
    }

    private final class Delivery implements Runnable {
        final Entry entry;
        final Consumer<Entry> callback;

        Delivery(Entry entry, Consumer<Entry> callback) {
            this.entry = entry;
            this.callback = callback;
        }

        @Override public void run() {
            synchronized (deliveriesLock) {
                if (!deliveries.remove(this)) return;
                callback.accept(entry);
            }
        }
    }

    private static void recycle(Entry entry) {
        if (entry != null) entry.bitmap.recycle();
    }

    static boolean writeRecord(File destination, String signature, String pose, int width, int height,
            PayloadWriter writer) throws IOException {
        byte[] signatureBytes = checkedBytes(signature, MAX_SIGNATURE);
        byte[] poseBytes = checkedBytes(pose, MAX_POSE);
        if (signatureBytes == null || poseBytes == null || NativeSceneCameraPose.decode(pose) == null
                || !validSize(width, height)) return false;
        File directory = destination.getParentFile();
        if (directory == null || !(directory.isDirectory() || directory.mkdirs())) return false;
        // The single IO worker owns this path. An interrupted process may
        // leave a .pending file, but readers only open the published file.
        File temporary = new File(directory, destination.getName() + ".pending");
        try {
            try (FileOutputStream file = new FileOutputStream(temporary);
                 BufferedOutputStream bytes = new BufferedOutputStream(file)) {
                CRC32 checksum = new CRC32();
                DataOutputStream contents = new DataOutputStream(new CheckedOutputStream(bytes, checksum));
                contents.writeInt(MAGIC);
                contents.writeInt(VERSION);
                contents.writeInt(width);
                contents.writeInt(height);
                writeBytes(contents, signatureBytes);
                writeBytes(contents, poseBytes);
                if (!writer.write(contents)) return false;
                contents.flush();

                new DataOutputStream(bytes).writeInt((int) checksum.getValue());
                bytes.flush();
                file.getFD().sync();
            }
            // Same-directory rename publishes the metadata and PNG together.
            long length = temporary.length();
            long minimum = 7L * Integer.BYTES + signatureBytes.length + poseBytes.length + PREFIX_BYTES;
            return length >= minimum && length <= MAX_RECORD_BYTES && temporary.renameTo(destination);
        } finally {
            temporary.delete();
        }
    }

    static Record openRecord(File file, String signature) throws IOException {
        byte[] signatureBytes = checkedBytes(signature, MAX_SIGNATURE);
        if (signatureBytes == null || file == null || !file.isFile()) return null;
        FileInputStream opened = new FileInputStream(file);
        BufferedInputStream bytes = new BufferedInputStream(opened);
        boolean keepOpen = false;
        try {
            long size = opened.getChannel().size();
            if (size < 6 * Integer.BYTES + 2 + PREFIX_BYTES + Integer.BYTES || size > MAX_RECORD_BYTES) return null;
            Body body = new Body(bytes, size - Integer.BYTES);
            CRC32 checksum = new CRC32();
            CheckedInputStream payload = new CheckedInputStream(body, checksum);
            DataInputStream metadata = new DataInputStream(payload);
            if (metadata.readInt() != MAGIC || metadata.readInt() != VERSION) return null;
            int width = metadata.readInt();
            int height = metadata.readInt();
            if (!validSize(width, height)) return null;

            byte[] storedSignature = readBytes(metadata, MAX_SIGNATURE);
            if (!java.util.Arrays.equals(signatureBytes, storedSignature)) return null;
            byte[] storedPose = readBytes(metadata, MAX_POSE);
            if (storedPose == null || body.remaining < PREFIX_BYTES) return null;
            NativeSceneCameraPose pose = NativeSceneCameraPose.decode(new String(storedPose, StandardCharsets.UTF_8));
            if (pose == null) return null;
            Record record = new Record(bytes, payload, checksum, body, width, height, pose);
            keepOpen = true;
            return record;
        } finally {
            if (!keepOpen) bytes.close();
        }
    }

    static final class Record implements java.io.Closeable {
        final InputStream payload;
        final int width;
        final int height;
        final NativeSceneCameraPose pose;
        private final InputStream bytes;
        private final CRC32 checksum;
        private final Body body;

        Record(InputStream bytes, InputStream payload, CRC32 checksum, Body body,
                int width, int height, NativeSceneCameraPose pose) {
            this.bytes = bytes;
            this.payload = payload;
            this.checksum = checksum;
            this.body = body;
            this.width = width;
            this.height = height;
            this.pose = pose;
        }

        boolean finish() throws IOException {
            if (body.remaining > 0) {
                byte[] remainder = new byte[8192];
                while (body.remaining > 0 && payload.read(remainder) != -1) {
                    // Some PNG decoders stop before the final chunks.
                }
            }
            return body.remaining == 0
                    && new DataInputStream(bytes).readInt() == (int) checksum.getValue()
                    && bytes.read() == -1;
        }

        @Override public void close() throws IOException {
            bytes.close();
        }
    }

    /** Presents the record body without letting the decoder consume the checksum trailer. */
    private static final class Body extends InputStream {
        private final InputStream input;
        long remaining;

        Body(InputStream input, long remaining) {
            this.input = input;
            this.remaining = remaining;
        }

        @Override public int read() throws IOException {
            if (remaining <= 0) return -1;
            int value = input.read();
            if (value >= 0) remaining--;
            return value;
        }

        @Override public int read(byte[] buffer, int offset, int length) throws IOException {
            if (length == 0) return 0;
            if (remaining <= 0) return -1;
            int count = input.read(buffer, offset, (int) Math.min(length, remaining));
            if (count > 0) remaining -= count;
            return count;
        }

        @Override public int available() throws IOException {
            return (int) Math.min(remaining, input.available());
        }
    }

    static boolean pngMatches(byte[] prefix, int width, int height) {
        if (prefix.length < PREFIX_BYTES || !validSize(width, height)) return false;
        for (int i = 0; i < PNG_MAGIC.length; i++) if (prefix[i] != PNG_MAGIC[i]) return false;
        return bigEndianInt(prefix, 8) == 13 && bigEndianInt(prefix, 12) == 0x49484452
                && bigEndianInt(prefix, 16) == width && bigEndianInt(prefix, 20) == height;
    }

    private static int bigEndianInt(byte[] data, int at) {
        return (data[at] & 255) << 24 | (data[at + 1] & 255) << 16
                | (data[at + 2] & 255) << 8 | (data[at + 3] & 255);
    }

    private static boolean validSize(int width, int height) {
        return width > 0 && height > 0 && width <= MAX_DIMENSION && height <= MAX_DIMENSION
                && (long) width * height <= MAX_PIXELS;
    }

    private static byte[] checkedBytes(String value, int limit) {
        if (value == null || value.isEmpty() || value.length() > limit) return null;
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        return bytes.length <= limit ? bytes : null;
    }

    private static void writeBytes(DataOutputStream stream, byte[] data) throws IOException {
        stream.writeInt(data.length);
        stream.write(data);
    }

    private static byte[] readBytes(DataInputStream stream, int maximum) throws IOException {
        int length = stream.readInt();
        if (length < 1 || length > maximum) return null;
        byte[] contents = new byte[length];
        stream.readFully(contents);
        return contents;
    }
}
