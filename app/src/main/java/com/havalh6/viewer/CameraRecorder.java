package com.havalh6.viewer;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;
import android.util.Log;
import android.view.Surface;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

import br.com.redesurftank.havalshisuku.streams.StreamProtocol;

/**
 * Camera recording, kept on this car. A cloud copy, when the driver connects one, is a later
 * copy of finished clips into their own account ({@link CloudCopy}), never the
 * encoder's destination.
 *
 * <p>The picture comes from Impulse like any widget's: the hub draws the camera into a Surface we
 * hand it, and here that Surface is a hardware H.264 encoder's input. So nothing in Impulse is
 * recording-aware, no frame is copied in this process, and a recording works with any Impulse
 * that serves the camera stream at all.
 *
 * <p>Output: one MP4 per {@link #SEGMENT_MS} in {@code /sdcard/HavalH6Viewer/recordings} or, when
 * the driver picks it, in this app's folder on a USB stick (Android 9 lets an app write nowhere
 * else there, and removes that folder if the app is uninstalled). Cut at a
 * keyframe, written as {@code .part} and renamed when complete (a crash leaves an unplayable
 * .part, which the next start removes). Starred clips move to {@code salvos/} and are never
 * pruned; the rest are pruned oldest first by age and by total size.
 *
 * <p>NOT YET MEASURED ON THE CAR. Recording keeps the camera stream (qcarcam + the Impulse pump,
 * ~14 % of a core at 15 fps) running for as long as it records, plus the encoder. Measure CPU,
 * frame rate and thermal with interleaved on/off pairs before turning it on by default anywhere.
 *
 * <p>Control and state live on the main thread; the codec, the muxer and the files on {@link #rec}.
 */
final class CameraRecorder {
    private static final String TAG = "H6Rec";

    static final String DIR = "recordings";
    static final String KEPT_DIR = "salvos";
    static final String DEST_CAR = "car";
    static final String DEST_USB = "usb";
    static final String MODE_MANUAL = "manual";
    static final String MODE_TRIP = "trip";

    /** Size the hub draws into. Multiples of 16 for the encoder; aspect ~ the 2.44:1 AVM screen. */
    static final String QUALITY_NORMAL = "normal";
    static final String QUALITY_HIGH = "high";
    /** Normal: half the AVM screen, as recorded before 2026-12-02. Multiples of 16 for the encoder. */
    static final int WIDTH = 864;
    static final int HEIGHT = 352;
    /** Alta: the whole 1760x720 screen. Sharper only with an Impulse that streams the full frame. */
    static final int HIGH_WIDTH = 1760;
    static final int HIGH_HEIGHT = 720;
    static final int FPS = 15;
    /**
     * Bits per second by size and codec. HEVC holds the same picture in roughly 40 % less; at Alta
     * an hour is ~0.8 GB in HEVC against ~1.35 GB in H.264 (Normal H.264 was ~310 MB measured).
     */
    static int bitrate(boolean high, boolean hevc) {
        if (high) return hevc ? 1_800_000 : 3_000_000;
        return hevc ? 700_000 : 1_200_000;
    }
    static final long SEGMENT_MS = 60_000L;
    /** 5 s, was 2: a key frame is most of a still scene's bytes, and a 60 s clip seeks fine on 5. */
    static final int IFRAME_INTERVAL_S = 5;
    /** Never fill the card: below this much free space the oldest clips go regardless of policy. */
    private static final long MIN_FREE_BYTES = 400L * 1024 * 1024;
    private static final long TRIP_CHECK_MS = 5_000L;
    private static final long RETRY_MS = 3_000L;

    /** 0 is "Sem limite" (owner, 2026-12-15): no age rule, only the size limit and free space. */
    static final int[] DAY_CHOICES = {1, 3, 7, 14, 30, 0};
    /** 0 is "Sem limite": clips stay until the card nears full (UNLIMITED_FREE_BYTES free). */
    static final int[] MB_CHOICES = {512, 1024, 2048, 0};
    private static final long UNLIMITED_FREE_BYTES = 1024L * 1024 * 1024;
    /** In trip mode, P must hold this long before recording stops: a P on the way into a
     *  parking space, then R, is one manoeuvre, not two clips. */
    static final long PARK_GRACE_MS = 20_000L;

    private static final Pattern CLIP = Pattern.compile("cam-\\d{8}-\\d{6}\\.mp4");
    private static final Pattern PART = Pattern.compile("cam-\\d{8}-\\d{6}\\.mp4\\.part");
    private static final Pattern TLM_PART = Pattern.compile("cam-\\d{8}-\\d{6}\\.tlm\\.part");

    private static CameraRecorder instance;

    private final Context app;
    private final SharedPreferences prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handler rec;
    private ImpulseHubClient hub;

