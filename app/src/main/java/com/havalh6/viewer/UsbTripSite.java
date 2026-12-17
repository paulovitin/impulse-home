package com.havalh6.viewer;

import android.content.Context;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * The trip viewer on the USB stick (docs/features/trip-viewer.md): beside the recordings, the page
 * (one self-contained file from the APK), {@code viagens.js} with every trip, and for each trip with
 * video on the stick {@code dados/viagem-<start>.js} with its clips and their telemetry. On a PC the
 * page opens with a double click and needs nothing else: a page opened from the disk may run
 * scripts beside it but not read files, so the data are scripts.
 *
 * <p>Rewritten a minute after a trip is saved and when a stick comes in, on its own low-priority
 * thread; each file is written aside and then put in place, so a car switched off midway leaves the
 * previous one. The writing is pure Java over a folder ({@link #write}): UsbTripSiteTest.
 */
final class UsbTripSite {
    private static final String TAG = "H6UsbTripSite";
    static final String PAGE = "Impulse Viagens.html";
    static final String DATA = "viagens.js";
    static final String TRIP_DIR = "dados";
    static final String ASSET = "www/trip-viewer.html";
    private static final long DELAY_S = 60;

    private static final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "h6-usb-trips");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });
    private static ScheduledFuture<?> next;

    /** The trips, as one {@code impulse-trips} export (TripStore.exportTrips). */
    interface Trips {
        void write(Writer json) throws IOException;
    }

    private UsbTripSite() {}

    /** Soon, once: several calls within the delay make one write. */
    static synchronized void soon(Context context) {
        Context app = context.getApplicationContext();
        if (next != null && !next.isDone()) return;
        next = worker.schedule(() -> run(app), DELAY_S, TimeUnit.SECONDS);
    }

    private static void run(Context app) {
        File dir = CameraRecorder.get(app).usbDir();
        if (dir == null) return;
        try {
            long t0 = System.currentTimeMillis();
            byte[] page = null;
            try {
                page = asset(app);
            } catch (IOException e) {
                // The native APK carries no page: it reaches the stick apart from the app (plan
                // 1.6), and the trips and their video data written here still feed it.
            }
            int n = write(dir, page, json -> TripRecorder.get(app).exportAll(json), CameraRecorder.get(app).clipsByTrip());
            Log.w(TAG, "written: " + n + " trips with video, " + (System.currentTimeMillis() - t0) + " ms");
        } catch (IOException | RuntimeException e) {
            Log.w(TAG, "not written: " + e.getMessage());
        }
    }

    /** The built page, as the APK carries it (CloudSite sends the same). */
    static byte[] asset(Context app) throws IOException {
        try (InputStream in = app.getAssets().open(ASSET)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[64 * 1024];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }

    /**
     * Writes the page, the trips and each trip's video data into {@code dir}, the folder of the
     * recordings on the stick. Only clips inside {@code dir} count: video left in the car's memory
     * cannot play from the stick. Returns how many trips have video here. A null {@code page}
     * leaves whatever page the stick has alone.
     */
    static int write(File dir, byte[] page, Trips trips, Map<Long, List<RecordingGroups.Clip>> clipsByTrip) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("no folder");
        File pageFile = new File(dir, PAGE);
        if (page != null && (!pageFile.isFile() || pageFile.length() != page.length || !Arrays.equals(read(pageFile), page))) {
            put(pageFile, page);
        }

        File tripDir = new File(dir, TRIP_DIR);
        Map<Long, String> videos = new TreeMap<>();
        Set<String> keep = new HashSet<>();
        for (Map.Entry<Long, List<RecordingGroups.Clip>> e : clipsByTrip.entrySet()) {
            List<TripExportSite.ClipRef> refs = new ArrayList<>();
            long newest = 0;
            for (RecordingGroups.Clip c : e.getValue()) {
                String rel = relative(dir, c.file);
                if (rel == null) continue;
                long first = refs.isEmpty() ? c.start : refs.get(0).start;
                refs.add(new TripExportSite.ClipRef(c.start, c.start - first, Math.max(0, c.end - c.start), c.file, rel));
                newest = Math.max(newest, c.file.lastModified());
                newest = Math.max(newest, RecordingGroups.sidecar(c.file).lastModified());
            }
            if (refs.isEmpty()) continue;
            String name = stem(e.getKey()) + ".js";
            keep.add(name);
            videos.put(e.getKey(), TRIP_DIR + "/" + name);
            File f = new File(tripDir, name);
            // Its clips are done when the trip is: written again only when one of them changed.
            if (f.isFile() && f.lastModified() >= newest && f.length() > 0) continue;
            if (!tripDir.isDirectory() && !tripDir.mkdirs()) throw new IOException("no data folder");
            String js = "window.IMPULSE_TRIP_VIDEO(" + TripExportSite.videoJson(refs, 1, 1, e.getKey(), null) + ");\n";
            put(f, js.getBytes(StandardCharsets.UTF_8));
        }
        // A trip whose video is gone loses its data file too.
        String[] old = tripDir.list();
        if (old != null) for (String n : old) if (n.endsWith(".js") && !keep.contains(n)) new File(tripDir, n).delete();

        File tmp = new File(dir, "." + DATA + ".tmp");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(tmp), StandardCharsets.UTF_8)) {
            w.write("window.IMPULSE_TRIPS = ");
            trips.write(w);
            w.write(";\nwindow.IMPULSE_VIDEOS = ");
            w.write(videosJson(videos));
            w.write(";\n");
        }
        replace(tmp, new File(dir, DATA));
        return videos.size();
    }

    /** Pure: {"<trip start>": {"data": "dados/viagem-....js"}}. */
    static String videosJson(Map<Long, String> videos) {
        StringBuilder b = new StringBuilder("{");
        for (Map.Entry<Long, String> e : videos.entrySet()) {
            if (b.length() > 1) b.append(',');
            b.append('"').append(e.getKey()).append("\":{\"data\":");
            TripExportSite.quote(b, e.getValue());
            b.append('}');
        }
        return b.append('}').toString();
    }

    /** Pure: a trip's data file, by its start: unique, and no time zone to get wrong. */
    static String stem(long tripStart) {
        return "viagem-" + tripStart;
    }

    /** Pure: {@code f}'s path under {@code dir} with "/" separators, or null when it is not under it. */
    static String relative(File dir, File f) {
        if (f == null) return null;
        String base = dir.getAbsolutePath() + File.separator;
        String path = f.getAbsolutePath();
        if (!path.startsWith(base)) return null;
        return path.substring(base.length()).replace(File.separatorChar, '/');
    }

    private static byte[] read(File f) throws IOException {
        byte[] out = new byte[(int) f.length()];
        try (InputStream in = new FileInputStream(f)) {
            int at = 0;
            for (int n; at < out.length && (n = in.read(out, at, out.length - at)) > 0; ) at += n;
        }
        return out;
    }

    /** Written aside, then put in place. */
    private static void put(File f, byte[] bytes) throws IOException {
        File tmp = new File(f.getParentFile(), "." + f.getName() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
        }
        replace(tmp, f);
    }

    /** A stick's file system may refuse a rename over a file: the old one goes first then. */
    private static void replace(File tmp, File f) throws IOException {
        if (tmp.renameTo(f)) return;
        if (f.exists() && !f.delete()) throw new IOException("cannot replace " + f.getName());
        if (!tmp.renameTo(f)) throw new IOException("cannot write " + f.getName());
    }
}
