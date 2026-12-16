package com.havalh6.viewer;

import android.content.Context;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Process;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Collection;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * One JSON line every 10 s while a stream widget is up or a recording runs, in
 * /sdcard/HavalH6Viewer/diag/streams-YYYYMMDD.log, so a drive leaves a record of where frames went:
 * what each widget really received, how late this app's main thread and its page ran, the car's
 * speed, the box's load and this app's CPU. Logcat cannot do this here: an ignition cycle reboots
 * the head unit and wipes it. Kept for 7 days, at most 5 MB a day.
 */
final class StreamLog {
    private static final String TAG = "H6StreamLog";
    private static final long MAX_BYTES_PER_DAY = 5L * 1024 * 1024;
    private static final long KEEP_MS = 7L * 24 * 3600_000L;

    private static StreamLog instance;

    private final Context app;
    private final Handler io;
    // Main thread.
    private final Map<String, long[]> lastFrames = new HashMap<>();
    private long lastCpuTicks = -1;
    private long lastCpuAt;

    static synchronized StreamLog get(Context c) {
        if (instance == null) instance = new StreamLog(c.getApplicationContext());
        return instance;
    }

    private StreamLog(Context app) {
        this.app = app;
        HandlerThread t = new HandlerThread("h6-streamlog", Process.THREAD_PRIORITY_BACKGROUND);
        t.start();
        io = new Handler(t.getLooper());
        io.post(this::prune);
    }

    static File dir() {
        return new File(PersistBackup.dir(), "diag");
    }

    /** Main thread. {@code mainLagMs}: how long the bridge's post waited for this thread. */
    void append(String pageJson, long mainLagMs, Collection<StreamView> views, String recorderJson) {
        long now = SystemClock.uptimeMillis();
        try {
            JSONObject line = new JSONObject();
            line.put("t", new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(new Date()));
            try {
                line.put("page", new JSONObject(pageJson == null ? "{}" : pageJson));
            } catch (JSONException e) {
                line.put("page", String.valueOf(pageJson));
            }
            line.put("mainLag", mainLagMs);
            JSONArray out = new JSONArray();
            for (StreamView v : views) {
                long[] last = lastFrames.get(v.id);
                long frames = v.frames;
                JSONObject o = new JSONObject().put("id", v.id).put("stream", v.stream)
                        .put("cap", v.maxFps()).put("attached", v.attached()).put("covered", v.isCovered());
                // A SurfaceView counts no frames: say so rather than log 0 fps.
                if (v.surfaceMode) o.put("sv", true);
                else if (last != null && now > last[1]) o.put("fps", Math.round((frames - last[0]) * 10000f / (now - last[1])) / 10f);
                lastFrames.put(v.id, new long[] {frames, now});
                out.put(o);
            }
            line.put("views", out);
            try {
                line.put("rec", new JSONObject(recorderJson).optString("state"));
            } catch (JSONException ignored) {}
            line.put("load", firstLine("/proc/loadavg"));
            long ticks = selfTicks();
            if (ticks >= 0 && lastCpuTicks >= 0 && now > lastCpuAt) {
                // Clock ticks are 100 Hz here: % of one core.
                line.put("cpu", Math.round((ticks - lastCpuTicks) * 1000f / (now - lastCpuAt) * 10f) / 10f);
            }
            lastCpuTicks = ticks;
            lastCpuAt = now;
            final String text = line.toString();
            io.post(() -> write(text));
        } catch (JSONException e) {
            Log.w(TAG, "line not built", e);
        }
    }

    private void write(String text) {
        if (!PersistBackup.hasPermission(app)) return;
        File d = dir();
        if (!d.isDirectory() && !d.mkdirs()) return;
        File f = new File(d, "streams-" + new SimpleDateFormat("yyyyMMdd", Locale.US).format(new Date()) + ".log");
        if (f.length() > MAX_BYTES_PER_DAY) return;
        try (FileWriter w = new FileWriter(f, true)) {
            w.write(text);
            w.write('\n');
        } catch (IOException e) {
            Log.w(TAG, "write failed: " + e.getMessage());
        }
    }

    private void prune() {
        File[] files = dir().listFiles((dd, n) -> n.startsWith("streams-") && n.endsWith(".log"));
        if (files == null) return;
        long cutoff = System.currentTimeMillis() - KEEP_MS;
        for (File f : files) if (f.lastModified() < cutoff && f.delete()) Log.w(TAG, "pruned " + f.getName());
    }

    private static long selfTicks() {
        String s = firstLine("/proc/self/stat");
        int close = s.lastIndexOf(')');
        if (close < 0) return -1;
        String[] f = s.substring(close + 2).split(" ");
        try {
            return Long.parseLong(f[11]) + Long.parseLong(f[12]); // utime + stime
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static String firstLine(String path) {
        try (BufferedReader r = new BufferedReader(new FileReader(path))) {
            String l = r.readLine();
            return l == null ? "" : l.trim();
        } catch (IOException e) {
            return "";
        }
    }
}