    // Main thread (read from the bridge thread too, hence volatile).
    private volatile String mode;
    private int maxDays;
    private int maxMb;
    /** MANUAL: the driver pressed record. TRIP: null follows the trip, else the driver's override. */
    private Boolean manualWant;
    private boolean tripWasOpen;
    private volatile Session session;
    private volatile String error = "";
    private volatile long startedAtMs;
    private volatile String quality;
    /** The driver's choice. With no stick in, "usb" records to the car until one is back. */
    /** A USB stick has held recordings once: from then on, its absence is not proof of deletion. */
    private static final String PREF_USB_SEEN = "usb_seen";
    private volatile String dest;
    private volatile File usb;
    private volatile String usbLabel = "";
    private boolean usbLeaving;
    /** "", "running", "done" or "failed"; see {@link #moveToUsb}. */
    private volatile String moveState = "";
    private volatile long moveDone;
    private volatile long moveTotal;
    /** What the newest session encodes, for the page ("H.265 1760x720"). */
    private volatile String codecLabel = "";

    /** A hardware encoder for {@code mime} that takes this size from a Surface; null when none. */
    private static String hardwareEncoder(String mime, int w, int h) {
        for (android.media.MediaCodecInfo info
                : new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
            if (!info.isEncoder()) continue;
            String n = info.getName().toLowerCase(Locale.US);
            if (n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.contains(".sw.")) continue;
            for (String type : info.getSupportedTypes()) {
                if (!type.equalsIgnoreCase(mime)) continue;
                // Not gated on VideoCapabilities.isSizeSupported: on this Android 9 MMI it reports
                // both qcom encoders as at most 384 / 256 px wide (measured 2026-12-02), while
                // media_codecs.xml and the encoder itself take 4096x2304. Trying to start it is
                // the real test, and a failure there falls through to the next codec.
                Log.w(TAG, "  " + info.getName() + " " + type + " for " + w + "x" + h);
                return info.getName();
            }
        }
        return null;
    }

    // Written on rec, read anywhere.
    private volatile int segments;
    /** The recording in progress was starred: its next segments go straight to salvos/. */
    private volatile boolean keepSession;

    static synchronized CameraRecorder get(Context c) {
        if (instance == null) instance = new CameraRecorder(c.getApplicationContext());
        return instance;
    }

    private CameraRecorder(Context app) {
        this.app = app;
        prefs = app.getSharedPreferences("h6_recorder", Context.MODE_PRIVATE);
        // There used to be an "off" mode; manual records nothing until asked, so it stands in.
        mode = MODE_TRIP.equals(prefs.getString("mode", MODE_MANUAL)) ? MODE_TRIP : MODE_MANUAL;
        dest = DEST_USB.equals(prefs.getString("dest", DEST_CAR)) ? DEST_USB : DEST_CAR;
        findUsb();
        watchUsb();
        maxDays = pick(prefs.getInt("maxDays", 7), DAY_CHOICES, 7);
        // A larger cap from the old choices (5 / 10 / 20 GB) means "keep a lot": unlimited, so
        // nobody's clips are pruned by the change of choices.
        int savedMb = prefs.getInt("maxMb", 2048);
        maxMb = savedMb > 2048 ? 0 : pick(savedMb, MB_CHOICES, 2048);
        quality = QUALITY_HIGH.equals(prefs.getString("quality", QUALITY_NORMAL)) ? QUALITY_HIGH : QUALITY_NORMAL;
        HandlerThread t = new HandlerThread("h6-rec");
        t.start();
        rec = new Handler(t.getLooper());
        rec.post(this::removeParts);
        main.postDelayed(tripCheck, TRIP_CHECK_MS);
    }

    /** Main thread. The hub becomes available after construction (MainActivity.ensureImpulseHub). */
    void setHub(ImpulseHubClient hub) {
        this.hub = hub;
        sync();
    }

    // ── policy ──────────────────────────────────────────────────────────────

    /** Main thread. {"mode":"manual|trip","dest":"car|usb","maxDays":7,"maxMb":2048}; others ignored. */
    void setPolicy(String json) {
        try {
            JSONObject o = new JSONObject(json == null ? "{}" : json);
            String m = o.optString("mode", mode);
            if (MODE_MANUAL.equals(m) || MODE_TRIP.equals(m)) {
                if (!m.equals(mode)) manualWant = null;
                mode = m;
            }
            maxDays = pick(o.optInt("maxDays", maxDays), DAY_CHOICES, maxDays);
            maxMb = pick(o.optInt("maxMb", maxMb), MB_CHOICES, maxMb);
            String q = o.optString("quality", quality);
            if (QUALITY_NORMAL.equals(q) || QUALITY_HIGH.equals(q)) quality = q;
            String d = o.optString("dest", dest);
            if ((DEST_CAR.equals(d) || DEST_USB.equals(d)) && !d.equals(dest)) {
                dest = d;
                if (!"running".equals(moveState)) moveState = "";
            }
        } catch (JSONException e) {
            return;
        }
        prefs.edit().putString("mode", mode).putInt("maxDays", maxDays).putInt("maxMb", maxMb)
                .putString("quality", quality).putString("dest", dest).apply();
        findUsb();
        // A new quality or destination starts the next clip with it, not the next recording.
        restartIfStale();
        rec.post(this::prune);
        sync();
    }

