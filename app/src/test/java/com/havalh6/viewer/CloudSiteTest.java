package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.GregorianCalendar;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** CloudSite: the trip viewer beside the videos in the cloud folder, against a folder kept in memory. */
public class CloudSiteTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static final long A = new GregorianCalendar(2026, 11, 8, 7, 53).getTimeInMillis();
    private static final long B = new GregorianCalendar(2026, 11, 9, 18, 29).getTimeInMillis();
    private static final long C = new GregorianCalendar(2026, 11, 10, 14, 33).getTimeInMillis();
    private static final byte[] PAGE = "<!DOCTYPE html>viewer".getBytes(StandardCharsets.UTF_8);

    /** A folder as both services keep one: names may repeat, ids do not. */
    private static final class Folder extends CloudStore {
        final Map<String, String[]> files = new LinkedHashMap<>();
        final List<String> sent = new ArrayList<>();
        private int ids;

        Folder() {
            super("http://127.0.0.1/token", "id", "secret");
        }

        void add(String name, String text) {
            files.put("id" + ++ids, new String[]{name, text});
        }

        List<String> ids(String name) {
            List<String> out = new ArrayList<>();
            for (Map.Entry<String, String[]> e : files.entrySet()) if (e.getValue()[0].equals(name)) out.add(e.getKey());
            return out;
        }

        List<String> named(String name) {
            List<String> out = new ArrayList<>();
            for (String[] f : files.values()) if (f[0].equals(name)) out.add(f[1]);
            return out;
        }

        @Override void revoke(Net net, String refreshToken) {}
        @Override String account(Net net, String access) { return ""; }
        @Override long[] space(Net net, String access) { return new long[]{0, 0}; }
        @Override boolean isFull(Refused e) { return false; }
        @Override String folder(Net net, String access, String name) { return "f"; }
        @Override boolean exists(Net net, String access, String fileId) { return files.containsKey(fileId); }

        @Override
        List<Item> list(Net net, String access, String folder) {
            List<Item> out = new ArrayList<>();
            for (Map.Entry<String, String[]> e : files.entrySet()) out.add(new Item(e.getKey(), e.getValue()[0], e.getValue()[1].length()));
            return out;
        }

        @Override void delete(Net net, String access, String fileId) { files.remove(fileId); }

        @Override
        String startUpload(Net net, String access, String folder, String name, long length) {
            return name;
        }

        /** The session names what it writes: "id:ID" over a file there, else the new file's name. */
        @Override
        String startReplace(Net net, String access, String fileId, String name, long length) {
            assertTrue("a file of ours", files.containsKey(fileId));
            return "id:" + fileId;
        }

        @Override
        Progress progress(Net net, String access, String session, long length) {
            return new Progress();
        }

        @Override
        Progress put(Net net, String access, String session, long from, long to, long length, Body body) throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            body.write(out);
            assertEquals("sent whole", length, out.size());
            String text = new String(out.toByteArray(), StandardCharsets.UTF_8);
            String id;
            if (session.startsWith("id:")) {
                id = session.substring(3);
                files.get(id)[1] = text;
            } else {
                add(session, text);
                id = "id" + ids;
            }
            sent.add(files.get(id)[0]);
            Progress p = new Progress();
            p.next = length;
            p.fileId = id;
            return p;
        }
    }

    private final Folder folder = new Folder();
    private final Map<Long, String> clips = new HashMap<>();

    private Map<Long, Boolean> run(byte[] page, Map<Long, Boolean> state, Long... owed) throws IOException {
        return CloudSite.update(folder, null, "access", "f", page, json -> json.write("{\"format\":\"impulse-trips\",\"trips\":[]}"),
                start -> clips.get(start), state, Arrays.asList(owed), tmp.newFile());
    }

    private static Map<Long, Boolean> none() {
        return Collections.emptyMap();
    }

    @Test
    public void sendsThePageTheTripsAndADataFilePerTripSent() throws IOException {
        folder.add(TripExport.videoName(A, 1), "mp4");
        folder.add(TripExport.videoName(A, 2), "mp4");
        folder.add(TripExport.videoName(B, 1), "mp4");
        folder.add("notas.txt", "not ours");
        clips.put(A, "{\"clips\":[]}");
        // B's clips are gone from the car; C's video is not in the folder.
        Map<Long, Boolean> state = run(PAGE, none(), C, B, A);

        assertEquals("viagem-20261208-0753.js", CloudSite.dataName(A));
        assertEquals(Arrays.asList("window.IMPULSE_TRIP_VIDEO({\"clips\":[]});\n"), folder.named(CloudSite.dataName(A)));
        assertTrue(folder.named(CloudSite.dataName(B)).isEmpty());
        assertTrue(folder.named(CloudSite.dataName(C)).isEmpty());
        assertEquals(Arrays.asList("<!DOCTYPE html>viewer"), folder.named(CloudSite.PAGE));
        assertEquals(Arrays.asList("window.IMPULSE_TRIPS = {\"format\":\"impulse-trips\",\"trips\":[]};\n"
                + "window.IMPULSE_VIDEOS = {\"" + A + "\":{\"data\":\"viagem-20261208-0753.js\"}};\n"), folder.named(CloudSite.DATA));
        assertEquals(Boolean.TRUE, state.get(A));
        assertEquals("asked once, never again", Boolean.FALSE, state.get(B));
        assertFalse(state.containsKey(C));
        assertEquals(Arrays.asList("not ours"), folder.named("notas.txt"));
    }

    @Test
    public void aSecondRunUpdatesTheSameFilesInPlace() throws IOException {
        folder.add(TripExport.videoName(A, 1), "mp4");
        clips.put(A, "{}");
        Map<Long, Boolean> state = run(PAGE, none(), A);
        List<String> page = folder.ids(CloudSite.PAGE), trips = folder.ids(CloudSite.DATA);
        folder.sent.clear();
        clips.clear(); // a data file sent is not built again
        run(PAGE, state, A);
        assertEquals("the same page is not sent again", Arrays.asList(CloudSite.DATA), folder.sent);
        assertEquals(1, folder.named(CloudSite.DATA).size());
        assertEquals(1, folder.named(CloudSite.dataName(A)).size());

        assertEquals("a new version of the same file, not a new file", trips, folder.ids(CloudSite.DATA));

        run("<!DOCTYPE html>a newer viewer".getBytes(StandardCharsets.UTF_8), state, A);
        assertEquals(Arrays.asList("<!DOCTYPE html>a newer viewer"), folder.named(CloudSite.PAGE));
        assertEquals(page, folder.ids(CloudSite.PAGE));
    }

    @Test
    public void twoOfOneNameBecomeOne() throws IOException {
        folder.add(CloudSite.DATA, "old");
        folder.add(CloudSite.DATA, "older");
        String first = folder.ids(CloudSite.DATA).get(0);
        run(PAGE, none());
        assertEquals(Arrays.asList(first), folder.ids(CloudSite.DATA));
    }

    @Test
    public void aTripWhoseVideoIsGoneThereLosesItsDataFile() throws IOException {
        folder.add(TripExport.videoName(A, 1), "mp4");
        folder.add(TripExport.videoName(B, 1), "mp4");
        clips.put(A, "{}");
        clips.put(B, "{}");
        Map<Long, Boolean> state = run(PAGE, none(), B, A);
        folder.files.values().removeIf(f -> f[0].equals(TripExport.videoName(A, 1)));
        state = run(PAGE, state, B, A);
        assertTrue(folder.named(CloudSite.dataName(A)).isEmpty());
        assertEquals(1, folder.named(CloudSite.dataName(B)).size());
        assertNull(state.get(A));
        assertFalse(folder.named(CloudSite.DATA).get(0).contains("\"" + A + "\""));
    }

    @Test
    public void aFewNewDataFilesARunTheNewestFirst() throws IOException {
        List<Long> owed = new ArrayList<>();
        for (int day = 5; day >= 1; day--) {
            long t = new GregorianCalendar(2026, 11, day, 9, 0).getTimeInMillis();
            folder.add(TripExport.videoName(t, 1), "mp4");
            clips.put(t, "{}");
            owed.add(t);
        }
        Map<Long, Boolean> state = run(PAGE, none(), owed.toArray(new Long[0]));
        assertEquals(CloudSite.NEW_PER_RUN, state.size());
        assertTrue(state.containsKey(owed.get(0)));
        state = run(PAGE, state, owed.toArray(new Long[0]));
        assertEquals(5, state.size());
    }

    @Test
    public void aClipInsideAVideoSaysWhereItStarts() {
        List<TripExportSite.ClipRef> refs = Arrays.asList(
                new TripExportSite.ClipRef(A, 0, 60000, new File("cam-1.mp4"), "viagem-20261208-0753.mp4", 0),
                new TripExportSite.ClipRef(A + 64000, 60000, 60000, new File("cam-2.mp4"), "viagem-20261208-0753.mp4", 60000));
        String json = TripExportSite.videoJson(refs, 1, 1, A, null);
        assertTrue(json, json.contains("\"atMs\":60000,\"ms\":60000,\"file\":\"viagem-20261208-0753.mp4\",\"off\":60000,"));
        // A stick's clip is a file of its own: no off.
        String stick = TripExportSite.videoJson(Collections.singletonList(new TripExportSite.ClipRef(A, 0, 1000, new File("x"), "x.mp4")), 1, 1, A, null);
        assertFalse(stick, stick.contains("\"off\""));
    }

    @Test
    public void driveIsToldWhatEachFileIs() {
        assertEquals("text/html", DriveClient.typeOf(CloudSite.PAGE));
        assertEquals("text/javascript", DriveClient.typeOf(CloudSite.DATA));
        assertEquals("text/javascript", DriveClient.typeOf(CloudSite.dataName(A)));
        assertEquals("video/mp4", DriveClient.typeOf(TripExport.videoName(A, 2)));
    }
}
