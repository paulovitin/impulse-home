package com.havalh6.viewer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Copies trips to the driver's own Google Drive or Dropbox (CloudStore): the ones the driver sends,
 * or every new one with video when "Todas" is on. No video goes through a server of ours, and the
 * video in the car stays.
 *
 * <p>Sends only in P, only when the camera is not recording, and only over the Wi-Fi the unit has
 * joined, unless that is metered (a phone's hotspot usually is): never the car's own mobile data.
 * Anything in the way just holds the queue; an upload goes on where it stopped, after a restart too.
 *
 * <p>The refresh token and the queue stay in this app's private storage. The page gets only what it
 * shows ({@link #putState}).
 */
final class CloudCopy {
    private static final String TAG = "H6Cloud";
    private static final String FOLDER = "Impulse";
    private static final long TICK_S = 5;
    private static final long LOGIN_POLL_S = 2;
    private static final long AUTO_MS = 60_000;
    private static final long RETRY_MIN_MS = 30_000;
    private static final long RETRY_MAX_MS = 10 * 60_000;
    private static final int SENT_KEPT = 300;

    private static CloudCopy instance;

    private final Context app;
    private final SharedPreferences prefs;
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "h6-cloud");
        t.setPriority(Thread.MIN_PRIORITY);
        return t;
    });

    /** Guarded by this: the trips to send, in order, and the ids of those already sent. */
    private final List<CloudUpload.Job> queue = new ArrayList<>();
    private JSONObject sent = new JSONObject();
    /** How this session's trips ended, for the page: "sent", or "gone" when the video is no longer in the car. Earlier ones: {@link #sent}. */
    private JSONObject ended = new JSONObject();

    private volatile String refresh;
    /** "gdrive" or "dropbox": whose {@link #refresh} is, or who is being signed in to. */
    private volatile String provider;
    private volatile String account;
    /** Signed in with Google's short code: its client renews the access, and no other can. */
    private volatile boolean byCode;
    /** Trips that ended after this are sent unasked; 0: only the ones the driver sends. */
    private volatile long autoFrom;
    /** "pick" or "login" while the driver is connecting; "" otherwise. */
    private volatile String login = "";
    /** The sign-in under way: a CloudLogin or a DriveClient.Device. */
    private volatile Object code;
    /** The short code to type, if the phone's page asks for it. */
    private volatile String codeText = "";
    private volatile String codeQr = "";
    private volatile int codeQrSize;
    private volatile String error = "";
    /** What holds a non-empty queue: "nowifi", "expired", "full", "recording", "driving" or "". */
    private volatile String held = "";
    private volatile long sendingTrip;
    private volatile long done;
    private volatile long total;
    /** Signing out or giving up the queue ends an upload under way. */
    private volatile int era;

    // Worker thread only.
    private String access;
    private long accessUntil;
    private long codeUntil;
    private long nextAutoAt;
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
        provider = prefs.getString("provider", "gdrive");
        account = prefs.getString("account", "");
        autoFrom = prefs.getLong("autoFrom", 0);
        byCode = prefs.getBoolean("byCode", false);
        if (prefs.contains("wifiMode")) adopt();
        try {
            sent = new JSONObject(prefs.getString("sent", "{}"));
            JSONArray a = new JSONArray(prefs.getString("queue", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                CloudUpload.Job j = new CloudUpload.Job(o.getLong("trip"), o.getLong("at"));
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

    /**
     * An account connected by the clip-by-clip copy that came before this one (be426ce): Google's
     * goes on, with every new trip sent as it did. Dropbox's lacks permissions this needs: sign in again.
     */
    private void adopt() {
        SharedPreferences.Editor e = prefs.edit().remove("wifiMode").remove("wifiId").remove("access").remove("accessUntil");
        if ("gdrive".equals(provider) && refresh != null && !refresh.isEmpty()) {
            byCode = true;
            autoFrom = System.currentTimeMillis();
            e.putBoolean("byCode", true).putLong("autoFrom", autoFrom);
        } else {
            refresh = null;
            provider = "gdrive";
            account = "";
            e.remove("refresh").remove("provider").remove("account").remove("folder");
        }
        e.apply();
    }

    // ── the page ────────────────────────────────────────────────────────────

    /** The recorder's state carries these. Read every 500 ms: memory only. */
    void putState(JSONObject o) throws JSONException {
        String phase = phase();
        o.put("cloudGoogleCan", can("gdrive")).put("cloudDropboxCan", can("dropbox"));
        o.put("cloud", phase).put("cloudError", error).put("cloudAuto", autoFrom > 0);
        if (refresh != null || !login.isEmpty()) o.put("cloudProvider", provider);
        if (refresh != null) o.put("cloudOn", true).put("cloudAccount", account);
        if ("login".equals(phase)) o.put("cloudQr", codeQr).put("cloudQrSize", codeQrSize).put("cloudCode", codeText);
        if ("sending".equals(phase)) o.put("cloudDone", done).put("cloudTotal", total);
        if ("ready".equals(phase)) o.put("cloudWait", held);
        JSONObject trips;
        synchronized (this) {
            trips = new JSONObject();
            for (java.util.Iterator<String> it = sent.keys(); it.hasNext(); ) trips.put(it.next(), "sent");
            for (java.util.Iterator<String> it = ended.keys(); it.hasNext(); ) {
                String k = it.next();
                trips.put(k, ended.getString(k));
            }
            o.put("cloudPending", queue.size());
            for (CloudUpload.Job j : queue) trips.put(Long.toString(j.trip), j.trip == sendingTrip ? "sending" : "queued");
        }
        o.put("cloudTrips", trips);
    }

    private String phase() {
        if (!login.isEmpty()) return login;
        if (refresh == null) return "off";
        if ("expired".equals(held) || "full".equals(held)) return held;
        if (sendingTrip != 0) return "sending";
        if (pending() && "nowifi".equals(held)) return held;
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
                    // Connected already: a tap tries again.
                    if ("full".equals(held)) held = "";
                    soon();
                }
                break;
            case "google":
                startLogin("gdrive");
                break;
            case "dropbox":
                startLogin("dropbox");
                break;
            case "auto-on":
                setAuto(System.currentTimeMillis());
                break;
            case "auto-off":
                setAuto(0);
                break;
            case "cancel":
                login = "";
                code = null;
                error = "";
                // Back to the account that was there, if signing in again was given up.
                provider = prefs.getString("provider", "gdrive");
                byCode = prefs.getBoolean("byCode", false);
                // Dados asks for "all" before the account is there (recCloudGoogle).
                if (refresh == null) setAuto(0);
                break;
            case "disconnect":
                disconnect();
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
        add(starts);
        soon();
        return "{\"state\":\"queued\",\"trips\":" + new JSONArray(starts) + "}";
    }

    private void add(List<Long> starts) {
        synchronized (this) {
            for (long start : starts) {
                boolean there = false;
                for (CloudUpload.Job j : queue) there |= j.trip == start;
                ended.remove(Long.toString(start));
                if (!there) queue.add(new CloudUpload.Job(start, System.currentTimeMillis()));
            }
            saveQueue();
        }
    }

    private void setAuto(long from) {
        autoFrom = from;
        prefs.edit().putLong("autoFrom", from).apply();
        soon();
    }

    private void disconnect() {
        String old = refresh;
        CloudStore from = store();
        era++;
        refresh = null;
        login = "";
        code = null;
        error = "";
        held = "";
        account = "";
        autoFrom = 0;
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
                from.revoke(CloudCopy::anyNetwork, old);
            } catch (IOException e) {
                Log.w(TAG, "revoke: " + e.getMessage());
            }
        });
    }

    private CloudStore store() {
        if ("dropbox".equals(provider)) return new DropboxClient(BuildConfig.DROPBOX_APP_KEY, BuildConfig.DROPBOX_APP_SECRET);
        return byCode ? tvDrive() : new DriveClient(BuildConfig.DRIVE_CLIENT_ID, BuildConfig.DRIVE_CLIENT_SECRET);
    }

    private static DriveClient tvDrive() {
        return new DriveClient(BuildConfig.DRIVE_TV_CLIENT_ID, BuildConfig.DRIVE_TV_CLIENT_SECRET);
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
            if (!login.isEmpty()) return;
            if (refresh != null && autoFrom > 0) addNew();
            if (refresh != null && pending()) work();
            else if (!"expired".equals(held) && !"full".equals(held)) held = "";
        } catch (RuntimeException e) {
            // A periodic task that throws is never run again.
            Log.w(TAG, "tick", e);
            later();
        }
    }

    /** This build has the keys to sign in there (local.properties; see trips-and-recordings.md, step 11). */
    private static boolean can(String who) {
        if ("gdrive".equals(who) && !BuildConfig.DRIVE_TV_CLIENT_ID.isEmpty()) return true;
        return !BuildConfig.CLOUD_RELAY_URL.isEmpty()
                && !("dropbox".equals(who) ? BuildConfig.DROPBOX_APP_KEY : BuildConfig.DRIVE_CLIENT_ID).isEmpty();
    }

    private void startLogin(String who) {
        provider = who;
        error = "";
        login = "pick";
        code = null;
        codeQr = "";
        codeText = "";
        byCode = false;
        if (!BuildConfig.CLOUD_RELAY_URL.isEmpty() && !store().id.isEmpty()) {
            CloudLogin l = new CloudLogin(BuildConfig.CLOUD_RELAY_URL, who);
            show(l, l.url, CloudLogin.TTL_MS);
            login = "login";
            worker.schedule(() -> pollLogin(l), LOGIN_POLL_S, TimeUnit.SECONDS);
        } else if ("gdrive".equals(who) && !BuildConfig.DRIVE_TV_CLIENT_ID.isEmpty()) {
            byCode = true;
            login = "login";
            Object mine = new Object();
            code = mine;
            worker.execute(() -> startDevice(mine));
        } else {
            error = "nokey-" + who;
        }
    }

    private void show(Object l, String url, long ms) {
        io.nayuki.qrcodegen.QrCode qr = io.nayuki.qrcodegen.QrCode.encodeText(url, io.nayuki.qrcodegen.QrCode.Ecc.LOW);
        codeQr = TripExport.qrSvgPath(qr);
        codeQrSize = qr.size + 8;
        codeUntil = SystemClock.elapsedRealtime() + ms;
        code = l;
    }

    private void startDevice(Object mine) {
        if (!current(mine)) return;
        try {
            DriveClient.Device d = tvDrive().startDevice(CloudCopy::anyNetwork);
            if (!current(mine)) return;
            codeText = d.userCode;
            show(d, d.url, d.expiresInS * 1000);
            worker.schedule(() -> pollDevice(d), d.intervalS, TimeUnit.SECONDS);
        } catch (IOException e) {
            if (current(mine)) fail(e instanceof CloudStore.Refused ? "rejected" : "network", e);
        }
    }

    private void pollDevice(DriveClient.Device d) {
        if (!current(d)) return;
        if (SystemClock.elapsedRealtime() > codeUntil) {
            fail("expired", null);
            return;
        }
        try {
            signedIn(d, tvDrive().finishDevice(CloudCopy::anyNetwork, d.code));
            return;
        } catch (CloudStore.Refused e) {
            error = "";
            if ("slow_down".equals(e.reason)) {
                d.intervalS += 5;
            } else if (!"authorization_pending".equals(e.reason) && e.code < 500) {
                fail("access_denied".equals(e.reason) ? "denied" : "expired_token".equals(e.reason) ? "expired" : "rejected", e);
                return;
            }
        } catch (IOException e) {
            if (current(d)) error = "network";
        }
        worker.schedule(() -> pollDevice(d), d.intervalS, TimeUnit.SECONDS);
    }

    private boolean current(Object l) {
        return code == l && "login".equals(login);
    }

    private void pollLogin(CloudLogin l) {
        if (!current(l)) return;
        if (SystemClock.elapsedRealtime() > codeUntil) {
            fail("expired", null);
            return;
        }
        try {
            String c = l.take(CloudCopy::anyNetwork);
            if (!current(l)) return;
            error = "";
            if (c != null) {
                connected(l, c);
                return;
            }
        } catch (CloudStore.Refused e) {
            // 5xx: the relay's bad moment, not an answer.
            if (e.code < 500) {
                fail("denied".equals(e.reason) ? "denied" : "rejected", e);
                return;
            }
        } catch (IOException e) {
            if (current(l)) error = "network";
        } catch (RuntimeException e) {
            fail("rejected", null);
            return;
        }
        worker.schedule(() -> pollLogin(l), LOGIN_POLL_S, TimeUnit.SECONDS);
    }

    private void connected(CloudLogin l, String c) throws IOException {
        CloudStore.Tokens t;
        try {
            t = store().exchange(CloudCopy::anyNetwork, l, c);
        } catch (IOException e) {
            // The code is spent either way: a new QR, not more waiting.
            fail(e instanceof CloudStore.Refused ? "rejected" : "network", e);
            return;
        }
        signedIn(l, t);
    }

    private void signedIn(Object l, CloudStore.Tokens t) throws IOException {
        CloudStore s = store();
        // Cancelled while the service was answering: do not keep an access nobody asked for any more.
        if (!current(l)) {
            s.revoke(CloudCopy::anyNetwork, t.refresh);
            return;
        }
        String mail = "";
        try {
            mail = s.account(CloudCopy::anyNetwork, t.access);
        } catch (IOException e) {
            Log.w(TAG, "account: " + e.getMessage());
        }
        // Another account knows nothing of the old one's folder and files.
        boolean other = !provider.equals(prefs.getString("provider", provider)) || !mail.equals(prefs.getString("account", mail));
        synchronized (this) {
            if (other) {
                sent = new JSONObject();
                for (CloudUpload.Job j : queue) {
                    j.session = null;
                    j.part = 0;
                }
                saveQueue();
            }
        }
        SharedPreferences.Editor e = prefs.edit();
        if (other) e.remove("folder").remove("sent");
        e.putBoolean("byCode", byCode).putString("refresh", t.refresh).putString("provider", provider).putString("account", mail).apply();
        account = mail;
        refresh = t.refresh;
        took(t);
        code = null;
        held = "";
        login = "";
        nextTryAt = 0;
        Log.w(TAG, "connected");
    }

    private void fail(String why, IOException e) {
        if (!"login".equals(login)) return;
        Log.w(TAG, "login " + why + (e == null ? "" : ": " + e.getMessage()));
        code = null;
        error = why;
        login = "pick";
    }

    /** "Todas": each finished trip with video that ended since it was switched on, once. */
    private void addNew() {
        long now = SystemClock.elapsedRealtime();
        if (now < nextAutoAt || !holding().isEmpty()) return;
        nextAutoAt = now + AUTO_MS;
        List<Long> found = new ArrayList<>();
        try {
            JSONArray trips = new JSONObject(CameraRecorder.get(app).listJson()).optJSONArray("trips");
            for (int i = 0; trips != null && i < trips.length(); i++) {
                JSONObject t = trips.getJSONObject(i);
                if (t.optBoolean("open") || t.optBoolean("parked") || t.getLong("end") < autoFrom) continue;
                String start = Long.toString(t.getLong("start"));
                synchronized (this) {
                    if (!sent.has(start) && !ended.has(start)) found.add(t.getLong("start"));
                }
            }
        } catch (JSONException e) {
            Log.w(TAG, "trips unreadable");
        }
        if (!found.isEmpty()) add(found);
    }

    private void took(CloudStore.Tokens t) {
        access = t.access;
        accessUntil = SystemClock.elapsedRealtime() + Math.max(60, t.expiresInS - 120) * 1000;
    }

    private void work() {
        if ("expired".equals(held) || "full".equals(held)) return;
        Network wifi = joinedWifi();
        if (wifi == null) {
            held = "nowifi";
            return;
        }
        held = holding();
        if (!held.isEmpty() || SystemClock.elapsedRealtime() < nextTryAt) return;
        CloudUpload.Job job;
        synchronized (this) {
            if (queue.isEmpty()) return;
            job = queue.get(0);
        }
        int mine = era;
        CloudStore drive = store();
        CloudStore.Net net = url -> (HttpURLConnection) wifi.openConnection(url);
        try {
            if (access == null || SystemClock.elapsedRealtime() > accessUntil) took(drive.refresh(net, refresh));
            String id = sendTrip(drive, net, job, mine);
            synchronized (this) {
                if (mine != era) return;
                queue.remove(job);
                if (id != null) remember(job.trip, id);
                end(job.trip, id == null ? "gone" : "sent");
                saveQueue();
            }
            retryMs = RETRY_MIN_MS;
            Log.w(TAG, id == null ? "trip has no video left" : "trip sent");
        } catch (CloudUpload.Paused e) {
            Log.w(TAG, "paused");
        } catch (CloudStore.Refused e) {
            if (mine == era) refused(drive, e, job);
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

    private void refused(CloudStore drive, CloudStore.Refused e, CloudUpload.Job job) {
        Log.w(TAG, "upload: " + e.getMessage());
        if ("invalid_grant".equals(e.reason)) {
            access = null;
            held = "expired";
        } else if (drive.isFull(e)) {
            held = "full";
        } else {
            if (e.code == 401) access = null;
            // Our folder may have been deleted, or the upload forgotten: both are made again.
            if (e.code == 404 || e.code == 409 || e.code == 410) {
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
    private String sendTrip(CloudStore drive, CloudStore.Net net, CloudUpload.Job job, int mine) throws IOException {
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
        return CloudUpload.send(drive, net, access, folder, videos, job, new CloudUpload.Host() {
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

    /** The joined Wi-Fi that costs nothing to use; null when there is none. */
    private Network joinedWifi() {
        ConnectivityManager cm = (ConnectivityManager) app.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return null;
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities c = cm.getNetworkCapabilities(n);
            if (c != null && c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                    && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) return n;
        }
        return null;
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
            for (CloudUpload.Job j : queue) {
                a.put(new JSONObject().put("trip", j.trip).put("at", j.askedAt).put("part", j.part)
                        .put("session", j.session == null ? JSONObject.NULL : j.session).put("signature", j.signature));
            }
        } catch (JSONException ignored) {
        }
        prefs.edit().putString("queue", a.toString()).apply();
    }
}