    /** Main thread. The record button: start or stop now (MANUAL), or override the trip (TRIP). */
    void setRecording(boolean on) {
        manualWant = on;
        sync();
    }

    private boolean wanted() {
        if (MODE_MANUAL.equals(mode)) return Boolean.TRUE.equals(manualWant);
        return manualWant != null ? manualWant : driving();
    }

    /** Trip mode records while a trip is open and the selector is out of P. */
    private long parkSince = -1;
    /** Out of P seen since this process started: only then does a P get the grace period. */
    private boolean sawDrive;
    private final long bornAt = android.os.SystemClock.elapsedRealtime();
    /** After a restart the gear comes with Impulse's snapshot; until then nothing is known. */
    private static final long GEAR_WAIT_MS = 15_000L;

    private boolean driving() {
        if (!TripRecorder.tripOpen()) return false;
        long now = android.os.SystemClock.elapsedRealtime();
        int g = TripRecorder.gear();
        if (g < 0) {
            // No gear yet. Measured 2026-12-03: counting that as "out of P" left a 25 s clip in
            // P after every restart. Wait for it; if the bus never sends one, the trip decides.
            return now - bornAt >= GEAR_WAIT_MS;
        }
        if (g != TripRecorder.GEAR_PARK) {
            sawDrive = true;
            parkSince = -1;
            return true;
        }
        if (!sawDrive) return false; // in P since before we started: nothing to finish
        if (parkSince < 0) parkSince = now;
        return now - parkSince < PARK_GRACE_MS;
    }

    /** Any thread: the gear moved; re-check now rather than on the next 5 s tick, so a clip
     *  starts as the car leaves P (reversing out of a space is the part worth having). */
    static void gearChanged() {
        CameraRecorder r = instance;
        if (r != null) r.main.post(r.tripCheck);
    }

    /** TRIP mode follows the trip recorder; a new trip (or its end) drops the driver's override. */
    private final Runnable tripCheck = new Runnable() {
        @Override
        public void run() {
            main.removeCallbacks(this);
            boolean open = driving();
            if (open != tripWasOpen) {
                tripWasOpen = open;
                if (MODE_TRIP.equals(mode)) manualWant = null;
                sync();
            }
            findUsb();
            restartIfStale();
            main.postDelayed(this, TRIP_CHECK_MS);
        }
    };

    /** Stop a session that no longer matches the settings or the disks; sync() starts the next. */
    private void restartIfStale() {
        Session s = session;
        if (s == null || (quality.equals(s.quality) && s.dir.equals(targetDir()))) return;
        Boolean want = manualWant;
        stopSession();
        manualWant = want;
        sync();
    }

    // ── disks ───────────────────────────────────────────────────────────────

    /** The recordings folder in the car's own memory. */
    static File carDir() {
        return new File(PersistBackup.dir(), DIR);
    }

    /** Where the next clip goes. */
    private File targetDir() {
        File u = usb;
        return DEST_USB.equals(dest) && u != null ? u : carDir();
    }

    /** The car's folder, plus the USB stick's when one is in. */
    private List<File> roots() {
        File u = usb;
        return u == null ? Arrays.asList(carDir()) : Arrays.asList(carDir(), u);
    }

