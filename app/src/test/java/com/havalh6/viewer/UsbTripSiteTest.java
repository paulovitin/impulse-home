package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** UsbTripSite: what the car writes beside the recordings on a USB stick for the trip viewer. */
public class UsbTripSiteTest {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static final long T = 1_796_730_000_000L;
    private static final byte[] PAGE = "<!DOCTYPE html><title>v</title>".getBytes(StandardCharsets.UTF_8);

    private static RecordingGroups.Clip clip(File dir, String name, long start, String tlm) throws IOException {
        File f = new File(dir, name);
        f.getParentFile().mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(new byte[10]);
        }
        f.setLastModified(start + 60_000);
        if (tlm != null) Files.write(RecordingGroups.sidecar(f).toPath(), tlm.getBytes(StandardCharsets.UTF_8));
        RecordingGroups.Clip c = new RecordingGroups.Clip(name, start, start + 60_000, 10, false);
        c.file = f;
        return c;
    }

    private static String text(File f) throws IOException {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void thePageTheTripsAndEachTripsVideoDataAreWritten() throws IOException {
        File dir = tmp.newFolder("recordings");
        File car = tmp.newFolder("car");
        Map<Long, List<RecordingGroups.Clip>> clips = new TreeMap<>();
        clips.put(T, Arrays.asList(
                clip(dir, "cam-a.mp4", T + 1000, "H6TLM 1 x\n0 spd 10\n"),
                clip(dir, "salvos/cam-b.mp4", T + 61_000, null)));
        // Video left in the car's memory cannot play from the stick: that trip has none here.
        clips.put(T + 9_000_000, Arrays.asList(clip(car, "cam-c.mp4", T + 9_001_000, null)));

        int n = UsbTripSite.write(dir, PAGE, json -> json.write("{\"format\":\"impulse-trips\",\"trips\":[]}"), clips);

        assertEquals(1, n);
        assertTrue(Arrays.equals(PAGE, Files.readAllBytes(new File(dir, UsbTripSite.PAGE).toPath())));
        String data = text(new File(dir, UsbTripSite.DATA));
        assertEquals("window.IMPULSE_TRIPS = {\"format\":\"impulse-trips\",\"trips\":[]};\n"
                + "window.IMPULSE_VIDEOS = {\"" + T + "\":{\"data\":\"dados/viagem-" + T + ".js\"}};\n", data);
        String trip = text(new File(dir, "dados/viagem-" + T + ".js"));
        assertTrue(trip, trip.startsWith("window.IMPULSE_TRIP_VIDEO({\"format\":\"impulse-trip-video\",\"version\":1,\"part\":1,\"parts\":1,\"tripStart\":" + T + ",\"clips\":["));
        assertTrue(trip, trip.contains("{\"start\":" + (T + 1000) + ",\"atMs\":0,\"ms\":60000,\"file\":\"cam-a.mp4\",\"tlm\":\"H6TLM 1 x\\n0 spd 10\\n\"}"));
        assertTrue(trip, trip.contains("{\"start\":" + (T + 61_000) + ",\"atMs\":60000,\"ms\":60000,\"file\":\"salvos/cam-b.mp4\",\"tlm\":\"\"}"));
        assertTrue(trip, trip.endsWith("],\"trip\":null});\n"));
        assertFalse(new File(dir, "dados/viagem-" + (T + 9_000_000) + ".js").exists());
        // Nothing half-written is left about.
        assertEquals(Arrays.asList("cam-a.mp4", "cam-a.tlm", "dados", "Impulse Viagens.html", "salvos", "viagens.js"), sortedNames(dir));
    }

    @Test
    public void withoutAPageInTheApkTheTripsStillGoAndTheSticksOwnPageStays() throws IOException {
        // The native APK carries no page (plan 1.6): one put on the stick apart is left as it is.
        File dir = tmp.newFolder("recordings");
        File own = new File(dir, UsbTripSite.PAGE);
        Files.write(own.toPath(), "own page".getBytes(StandardCharsets.UTF_8));
        Map<Long, List<RecordingGroups.Clip>> clips = new TreeMap<>();
        clips.put(T, Arrays.asList(clip(dir, "cam-a.mp4", T + 1000, null)));

        assertEquals(1, UsbTripSite.write(dir, null, json -> json.write("{}"), clips));

        assertEquals("own page", text(own));
        assertTrue(text(new File(dir, UsbTripSite.DATA)).startsWith("window.IMPULSE_TRIPS = {};"));
        assertTrue(new File(dir, "dados/viagem-" + T + ".js").isFile());

        File bare = tmp.newFolder("bare");
        UsbTripSite.write(bare, null, json -> json.write("{}"), new TreeMap<>());
        assertFalse(new File(bare, UsbTripSite.PAGE).exists());
        assertTrue(new File(bare, UsbTripSite.DATA).isFile());
    }

    @Test
    public void aTripWhoseVideoIsGoneLosesItsDataFileAndAnUnchangedOneIsLeftAlone() throws IOException {
        File dir = tmp.newFolder("recordings");
        Map<Long, List<RecordingGroups.Clip>> clips = new TreeMap<>();
        clips.put(T, Arrays.asList(clip(dir, "cam-a.mp4", T + 1000, null)));
        clips.put(T + 5_000_000, Arrays.asList(clip(dir, "cam-z.mp4", T + 5_001_000, null)));
        UsbTripSite.Trips none = json -> json.write("{}");
        UsbTripSite.write(dir, PAGE, none, clips);
        File kept = new File(dir, "dados/viagem-" + T + ".js");
        kept.setLastModified(T + 120_000);
        Files.write(kept.toPath(), "untouched".getBytes(StandardCharsets.UTF_8));
        kept.setLastModified(T + 120_000);

        clips.remove(T + 5_000_000);
        UsbTripSite.write(dir, PAGE, none, clips);

        assertFalse(new File(dir, "dados/viagem-" + (T + 5_000_000) + ".js").exists());
        assertEquals("untouched", text(kept));
    }

    @Test
    public void anMp4sTripBoxKeepsItsBytes() {
        // A cloud upload resumes against the same bytes: no tripStart and no file in an MP4's box.
        List<TripExportSite.ClipRef> refs = new ArrayList<>();
        refs.add(new TripExportSite.ClipRef(T, 0, 60_000, new File("none.mp4"), null));
        assertEquals("{\"format\":\"impulse-trip-video\",\"version\":1,\"part\":2,\"parts\":3,\"clips\":["
                + "{\"start\":" + T + ",\"atMs\":0,\"ms\":60000,\"tlm\":\"\"}],\"trip\":{\"a\":1}}",
                TripExportSite.videoJson(refs, 2, 3, 0, "{\"a\":1}"));
    }

    @Test
    public void pathsAreRelativeToTheStickFolderOnly() {
        File dir = new File("/x/recordings");
        assertEquals("salvos/cam-1.mp4", UsbTripSite.relative(dir, new File("/x/recordings/salvos/cam-1.mp4")));
        assertNull(UsbTripSite.relative(dir, new File("/x/recordings2/cam-1.mp4")));
        assertNull(UsbTripSite.relative(dir, null));
        assertEquals("{}", UsbTripSite.videosJson(new TreeMap<>()));
    }

    private static List<String> sortedNames(File dir) {
        String[] names = dir.list();
        List<String> out = new ArrayList<>(Arrays.asList(names == null ? new String[0] : names));
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }
}
