package com.havalh6.viewer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Google Drive, as far as a trip's video needs it: sign-in with a code typed on the phone (OAuth
 * for limited-input devices), one folder, and resumable uploads. Scope {@code drive.file}: the app
 * sees only the files it made, never the rest of the driver's Drive.
 *
 * <p>Pure Java, one blocking call per method, no state: CloudCopy decides when. DriveClientTest
 * runs it against a fake Google. Nothing here logs: tokens and session addresses are secrets.
 */
final class DriveClient {
    static final String SCOPE = "https://www.googleapis.com/auth/drive.file";
    /** Google takes multiples of 256 KB; a lost connection costs at most this much again. */
    static final long CHUNK = 8L << 20;
    private static final int TIMEOUT_MS = 30_000;
    private static final String FOLDER_TYPE = "application/vnd.google-apps.folder";

    /** How to reach the network: CloudCopy sends uploads through the approved Wi-Fi only. */
    interface Net {
        HttpURLConnection open(URL url) throws IOException;
    }

    interface Body {
        void write(OutputStream out) throws IOException;
    }

    /** Google answered, and said no. {@code reason} is its own word for it ("" when it gave none). */
    static final class Refused extends IOException {
        final int code;
        final String reason;

        Refused(int code, String reason) {
            super("refused " + code + " " + reason);
            this.code = code;
            this.reason = reason;
        }
    }

    /** The code the driver types, and where. */
    static final class Login {
        String deviceCode;
        String userCode;
        String url;
        long expiresInS;
        long intervalS;
    }

    static final class Tokens {
        /** Null when a refresh did not send a new one: keep the old. */
        String refresh;
        String access;
        long expiresInS;
    }

    private final String auth;
    private final String api;
    private final String id;
    private final String secret;

    DriveClient(String id, String secret) {
        this("https://oauth2.googleapis.com", "https://www.googleapis.com", id, secret);
    }

    DriveClient(String auth, String api, String id, String secret) {
        this.auth = auth;
        this.api = api;
        this.id = id;
        this.secret = secret;
    }

    // ── sign-in ─────────────────────────────────────────────────────────────

    Login startLogin(Net net) throws IOException {
        String r = form(net, auth + "/device/code", "client_id", id, "scope", SCOPE);
        Login l = new Login();
        l.deviceCode = need(r, "device_code");
        l.userCode = need(r, "user_code");
        l.url = need(r, "verification_url");
        l.expiresInS = number(r, "expires_in", 1800);
        l.intervalS = Math.max(1, number(r, "interval", 5));
        return l;
    }

    /**
     * Has the driver approved yet? Refused with {@code authorization_pending} / {@code slow_down}
     * means ask again later; {@code access_denied} and {@code expired_token} are final.
     */
    Tokens finishLogin(Net net, String deviceCode) throws IOException {
        Tokens t = tokens(form(net, auth + "/token", "client_id", id, "client_secret", secret,
                "device_code", deviceCode, "grant_type", "urn:ietf:params:oauth:grant-type:device_code"));
        if (t.refresh == null) throw new IOException("no refresh token");
        return t;
    }

    /** Refused with {@code invalid_grant}: access was withdrawn or ran out, sign in again. */
    Tokens refresh(Net net, String refreshToken) throws IOException {
        return tokens(form(net, auth + "/token", "client_id", id, "client_secret", secret,
                "refresh_token", refreshToken, "grant_type", "refresh_token"));
    }

    void revoke(Net net, String refreshToken) throws IOException {
        form(net, auth + "/revoke", "token", refreshToken);
    }

    private static Tokens tokens(String r) throws IOException {
        Tokens t = new Tokens();
        t.access = need(r, "access_token");
        t.refresh = field(r, "refresh_token");
        t.expiresInS = number(r, "expires_in", 3600);
        return t;
    }

    // ── files ───────────────────────────────────────────────────────────────

    /** Our folder: the one found by name (it survives signing in again), else a new one. */
    String folder(Net net, String access, String name) throws IOException {
        String q = "name='" + name.replace("\\", "\\\\").replace("'", "\\'") + "' and mimeType='" + FOLDER_TYPE + "' and trashed=false";
        String found = field(request(net, "GET", api + "/drive/v3/files?fields=files(id)&q=" + enc(q), access, null), "id");
        if (found != null) return found;
        return need(request(net, "POST", api + "/drive/v3/files?fields=id", access,
                "{\"name\":" + quote(name) + ",\"mimeType\":\"" + FOLDER_TYPE + "\"}"), "id");
    }

