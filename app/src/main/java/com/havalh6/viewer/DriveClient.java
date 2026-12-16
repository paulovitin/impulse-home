package com.havalh6.viewer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;

/**
 * Google Drive. Scope {@code drive.file} (the sign-in page asks for it): the app sees only the files
 * it made, never the rest of the driver's Drive.
 */
final class DriveClient extends CloudStore {
    private static final String FOLDER_TYPE = "application/vnd.google-apps.folder";

    private final String auth;
    private final String api;

    DriveClient(String id, String secret) {
        this("https://oauth2.googleapis.com", "https://www.googleapis.com", id, secret);
    }

    DriveClient(String auth, String api, String id, String secret) {
        super(auth + "/token", id, secret);
        this.auth = auth;
        this.api = api;
    }

    /** Signing in with a short code at Google's own page: no page of ours in between, but the code may have to be typed. */
    static final class Device {
        String code;
        String userCode;
        /** With the code in it. Google's page may ignore that, so {@link #userCode} is shown too. */
        String url;
        long expiresInS;
        long intervalS;
    }

    Device startDevice(Net net) throws IOException {
        String r = form(net, auth + "/device/code", "client_id", id, "scope", "https://www.googleapis.com/auth/drive.file");
        Device v = new Device();
        v.code = need(r, "device_code");
        v.userCode = need(r, "user_code");
        v.url = need(r, "verification_url") + "?user_code=" + enc(v.userCode);
        v.expiresInS = number(r, "expires_in", 1800);
        v.intervalS = Math.max(1, number(r, "interval", 5));
        return v;
    }

    /** Refused {@code authorization_pending} or {@code slow_down} until the driver is done. */
    Tokens finishDevice(Net net, String deviceCode) throws IOException {
        return lasting(form(net, auth + "/token", "client_id", id, "client_secret", secret,
                "device_code", deviceCode, "grant_type", "urn:ietf:params:oauth:grant-type:device_code"));
    }

    @Override
    void revoke(Net net, String refreshToken) throws IOException {
        form(net, auth + "/revoke", "token", refreshToken);
    }

    @Override
    String account(Net net, String access) throws IOException {
        String mail = field(request(net, "GET", api + "/drive/v3/about?fields=user(emailAddress)", access, null), "emailAddress");
        return mail == null ? "" : mail;
    }

    @Override
    long[] space(Net net, String access) throws IOException {
        String r = request(net, "GET", api + "/drive/v3/about?fields=storageQuota(limit,usage)", access, null);
        return new long[]{number(r, "usage", 0), number(r, "limit", 0)};
    }

    @Override
    boolean isFull(Refused e) {
        return "storageQuotaExceeded".equals(e.reason);
    }

    // ── files ───────────────────────────────────────────────────────────────

    /** Our folder: the one found by name (it survives signing in again), else a new one. */
    @Override
    String folder(Net net, String access, String name) throws IOException {
        String q = "name='" + name.replace("\\", "\\\\").replace("'", "\\'") + "' and mimeType='" + FOLDER_TYPE + "' and trashed=false";
        String found = field(request(net, "GET", api + "/drive/v3/files?fields=files(id)&q=" + enc(q), access, null), "id");
        if (found != null) return found;
        return need(request(net, "POST", api + "/drive/v3/files?fields=id", access,
                "{\"name\":" + quote(name) + ",\"mimeType\":\"" + FOLDER_TYPE + "\"}"), "id");
    }

    @Override
    boolean exists(Net net, String access, String fileId) throws IOException {
        try {
            return "false".equals(field(request(net, "GET", api + "/drive/v3/files/" + enc(fileId) + "?fields=trashed", access, null), "trashed"));
        } catch (Refused e) {
            if (e.code == 404) return false;
            throw e;
        }
    }

    @Override
    List<Item> list(Net net, String access, String folder) throws IOException {
        List<Item> out = new ArrayList<>();
        String q = "'" + folder.replace("\\", "\\\\").replace("'", "\\'") + "' in parents and trashed=false";
        String page = null;
        do {
            String r = request(net, "GET", api + "/drive/v3/files?pageSize=1000&fields=" + enc("nextPageToken,files(id,name,size)")
                    + "&q=" + enc(q) + (page == null ? "" : "&pageToken=" + enc(page)), access, null);
            for (String o : objects(r, "files")) {
                String id = field(o, "id");
                String name = field(o, "name");
                if (id != null && name != null) out.add(new Item(id, name, number(o, "size", 0)));
            }
            page = field(r, "nextPageToken");
        } while (page != null && !page.isEmpty());
        return out;
    }

