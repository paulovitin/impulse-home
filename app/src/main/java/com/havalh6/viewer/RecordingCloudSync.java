package com.havalh6.viewer;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.List;
import java.util.Set;

import io.nayuki.qrcodegen.QrCode;

/**
 * A copy of finished clips in the driver's own Google Drive or Dropbox. Recording stays on the
 * car; this runs only while nothing is recording, and only on the joined Wi-Fi the driver chose.
 * Tokens stay in app-private preferences and are never put in the page state or the log.
 *
 * <p>The Drive client id (and secret, when the device-code client has one) and the Dropbox app key
 * come from {@code local.properties} at build time. An empty key leaves the provider unconfigured.
 */
final class RecordingCloudSync {
    private static final String TAG = "H6Cloud";
    private static final String DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file email profile";
    private static final String GOOGLE_DEVICE = "https://oauth2.googleapis.com/device/code";
    private static final String GOOGLE_TOKEN = "https://oauth2.googleapis.com/token";
    private static final String GOOGLE_REVOKE = "https://oauth2.googleapis.com/revoke";
    private static final String DRIVE_FILES = "https://www.googleapis.com/drive/v3/files";
    private static final String DRIVE_UPLOAD = "https://www.googleapis.com/upload/drive/v3/files";
    private static final String DROPBOX_AUTH = "https://www.dropbox.com/oauth2/authorize";
    private static final String DROPBOX_TOKEN = "https://api.dropboxapi.com/oauth2/token";
    private static final String DROPBOX_REVOKE = "https://api.dropboxapi.com/2/auth/token/revoke";
    private static final String DROPBOX_META = "https://api.dropboxapi.com/2/files/get_metadata";
    private static final String DROPBOX_PUT = "https://content.dropboxapi.com/2/files/upload";
    private static final String FORM = "application/x-www-form-urlencoded";

    interface Host {
        boolean recording();
        List<File> clips();
    }

    private static RecordingCloudSync instance;

    private final Context app;
    private final Host host;
    private final SharedPreferences prefs;
    private final File ledger;
    private final Handler cloud;
    private final Set<String> sent;
    private final Object lock = new Object();

    private int gen;
    private String phase = "off";
    private String provider = "";
    private String error = "";
    private String wait = "";
    private String userCode = "";
    private String hostName = "";
    private String qr = "";
    private int qrSize;
    private String verifier = "";
    /** "relay" when the phone pastes the Dropbox code on its own internet and the car picks it up. */
    private String handoff = "";
    private String relaySession = "";
    private long relayUntil;
    private String pendingCode = "";
    private String refresh = "";
    private String access = "";
    private long accessUntil;
    private String wifiMode = "wifi";
    private String wifiId = "";
    private String account = "";
    private String folder = "";
    private String sending = "";
    private long done;
    private long total;
    private int pending;
    private int synced;
    private long countedAt;

    static void start(Context app, Host host) {
        if (instance == null) instance = new RecordingCloudSync(app.getApplicationContext(), host);
    }

    static RecordingCloudSync get() {
        return instance;
    }

    /** Any thread. Wake the worker; a no-op until {@link #start}. */
    static void kick() {
        RecordingCloudSync s = instance;
        if (s != null) s.cloud.post(s::pump);
    }

    private RecordingCloudSync(Context app, Host host) {
        this.app = app;
        this.host = host;
        prefs = app.getSharedPreferences("h6_cloud", Context.MODE_PRIVATE);
        ledger = new File(app.getFilesDir(), "cloud-sent.txt");
        sent = RecordingCloud.readSent(ledger);
        provider = prefs.getString("provider", "");
        refresh = prefs.getString("refresh", "");
        access = prefs.getString("access", "");
        accessUntil = prefs.getLong("accessUntil", 0);
        wifiMode = syncMode(prefs.getString("wifiMode", ""));
        wifiId = prefs.getString("wifiId", "");
        folder = prefs.getString("folder", "");
        account = prefs.getString("account", "");
        if (!refresh.isEmpty()) phase = "ready";
        HandlerThread t = new HandlerThread("h6-cloud");
        t.start();
        cloud = new Handler(t.getLooper());
        if (!refresh.isEmpty()) {
            final String which = provider;
            cloud.post(() -> {
                if (account.isEmpty()) rememberAccount(which);
                pump();
            });
        }
    }

