package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

public class RecordingMoverTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    private static File write(File dir, String name, int bytes) throws IOException {
        dir.mkdirs();
        File f = new File(dir, name);
        Files.write(f.toPath(), new byte[bytes]);
        return f;
    }

    @Test
    public void movesClipsTelemetryAndStarredOnesButNotUnfinished() throws IOException {
        File from = tmp.newFolder("car");
        File to = new File(tmp.newFolder("usb"), "recordings");
        write(from, "cam-20260101-100000.mp4", 700_000).setLastModified(1_000_000_000L);
        write(from, "cam-20260101-100000.tlm", 10);
        write(new File(from, "salvos"), "cam-20260101-090000.mp4", 20);
        write(from, "cam-20260101-110000.mp4.part", 30);
        long total = RecordingMover.bytes(RecordingMover.files(from));
        long[] copied = {0};

        RecordingMover.move(from, to, n -> copied[0] += n);

        assertEquals(700_030, total);
        assertEquals(total, copied[0]);
        assertEquals(700_000, new File(to, "cam-20260101-100000.mp4").length());
        assertEquals(1_000_000_000L, new File(to, "cam-20260101-100000.mp4").lastModified());
        assertTrue(new File(to, "cam-20260101-100000.tlm").isFile());
        assertTrue(new File(to, "salvos/cam-20260101-090000.mp4").isFile());
        assertTrue(RecordingMover.files(from).isEmpty());
        assertTrue(new File(from, "cam-20260101-110000.mp4.part").isFile());
    }

    @Test
    public void aFailedCopyKeepsTheSource() throws IOException {
        File from = tmp.newFolder("car");
        File clip = write(from, "cam-20260101-100000.mp4", 50);
        File notAFolder = tmp.newFile("usb");

        boolean failed = false;
        try {
            RecordingMover.move(from, notAFolder, n -> {});
        } catch (IOException e) {
            failed = true;
        }

        assertTrue(failed);
        assertTrue(clip.isFile());
        assertFalse(new File(notAFolder, clip.getName()).exists());
    }
}