    /** Deleted outright, not binned: Drive's bin counts against the account until it is emptied. */
    @Override
    void delete(Net net, String access, String fileId) throws IOException {
        try {
            request(net, "DELETE", api + "/drive/v3/files/" + enc(fileId), access, null);
        } catch (Refused e) {
            if (e.code != 404) throw e;
        }
    }

    /** What Drive is told a file is, by its name: a trip's video, or the trip viewer's page and scripts (CloudSite). */
    static String typeOf(String name) {
        if (name.endsWith(".html")) return "text/html";
        if (name.endsWith(".js")) return "text/javascript";
        return "video/mp4";
    }

    /** The session is an address: whoever has it can write the file. */
    @Override
    String startUpload(Net net, String access, String folder, String name, long length) throws IOException {
        HttpURLConnection c = open(net, "POST", api + "/upload/drive/v3/files?uploadType=resumable&fields=id", access);
        try {
            c.setRequestProperty("X-Upload-Content-Type", typeOf(name));
            c.setRequestProperty("X-Upload-Content-Length", Long.toString(length));
            send(c, "application/json; charset=UTF-8", "{\"name\":" + quote(name) + ",\"parents\":[" + quote(folder) + "]}");
            check(c);
            String at = c.getHeaderField("Location");
            if (at == null || at.isEmpty()) throw new IOException("no upload address");
            return at;
        } finally {
            c.disconnect();
        }
    }

    /** The same resumable upload, to the file's own address: Drive keeps its id and makes it a new version. */
    @Override
    String startReplace(Net net, String access, String fileId, String name, long length) throws IOException {
        // HttpURLConnection has no PATCH; Google takes the override.
        HttpURLConnection c = open(net, "POST", api + "/upload/drive/v3/files/" + fileId + "?uploadType=resumable&fields=id", access);
        try {
            c.setRequestProperty("X-HTTP-Method-Override", "PATCH");
            c.setRequestProperty("X-Upload-Content-Type", typeOf(name));
            c.setRequestProperty("X-Upload-Content-Length", Long.toString(length));
            send(c, "application/json; charset=UTF-8", "{}");
            check(c);
            String at = c.getHeaderField("Location");
            if (at == null || at.isEmpty()) throw new IOException("no upload address");
            return at;
        } finally {
            c.disconnect();
        }
    }

    @Override
    Progress progress(Net net, String access, String session, long length) throws IOException {
        HttpURLConnection c = open(net, "PUT", session, access);
        try {
            c.setRequestProperty("Content-Range", "bytes */" + length);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(0);
            c.getOutputStream().close();
            return progressOf(c, length);
        } finally {
            c.disconnect();
        }
    }

    @Override
    Progress put(Net net, String access, String session, long from, long to, long length, Body body) throws IOException {
        HttpURLConnection c = open(net, "PUT", session, access);
        try {
            c.setRequestProperty("Content-Type", "video/mp4");
            c.setRequestProperty("Content-Range", "bytes " + from + "-" + (to - 1) + "/" + length);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(to - from);
            try (OutputStream out = c.getOutputStream()) {
                body.write(out);
            }
            return progressOf(c, length);
        } finally {
            c.disconnect();
        }
    }

    private static Progress progressOf(HttpURLConnection c, long length) throws IOException {
        Progress p = new Progress();
        if (c.getResponseCode() == 308) {
            // "bytes=0-12345": what it holds. No header: nothing yet.
            String range = c.getHeaderField("Range");
            int dash = range == null ? -1 : range.lastIndexOf('-');
            try {
                p.next = dash < 0 ? 0 : Long.parseLong(range.substring(dash + 1).trim()) + 1;
            } catch (NumberFormatException e) {
                throw new IOException("bad range");
            }
            if (p.next < 0 || p.next > length) throw new IOException("bad range");
            return p;
        }
        p.fileId = need(check(c), "id");
        p.next = length;
        return p;
    }
}
