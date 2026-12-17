package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The trip manager's timelapse: a few still frames spread over a trip's recordings, as data URLs.
 * Read from the clips' key frames on one low-priority thread, and kept in memory only, so a deleted
 * video leaves no picture behind on disk.
 */
final class RecordingFrames {
    private static final String TAG = "RecordingFrames";
    /**
     * At most this many stills, and none closer than the recorder's key frames: closer ones repeat.
     * 720: a still every 5 s up to an hour, every 10 s over two (owner, 2026-12-15: 48, then 240, skipped too much).
     */
    static final int COUNT = 720;
    static final long EVERY_MS = CameraRecorder.IFRAME_INTERVAL_S * 1000L;
    /** The first pass reads about this many stills across the whole trip; each next one halves the gaps. */
    private static final int FIRST = 16;
    /** The page polls every 350 ms while it wants them; after this long without a poll, stop reading. */
    private static final long IDLE_MS = 3000;
    /** About the size the picture is shown at; 720 of them stay near 20 MB, so only one trip's are kept. */
    private static final int WIDTH = 560;
    private static final int HEIGHT = 230;
    private static final int KEEP = 1;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor((r) -> {
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        }, "rec-frames");
        t.setDaemon(true);
        return t;
    });
    /** One request's frames and their place in the trip, in the order they are read. Guarded by SETS. */
    private static final class Frames {
        final List<String> urls = new ArrayList<>();
        final List<Integer> at = new ArrayList<>();
        /** How many stills the trip gets, once known: the page plays them on the trip's clock. */
        int n;
        long polled = SystemClock.elapsedRealtime();
        boolean done;
    }

    private static final Map<String, Frames> SETS = new LinkedHashMap<>(16, 0.75f, true);
    /** Only the newest request is worth reading: the driver moved on from the others. */
    private static String newest = "";

    private RecordingFrames() {}

    /**
     * Where to take {@code count} frames from clips of these lengths, evenly over their total time
     * and in the middle of each share: {clip, ms into it}. Pure.
     */
    static List<long[]> spread(long[] lengths, int count) {
        List<long[]> out = new ArrayList<>();
        long total = 0;
        for (long n : lengths) total += Math.max(0, n);
        if (total <= 0) return out;
        for (int i = 0; i < count; i++) {
            long at = (2L * i + 1) * total / (2L * count);
            for (int c = 0; c < lengths.length; c++) {
                long n = Math.max(0, lengths[c]);
                if (at < n) {
                    out.add(new long[]{c, at});
                    break;
                }
                at -= n;
            }
        }
        return out;
    }

    /** What {@link #json} returns, without the JSON: the native trip manager reads it. */
    static final class Page {
        final boolean done;
        /** How many stills the trip gets, once known (0 before). */
        final int n;
        final List<String> urls;
        final List<Integer> at;

        Page(boolean done, int n, List<String> urls, List<Integer> at) {
            this.done = done;
            this.n = n;
            this.urls = urls;
            this.at = at;
        }
    }

    /**
     * {"state":"busy"|"done","at":[0],"frames":["data:…"]}: the frames read so far and their places, leaving out the first
     * {@code have}, which the page already holds. {@code ids}: recordings, comma separated.
     */
    static String json(Context app, String ids, int have) {
        Page p = frames(app, ids, have);
        return page(p.done, p.n, p.urls, p.at, 0);
    }

    /** The frames read so far after the first {@code have}; the first call starts reading them. */
    static Page frames(Context app, String ids, int have) {
        Frames set;
        synchronized (SETS) {
            newest = ids;
            set = SETS.get(ids);
            if (set != null) {
                set.polled = SystemClock.elapsedRealtime();
                int from = Math.max(0, Math.min(have, set.urls.size()));
                return new Page(set.done, set.n, new ArrayList<>(set.urls.subList(from, set.urls.size())),
                        new ArrayList<>(set.at.subList(from, set.at.size())));
            }
            set = new Frames();
            SETS.put(ids, set);
        }
        Frames mine = set;
        WORKER.execute(() -> {
            if (!wanted(ids, mine)) return;
            if (!read(app, ids, mine)) return;
            synchronized (SETS) {
                mine.done = true;
                java.util.Iterator<String> it = SETS.keySet().iterator();
                while (SETS.size() > KEEP && it.hasNext()) {
                    if (!it.next().equals(ids)) it.remove();
                }
            }
        });
        return new Page(false, 0, new ArrayList<>(), new ArrayList<>());
    }

    /** Pure. The frames are base64 data URLs, so they need no escaping. {@code n}: the trip's stills, read or not. */
    static String page(boolean done, int n, List<String> urls, List<Integer> at, int have) {
        StringBuilder b = new StringBuilder("{\"state\":\"").append(done ? "done" : "busy").append("\",\"n\":").append(n).append(",\"at\":[");
        int from = Math.max(0, have);
        for (int i = from; i < at.size(); i++) b.append(i > from ? "," : "").append(at.get(i));
        b.append("],\"frames\":[");
        for (int i = from; i < urls.size(); i++) b.append(i > from ? ",\"" : "\"").append(urls.get(i)).append('"');
        return b.append("]}").toString();
    }

    /** How many stills a video this long is worth. Pure. */
    static int count(long totalMs) {
        return (int) Math.max(1, Math.min(COUNT, totalMs / EVERY_MS));
    }

    /** The order to read {@code n} stills in: a few over the whole trip, then the ones halfway between, and so on. Pure. */
    static int[] order(int n) {
        int[] out = new int[n];
        boolean[] taken = new boolean[n];
        int step = 1;
        while (step * 2 * FIRST <= n) step *= 2;
        int k = 0;
        for (; step >= 1; step /= 2) {
            for (int i = 0; i < n; i += step) {
                if (taken[i]) continue;
                taken[i] = true;
                out[k++] = i;
            }
        }
        return out;
    }

    /** False when the driver moved on, closed the trip manager, or the frames were cleared; an unfinished set is then dropped. */
    private static boolean wanted(String ids, Frames set) {
        synchronized (SETS) {
            if (SETS.get(ids) != set) return false;
            if (ids.equals(newest) && SystemClock.elapsedRealtime() - set.polled < IDLE_MS) return true;
            SETS.remove(ids);
            return false;
        }
    }

    /** A recording was deleted: its frames go too. */
    static void clear() {
        synchronized (SETS) {
            SETS.clear();
            newest = "";
        }
    }

    /** False when it stopped early. */
    private static boolean read(Context app, String ids, Frames into) {
        List<RecordingGroups.Clip> clips = new ArrayList<>();
        for (String id : ids.split(",")) {
            if (DemoVideo.isId(id)) DemoVideo.make(app);
            RecordingGroups.Group g = CameraRecorder.get(app).recording(id);
            if (g != null) clips.addAll(g.clips);
        }
        long[] lengths = new long[clips.size()];
        long total = 0;
        for (int i = 0; i < lengths.length; i++) {
            lengths[i] = clips.get(i).end - clips.get(i).start;
            total += Math.max(0, lengths[i]);
        }
        List<long[]> places = spread(lengths, count(total));
        synchronized (SETS) {
            into.n = places.size();
        }
        MediaMetadataRetriever r = null;
        int open = -1;
        try {
            for (int at : order(places.size())) {
                long[] f = places.get(at);
                if (!wanted(ids, into)) return false;
                if (f[0] != open) {
                    if (r != null) r.release();
                    r = new MediaMetadataRetriever();
                    open = (int) f[0];
                    try {
                        r.setDataSource(CameraRecorder.fileOf(clips.get(open)).getPath());
                    } catch (RuntimeException e) { // gone, or cut short by a power loss
                        Log.w(TAG, "no frame from " + clips.get(open).name);
                        open = -1;
                        continue;
                    }
                }
                String url = frame(r, f[1] * 1000L);
                if (url == null) continue;
                synchronized (SETS) {
                    into.urls.add(url);
                    into.at.add(at);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "frames failed", e);
        } finally {
            if (r != null) {
                try { r.release(); } catch (Exception ignored) {}
            }
        }
        return true;
    }

    private static String frame(MediaMetadataRetriever r, long us) {
        Bitmap b;
        if (Build.VERSION.SDK_INT >= 27) {
            b = r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, WIDTH, HEIGHT);
        } else {
            Bitmap full = r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            if (full == null) return null;
            b = Bitmap.createScaledBitmap(full, WIDTH, Math.max(1, WIDTH * full.getHeight() / full.getWidth()), true);
            if (b != full) full.recycle();
        }
        if (b == null) return null;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        b.compress(Bitmap.CompressFormat.JPEG, 60, out);
        b.recycle();
        return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }
}
