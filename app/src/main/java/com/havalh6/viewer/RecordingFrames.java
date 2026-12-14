package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.os.Build;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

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
    static final int COUNT = 12;
    private static final int WIDTH = 720;
    private static final int HEIGHT = 296;
    private static final int KEEP = 8;

    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor((r) -> {
        Thread t = new Thread(() -> {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND);
            r.run();
        }, "rec-frames");
        t.setDaemon(true);
        return t;
    });
    /** Ids -> finished JSON, or "" while it is being read. */
    private static final Map<String, String> DONE = new LinkedHashMap<>(16, 0.75f, true);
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

    /** {"state":"busy"} until read, then {"state":"done","frames":["data:…"]}. {@code ids}: recordings, comma separated. */
    static String json(Context app, String ids) {
        synchronized (DONE) {
            newest = ids;
            String have = DONE.get(ids);
            if (have != null) return have.isEmpty() ? "{\"state\":\"busy\"}" : have;
            DONE.put(ids, "");
        }
        WORKER.execute(() -> {
            synchronized (DONE) {
                if (!ids.equals(newest)) {
                    DONE.remove(ids);
                    return;
                }
            }
            String made = read(app, ids);
            synchronized (DONE) {
                DONE.put(ids, made);
                java.util.Iterator<String> it = DONE.keySet().iterator();
                while (DONE.size() > KEEP && it.hasNext()) {
                    if (!it.next().equals(ids)) it.remove();
                }
            }
        });
        return "{\"state\":\"busy\"}";
    }

    /** A recording was deleted: its frames go too. */
    static void clear() {
        synchronized (DONE) {
            DONE.clear();
            newest = "";
        }
    }

    private static String read(Context app, String ids) {
        JSONArray frames = new JSONArray();
        List<RecordingGroups.Clip> clips = new ArrayList<>();
        for (String id : ids.split(",")) {
            RecordingGroups.Group g = CameraRecorder.get(app).recording(id);
            if (g != null) clips.addAll(g.clips);
        }
        long[] lengths = new long[clips.size()];
        for (int i = 0; i < lengths.length; i++) lengths[i] = clips.get(i).end - clips.get(i).start;
        MediaMetadataRetriever r = null;
        int open = -1;
        try {
            for (long[] f : spread(lengths, COUNT)) {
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
                if (url != null) frames.put(url);
            }
        } catch (Exception e) {
            Log.w(TAG, "frames failed", e);
        } finally {
            if (r != null) {
                try { r.release(); } catch (Exception ignored) {}
            }
        }
        try {
            return new JSONObject().put("state", "done").put("frames", frames).toString();
        } catch (JSONException e) {
            return "{\"state\":\"done\",\"frames\":[]}";
        }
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
        b.compress(Bitmap.CompressFormat.JPEG, 65, out);
        b.recycle();
        return "data:image/jpeg;base64," + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
    }
}