    /** Main thread. connect, cancel, google, dropbox, disconnect, wifi-save, wifi-once, wifi-never. */
    void act(String action) {
        synchronized (lock) {
            if ("connect".equals(action)) {
                error = "";
                if (!refresh.isEmpty() && "expired".equals(phase)) {
                    cloud.post("dropbox".equals(provider) ? this::beginDropbox : this::beginGoogle);
                } else if (!refresh.isEmpty() && "full".equals(phase)) {
                    phase = "ready";
                    cloud.post(this::pump);
                } else if (!refresh.isEmpty() && "skip".equals(wifiMode)) {
                    phase = "wifi";
                } else if (refresh.isEmpty()) {
                    phase = "pick";
                }
                return;
            }
            if ("cancel".equals(action)) {
                gen++;
                CloudHttp.abort();
                userCode = "";
                qr = "";
                verifier = "";
                handoff = "";
                relaySession = "";
                pendingCode = "";
                error = "";
                phase = refresh.isEmpty() ? "off" : "ready";
                return;
            }
            if ("disconnect".equals(action)) {
                gen++;
                CloudHttp.abort();
                final String revoke = refresh.isEmpty() ? access : refresh;
                final String which = provider;
                clearAccount();
                cloud.post(() -> revoke(which, revoke));
                return;
            }
            if ("google".equals(action)) {
                cloud.post(this::beginGoogle);
                return;
            }
            if ("dropbox".equals(action)) {
                cloud.post(this::beginDropbox);
                return;
            }
            if ("sync-always".equals(action) || "sync-wifi".equals(action) || "sync-network".equals(action)) {
                setSync(action.substring(5));
            }
        }
    }

    /** Main thread. The code Dropbox showed after the phone allowed access. */
    void code(String value) {
        final String got = value == null ? "" : value.trim();
        if (got.isEmpty()) return;
        cloud.post(() -> finishDropbox(got));
    }

    void fill(JSONObject o) throws JSONException {
        if (android.os.SystemClock.elapsedRealtime() - countedAt > 3_000L) recount();
        synchronized (lock) {
            o.put("cloud", phase);
            o.put("cloudProvider", provider);
            o.put("cloudCode", userCode);
            o.put("cloudHost", hostName);
            o.put("cloudError", error);
            o.put("cloudDone", done);
            o.put("cloudTotal", total);
            o.put("cloudPending", pending);
            o.put("cloudSynced", synced);
            o.put("cloudNet", networkLabel());
            o.put("cloudWait", wait);
            o.put("cloudSync", wifiMode);
            o.put("cloudAccount", account);
            o.put("cloudHandoff", handoff);
            boolean showQr = "dropbox".equals(phase) || "google".equals(phase);
            o.put("cloudQr", showQr ? qr : "");
            o.put("cloudQrSize", showQr ? qrSize : 0);
        }
    }

    String status(List<String> names) {
        synchronized (lock) {
            if (refresh.isEmpty() || "off".equals(phase) || "pick".equals(phase)) return "";
            return RecordingCloud.status(names, sent, sending);
        }
    }

