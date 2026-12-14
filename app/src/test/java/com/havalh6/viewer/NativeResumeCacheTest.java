package com.havalh6.viewer;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.util.Arrays;
import java.util.Base64;
import java.util.zip.InflaterInputStream;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class NativeResumeCacheTest {
    private static final String SIGNATURE = "Focus|PHEV34|Ciano|132×90";
    private static final String POSE = "-12.5,30.0,1.1,0.07,-0.04,28.0,0.7,0.4,3.8,0";

    @Test public void earlyPhotoIsConsumedOnceAndNeverSurvivesLayoutOrPoseChanges() {
        java.util.List<String> recycled = new java.util.ArrayList<>();
        NativeResumeCache.Prefetch<String> photo = new NativeResumeCache.Prefetch<>(recycled::add);
        photo.put(SIGNATURE, 1, POSE);
        assertEquals(POSE, photo.take(SIGNATURE, 1, () -> { throw new AssertionError("second decode"); }));
        assertEquals("fresh", photo.take(SIGNATURE, 1, () -> "fresh"));
        photo.put(SIGNATURE, 1, "day");
        assertEquals("night", photo.take("other", 1, () -> "night"));
        photo.put(SIGNATURE, 1, "old camera");
        assertEquals("new camera", photo.take(SIGNATURE, 2, () -> "new camera"));
        photo.put(SIGNATURE, 2, "cancelled");
        photo.clear();
        photo.clear();
        assertEquals(Arrays.asList("day", "old camera", "cancelled"), recycled);
    }

    @Rule public TemporaryFolder directory = new TemporaryFolder();

    @Test public void reloadsTheExactPixelsAndPoseOnlyForAMatchingSignature() throws Exception {
        File cache = cache();
        byte[] png = png();
        assertTrue(save(cache, SIGNATURE, POSE, png));
        assertNull(NativeResumeCache.openRecord(cache, "Another layout"));

        try (NativeResumeCache.Record stored = NativeResumeCache.openRecord(cache, SIGNATURE)) {
            assertNotNull(stored);
            assertEquals(2, stored.width);
            assertEquals(2, stored.height);
            assertEquals(POSE, stored.pose.encode());
            byte[] pixels = readFully(stored.payload);
            assertArrayEquals(png, pixels);
            assertTrue(stored.finish());
            // The fixture has one 23-byte IDAT chunk containing two filter-0
            // RGBA scanlines. Assert that its partial and full alpha survive.
            assertEquals(6, pixels[25]);
            try (InputStream scanlines = new InflaterInputStream(new ByteArrayInputStream(pixels, 41, 23))) {
                byte[] rgba = readFully(scanlines);
                assertEquals(0, rgba[4] & 255);
                assertEquals(0x80, rgba[8] & 255);
                assertEquals(0xff, rgba[13] & 255);
            }
        }
    }

    @Test public void updatesAnExistingRecordAndRejectsAnInvalidPoseOrOversizedImage() throws Exception {
        File cache = cache();
        byte[] png = png();
        assertTrue(save(cache, SIGNATURE, POSE, png));
        assertFalse(save(cache, "Another", "broken", png));
        assertFalse(save(cache, "Another", "17.0,26.0,1.04,0.0,0.0,28.0,0.7,0.4,NaN,0", png));
        assertFalse(NativeResumeCache.writeRecord(cache, "Another", POSE, 4096, 4096, s -> false));
        assertRecord(cache, SIGNATURE, POSE);

        String nextPose = "17.0,26.0,1.04,0.0,0.0";
        assertTrue(save(cache, "Another", nextPose, png));
        assertNull(NativeResumeCache.openRecord(cache, SIGNATURE));
        assertRecord(cache, "Another", nextPose);
    }

    @Test public void failedOrAbandonedWriteLeavesThePreviousCompleteRecordUsable() throws Exception {
        File cache = cache();
        byte[] png = png();
        assertTrue(save(cache, SIGNATURE, POSE, png));

        assertThrows(IOException.class, () -> NativeResumeCache.writeRecord(cache, "Another", POSE, 2, 2, stream -> {
            stream.write(png, 0, 12);
            throw new IOException("test interruption");
        }));
        assertFalse(NativeResumeCache.writeRecord(cache, "Another", POSE, 2, 2, stream -> {
            stream.write(1);
            return true;
        }));
        File pending = new File(cache.getParentFile(), cache.getName() + ".pending");
        assertFalse(pending.exists());
        try (java.io.FileOutputStream incomplete = new java.io.FileOutputStream(pending)) {
            incomplete.write(png, 0, 12);
        }
        assertRecord(cache, SIGNATURE, POSE);
        assertNull(NativeResumeCache.openRecord(cache, "Another"));
    }

    @Test public void corruptBytesCannotPassTheChecksumEvenWhenTheHeaderIsValid() throws Exception {
        File cache = cache();
        assertTrue(save(cache, SIGNATURE, POSE, png()));
        try (RandomAccessFile bytes = new RandomAccessFile(cache, "rw")) {
            long position = bytes.length() - 8;
            bytes.seek(position);
            int data = bytes.read();
            bytes.seek(position);
            bytes.writeByte(data ^ 0x20);
        }
        try (NativeResumeCache.Record record = NativeResumeCache.openRecord(cache, SIGNATURE)) {
            assertNotNull(record);
            assertFalse(record.finish());
        }
    }

    @Test public void formatVersionAndPngDimensionsAreCheckedBeforeDecoding() throws Exception {
        File cache = cache();
        byte[] png = png();
        assertTrue(NativeResumeCache.pngMatches(Arrays.copyOf(png, 24), 2, 2));
        assertFalse(NativeResumeCache.pngMatches(Arrays.copyOf(png, 24), 2, 3));
        assertFalse(NativeResumeCache.pngMatches(new byte[24], 2, 2));
        assertTrue(save(cache, SIGNATURE, POSE, png));
        try (RandomAccessFile bytes = new RandomAccessFile(cache, "rw")) {
            bytes.seek(4);
            bytes.writeInt(99);
        }
        assertNull(NativeResumeCache.openRecord(cache, SIGNATURE));
    }

    private File cache() {
        return new File(directory.getRoot(), "resume");
    }

    private static boolean save(File cache, String signature, String pose, byte[] png) throws IOException {
        return NativeResumeCache.writeRecord(cache, signature, pose, 2, 2, stream -> {
            stream.write(png);
            return true;
        });
    }

    private static void assertRecord(File cache, String signature, String pose) throws IOException {
        try (NativeResumeCache.Record record = NativeResumeCache.openRecord(cache, signature)) {
            assertNotNull(record);
            assertEquals(pose, record.pose.encode());
            assertTrue(record.finish());
        }
    }

    private static byte[] png() {
        return Base64.getDecoder().decode(
                "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAYAAABytg0kAAAAF0lEQVR4nGNgAIL/DP8bGLY8+PAfxAEAM1UGAmO9Tj8AAAAASUVORK5CYII=");
    }

    private static byte[] readFully(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] block = new byte[64];
        for (int n; (n = in.read(block)) >= 0; ) bytes.write(block, 0, n);
        return bytes.toByteArray();
    }
}