    /** Any thread. The first mounted removable volume this app can write to. */
    private synchronized void findUsb() {
        File found = null;
        String label = "";
        if (!usbLeaving) {
            File[] dirs = app.getExternalFilesDirs(null);
            for (int i = 1; i < dirs.length; i++) {
                File d = dirs[i];
                if (d == null || !Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(d))
                        || !Environment.isExternalStorageRemovable(d)) continue;
                found = new File(d, DIR);
                StorageManager sm = (StorageManager) app.getSystemService(Context.STORAGE_SERVICE);
                StorageVolume v = sm == null ? null : sm.getStorageVolume(d);
                if (v != null) label = v.getDescription(app);
                break;
            }
        }
        // A stick just in gets the trip viewer and the trips (UsbTripSite).
        if (found != null && usb == null) UsbTripSite.soon(app);
        usb = found;
        usbLabel = label;
        if (found != null && prefs != null && !prefs.getBoolean(PREF_USB_SEEN, false)) {
            prefs.edit().putBoolean(PREF_USB_SEEN, true).apply();
        }
    }

    private void watchUsb() {
        IntentFilter f = new IntentFilter();
        for (String a : new String[] {Intent.ACTION_MEDIA_MOUNTED, Intent.ACTION_MEDIA_EJECT,
                Intent.ACTION_MEDIA_UNMOUNTED, Intent.ACTION_MEDIA_REMOVED, Intent.ACTION_MEDIA_BAD_REMOVAL}) {
            f.addAction(a);
        }
        f.addDataScheme("file");
        app.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent i) {
                // On EJECT the volume still reads as mounted: get off it now.
                usbLeaving = !Intent.ACTION_MEDIA_MOUNTED.equals(i.getAction());
                findUsb();
                restartIfStale();
                usbLeaving = false;
            }
        }, f, null, main);
    }

    /**
     * Main thread. Move every finished recording in the car's memory to the USB stick, on its own
     * thread; stateJson() carries the progress.
     */
    void moveToUsb() {
        findUsb();
        final File to = usb;
        if (to == null || "running".equals(moveState)) return;
        final long total = RecordingMover.bytes(RecordingMover.files(carDir()));
        moveDone = 0;
        moveTotal = total;
        // Room for it all, keeping the usual reserve.
        if ((!to.isDirectory() && !to.mkdirs()) || to.getUsableSpace() - total < MIN_FREE_BYTES) {
            moveState = "failed";
            return;
        }
        moveState = "running";
        new Thread(() -> {
            try {
                RecordingMover.move(carDir(), to, n -> moveDone += n);
                moveState = "done";
            } catch (Exception e) {
                Log.w(TAG, "move to USB failed", e);
                moveState = "failed";
            }
        }, "h6-rec-move").start();
    }

    // ── session ─────────────────────────────────────────────────────────────

    /** Main thread: start or stop to match what is wanted and what the hub can give. */
    void sync() {
        boolean want = wanted();
        ImpulseHubClient h = hub;
        boolean canAttach = h != null && h.isReady()
                && h.state(StreamProtocol.STREAM_CAMERA) != StreamProtocol.STATE_UNAVAILABLE;
        if (want && session == null) {
            if (!PersistBackup.hasPermission(app)) {
                error = "permission";
                return;
            }
            if (!canAttach) {
                error = "waiting";
                return;
            }
            error = "";
            startSession(h);
        } else if (!want && session != null) {
            stopSession();
        } else if (want && session != null && session.handle <= 0 && !session.attaching && canAttach) {
            attach(session, h);
        }
    }

    private void startSession(ImpulseHubClient h) {
        File dir = targetDir();
        if (!dir.isDirectory() && !dir.mkdirs()) {
            error = "storage";
            return;
        }
        final Session s = new Session();
        s.dir = dir;
        s.quality = quality;
        boolean high = QUALITY_HIGH.equals(quality);
        int w = high ? HIGH_WIDTH : WIDTH;
        int h0 = high ? HIGH_HEIGHT : HEIGHT;
        // The hardware HEVC encoder when there is one; H.264 otherwise, or if HEVC will not start.
        boolean started = false;
        for (String mime : new String[] {MediaFormat.MIMETYPE_VIDEO_HEVC, MediaFormat.MIMETYPE_VIDEO_AVC}) {
            String name = hardwareEncoder(mime, w, h0);
            Log.w(TAG, mime + " " + w + "x" + h0 + ": encoder " + name);
            if (name == null && MediaFormat.MIMETYPE_VIDEO_AVC.equals(mime)) name = "";
            if (name == null) continue;
            try {
                boolean hevc = MediaFormat.MIMETYPE_VIDEO_HEVC.equals(mime);
                MediaFormat f = MediaFormat.createVideoFormat(mime, w, h0);
                f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                f.setInteger(MediaFormat.KEY_BIT_RATE, bitrate(high, hevc));
                f.setInteger(MediaFormat.KEY_FRAME_RATE, FPS);
                f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, IFRAME_INTERVAL_S);
                // "" = no capability match: let the platform pick, as recordings did before.
                s.codec = name.isEmpty() ? MediaCodec.createEncoderByType(mime) : MediaCodec.createByCodecName(name);
                s.codec.setCallback(new Callback(s), rec);
                s.codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                s.input = s.codec.createInputSurface();
                s.codec.start();
                s.codecLabel = (hevc ? "H.265" : "H.264") + " " + w + "x" + h0;
                started = true;
                break;
            } catch (Exception e) {
                Log.w(TAG, mime + " encoder " + name + " did not start", e);
                s.release();
            }
        }
        if (!started) {
            error = "encoder";
            return;
        }
        codecLabel = s.codecLabel;
        session = s;
        startedAtMs = System.currentTimeMillis();
        segments = 0;
        keepSession = false;
        Log.w(TAG, "recording started " + s.codecLabel + " @" + FPS);
        attach(s, h);
    }

    private void attach(final Session s, ImpulseHubClient h) {
        s.attaching = true;
        // 'full': the bird's-eye and the camera view side by side, the whole AVM screen.
        h.attach(StreamProtocol.STREAM_CAMERA, s.input, StreamProtocol.VARIANT_FULL, FPS, code -> {
            s.attaching = false;
            if (session != s) {
                if (code > 0) h.detach(code);
                return;
            }
            if (code > 0) {
                s.handle = code;
                error = "";
            } else {
                Log.w(TAG, "camera attach refused " + code);
                error = "waiting";
                main.postDelayed(this::sync, RETRY_MS);
            }
        });
    }

    private void stopSession() {
        final Session s = session;
        session = null;
        manualWant = MODE_TRIP.equals(mode) ? manualWant : null;
        if (s == null) return;
        ImpulseHubClient h = hub;
        if (h != null && s.handle > 0) h.detach(s.handle);
        s.handle = 0;
        rec.post(() -> {
            s.stopping = true;
            try {
                s.codec.signalEndOfInputStream();
            } catch (Exception e) {
                s.finish(); // never started producing: close what there is
            }
            // The EOS buffer finishes the segment; if it never comes, do it anyway.
            rec.postDelayed(s::finish, 3_000L);
        });
        Log.w(TAG, "recording stopped");
    }

    /** Impulse went away or came back; MainActivity forwards its hub callbacks here. */
    void onHubChanged(boolean ready) {
        Session s = session;
        if (!ready && s != null) {
            s.handle = 0; // gone on Impulse's side with the connection
            s.attaching = false;
        }
        sync();
    }

    // ── state for the page ──────────────────────────────────────────────────

    /** Main thread or bridge thread. Small and cheap: read on the page's 500 ms stream timer. */
    String stateJson() {
        try {
            Session s = session;
            String state = s != null ? (s.handle > 0 ? "recording" : "starting")
                    : (wanted() && !error.isEmpty() ? "blocked" : "idle");
            JSONObject o = new JSONObject()
                    .put("mode", mode)
                    .put("state", state)
                    .put("error", error)
                    .put("since", s != null ? startedAtMs : 0)
                    .put("segments", segments)
                    .put("maxDays", maxDays)
                    .put("maxMb", maxMb)
                    .put("quality", quality)
                    .put("codec", codecLabel)
                    .put("dest", dest)
                    .put("usb", usb != null)
                    .put("move", moveState)
                    .put("moveDone", moveDone)
                    .put("moveTotal", moveTotal);
            // The cloud copy starts here. Off until its screens are native (BuildConfig.CLOUD_SYNC).
            if (BuildConfig.CLOUD_SYNC) CloudCopy.get(app).putState(o);
            return o.toString();
        } catch (JSONException e) {
            return "{}";
        }
    }

    /** Every clip on disk, starred ones included. The one being written is a .part, not listed. */
    private List<RecordingGroups.Group> groups() {
        List<RecordingGroups.Clip> all = new ArrayList<>();
        for (File dir : roots()) {
            for (File f : clips(dir)) all.add(clipOf(f, false));
            for (File f : clips(new File(dir, KEPT_DIR))) all.add(clipOf(f, true));
        }
        return RecordingGroups.of(all);
    }

    private static RecordingGroups.Clip clipOf(File f, boolean kept) {
        RecordingGroups.Clip c =
                new RecordingGroups.Clip(f.getName(), startOf(f.getName()), f.lastModified(), f.length(), kept);
        c.file = f;
        return c;
    }

    /** The newest recording is still growing: its next segment is being written right now. */
    private boolean isLive(RecordingGroups.Group g, List<RecordingGroups.Group> all) {
        return session != null && g == all.get(all.size() - 1)
                && System.currentTimeMillis() - g.end() < SEGMENT_MS + 2 * RecordingGroups.MAX_GAP_MS;
    }

    /** One disk for the page: its size, and what our recordings take of it. */
    private static JSONObject diskJson(File dir, File volume) throws JSONException {
        List<File> files = RecordingMover.files(dir);
        List<RecordingGroups.Clip> clips = new ArrayList<>();
        for (File f : files) if (CLIP.matcher(f.getName()).matches()) clips.add(clipOf(f, false));
        return new JSONObject()
                .put("total", volume.getTotalSpace())
                .put("free", volume.getUsableSpace())
                .put("ours", RecordingMover.bytes(files))
                .put("count", RecordingGroups.of(clips).size())
                .put("dir", dir.getPath());
    }

    /** Newest first, one entry per recording (see RecordingGroups), and the space they use. */
    String listJson() {
        try {
            JSONArray list = new JSONArray();
            findUsb();
            File u = usb;
            long used = 0;
            for (File f : clips(targetDir())) used += f.length();
            List<RecordingGroups.Group> all = groups();
            // Each recording's trip (TripMedia): the page groups the list under them.
            List<TripMedia.Trip> spans = all.isEmpty() ? new ArrayList<>()
                    : TripRecorder.get(app).tripSpans(all.get(0).start());
            List<TripMedia.Trip> withVideo = new ArrayList<>();
            List<long[]> ranges = new ArrayList<>();
            for (int i = all.size() - 1; i >= 0; i--) {
                RecordingGroups.Group g = all.get(i);
                JSONObject o = new JSONObject()
                        .put("id", g.id())
                        .put("start", g.start())
                        .put("end", g.end())
                        .put("bytes", g.bytes())
                        .put("kept", g.kept())
                        .put("usb", u != null && g.clips.get(0).file.getPath().startsWith(u.getPath()))
                        .put("live", isLive(g, all));
                TripMedia.Trip t = TripMedia.tripFor(g.start(), g.end(), spans);
                if (t != null) {
                    o.put("trip", t.start);
                    if (!withVideo.contains(t)) withVideo.add(t);
                }
                ranges.add(new long[]{g.start(), g.end()});
                list.put(o);
            }
            // Which trips have video now (never "expired" from here: see syncTripVideo).
            TripRecorder.get(app).syncVideo(ranges, false);
            JSONArray trips = new JSONArray();
            for (TripMedia.Trip t : withVideo) {
                trips.put(new JSONObject()
                        .put("start", t.start)
                        .put("end", t.end)
                        .put("km", t.km)
                        .put("parked", t.parked())
                        .put("open", TripRecorder.get(app).isOpen(t))
                        .put("videoMs", TripMedia.covered(t, ranges)));
            }
            JSONObject o = new JSONObject()
                    .put("recordings", list)
                    .put("trips", trips)
                    .put("usedBytes", used)
                    .put("car", diskJson(carDir(), Environment.getExternalStorageDirectory()));
            // u is <stick>/Android/data/<app>/files/recordings; its parent exists, u may not yet.
            if (u != null) o.put("usb", diskJson(u, u.getParentFile()).put("label", usbLabel));
            return o.toString();
        } catch (JSONException e) {
            return "{\"recordings\":[]}";
        }
    }

    /** The files of one recording, in order; null when it is gone. */
    RecordingGroups.Group recording(String id) {
        if (DemoVideo.isId(id)) return DemoVideo.group(app, id);
        return RecordingGroups.find(groups(), id);
    }

    /**
     * Every clip of the trip that starts at {@code tripStart} (TripMedia: the trip each recording
     * overlaps most), oldest first, with the trip's span as {@code span[0..1]}. Empty: no video.
     */
    List<RecordingGroups.Clip> tripClips(long tripStart, long[] span) {
        List<RecordingGroups.Clip> out = new ArrayList<>();
        join(tripStart, (t, g) -> {
            if (t.start != tripStart) return;
            out.addAll(g.clips);
            span[0] = t.start;
            span[1] = t.end;
        });
        out.sort((a, b) -> Long.compare(a.start, b.start));
        return out;
    }

    /** Every trip's clips, by trip start, oldest first: {@link #tripClips} for all trips at once (UsbTripSite). */
    java.util.Map<Long, List<RecordingGroups.Clip>> clipsByTrip() {
        java.util.Map<Long, List<RecordingGroups.Clip>> out = new java.util.TreeMap<>();
        join(Long.MAX_VALUE, (t, g) -> {
            List<RecordingGroups.Clip> clips = out.get(t.start);
            if (clips == null) out.put(t.start, clips = new ArrayList<>());
            clips.addAll(g.clips);
        });
        for (List<RecordingGroups.Clip> clips : out.values()) clips.sort((a, b) -> Long.compare(a.start, b.start));
        return out;
    }

    private interface Joined {
        void add(TripMedia.Trip trip, RecordingGroups.Group group);
    }

    /** Each recording with the trip it overlaps most (TripMedia); trips read from the oldest recording, or {@code fromMs} if older. */
    private void join(long fromMs, Joined each) {
        List<RecordingGroups.Group> all = groups();
        if (all.isEmpty()) return;
        long from = fromMs;
        for (RecordingGroups.Group g : all) from = Math.min(from, g.start());
        List<TripMedia.Trip> spans = TripRecorder.get(app).tripSpans(from);
        for (RecordingGroups.Group g : all) {
            TripMedia.Trip t = TripMedia.tripFor(g.start(), g.end(), spans);
            if (t != null) each.add(t, g);
        }
    }

    /** The recordings' folder on the USB stick, or null with no stick in. */
    File usbDir() {
        return usb;
    }

    boolean recording() {
        return session != null;
    }

    /** False while a stick that has held recordings is out: what is listed may not be all there is. */
    boolean allRootsIn() {
        return usb != null || !prefs.getBoolean(PREF_USB_SEEN, false);
    }

    static File fileOf(RecordingGroups.Clip c) {
        return c.file;
    }

    /** Star / unstar a whole recording. Starring the one in progress keeps what is still to come too. */
    boolean keep(String id, boolean on) {
        List<RecordingGroups.Group> all = groups();
        RecordingGroups.Group g = RecordingGroups.find(all, id);
        if (g == null) return false;
        if (isLive(g, all)) keepSession = on;
        boolean ok = true;
        for (RecordingGroups.Clip c : g.clips) {
            if (c.kept != on) ok &= move(fileOf(c), on);
        }
        return ok;
    }

    /** Star or unstar one file, on the disk it is already on. */
    private static boolean move(File f, boolean keep) {
        File parent = f.getParentFile();
        File root = KEPT_DIR.equals(parent.getName()) ? parent.getParentFile() : parent;
        File dir = keep ? new File(root, KEPT_DIR) : root;
        if (!dir.isDirectory() && !dir.mkdirs()) return false;
        File tlm = sidecar(f);
        if (tlm.isFile()) tlm.renameTo(new File(dir, tlm.getName()));
        return f.renameTo(new File(dir, f.getName()));
    }

    /** A clip's telemetry (ClipTelemetry): {@code cam-X.mp4} -> {@code cam-X.tlm}, same folder. */
    static File sidecar(File clip) {
        return RecordingGroups.sidecar(clip);
    }

    boolean delete(String id) {
        RecordingGroups.Group g = recording(id);
        if (g == null) return false;
        boolean ok = true;
        for (RecordingGroups.Clip c : g.clips) {
            File f = fileOf(c);
            sidecar(f).delete();
            ok &= f.delete();
        }
        RecordingFrames.clear();
        syncTripVideo(true);
        return ok;
    }

    /**
     * trips.db keeps which trips had video, so a pruned trip still says so (TripStore.syncVideo).
     * {@code removed}: clips were just pruned or deleted, so a trip with none left lost its video.
     * Even then only with every disk in: once a USB stick has been used, a trip whose video is on
     * the stick must not read as expired while the stick is out.
     */
    private void syncTripVideo(boolean removed) {
        try {
            List<long[]> ranges = new ArrayList<>();
            for (RecordingGroups.Group g : groups()) ranges.add(new long[]{g.start(), g.end()});
            boolean allDisks = usb != null || !prefs.getBoolean(PREF_USB_SEEN, false);
            TripRecorder.get(app).syncVideo(ranges, removed && allDisks);
        } catch (RuntimeException e) {
            Log.w(TAG, "trip video sync failed", e);
        }
    }

    // ── files (rec thread) ──────────────────────────────────────────────────

    private void removeParts() {
        for (File root : roots()) {
            for (File dir : new File[] {root, new File(root, KEPT_DIR)}) {
                File[] parts = dir.listFiles((d, n) -> PART.matcher(n).matches() || TLM_PART.matcher(n).matches());
                if (parts == null) continue;
                for (File p : parts) {
                    if (p.delete()) Log.w(TAG, "removed unfinished " + p.getName());
                }
            }
        }
    }

    /** Oldest first: past the age limit, over the size limit, or the card running out. */
    private void prune() {
        File dir = targetDir(); // only the disk being recorded to; the other is left alone
        List<File> clips = clips(dir);
        clips.sort((a, b) -> a.getName().compareTo(b.getName()));
        long total = 0;
        for (File f : clips) total += f.length();
        long cap = maxMb <= 0 ? Long.MAX_VALUE : (long) maxMb * 1024 * 1024;
        long floor = maxMb <= 0 ? UNLIMITED_FREE_BYTES : MIN_FREE_BYTES;
        long now = System.currentTimeMillis();
        for (File f : clips) {
            boolean old = tooOld(startOf(f.getName()), now, maxDays);
            boolean over = total > cap;
            boolean full = dir.getUsableSpace() < floor;
            if (!old && !over && !full) break;
            long len = f.length();
            sidecar(f).delete();
            if (f.delete()) {
                total -= len;
                Log.w(TAG, "pruned " + f.getName() + (old ? " (age)" : over ? " (size)" : " (free space)"));
            }
        }
    }

    /** Pure. Past the age limit; never with no limit (maxDays 0). */
    static boolean tooOld(long clipStart, long now, int maxDays) {
        return maxDays > 0 && clipStart < now - maxDays * 24L * 3600_000L;
    }

    private static List<File> clips(File dir) {
        File[] files = dir.listFiles((d, n) -> CLIP.matcher(n).matches());
        return files == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(files));
    }

    private static long startOf(String name) {
        try {
            Date d = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).parse(name.substring(4, 19));
            return d != null ? d.getTime() : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static int pick(int v, int[] choices, int fallback) {
        for (int c : choices) if (c == v) return v;
        return fallback;
    }

    // ── one recording: codec + current segment ──────────────────────────────

    private final class Session {
        File dir;
        String quality;
        String codecLabel = "";
        MediaCodec codec;
        Surface input;
        volatile int handle;
        boolean attaching;
        boolean stopping;
        boolean finished;
        MediaFormat format;
        MediaMuxer muxer;
        int track = -1;
        File part;
        long segStartUs = -1;
        boolean syncRequested;
        long samples;

        /** Rec thread. A segment starts on a keyframe, so every file plays from its first frame. */
        void write(ByteBuffer buf, MediaCodec.BufferInfo info) {
            boolean key = (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0;
            boolean due = segStartUs >= 0 && info.presentationTimeUs - segStartUs >= SEGMENT_MS * 1000;
            if (due && !syncRequested) {
                Bundle b = new Bundle();
                b.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
                try {
                    codec.setParameters(b);
                } catch (Exception ignored) {}
                syncRequested = true;
            }
            if (key && (muxer == null || due)) {
                closeSegment();
                openSegment(info.presentationTimeUs);
            }
            if (muxer == null) return; // waiting for the first keyframe
            muxer.writeSampleData(track, buf, info);
            samples++;
        }

        private void openSegment(long ptsUs) {
            Date now = new Date();
            String name = "cam-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now) + ".mp4";
            File f = new File(dir, name + ".part");
            try {
                MediaMuxer m = new MediaMuxer(f.getPath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                track = m.addTrack(format);
                m.start();
                muxer = m;
                part = f;
                segStartUs = ptsUs;
                ClipTelemetry.get(app).open(new File(dir, sidecar(new File(name)).getName() + ".part"),
                        name, now.getTime());
                syncRequested = false;
                samples = 0;
            } catch (Exception e) {
                Log.w(TAG, "segment open failed", e);
                muxer = null;
                f.delete();
            }
        }

        void closeSegment() {
            MediaMuxer m = muxer;
            File f = part;
            muxer = null;
            part = null;
            if (m == null || f == null) return;
            boolean ok = samples > 0;
            try {
                m.stop();
            } catch (Exception e) {
                ok = false;
            }
            try {
                m.release();
            } catch (Exception ignored) {}
            String done = f.getName().substring(0, f.getName().length() - ".part".length());
            File clip = new File(f.getParentFile(), done);
            if (ok && f.renameTo(clip)) {
                segments++;
                File into = keepSession ? new File(dir, KEPT_DIR) : dir;
                if (keepSession) move(clip, true);
                ClipTelemetry.get(app).close(new File(into, sidecar(clip).getName()));
            } else {
                f.delete();
                ClipTelemetry.get(app).close(null);
            }
            prune();
            syncTripVideo(true);
        }

        /** Rec thread, once: the end of the stream, or the timeout after asking for it. */
        void finish() {
            if (finished) return;
            finished = true;
            closeSegment();
            release();
        }

        void release() {
            try {
                if (codec != null) codec.stop();
            } catch (Exception ignored) {}
            try {
                if (codec != null) codec.release();
            } catch (Exception ignored) {}
            codec = null;
            if (input != null) input.release();
            input = null;
        }
    }

    private final class Callback extends MediaCodec.Callback {
        private final Session s;

        Callback(Session s) {
            this.s = s;
        }

        @Override
        public void onInputBufferAvailable(MediaCodec codec, int index) {
            // Surface input: never called.
        }

        @Override
        public void onOutputBufferAvailable(MediaCodec codec, int index, MediaCodec.BufferInfo info) {
            if (s.finished) return;
            try {
                ByteBuffer buf = codec.getOutputBuffer(index);
                boolean config = (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0;
                if (buf != null && !config && info.size > 0 && s.format != null) {
                    buf.position(info.offset);
                    buf.limit(info.offset + info.size);
                    s.write(buf, info);
                }
                codec.releaseOutputBuffer(index, false);
            } catch (Exception e) {
                Log.w(TAG, "encoder output failed", e);
            }
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) s.finish();
        }

        @Override
        public void onError(MediaCodec codec, MediaCodec.CodecException e) {
            Log.w(TAG, "encoder error", e);
            s.finish();
            main.post(() -> {
                if (session == s) {
                    session = null;
                    ImpulseHubClient h = hub;
                    if (h != null && s.handle > 0) h.detach(s.handle);
                    s.handle = 0;
                    error = "encoder";
                    main.postDelayed(CameraRecorder.this::sync, RETRY_MS);
                }
            });
        }

        @Override
        public void onOutputFormatChanged(MediaCodec codec, MediaFormat format) {
            s.format = format;
        }
    }
}
