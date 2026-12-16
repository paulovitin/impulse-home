package com.havalh6.viewer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The driver's own cloud account, as far as a trip's video needs it: a sign-in finished from the
 * phone (CloudLogin has the first half), one folder, and uploads that can stop and go on. Google
 * Drive ({@link DriveClient}) and Dropbox ({@link DropboxClient}).
 *
 * <p>Pure Java, one blocking call per method, no state: CloudCopy decides when. CloudStoreTest runs
 * both against fake servers. Nothing here logs: tokens and session addresses are secrets.
 */
abstract class CloudStore {
    /** Google takes multiples of 256 KB; a lost connection costs at most this much again. */
    static final long CHUNK = 8L << 20;
    private static final int TIMEOUT_MS = 30_000;

    /** How to reach the network: CloudCopy sends uploads through the one the driver allows only. */
    interface Net {
        HttpURLConnection open(URL url) throws IOException;
    }

    interface Body {
        void write(OutputStream out) throws IOException;
    }

    /** The service answered, and said no. {@code reason} is its own word for it ("" when it gave none). */
    static final class Refused extends IOException {
        final int code;
        final String reason;
        final String body;

        Refused(int code, String reason, String body) {
            super("refused " + code + " " + reason);
            this.code = code;
            this.reason = reason;
            this.body = body;
        }
    }

    static final class Tokens {
        /** Null when a refresh did not send a new one: keep the old. */
        String refresh;
        String access;
        long expiresInS;
    }

    /** A file in our folder. */
    static final class Item {
        final String id;
        final String name;
        final long size;

        Item(String id, String name, long size) {
            this.id = id;
            this.name = name;
            this.size = size;
        }
    }

    /** Where an upload stands: the next byte wanted, or the finished file. */
    static final class Progress {
        long next;
        /** Null until the whole file is in. */
        String fileId;
    }

    private final String tokenUrl;
    final String id;
    final String secret;

    CloudStore(String tokenUrl, String id, String secret) {
        this.tokenUrl = tokenUrl;
        this.id = id;
        this.secret = secret;
    }

    // ── sign-in ─────────────────────────────────────────────────────────────

    /** The one-time code the phone brought back (CloudLogin) for lasting access. */
    Tokens exchange(Net net, CloudLogin login, String code) throws IOException {
        return lasting(form(net, tokenUrl, "client_id", id, "client_secret", secret, "code", code,
                "code_verifier", login.verifier, "redirect_uri", login.redirect, "grant_type", "authorization_code"));
    }

    static Tokens lasting(String answer) throws IOException {
        Tokens t = tokens(answer);
        if (t.refresh == null) throw new IOException("no refresh token");
        return t;
    }

    /** Refused with {@code invalid_grant}: access was withdrawn or ran out, sign in again. */
    Tokens refresh(Net net, String refreshToken) throws IOException {
        return tokens(secret.isEmpty() ? form(net, tokenUrl, "client_id", id,
                "refresh_token", refreshToken, "grant_type", "refresh_token")
                : form(net, tokenUrl, "client_id", id, "client_secret", secret,
                "refresh_token", refreshToken, "grant_type", "refresh_token"));
    }

    /** The same for a sign-in on the car's screen ({@link CloudWebLogin}): the verifier stands in for a secret. */
    Tokens exchangeOwn(Net net, String verifier, String redirect, String code) throws IOException {
        return lasting(form(net, tokenUrl, "client_id", id, "code", code, "code_verifier", verifier,
                "redirect_uri", redirect, "grant_type", "authorization_code"));
    }

    private static Tokens tokens(String r) throws IOException {
        Tokens t = new Tokens();
        t.access = need(r, "access_token");
        t.refresh = field(r, "refresh_token");
        t.expiresInS = number(r, "expires_in", 3600);
        return t;
    }

    /** Withdraws the app's access at the service. */
    abstract void revoke(Net net, String refreshToken) throws IOException;

    /** Whose account it is, as the driver knows it (an e-mail address): shown, never sent anywhere. */
    abstract String account(Net net, String access) throws IOException;

    /** {used, total} bytes of the account; total 0 when it has no limit. */
    abstract long[] space(Net net, String access) throws IOException;

    // ── files ───────────────────────────────────────────────────────────────