    /** Is a file we sent still there, and not in the bin? */
    boolean exists(Net net, String access, String fileId) throws IOException {
        try {
            return "false".equals(field(request(net, "GET", api + "/drive/v3/files/" + enc(fileId) + "?fields=trashed", access, null), "trashed"));
        } catch (Refused e) {
            if (e.code == 404) return false;
            throw e;
        }
    }

    /** Opens an upload and returns its address, good for a week: whoever has it can write the file. */
    String startUpload(Net net, String access, String folder, String name, long length) throws IOException {
        HttpURLConnection c = open(net, "POST", api + "/upload/drive/v3/files?uploadType=resumable&fields=id", access);
        try {
            c.setRequestProperty("X-Upload-Content-Type", "video/mp4");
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

    /** Where an upload stands: the next byte Google wants, or the finished file. */
    static final class Progress {
        long next;
        /** Null until the whole file is in. */
        String fileId;
    }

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

    /** Bytes [from, to) of the file. An error in {@code body} ends the request and passes through. */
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

    // ── HTTP ────────────────────────────────────────────────────────────────

    private static HttpURLConnection open(Net net, String method, String url, String access) throws IOException {
        HttpURLConnection c = net.open(new URL(url));
        c.setConnectTimeout(TIMEOUT_MS);
        c.setReadTimeout(TIMEOUT_MS);
        // 308 is Google's "go on", not a redirect; and a token must never follow one elsewhere.
        c.setInstanceFollowRedirects(false);
        c.setUseCaches(false);
        c.setRequestMethod(method);
        if (access != null) c.setRequestProperty("Authorization", "Bearer " + access);
        return c;
    }

    private static String request(Net net, String method, String url, String access, String json) throws IOException {
        HttpURLConnection c = open(net, method, url, access);
        try {
            if (json != null) send(c, "application/json; charset=UTF-8", json);
            return check(c);
        } finally {
            c.disconnect();
        }
    }

    private static String form(Net net, String url, String... pairs) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < pairs.length; i += 2) {
            b.append(i == 0 ? "" : "&").append(pairs[i]).append('=').append(enc(pairs[i + 1]));
        }
        HttpURLConnection c = open(net, "POST", url, null);
        try {
            send(c, "application/x-www-form-urlencoded", b.toString());
            return check(c);
        } finally {
            c.disconnect();
        }
    }

    private static void send(HttpURLConnection c, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        c.setRequestProperty("Content-Type", type);
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(b.length);
        try (OutputStream out = c.getOutputStream()) {
            out.write(b);
        }
    }

    /** The body of a 2xx answer; anything else is Refused. */
    private static String check(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        if (code >= 200 && code < 300) return text(c.getInputStream());
        String body = text(c.getErrorStream());
        String reason = field(body, "reason");
        if (reason == null) reason = field(body, "error");
        if (reason == null) reason = field(body, "error_code");
        throw new Refused(code, reason == null ? "" : reason);
    }

    private static String text(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; out.size() < 256 * 1024 && (n = s.read(buf)) > 0; ) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String enc(String s) throws IOException {
        return URLEncoder.encode(s, "UTF-8");
    }

    // ── the little JSON these answers need (org.json is a stub in JVM tests) ─

    /** The first string, number or boolean called {@code name}, at any depth; null when there is none. */
    static String field(String json, String name) {
        Matcher m = Pattern.compile("\"" + Pattern.quote(name) + "\"\\s*:\\s*(?:\"((?:[^\"\\\\]|\\\\.)*+)\"|([-+.\\w]+))").matcher(json);
        if (!m.find()) return null;
        if (m.group(1) == null) return "null".equals(m.group(2)) ? null : m.group(2);
        return unescape(m.group(1));
    }

    private static String unescape(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 >= s.length()) {
                b.append(c);
                continue;
            }
            char e = s.charAt(++i);
            if (e == 'u' && i + 4 < s.length() && s.substring(i + 1, i + 5).matches("[0-9a-fA-F]{4}")) {
                b.append((char) Integer.parseInt(s.substring(i + 1, i + 5), 16));
                i += 4;
            } else {
                b.append(e == 'n' ? '\n' : e == 't' ? '\t' : e == 'r' ? '\r' : e);
            }
        }
        return b.toString();
    }

    private static String need(String json, String name) throws IOException {
        String v = field(json, name);
        if (v == null || v.isEmpty()) throw new IOException("answer without " + name);
        return v;
    }

    private static long number(String json, String name, long otherwise) {
        try {
            return Long.parseLong(field(json, name));
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    private static String quote(String s) {
        StringBuilder b = new StringBuilder();
        TripExportSite.quote(b, s);
        return b.toString();
    }
}
