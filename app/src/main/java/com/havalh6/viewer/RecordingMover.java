package com.havalh6.viewer;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Moves finished recordings from one recordings folder to another, usually across volumes (car
 * memory to a USB stick), where a rename cannot work. A file is deleted at the source only after
 * its copy is on the other disk (synced, same length, renamed into place), so pulling the stick
 * half way loses nothing. Pure java.io, so it runs in a JVM test.
 */
final class RecordingMover {
    private static final Pattern CLIP = Pattern.compile("cam-\\d{8}-\\d{6}\\.mp4");
    private static final String KEPT = CameraRecorder.KEPT_DIR;

    interface Progress {
        void copied(long bytes);
    }

    private RecordingMover() {}

    /** The clips under {@code dir} and its starred folder, each followed by its telemetry file. */
    static List<File> files(File dir) {
        List<File> out = new ArrayList<>();
        for (File d : new File[] {dir, new File(dir, KEPT)}) {
            File[] clips = d.listFiles((p, n) -> CLIP.matcher(n).matches());
            if (clips == null) continue;
            for (File c : clips) {
                out.add(c);
                File tlm = new File(d, c.getName().substring(0, c.getName().length() - 4) + ".tlm");
                if (tlm.isFile()) out.add(tlm);
            }
        }
        return out;
    }

    static long bytes(List<File> files) {
        long n = 0;
        for (File f : files) n += f.length();
        return n;
    }

    /** Throws at the first file that cannot be moved; that one and the rest stay where they were. */
    static void move(File from, File to, Progress progress) throws IOException {
        byte[] buf = new byte[256 * 1024];
        for (File f : files(from)) {
            File dir = KEPT.equals(f.getParentFile().getName()) ? new File(to, KEPT) : to;
            if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder " + dir);
            File part = new File(dir, f.getName() + ".part");
            long length = f.length();
            long modified = f.lastModified();
            try (FileInputStream in = new FileInputStream(f); FileOutputStream out = new FileOutputStream(part)) {
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    progress.copied(n);
                }
                out.getFD().sync();
            } catch (IOException e) {
                part.delete();
                throw e;
            }
            File done = new File(dir, f.getName());
            if (part.length() != length || !part.renameTo(done)) {
                part.delete();
                throw new IOException("copy of " + f.getName() + " incomplete");
            }
            done.setLastModified(modified); // the clip's end time; best effort on removable disks
            f.delete();
        }
    }
}
