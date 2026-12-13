package com.havalh6.viewer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Copies the trips the driver chose to the driver's own Google Drive (DriveClient). Nothing goes
 * through a server of ours, nothing is sent unasked, and the video in the car stays.
 *
 * <p>Sends only in P, only when the camera is not recording, and only over a Wi-Fi the driver
 * approved: never the car's own mobile data. Anything in the way just holds the queue; an upload
 * goes on where it stopped, after a restart too.
 *
 * <p>The refresh token, the approved networks and the queue stay in this app's private storage.
 * The page gets only what it shows ({@link #putState}).
 */
final class CloudCopy {
    private static final String TAG = "H6Cloud";
    private static final String FOLDER = "Impulse";
    private static final long TICK_S = 5;
    private static final long RETRY_MIN_MS = 30_000;
    private static final long RETRY_MAX_MS = 10 * 60_000;
    private static final int SENT_KEPT = 300;

    private static CloudCopy instance;

    private final Context app;
    private final SharedPreferences prefs;
    private final DriveClient drive = new DriveClient(BuildConfig.DRIVE_CLIENT_ID, BuildConfig.DRIVE_CLIENT_SECRET);
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "h6-cloud");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    /** Guarded by this: the trips to send, in order, and the ids of those already sent. */
    private final List<DriveUpload.Job> queue = new ArrayList<>();
    private JSONObject sent = new JSONObject();
    /** How this session's trips ended, for the page: "sent", or "gone" when the video is no longer in the car. */
    private JSONObject ended = new JSONObject();

    private volatile String refresh;
    /** "pick" or "google" while the driver is connecting; "" otherwise. */
    private volatile String login = "";
    private volatile DriveClient.Login code;
    private volatile String error = "";
    /** What holds a non-empty queue: "wifi" (ask), "nowifi", "expired", "full", "recording", "driving" or "". */
    private volatile String held = "";
    private volatile long sendingTrip;
    private volatile long done;
    private volatile long total;
    private volatile String ssid = "";
    private volatile String onceSsid = "";
    /** Signing out or giving up the queue ends an upload under way. */
    private volatile int era;

    // Worker thread only.
    private String access;
    private long accessUntil;
    private long nextPollAt;
    private long codeUntil;
    private long nextTryAt;
    private long retryMs = RETRY_MIN_MS;

    static synchronized CloudCopy get(Context c) {
        if (instance == null) instance = new CloudCopy(c.getApplicationContext());
        return instance;
    }

    private CloudCopy(Context app) {
        this.app = app;
        prefs = app.getSharedPreferences("h6_cloud", Context.MODE_PRIVATE);
        refresh = prefs.getString("refresh", null);
        try {
            sent = new JSONObject(prefs.getString("sent", "{}"));
            JSONArray a = new JSONArray(prefs.getString("queue", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                DriveUpload.Job j = new DriveUpload.Job(o.getLong("trip"), o.getLong("at"));
                j.part = o.optInt("part");
                j.session = o.isNull("session") ? null : o.optString("session", null);
                j.signature = o.optLong("signature");
                queue.add(j);
            }
        } catch (JSONException e) {
            Log.w(TAG, "stored queue unreadable");
        }
        worker.scheduleWithFixedDelay(this::tick, TICK_S, TICK_S, TimeUnit.SECONDS);
    }

    // ── the page ────────────────────────────────────────────────────────────

    /** The recorder's state carries these. Read every 500 ms: memory only. */
    void putState(JSONObject o) throws JSONException {
        String phase = phase();
        DriveClient.Login l = code;
        o.put("cloud", phase).put("cloudError", error);
        if (refresh != null) o.put("cloudProvider", "gdrive");
        if ("google".equals(phase) && l != null) {
            o.put("cloudCode", l.userCode).put("cloudHost", l.url.replaceFirst("^https?://(www\\.)?", ""));
        }
        if ("wifi".equals(phase)) o.put("cloudSsid", ssid);
        if ("sending".equals(phase)) o.put("cloudDone", done).put("cloudTotal", total);
        if ("ready".equals(phase)) o.put("cloudWait", held);
        JSONObject trips;
        synchronized (this) {
            trips = new JSONObject(ended.toString());
            o.put("cloudPending", queue.size());
            for (DriveUpload.Job j : queue) trips.put(Long.toString(j.trip), j.trip == sendingTrip ? "sending" : "queued");
        }
        o.put("cloudTrips", trips);
    }

    private String phase() {
        if (!login.isEmpty()) return login;
        if (refresh == null) return "off";
        if ("expired".equals(held) || "full".equals(held)) return held;
        if (sendingTrip != 0) return "sending";
        if (pending() && ("wifi".equals(held) || "nowifi".equals(held))) return held;
        return "ready";
    }

    private synchronized boolean pending() {
        return !queue.isEmpty();
    }

    /** A button of the page's cloud panel. */
    void act(String action) {
        if (action == null) return;
        switch (action) {
            case "connect":
                error = "";
                if (refresh == null) {
                    login = "pick";
                } else {
                    // Connected already: a tap tries again, and asks again about a network once refused.
                    if (!ssid.isEmpty()) setNetwork("denied", ssid, false);
                    if ("full".equals(held)) held = "";
                    soon();
                }
                break;
            case "google":
                error = "";
                if (BuildConfig.DRIVE_CLIENT_ID.isEmpty()) {
                    login = "pick";
                    error = "nokey-gdrive";
                    break;
                }
                code = null;
                login = "google";
                worker.execute(this::startLogin);
                break;
            case "dropbox":
                login = "pick";
                error = "nokey-dropbox";
                break;
            case "cancel":
                login = "";
                code = null;
                error = "";
                break;
            case "disconnect":
                disconnect();
                break;
            case "wifi-save":
                setNetwork("allowed", ssid, true);
                soon();
                break;
            case "wifi-once":
                onceSsid = ssid;
                soon();
                break;
            case "wifi-never":
                setNetwork("denied", ssid, true);
                soon();
                break;
            default:
        }
    }

    /**
     * Queues the chosen trips: {"state": "queued", "trips": [...]}, "none" when none was given (no
     * video), "off" when no account is connected.
     */
    String send(List<Long> starts) {
        if (starts.isEmpty()) return "{\"state\":\"none\"}";
        if (refresh == null) return "{\"state\":\"off\"}";
        synchronized (this) {
            for (long start : starts) {
                boolean there = false;
                for (DriveUpload.Job j : queue) there |= j.trip == start;
                ended.remove(Long.toString(start));
                if (!there) queue.add(new DriveUpload.Job(start, System.currentTimeMillis()));
            }
            saveQueue();
        }
        soon();
        return "{\"state\":\"queued\",\"trips\":" + new JSONArray(starts) + "}";
    }

    private void disconnect() {
        String old = refresh;
        era++;
        refresh = null;
        login = "";
        code = null;
        error = "";
        held = "";
        synchronized (this) {
            queue.clear();
            sent = new JSONObject();
            ended = new JSONObject();
        }
        prefs.edit().clear().apply();
        worker.execute(() -> {
            access = null;
            if (old == null) return;
            try {
                drive.revoke(CloudCopy::anyNetwork, old);
            } catch (IOException e) {
                Log.w(TAG, "revoke: " + e.getMessage());
            }
        });
    }

    // ── the worker ──────────────────────────────────────────────────────────

    private void soon() {
        worker.execute(() -> {
            nextTryAt = 0;
            tick();
        });
    }

    private void tick() {
        try {
            if ("google".equals(login) && code != null) pollLogin();
            else if (refresh != null && pending()) work();
            else if (!"expired".equals(held) && !"full".equals(held)) held = "";
        } catch (RuntimeException e) {
            // A periodic task that throws is never run again.
            Log.w(TAG, "tick", e);
            later();
        }
    }

    private void startLogin() {
        try {
            DriveClient.Login l = drive.startLogin(CloudCopy::anyNetwork);
            if (!"google".equals(login)) return;
            codeUntil = SystemClock.elapsedRealtime() + l.expiresInS * 1000;
            nextPollAt = SystemClock.elapsedRealtime() + l.intervalS * 1000;
            code = l;
        } catch (DriveClient.Refused e) {
            fail("rejected", e);
        } catch (IOException e) {
            fail("network", e);
        }
    }

    private void pollLogin() {
        DriveClient.Login l = code;
        long now = SystemClock.elapsedRealtime();
        if (l == null || now < nextPollAt) return;
        if (now > codeUntil) {
            fail("expired", null);
            return;
        }
        nextPollAt = now + l.intervalS * 1000;
        try {
            DriveClient.Tokens t = drive.finishLogin(CloudCopy::anyNetwork, l.deviceCode);
            // Cancelled while Google was answering: do not keep an access nobody asked for any more.
            if (!"google".equals(login) || code != l) {
                drive.revoke(CloudCopy::anyNetwork, t.refresh);
                return;
            }
            prefs.edit().putString("refresh", t.refresh).apply();
            refresh = t.refresh;
            took(t);
            code = null;
            error = "";
            held = "";
            login = "";
            nextTryAt = 0;
            Log.w(TAG, "connected");
        } catch (DriveClient.Refused e) {
            if ("authorization_pending".equals(e.reason)) return;
            if ("slow_down".equals(e.reason)) l.intervalS += 5;
            else fail("access_denied".equals(e.reason) ? "denied" : "expired_token".equals(e.reason) ? "expired" : "rejected", e);
        } catch (IOException e) {
            // A dropped network while the driver types: the code is still good, ask again.
            Log.w(TAG, "login poll: " + e.getMessage());
        }
    }

    private void fail(String why, IOException e) {
        if (!"google".equals(login)) return;
        Log.w(TAG, "login " + why + (e == null ? "" : ": " + e.getMessage()));
        code = null;
        error = why;
        login = "pick";
    }

    private void took(DriveClient.Tokens t) {
        access = t.access;
        accessUntil = SystemClock.elapsedRealtime() + Math.max(60, t.expiresInS - 120) * 1000;
    }

    private void work() {
        if ("expired".equals(held) || "full".equals(held)) return;
        Network wifi = network();
        if (wifi == null) return;
        held = holding();
        if (!held.isEmpty() || SystemClock.elapsedRealtime() < nextTryAt) return;
        DriveUpload.Job job;
        synchronized (this) {
            if (queue.isEmpty()) return;
            job = queue.get(0);
        }
        int mine = era;
        DriveClient.Net net = url -> (HttpURLConnection) wifi.openConnection(url);
        try {
            if (access == null || SystemClock.elapsedRealtime() > accessUntil) took(drive.refresh(net, refresh));
            String id = sendTrip(net, job, mine);
            synchronized (this) {
                if (mine != era) return;
                queue.remove(job);
                if (id != null) remember(job.trip, id);
                end(job.trip, id == null ? "gone" : "sent");
                saveQueue();
            }
            retryMs = RETRY_MIN_MS;
            Log.w(TAG, id == null ? "trip has no video left" : "trip sent");
        } catch (DriveUpload.Paused e) {
            Log.w(TAG, "paused");
        } catch (DriveClient.Refused e) {
            if (mine == era) refused(e, job);
        } catch (IOException e) {
            Log.w(TAG, "upload: " + e.getMessage());
            // To the back: one trip on a stick that is out must not hold up the rest.
            synchronized (this) {
                if (mine == era && queue.remove(job)) {
                    queue.add(job);
                    saveQueue();
                }
            }
            later();
        } finally {
            sendingTrip = 0;
        }
    }

    private void refused(DriveClient.Refused e, DriveUpload.Job job) {
        Log.w(TAG, "upload: " + e.getMessage());
        if ("invalid_grant".equals(e.reason)) {
            access = null;
            held = "expired";
        } else if ("storageQuotaExceeded".equals(e.reason)) {
            held = "full";
        } else {
            if (e.code == 401) access = null;
            // Our folder may have been deleted, or the upload forgotten: both are made again.
            if (e.code == 404 || e.code == 410) {
                prefs.edit().remove("folder").apply();
                job.session = null;
                synchronized (this) {
                    saveQueue();
                }
            }
            later();
        }
    }

    private void later() {
        nextTryAt = SystemClock.elapsedRealtime() + retryMs;
        retryMs = Math.min(RETRY_MAX_MS, retryMs * 2);
    }

    /** The trip's last file in the Drive; null when its video is gone from the car. */
    private String sendTrip(DriveClient.Net net, DriveUpload.Job job, int mine) throws IOException {
        String before;
        synchronized (this) {
            before = sent.optString(Long.toString(job.trip), "");
        }
        // Asked for again: only if the driver deleted it there.
        if (!before.isEmpty() && job.session == null && job.part == 0 && drive.exists(net, access, before)) return before;
        TripExportSite.Trip trip = TripRecorder.get(app).tripVideo(job.trip, job.askedAt);
        if (trip == null) return null;
        List<TripExportSite.Video> videos = TripExportSite.videosOf(trip);
        if (videos.isEmpty()) return null;
        String folder = prefs.getString("folder", null);
        if (folder == null) {
            folder = drive.folder(net, access, FOLDER);
            prefs.edit().putString("folder", folder).apply();
        }
        done = 0;
        long sum = 0;
        for (TripExportSite.Video v : videos) sum += v.length();
        total = sum;
        sendingTrip = job.trip;
        return DriveUpload.send(drive, net, access, folder, videos, job, new DriveUpload.Host() {
            @Override
            public boolean go() {
                return mine == era && holding().isEmpty();
            }

            @Override
            public void progress(long at, long of) {
                done = at;
                total = of;
            }

            @Override
            public void save() {
                synchronized (CloudCopy.this) {
                    if (mine == era) saveQueue();
                }
            }
        });
    }

    /** "driving", "recording" or "": the camera and the drive come first. */
    private String holding() {
        if (!TripRecorder.inPark()) return "driving";
        return CameraRecorder.get(app).recording() ? "recording" : "";
    }

    // ── networks ────────────────────────────────────────────────────────────

    /** Signing in is a few hundred bytes: whatever network the unit has. */
    private static HttpURLConnection anyNetwork(java.net.URL url) throws IOException {
        return (HttpURLConnection) url.openConnection();
    }

    /** The joined Wi-Fi, if the driver approved it; else null and {@link #held} says why. */
    private Network network() {
        Network n = joinedWifi();
        String name = n == null ? "" : joinedName();
        ssid = name;
        if (n == null || name.isEmpty() || networks("denied").contains(name)) held = "nowifi";
        else if (!name.equals(onceSsid) && !networks("allowed").contains(name)) held = "wifi";
        else return n;
        return null;
    }

    private Network joinedWifi() {
        ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return null;
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return n;
        }
        return null;
    }

    @SuppressWarnings("deprecation")
    private String joinedName() {
        WifiManager wm = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
        WifiInfo info = wm == null ? null : wm.getConnectionInfo();
        String s = info == null ? null : info.getSSID();
        // Without the location grant Android hides the name; an unnamed network cannot be approved.
        if (s == null || s.equals("<unknown ssid>")) return "";
        return s.length() > 1 && s.startsWith("\"") && s.endsWith("\"") ? s.substring(1, s.length() - 1) : s;
    }

    private Set<String> networks(String key) {
        return prefs.getStringSet(key, new HashSet<>());
    }

    private void setNetwork(String key, String name, boolean on) {
        if (name.isEmpty()) return;
        Set<String> s = new HashSet<>(networks(key));
        if (on ? s.add(name) : s.remove(name)) prefs.edit().putStringSet(key, s).apply();
    }

    // ── storage (guarded by this) ───────────────────────────────────────────

    private void end(long trip, String how) {
        try {
            ended.put(Long.toString(trip), how);
        } catch (JSONException ignored) {
        }
    }

    private void remember(long trip, String id) {
        try {
            sent.put(Long.toString(trip), id);
            while (sent.length() > SENT_KEPT) {
                // Keys are start times: the smallest is the oldest trip.
                String oldest = null;
                for (java.util.Iterator<String> it = sent.keys(); it.hasNext(); ) {
                    String k = it.next();
                    if (oldest == null || k.compareTo(oldest) < 0) oldest = k;
                }
                sent.remove(oldest);
            }
            prefs.edit().putString("sent", sent.toString()).apply();
        } catch (JSONException ignored) {
        }
    }

    private void saveQueue() {
        JSONArray a = new JSONArray();
        try {
            for (DriveUpload.Job j : queue) {
                a.put(new JSONObject().put("trip", j.trip).put("at", j.askedAt).put("part", j.part)
                        .put("session", j.session == null ? JSONObject.NULL : j.session).put("signature", j.signature));
            }
        } catch (JSONException ignored) {
        }
        prefs.edit().putString("queue", a.toString()).apply();
    }
}