    /** Our folder's id. */
    abstract String folder(Net net, String access, String name) throws IOException;

    /** Is a file we sent still there, and not in the bin? */
    abstract boolean exists(Net net, String access, String fileId) throws IOException;

    /** Opens an upload, good for about a week, and returns all that going on with it needs. */
    abstract String startUpload(Net net, String access, String folder, String name, long length) throws IOException;

    /**
     * As startUpload, but the bytes become a new version of a file of ours, {@code fileId}, named
     * {@code name}: the same file to the PC that syncs the folder, not a second one beside it.
     */
    abstract String startReplace(Net net, String access, String fileId, String name, long length) throws IOException;

    abstract Progress progress(Net net, String access, String session, long length) throws IOException;

    /** Bytes [from, to) of the file. An error in {@code body} ends the request and passes through. */
    abstract Progress put(Net net, String access, String session, long from, long to, long length, Body body) throws IOException;

    /** The account has no room left. */
    abstract boolean isFull(Refused e);

    /** Every file in our folder (the app sees no other), all pages of the answer. */
    abstract List<Item> list(Net net, String access, String folder) throws IOException;

    /**
     * Deletes a file we sent, for good where the service allows it: a file in the bin still counts
     * against the account, and making room is why this is called (CloudPrune). Already gone is fine.
     */
    abstract void delete(Net net, String access, String fileId) throws IOException;

    // ── HTTP ────────────────────────────────────────────────────────────────

    static HttpURLConnection open(Net net, String method, String url, String access) throws IOException {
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

    static String request(Net net, String method, String url, String access, String json) throws IOException {
        HttpURLConnection c = open(net, method, url, access);
        try {
            if (json != null) send(c, "application/json; charset=UTF-8", json);
            return check(c);
        } finally {
            c.disconnect();
        }
    }

    static String form(Net net, String url, String... pairs) throws IOException {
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

    static void send(HttpURLConnection c, String type, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        c.setRequestProperty("Content-Type", type);
        c.setDoOutput(true);
        c.setFixedLengthStreamingMode(b.length);
        try (OutputStream out = c.getOutputStream()) {
            out.write(b);
        }
    }

    /** The body of a 2xx answer; anything else is Refused. */
    static String check(HttpURLConnection c) throws IOException {
        int code = c.getResponseCode();
        if (code >= 200 && code < 300) return text(c.getInputStream());
        String body = text(c.getErrorStream());
        String reason = field(body, "reason");
        if (reason == null) reason = field(body, "error");
        if (reason == null) reason = field(body, "error_summary");
        throw new Refused(code, reason == null ? "" : reason, body);
    }

    static String text(InputStream in) throws IOException {
        if (in == null) return "";
        try (InputStream s = in) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            for (int n; out.size() < 256 * 1024 && (n = s.read(buf)) > 0; ) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    static String enc(String s) throws IOException {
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

    static String unescape(String s) {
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

    /** The objects of the array called {@code name}, each as its own text (strings and nesting respected). */
    static List<String> objects(String json, String name) {
        List<String> out = new ArrayList<>();
        int at = json.indexOf("\"" + name + "\"");
        if (at < 0) return out;
        at = json.indexOf('[', at);
        if (at < 0) return out;
        int depth = 0;
        int from = -1;
        boolean text = false;
        for (int i = at + 1; i < json.length(); i++) {
            char c = json.charAt(i);
            if (text) {
                if (c == '\\') i++;
                else if (c == '"') text = false;
            } else if (c == '"') {
                text = true;
            } else if (c == '{' || c == '[') {
                if (depth++ == 0) from = i;
            } else if (c == '}' || c == ']') {
                if (depth == 0) break; // the array's own end
                if (--depth == 0 && from >= 0) {
                    out.add(json.substring(from, i + 1));
                    from = -1;
                }
            }
        }
        return out;
    }

    static String need(String json, String name) throws IOException {
        String v = field(json, name);
        if (v == null || v.isEmpty()) throw new IOException("answer without " + name);
        return v;
    }

    static long number(String json, String name, long otherwise) {
        try {
            return Long.parseLong(field(json, name));
        } catch (NumberFormatException e) {
            return otherwise;
        }
    }

    static String quote(String s) {
        StringBuilder b = new StringBuilder();
        TripExportSite.quote(b, s);
        return b.toString();
    }
}