    private void beginGoogle() {
        int generation;
        synchronized (lock) {
            gen++;
            generation = gen;
            error = "";
            userCode = "";
            hostName = "";
            if (BuildConfig.DRIVE_CLIENT_ID.isEmpty()) {
                phase = "pick";
                error = "nokey-gdrive";
                return;
            }
            phase = "google";
        }
        try {
            String form = "client_id=" + enc(BuildConfig.DRIVE_CLIENT_ID) + "&scope=" + enc(DRIVE_SCOPE);
            CloudHttp.Reply r = CloudHttp.post(GOOGLE_DEVICE, FORM, form.getBytes(StandardCharsets.UTF_8), null, 20_000);
            if (!same(generation)) return;
            if (r.code != 200) {
                failStart(generation, r.body);
                return;
            }
            JSONObject o = new JSONObject(r.body);
            String device = o.getString("device_code");
            int interval = Math.max(5, o.optInt("interval", 5));
            long deadline = System.currentTimeMillis() + Math.max(60, o.optLong("expires_in", 1800)) * 1000L;
            String user = o.getString("user_code");
            String page = o.optString("verification_url", o.optString("verification_uri", ""));
            String open = RecordingCloud.signInUrl(o.optString("verification_uri_complete", ""), page, user);
            synchronized (lock) {
                if (generation != gen) return;
                userCode = user;
                hostName = hostOf(page);
                paintQr(open);
            }
            while (same(generation) && System.currentTimeMillis() < deadline) {
                Thread.sleep(interval * 1000L);
                if (!same(generation)) return;
                String poll = "client_id=" + enc(BuildConfig.DRIVE_CLIENT_ID)
                        + secretField()
                        + "&device_code=" + enc(device)
                        + "&grant_type=" + enc("urn:ietf:params:oauth:grant-type:device_code");
                CloudHttp.Reply p = CloudHttp.post(GOOGLE_TOKEN, FORM, poll.getBytes(StandardCharsets.UTF_8), null, 20_000);
                if (!same(generation)) return;
                if (p.code == 200) {
                    storeTokens("gdrive", new JSONObject(p.body), generation);
                    return;
                }
                String err = errorOf(p.body);
                if ("authorization_pending".equals(err)) continue;
                if ("slow_down".equals(err)) {
                    interval += 5;
                    continue;
                }
                synchronized (lock) {
                    if (generation != gen) return;
                    error = "access_denied".equals(err) ? "denied" : ("expired_token".equals(err) ? "expired" : "rejected");
                    phase = "pick";
                    userCode = "";
                    qr = "";
                }
                return;
            }
            synchronized (lock) {
                if (generation != gen) return;
                error = "expired";
                phase = "pick";
                userCode = "";
                qr = "";
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            Log.w(TAG, "google sign-in failed");
            synchronized (lock) {
                if (generation != gen) return;
                error = "network";
                phase = "pick";
                userCode = "";
                qr = "";
            }
        }
    }

    private void paintQr(String url) {
        qr = "";
        qrSize = 0;
        if (url == null || url.isEmpty()) return;
        try {
            QrCode code = QrCode.encodeText(url, QrCode.Ecc.MEDIUM);
            qr = TripExport.qrSvgPath(code);
            qrSize = code.size + 8;
        } catch (RuntimeException e) {
            qr = "";
            qrSize = 0;
        }
    }

    private void beginDropbox() {
        int generation;
        String challenge;
        String session;
        synchronized (lock) {
            gen++;
            generation = gen;
            error = "";
            qr = "";
            handoff = "";
            relaySession = "";
            pendingCode = "";
            if (BuildConfig.DROPBOX_APP_KEY.isEmpty()) {
                phase = "pick";
                error = "nokey-dropbox";
                return;
            }
            byte[] raw = new byte[32];
            new SecureRandom().nextBytes(raw);
            verifier = RecordingCloud.b64url(raw);
            challenge = RecordingCloud.s256(verifier);
            byte[] id = new byte[16];
            new SecureRandom().nextBytes(id);
            session = RecordingCloud.b64url(id);
        }
        String authorize = DROPBOX_AUTH + "?client_id=" + enc(BuildConfig.DROPBOX_APP_KEY)
                + "&response_type=code&token_access_type=offline&code_challenge_method=S256&code_challenge="
                + enc(challenge) + "&scope=" + enc("files.content.write files.content.read");
        String page = RecordingCloud.pairUrl(BuildConfig.DROPBOX_RELAY, session, challenge, BuildConfig.DROPBOX_APP_KEY);
        synchronized (lock) {
            if (generation != gen) return;
            if (page.isEmpty()) {
                handoff = "";
                paintQr(authorize);
            } else {
                handoff = "relay";
                relaySession = session;
                relayUntil = System.currentTimeMillis() + 10 * 60_000L;
                paintQr(page);
                cloud.post(this::pollRelay);
            }
            phase = "dropbox";
        }
    }

    /** The phone is on its own internet. Ask the relay until it has the code, or the window ends. */
    private void pollRelay() {
        int generation;
        String url;
        synchronized (lock) {
            if (!"dropbox".equals(phase) || !"relay".equals(handoff) || relaySession.isEmpty()) return;
            if (System.currentTimeMillis() > relayUntil) {
                error = "expired";
                return;
            }
            generation = gen;
            url = RecordingCloud.claimUrl(BuildConfig.DROPBOX_RELAY, relaySession);
        }
        if (url.isEmpty()) return;
        try {
            CloudHttp.Reply r = CloudHttp.get(url, null, 15_000);
            if (!same(generation)) return;
            if (r.code == 200) {
                String code = RecordingCloud.cleanCode(r.body);
                if (!code.isEmpty()) {
                    synchronized (lock) {
                        if (generation != gen) return;
                        pendingCode = code;
                    }
                    finishDropbox(code);
                    return;
                }
            }
        } catch (Exception ignored) {
            if (!same(generation)) return;
        }
        synchronized (lock) {
            if (generation != gen || !"dropbox".equals(phase)) return;
        }
        cloud.postDelayed(this::pollRelay, 3_000);
    }

    private void finishDropbox(String code) {
        int generation;
        String check;
        synchronized (lock) {
            if (!"dropbox".equals(phase) || verifier.isEmpty()) return;
            generation = gen;
            check = verifier;
        }
        try {
            String form = "grant_type=authorization_code&client_id=" + enc(BuildConfig.DROPBOX_APP_KEY)
                    + "&code=" + enc(code) + "&code_verifier=" + enc(check);
            CloudHttp.Reply r = CloudHttp.post(DROPBOX_TOKEN, FORM, form.getBytes(StandardCharsets.UTF_8), null, 20_000);
            if (!same(generation)) return;
            if (r.code != 200) {
                synchronized (lock) {
                    if (generation != gen) return;
                    pendingCode = "";
                    error = "badcode";
                }
                return;
            }
            storeTokens("dropbox", new JSONObject(r.body), generation);
        } catch (Exception e) {
            Log.w(TAG, "dropbox sign-in failed");
            synchronized (lock) {
                if (generation != gen) return;
                if (!pendingCode.isEmpty() && System.currentTimeMillis() < relayUntil) {
                    cloud.postDelayed(() -> finishDropbox(pendingCode), 3_000);
                    return;
                }
                error = "network";
            }
        }
    }

    private void storeTokens(String which, JSONObject o, int generation) throws JSONException {
        synchronized (lock) {
            if (generation != gen) return;
            String nextRefresh = o.optString("refresh_token", "");
            if (!nextRefresh.isEmpty()) refresh = nextRefresh;
            access = o.optString("access_token", "");
            long expires = o.optLong("expires_in", 14400);
            accessUntil = System.currentTimeMillis() + Math.max(60, expires - 60) * 1000L;
            provider = which;
            userCode = "";
            qr = "";
            verifier = "";
            handoff = "";
            relaySession = "";
            pendingCode = "";
            error = "";
            folder = "gdrive".equals(which) ? folder : "";
            if (access.isEmpty() || refresh.isEmpty()) {
                error = "rejected";
                phase = "pick";
                return;
            }
            if (!"always".equals(wifiMode) && !"wifi".equals(wifiMode) && !"network".equals(wifiMode)) wifiMode = "wifi";
            prefs.edit().putString("provider", provider).putString("refresh", refresh)
                    .putString("access", access).putLong("accessUntil", accessUntil)
                    .putString("folder", folder).putString("wifiMode", wifiMode).commit();
            phase = "ready";
            final String who = which;
            cloud.post(() -> {
                rememberAccount(who);
                pump();
            });
        }
    }

    /** always: any connection. wifi: any joined Wi-Fi. network: the network chosen just now. */
    private void setSync(String mode) {
        if ("network".equals(mode)) {
            String id = networkId();
            if (!id.isEmpty()) wifiId = id;
            wifiMode = "network";
        } else if ("always".equals(mode)) {
            wifiMode = "always";
        } else {
            wifiMode = "wifi";
        }
        prefs.edit().putString("wifiMode", wifiMode).putString("wifiId", wifiId).commit();
        error = "";
        phase = "ready";
        wait = "";
        cloud.post(this::pump);
    }

    private static String syncMode(String saved) {
        if ("saved".equals(saved) || "network".equals(saved)) return "network";
        if ("always".equals(saved)) return "always";
        return "wifi";
    }

    private void pump() {
        File clip;
        int generation;
        String which;
        synchronized (lock) {
            if (refresh.isEmpty()) return;
            recount();
            if ("wifi".equals(phase)) phase = "ready";
            if ("pick".equals(phase) || "google".equals(phase) || "dropbox".equals(phase)
                    || "expired".equals(phase) || "full".equals(phase) || "nokey".equals(phase)) {
                return;
            }
            if (!uploadAllowed()) {
                sending = "";
                done = 0;
                total = 0;
                phase = "ready";
                wait = "wifi";
                cloud.postDelayed(this::pump, 20_000);
                return;
            }
            if (host.recording()) {
                phase = "ready";
                wait = "recording";
                sending = "";
                cloud.postDelayed(this::pump, 15_000);
                return;
            }
            List<File> clips = host.clips();
            clip = RecordingCloud.next(clips, sent);
            if (clip == null) {
                phase = "ready";
                wait = "";
                sending = "";
                done = 0;
                total = 0;
                pending = 0;
                error = "";
                return;
            }
            generation = gen;
            which = provider;
            phase = "sending";
            wait = "";
            error = "";
            sending = clip.getName();
            done = 0;
            File side = CameraRecorder.sidecar(clip);
            total = clip.length() + (side.isFile() ? side.length() : 0);
        }
        try {
            ensureAccess();
            if (!same(generation)) return;
            put(which, clip);
            File side = CameraRecorder.sidecar(clip);
            if (side.isFile()) put(which, side);
            synchronized (lock) {
                if (generation != gen) return;
                if (RecordingCloud.remember(ledger, clip.getName())) sent.add(clip.getName());
                sending = "";
                done = total;
            }
            cloud.post(this::pump);
        } catch (Stop e) {
            synchronized (lock) {
                if (generation != gen) return;
                sending = "";
                phase = "quota".equals(e.key) ? "full" : "expired";
                error = e.key;
            }
        } catch (IOException e) {
            Log.w(TAG, "copy failed");
            synchronized (lock) {
                if (generation != gen) return;
                sending = "";
                phase = "ready";
                error = "network";
            }
            cloud.postDelayed(this::pump, 30_000);
        }
    }

    private void ensureAccess() throws IOException, Stop {
        synchronized (lock) {
            if (!access.isEmpty() && System.currentTimeMillis() < accessUntil) return;
        }
        String which;
        String token;
        synchronized (lock) {
            which = provider;
            token = refresh;
        }
        try {
            String form = "gdrive".equals(which)
                    ? "grant_type=refresh_token&client_id=" + enc(BuildConfig.DRIVE_CLIENT_ID)
                        + secretField() + "&refresh_token=" + enc(token)
                    : "grant_type=refresh_token&client_id=" + enc(BuildConfig.DROPBOX_APP_KEY)
                        + "&refresh_token=" + enc(token);
            String url = "gdrive".equals(which) ? GOOGLE_TOKEN : DROPBOX_TOKEN;
            CloudHttp.Reply r = CloudHttp.post(url, FORM, form.getBytes(StandardCharsets.UTF_8), null, 20_000);
            if (r.code != 200) throw new Stop("auth");
            JSONObject o = new JSONObject(r.body);
            synchronized (lock) {
                access = o.optString("access_token", "");
                if (access.isEmpty()) throw new Stop("auth");
                String next = o.optString("refresh_token", "");
                if (!next.isEmpty()) refresh = next;
                long expires = o.optLong("expires_in", 14400);
                accessUntil = System.currentTimeMillis() + Math.max(60, expires - 60) * 1000L;
                prefs.edit().putString("refresh", refresh).putString("access", access)
                        .putLong("accessUntil", accessUntil).commit();
            }
        } catch (Stop e) {
            throw e;
        } catch (JSONException e) {
            throw new Stop("auth");
        }
    }

    private void put(String which, File file) throws IOException, Stop {
        if ("gdrive".equals(which)) putDrive(file);
        else putDropbox(file);
    }

    private void putDrive(File file) throws IOException, Stop {
        String folderId = driveFolder();
        String name = file.getName();
        String found = driveFind(folderId, file);
        if ("same".equals(found)) {
            synchronized (lock) { done += file.length(); }
            return;
        }
        boolean update = found != null && !"missing".equals(found);
        String meta = update ? "{}" : "{\"name\":\"" + name + "\",\"parents\":[\"" + folderId + "\"]}";
        String start = update
                ? DRIVE_UPLOAD + "/" + found + "?uploadType=resumable"
                : DRIVE_UPLOAD + "?uploadType=resumable";
        String type = name.endsWith(".mp4") ? "video/mp4" : "application/octet-stream";
        CloudHttp.Reply open = CloudHttp.post(start, "application/json; charset=UTF-8",
                meta.getBytes(StandardCharsets.UTF_8),
                headers("Authorization", "Bearer " + accessNow(),
                        "X-Upload-Content-Type", type,
                        "X-Upload-Content-Length", String.valueOf(file.length())),
                20_000);
        if (open.code == 401) throw new Stop("auth");
        if (open.code == 403 && quota(open.body)) throw new Stop("quota");
        if (open.location.isEmpty() || !open.location.startsWith("https://")) throw new IOException("no upload session");
        CloudHttp.Reply put = CloudHttp.putFile(open.location, type, file,
                headers("Authorization", "Bearer " + accessNow()), 120_000,
                n -> { synchronized (lock) { done += n; } });
        if (put.code == 401) throw new Stop("auth");
        if (put.code == 403 && quota(put.body)) throw new Stop("quota");
        if (put.code != 200 && put.code != 201) throw new IOException("drive " + put.code);
    }

    private String driveFolder() throws IOException, Stop {
        synchronized (lock) {
            if (!folder.isEmpty()) return folder;
        }
        String q = "name = 'Impulse' and mimeType = 'application/vnd.google-apps.folder' and trashed = false";
        CloudHttp.Reply list = CloudHttp.get(DRIVE_FILES + "?pageSize=1&fields=files(id)&q=" + enc(q),
                headers("Authorization", "Bearer " + accessNow()), 20_000);
        if (list.code == 401) throw new Stop("auth");
        if (list.code != 200) throw new IOException("drive folder");
        String id = "";
        try {
            JSONArray files = new JSONObject(list.body).optJSONArray("files");
            if (files != null && files.length() > 0) id = files.getJSONObject(0).optString("id", "");
        } catch (JSONException e) {
            throw new IOException("drive folder");
        }
        if (id.isEmpty()) {
            CloudHttp.Reply made = CloudHttp.post(DRIVE_FILES, "application/json; charset=UTF-8",
                    "{\"name\":\"Impulse\",\"mimeType\":\"application/vnd.google-apps.folder\"}".getBytes(StandardCharsets.UTF_8),
                    headers("Authorization", "Bearer " + accessNow()), 20_000);
            if (made.code == 401) throw new Stop("auth");
            if (made.code == 403 && quota(made.body)) throw new Stop("quota");
            if (made.code != 200) throw new IOException("drive folder");
            try {
                id = new JSONObject(made.body).optString("id", "");
            } catch (JSONException e) {
                throw new IOException("drive folder");
            }
        }
        if (id.isEmpty()) throw new IOException("drive folder");
        synchronized (lock) {
            folder = id;
            prefs.edit().putString("folder", id).apply();
        }
        return id;
    }

    /** {@code same} when the remote file is already this long, the file id when it differs, {@code missing} otherwise. */
    private String driveFind(String folderId, File file) throws IOException, Stop {
        String q = "name = '" + file.getName() + "' and '" + folderId + "' in parents and trashed = false";
        CloudHttp.Reply list = CloudHttp.get(DRIVE_FILES + "?pageSize=1&fields=files(id,size)&q=" + enc(q),
                headers("Authorization", "Bearer " + accessNow()), 20_000);
        if (list.code == 401) throw new Stop("auth");
        if (list.code != 200) throw new IOException("drive list");
        try {
            JSONArray files = new JSONObject(list.body).optJSONArray("files");
            if (files == null || files.length() == 0) return "missing";
            JSONObject f = files.getJSONObject(0);
            if (f.optLong("size", -1) == file.length()) return "same";
            String id = f.optString("id", "");
            return id.isEmpty() ? "missing" : id;
        } catch (JSONException e) {
            throw new IOException("drive list");
        }
    }

    private void putDropbox(File file) throws IOException, Stop {
        String path = "/Impulse/" + file.getName();
        String arg = "{\"path\":\"" + path + "\"}";
        CloudHttp.Reply meta = CloudHttp.post(DROPBOX_META, "application/json",
                arg.getBytes(StandardCharsets.UTF_8), headers("Authorization", "Bearer " + accessNow()), 20_000);
        if (meta.code == 401) throw new Stop("auth");
        if (meta.code == 200) {
            try {
                if (new JSONObject(meta.body).optLong("size", -1) == file.length()) {
                    synchronized (lock) { done += file.length(); }
                    return;
                }
            } catch (JSONException ignored) {}
        } else if (meta.code != 409) {
            if (quota(meta.body)) throw new Stop("quota");
            throw new IOException("dropbox meta " + meta.code);
        }
        String up = "{\"path\":\"" + path + "\",\"mode\":{\".tag\":\"overwrite\"},\"mute\":true}";
        CloudHttp.Reply put = CloudHttp.postFile(DROPBOX_PUT, "application/octet-stream", file,
                headers("Authorization", "Bearer " + accessNow(), "Dropbox-API-Arg", up), 120_000,
                n -> { synchronized (lock) { done += n; } });
        if (put.code == 401) throw new Stop("auth");
        if (quota(put.body)) throw new Stop("quota");
        if (put.code != 200) throw new IOException("dropbox " + put.code);
    }

    private void revoke(String which, String token) {
        if (token == null || token.isEmpty()) return;
        try {
            if ("gdrive".equals(which)) {
                CloudHttp.post(GOOGLE_REVOKE + "?token=" + enc(token), FORM, new byte[0], null, 15_000);
            } else if ("dropbox".equals(which)) {
                CloudHttp.post(DROPBOX_REVOKE, null, null, headers("Authorization", "Bearer " + token), 15_000);
            }
        } catch (IOException e) {
            Log.w(TAG, "revoke failed");
        }
    }

    private void clearAccount() {
        refresh = "";
        access = "";
        accessUntil = 0;
        provider = "";
        folder = "";
        userCode = "";
        qr = "";
        verifier = "";
        handoff = "";
        relaySession = "";
        pendingCode = "";
        sending = "";
        account = "";
        error = "";
        wait = "";
        phase = "off";
        done = 0;
        total = 0;
        pending = 0;
        prefs.edit().remove("provider").remove("refresh").remove("access").remove("accessUntil")
                .remove("folder").remove("wifiMode").remove("wifiId").remove("account").commit();
        wifiMode = "";
        wifiId = "";
    }

    private void recount() {
        List<File> clips = host.clips();
        int waiting = 0;
        int doneN = 0;
        for (File f : clips) {
            if (f == null) continue;
            if (sent.contains(f.getName())) doneN++;
            else waiting++;
        }
        synchronized (lock) {
            pending = waiting;
            synced = doneN;
            countedAt = android.os.SystemClock.elapsedRealtime();
        }
    }

    /** The joined network's name, for the account screen. Empty when the car is not on Wi-Fi. */
    private String networkLabel() {
        String id = networkId();
        if (id.startsWith("ssid:") && id.length() > 5) {
            String name = id.substring(5);
            if (name.length() >= 2 && name.charAt(0) == '"' && name.charAt(name.length() - 1) == '"') {
                name = name.substring(1, name.length() - 1);
            }
            return name;
        }
        return id.startsWith("net:") ? "Wi-Fi" : "";
    }

    private boolean uploadAllowed() {
        if ("always".equals(wifiMode)) return true;
        String id = networkId();
        if ("network".equals(wifiMode)) return !wifiId.isEmpty() && wifiId.equals(id);
        return !id.isEmpty();
    }

    private void rememberAccount(String which) {
        try {
            ensureAccess();
            String label = "gdrive".equals(which) ? googleAccount() : dropboxAccount();
            if (label.isEmpty()) return;
            synchronized (lock) {
                account = label;
                prefs.edit().putString("account", label).apply();
            }
        } catch (Exception e) {
            Log.w(TAG, "account name unavailable");
        }
    }

    private String googleAccount() throws IOException, Stop {
        CloudHttp.Reply about = CloudHttp.get("https://www.googleapis.com/drive/v3/about?fields=user",
                headers("Authorization", "Bearer " + accessNow()), 15_000);
        if (about.code == 401) throw new Stop("auth");
        if (about.code == 200) {
            try {
                JSONObject user = new JSONObject(about.body).optJSONObject("user");
                if (user != null) {
                    String email = user.optString("emailAddress", "");
                    if (!email.isEmpty()) return email;
                    String name = user.optString("displayName", "");
                    if (!name.isEmpty()) return name;
                }
            } catch (JSONException ignored) {}
        }
        CloudHttp.Reply info = CloudHttp.get("https://www.googleapis.com/oauth2/v2/userinfo",
                headers("Authorization", "Bearer " + accessNow()), 15_000);
        if (info.code != 200) return "";
        try {
            JSONObject o = new JSONObject(info.body);
            String email = o.optString("email", "");
            return email.isEmpty() ? o.optString("name", "") : email;
        } catch (JSONException e) {
            return "";
        }
    }

    private String dropboxAccount() throws IOException, Stop {
        CloudHttp.Reply r = CloudHttp.post("https://api.dropboxapi.com/2/users/get_current_account",
                "application/json", "null".getBytes(StandardCharsets.UTF_8),
                headers("Authorization", "Bearer " + accessNow()), 15_000);
        if (r.code == 401) throw new Stop("auth");
        if (r.code != 200) return "";
        try {
            JSONObject o = new JSONObject(r.body);
            String email = o.optString("email", "");
            if (!email.isEmpty()) return email;
            JSONObject name = o.optJSONObject("name");
            return name == null ? "" : name.optString("display_name", "");
        } catch (JSONException e) {
            return "";
        }
    }

    @SuppressWarnings("deprecation")
    private String networkId() {
        try {
            WifiManager wm = (WifiManager) app.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            WifiInfo info = wm == null ? null : wm.getConnectionInfo();
            if (info == null || info.getIpAddress() == 0) return "";
            String ssid = info.getSSID();
            if (ssid != null && ssid.length() > 2 && !"<unknown ssid>".equals(ssid)) return "ssid:" + ssid;
            int ip = info.getIpAddress();
            return "net:" + (ip & 0xff) + "." + ((ip >> 8) & 0xff) + "." + ((ip >> 16) & 0xff);
        } catch (RuntimeException e) {
            return "";
        }
    }

    private String accessNow() {
        synchronized (lock) { return access; }
    }

    private boolean same(int generation) {
        synchronized (lock) { return generation == gen; }
    }

    private void failStart(int generation, String body) {
        synchronized (lock) {
            if (generation != gen) return;
            error = body != null && body.contains("invalid_client") ? "rejected" : "network";
            phase = "pick";
            userCode = "";
        }
    }

    private static String secretField() {
        return BuildConfig.DRIVE_CLIENT_SECRET.isEmpty() ? "" : "&client_secret=" + enc(BuildConfig.DRIVE_CLIENT_SECRET);
    }

    private static boolean quota(String body) {
        return body != null && (body.contains("storageQuotaExceeded") || body.contains("insufficient_space"));
    }

    private static String errorOf(String body) {
        try {
            Object e = new JSONObject(body).opt("error");
            if (e instanceof String) return (String) e;
            return "";
        } catch (JSONException e) {
            return "";
        }
    }

    private static String hostOf(String url) {
        int i = url.indexOf("://");
        return i >= 0 ? url.substring(i + 3) : url;
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }

    private static String[] headers(String... pairs) {
        return pairs;
    }

    private static final class Stop extends Exception {
        final String key;

        Stop(String key) {
            this.key = key;
        }
    }
}
