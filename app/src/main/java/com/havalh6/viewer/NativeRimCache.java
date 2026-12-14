package com.havalh6.viewer;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.zip.CRC32;

/** Disposable cache of geometry measurements, keyed by the imported document's contents. */
final class NativeRimCache {
    interface Measure {
        NativeRimFit.WheelProfile measure(ByteBuffer source);
    }

    private static final String DIRECTORY = "rim-profiles";
    private static final int MAGIC = 0x4952494d; // IRIM
    private static final int VERSION = 1; // Bump for changes to the format or geometry algorithm.
    private static final int PAYLOAD_SIZE = (2*Integer.SIZE + 19*Float.SIZE) / Byte.SIZE;
    private static final int RECORD_SIZE = PAYLOAD_SIZE + Integer.SIZE / Byte.SIZE;
    private static final int MAX_PROFILES = 16;
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private NativeRimCache() {}

    static NativeRimFit.WheelProfile load(File cacheDir,ByteBuffer source,Measure measure) {
        File directory = cacheDir==null ? null : new File(cacheDir,DIRECTORY);
        File entry = null;
        if (directory!=null) {
            try {
                entry = new File(directory,"v"+VERSION+"-"+digest(source)+".rim");
            } catch (NoSuchAlgorithmException ignored) {
                // A missing digest implementation simply disables the cache.
            }
        }
        if (entry!=null) {
            NativeRimFit.WheelProfile cached = read(entry);
            if (cached!=null) return cached;
        }
        NativeRimFit.WheelProfile measured = measure.measure(source.asReadOnlyBuffer().order(source.order()));
        if (entry!=null && measured!=null && finite(measured.centerRayZ)) {
            write(directory,entry,measured);
        }
        return measured;
    }

    private static String digest(ByteBuffer source) throws NoSuchAlgorithmException {
        MessageDigest hash = MessageDigest.getInstance("SHA-256");
        ByteBuffer bytes = source.duplicate();
        byte[] chunk = new byte[Math.min(8192,bytes.remaining())];
        while (bytes.hasRemaining()) {
            int count = Math.min(bytes.remaining(),chunk.length);
            bytes.get(chunk,0,count);
            hash.update(chunk,0,count);
        }
        byte[] result = hash.digest();
        char[] name = new char[result.length*2];
        for (int i=0;i<result.length;i++) {
            name[2*i] = HEX[(result[i]&255)>>>4];
            name[2*i+1] = HEX[result[i]&15];
        }
        return new String(name);
    }

    private static synchronized NativeRimFit.WheelProfile read(File entry) {
        try {
            if (entry.length()!=RECORD_SIZE) return null;
            byte[] data = new byte[RECORD_SIZE];
            try (DataInputStream in = new DataInputStream(new FileInputStream(entry))) {
                in.readFully(data);
                if (in.read()!=-1) return null;
            }
            ByteBuffer bytes = ByteBuffer.wrap(data);
            if (bytes.getInt()!=MAGIC || bytes.getInt()!=VERSION || bytes.getInt(PAYLOAD_SIZE)!=checksum(data)) return null;
            float[] matrix = new float[16];
            for (int i=0;i<matrix.length;i++) matrix[i] = bytes.getFloat();
            float outerZ = bytes.getFloat(), halfSpan = bytes.getFloat(), centerRayZ = bytes.getFloat();
            if (!finite(centerRayZ)) return null;
            NativeRimFit.WheelProfile profile = new NativeRimFit.WheelProfile(matrix,outerZ,halfSpan,centerRayZ);
            entry.setLastModified(System.currentTimeMillis());
            return profile;
        } catch (IOException | SecurityException | IllegalArgumentException ignored) {
            return null;
        }
    }

    private static synchronized void write(File directory,File entry,NativeRimFit.WheelProfile profile) {
        try {
            if (!directory.isDirectory() && !directory.mkdirs()) return;
            byte[] data = new byte[RECORD_SIZE];
            ByteBuffer bytes = ByteBuffer.wrap(data);
            bytes.putInt(MAGIC).putInt(VERSION);
            for (float value : profile.normalization) bytes.putFloat(value);
            bytes.putFloat(profile.outerZ).putFloat(profile.halfSpan).putFloat(profile.centerRayZ);
            bytes.putInt(checksum(data));

            // The renderer's import executor shares this lock with other loads in the process.
            // A fixed temporary name bounds orphaned files after an interrupted write.
            File temporary = new File(directory,"pending.tmp");
            try {
                try (FileOutputStream out = new FileOutputStream(temporary)) {
                    out.write(data);
                    out.getFD().sync();
                }
                if (temporary.renameTo(entry)) prune(directory,entry);
            } finally {
                temporary.delete();
            }
        } catch (IOException | SecurityException ignored) {
            // Rendering can still use the measurement returned by load.
        }
    }

    private static void prune(File directory,File current) {
        File[] entries = directory.listFiles((dir,name) -> name.matches("v[0-9]+-[0-9a-f]{64}\\.rim"));
        if (entries==null || entries.length<=MAX_PROFILES) return;
        Arrays.sort(entries,(a,b) -> Long.compare(a.lastModified(),b.lastModified()));
        int excess = entries.length-MAX_PROFILES;
        for (File entry : entries) {
            if (!entry.equals(current) && entry.delete() && --excess==0) return;
        }
    }

    private static int checksum(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data,0,PAYLOAD_SIZE);
        return (int)crc.getValue();
    }

    private static boolean finite(float x) { return !Float.isNaN(x) && !Float.isInfinite(x); }
}
