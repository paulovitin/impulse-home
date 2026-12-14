package com.havalh6.viewer;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.zip.CRC32;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class NativeRimCacheTest {
    @Rule public TemporaryFolder folder = new TemporaryFolder();

    @Test public void cachesRemainingBytesAcrossDirectAndHeapBuffersWithoutChangingTheirState() throws Exception {
        File cache = folder.newFolder();
        ByteBuffer direct = ByteBuffer.allocateDirect(12).order(ByteOrder.LITTLE_ENDIAN);
        direct.putInt(4,0x08070605);
        direct.position(4).limit(8).mark();
        NativeRimFit.WheelProfile first = NativeRimCache.load(cache,direct,view -> {
            assertTrue(view.isReadOnly());
            assertEquals(4,view.position());
            assertEquals(8,view.limit());
            assertEquals(ByteOrder.LITTLE_ENDIAN,view.order());
            assertEquals(0x08070605,view.getInt());
            return profile(.1f);
        });
        assertEquals(4,direct.position());
        assertEquals(8,direct.limit());
        assertEquals(ByteOrder.LITTLE_ENDIAN,direct.order());
        direct.reset();
        assertEquals(4,direct.position());

        ByteBuffer heap = ByteBuffer.wrap(new byte[]{9,5,6,7,8,9});
        heap.position(1).limit(5);
        NativeRimFit.WheelProfile second = NativeRimCache.load(cache,heap,view -> {
            throw new AssertionError("Same document bytes were measured again");
        });
        assertArrayEquals(first.normalization,second.normalization,0);
        assertEquals(first.outerZ,second.outerZ,0);
        assertEquals(first.halfSpan,second.halfSpan,0);
        assertEquals(first.centerRayZ,second.centerRayZ,0);
    }

    @Test public void changesTheKeyWhenTheFileContentsChange() throws Exception {
        File cache = folder.newFolder();
        ByteBuffer data = ByteBuffer.wrap(new byte[]{1,2,3,4});
        assertEquals(.1f,NativeRimCache.load(cache,data,view -> profile(.1f)).centerRayZ,0);
        data.put(1,(byte)8);
        assertEquals(.2f,NativeRimCache.load(cache,data,view -> profile(.2f)).centerRayZ,0);
        assertEquals(2,entries(cache).length);
    }

    @Test public void replacesTruncatedAndChecksumCorruptedEntries() throws Exception {
        File cache = folder.newFolder();
        ByteBuffer data = ByteBuffer.wrap(new byte[]{1});
        NativeRimCache.load(cache,data,view -> profile(.1f));
        File entry = entries(cache)[0];
        long size = entry.length();
        try (RandomAccessFile file = new RandomAccessFile(entry,"rw")) {
            file.setLength(size-1);
        }
        assertEquals(.2f,NativeRimCache.load(cache,data,view -> profile(.2f)).centerRayZ,0);
        assertEquals(size,entry.length());
        try (RandomAccessFile file = new RandomAccessFile(entry,"rw")) {
            file.seek(size-8);
            file.writeFloat(.25f); // Valid float in an otherwise well-formed record.
        }
        assertEquals(.3f,NativeRimCache.load(cache,data,view -> profile(.3f)).centerRayZ,0);
    }

    @Test public void rejectsInvalidMatrixAndNonfiniteDepthEvenWithAValidChecksum() throws Exception {
        File cache = folder.newFolder();
        ByteBuffer data = ByteBuffer.wrap(new byte[]{1});
        NativeRimCache.load(cache,data,view -> profile(.1f));
        File entry = entries(cache)[0];
        rewriteFloat(entry,2*Integer.BYTES+3*Float.BYTES,1);
        assertEquals(.2f,NativeRimCache.load(cache,data,view -> profile(.2f)).centerRayZ,0);
        rewriteFloat(entry,(int)entry.length()-8,Float.NaN);
        assertEquals(.3f,NativeRimCache.load(cache,data,view -> profile(.3f)).centerRayZ,0);
    }

    @Test public void returnsTheMeasurementWhenDiskIsUnavailableAndDoesNotCacheFallbacks() throws Exception {
        File cache = folder.newFolder();
        assertTrue(new File(cache,"rim-profiles").createNewFile());
        ByteBuffer data = ByteBuffer.wrap(new byte[]{1});
        assertEquals(.4f,NativeRimCache.load(cache,data,view -> profile(.4f)).centerRayZ,0);
        File working = folder.newFolder();
        AtomicInteger calls = new AtomicInteger();
        for (int i=0;i<2;i++) {
            assertNull(NativeRimCache.load(working,data,view -> {
                calls.incrementAndGet();
                return null;
            }));
        }
        assertEquals(2,calls.get());
        assertEquals(0,entries(working).length);
    }

    @Test public void keepsAtMostSixteenProfiles() throws Exception {
        File cache = folder.newFolder();
        for (int i=0;i<25;i++) {
            NativeRimCache.load(cache,ByteBuffer.wrap(new byte[]{(byte)i}),view -> profile(.1f));
        }
        assertEquals(16,entries(cache).length);
        assertNotNull(NativeRimCache.load(cache,ByteBuffer.wrap(new byte[]{24}),view -> {
            throw new AssertionError("Most recent profile was evicted");
        }));
    }

    private static void rewriteFloat(File entry,int offset,float value) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(entry,"rw")) {
            byte[] data = new byte[(int)file.length()];
            file.readFully(data);
            ByteBuffer bytes = ByteBuffer.wrap(data);
            bytes.putFloat(offset,value);
            CRC32 crc = new CRC32();
            crc.update(data,0,data.length-4);
            bytes.putInt(data.length-4,(int)crc.getValue());
            file.seek(0);
            file.write(data);
        }
    }

    private static File[] entries(File cache) {
        File[] entries = new File(cache,"rim-profiles").listFiles((dir,name) -> name.endsWith(".rim"));
        return entries==null ? new File[0] : entries;
    }

    private static NativeRimFit.WheelProfile profile(float centerRayZ) {
        float[] matrix = {1,0,0,0, 0,1,0,0, 0,0,1,0, .1f,.2f,.3f,1};
        return new NativeRimFit.WheelProfile(matrix,.25f,.3f,centerRayZ);
    }
}
