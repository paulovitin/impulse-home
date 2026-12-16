package com.havalh6.viewer;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The trip viewer in the cloud folder (docs/features/trip-viewer.md), beside the trips' videos: the
 * page, {@code viagens.js} with every trip, and for each trip sent a data file named after its video
 * ({@code viagem-20261208-0753.js}) whose clips point into that video at their {@code off}. Synced to
 * a PC by the provider's app, the folder opens with a double click on the page, as the stick does.
 *
 * <p>Top level only, as the videos: a folder inside ours would be one more thing to find on Drive.
 * A file there is sent again as a new version of itself, never beside it (both services would keep
 * two of one name, and the PC would show "viagens (1).js"). CloudCopy runs it after trips are sent or deleted there; the
 * calls go through {@link CloudStore} only: CloudSiteTest.
 */
final class CloudSite {
    static final String PAGE = UsbTripSite.PAGE;
    static final String DATA = UsbTripSite.DATA;
    /** Each new data file lays out a trip's clips: a few per run, the rest on the next. */
    static final int NEW_PER_RUN = 3;
    /** A trip's data file, by the key of its video (CloudPrune.key). */
    private static final Pattern DATA_FILE = Pattern.compile("(viagem-\\d{8}-\\d{4})\\.js");

    /** A trip's video data, as the viewer reads it; null when the car no longer has its clips. */
    interface TripData {
        String json(long tripStart) throws IOException;
    }

    private CloudSite() {}

    /** Pure: the data file of the trip that started at {@code tripStart}. */
    static String dataName(long tripStart) {
        return CloudPrune.key(tripStart) + ".js";
    }

    /**
     * Pure: the video data of a trip sent as {@code videos}, its clips across their files: each clip's
     * {@code file} the video it is in, its {@code off} its place there.
     */
    static String dataJson(long tripStart, List<TripExportSite.Video> videos) {
        List<TripExportSite.ClipRef> refs = new ArrayList<>();
        for (TripExportSite.Video v : videos) {
            for (TripMp4.Clip c : v.clips()) refs.add(new TripExportSite.ClipRef(c.source.startMs, c.atMs, c.lengthMs, c.source.file, v.name(), c.atMs));
        }
        return TripExportSite.videoJson(refs, 1, 1, tripStart, null);
    }

    /**
     * Brings the folder up to date. {@code state}: the trips known to have a data file there (true)
     * or to have none to give (false: the car lost their clips). {@code owed}: the trips sent, newest
     * first, some of which may still want one. Returns the state after this run.
     */
    static Map<Long, Boolean> update(CloudStore drive, CloudStore.Net net, String access, String folder, byte[] page,
            UsbTripSite.Trips trips, TripData data, Map<Long, Boolean> state, List<Long> owed, File scratch) throws IOException {
        Map<String, List<CloudStore.Item>> byName = new HashMap<>();
        Set<String> videos = new HashSet<>();
        for (CloudStore.Item f : drive.list(net, access, folder)) {
            List<CloudStore.Item> same = byName.get(f.name);
            if (same == null) byName.put(f.name, same = new ArrayList<>());
            same.add(f);
            String k = CloudPrune.tripOf(f.name);
            if (k != null) videos.add(k);
        }

        // The page: only when the app brought another (its length is enough to tell).
        List<CloudStore.Item> pages = byName.get(PAGE);
        if (pages == null || pages.size() != 1 || pages.get(0).size != page.length) {
            replace(drive, net, access, folder, byName, PAGE, page.length, out -> out.write(page));
        }

        Map<Long, Boolean> out = new TreeMap<>(state);
        int made = 0;
        for (long start : owed) {
            if (made >= NEW_PER_RUN) break;
            if (out.containsKey(start) || !videos.contains(CloudPrune.key(start))) continue;
            String json;
            try {
                json = data.json(start);
            } catch (IOException e) {
                continue; // not ready (the stick shows up late): the next run
            }
            if (json == null) {
                out.put(start, false);
                continue;
            }
            byte[] js = ("window.IMPULSE_TRIP_VIDEO(" + json + ");\n").getBytes(StandardCharsets.UTF_8);
            replace(drive, net, access, folder, byName, dataName(start), js.length, o -> o.write(js));
            out.put(start, true);
            made++;
        }

        // A data file whose video is gone there (deleted by the driver, or to make room) goes too.
        for (Map.Entry<String, List<CloudStore.Item>> e : byName.entrySet()) {
            Matcher m = DATA_FILE.matcher(e.getKey());
            if (m.matches() && !videos.contains(m.group(1))) for (CloudStore.Item f : e.getValue()) drive.delete(net, access, f.id);
        }
        Map<Long, String> listed = new TreeMap<>();
        for (Map.Entry<Long, Boolean> e : new ArrayList<>(out.entrySet())) {
            String name = dataName(e.getKey());
            if (!videos.contains(CloudPrune.key(e.getKey()))) out.remove(e.getKey());
            else if (e.getValue() && byName.containsKey(name)) listed.put(e.getKey(), name);
        }

        // The trips last: written to a file first, a few MB the heap need not hold.
        try (Writer w = new OutputStreamWriter(new FileOutputStream(scratch), StandardCharsets.UTF_8)) {
            w.write("window.IMPULSE_TRIPS = ");
            trips.write(w);
            w.write(";\nwindow.IMPULSE_VIDEOS = ");
            w.write(UsbTripSite.videosJson(listed));
            w.write(";\n");
        }
        try {
            replace(drive, net, access, folder, byName, DATA, scratch.length(), o -> {
                byte[] buf = new byte[64 * 1024];
                try (InputStream in = new FileInputStream(scratch)) {
                    for (int n; (n = in.read(buf)) > 0; ) o.write(buf, 0, n);
                }
            });
        } finally {
            scratch.delete();
        }
        return out;
    }

    /**
     * {@code name} as one file, sent whole: a new version of the one there (the PC that syncs the
     * folder updates it in place), any other of that name deleted; a new file when there is none.
     */
    private static void replace(CloudStore drive, CloudStore.Net net, String access, String folder,
            Map<String, List<CloudStore.Item>> byName, String name, long length, CloudStore.Body body) throws IOException {
        List<CloudStore.Item> old = byName.remove(name);
        if (old != null) for (CloudStore.Item f : old.subList(1, old.size())) drive.delete(net, access, f.id);
        String session = old != null ? drive.startReplace(net, access, old.get(0).id, name, length)
                : drive.startUpload(net, access, folder, name, length);
        CloudStore.Progress p = drive.put(net, access, session, 0, length, length, body);
        // All bytes in, the file not named yet: ask, as CloudUpload does.
        for (int i = 0; p.fileId == null && p.next == length && i < 3; i++) p = drive.progress(net, access, session, length);
        if (p.fileId == null) throw new IOException("not finished: " + name);
        List<CloudStore.Item> now = new ArrayList<>();
        now.add(new CloudStore.Item(p.fileId, name, length));
        byName.put(name, now);
    }
}
