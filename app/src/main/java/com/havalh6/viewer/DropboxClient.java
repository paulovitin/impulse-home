package com.havalh6.viewer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;

/**
 * Dropbox. The app is registered for "App folder" access: it sees only its own folder (Aplicativos/…),
 * never the rest of the account, so there is no folder to find or make.
 */
final class DropboxClient extends CloudStore {
    /** A call with no arguments still takes a JSON body: with none, Android sends a form type and Dropbox answers 400. */
    private static final String NO_ARGS = "null";

    private final String api;
    private final String content;

    DropboxClient(String id, String secret) {
        this("https://api.dropboxapi.com", "https://content.dropboxapi.com", id, secret);
    }

    DropboxClient(String api, String content, String id, String secret) {
        super(api + "/oauth2/token", id, secret);
        this.api = api;
        this.content = content;
    }

    /** Dropbox withdraws by access token, which ends the refresh token too. */
    @Override
    void revoke(Net net, String refreshToken) throws IOException {
        request(net, "POST", api + "/2/auth/token/revoke", refresh(net, refreshToken).access, NO_ARGS);
    }

    @Override
    String account(Net net, String access) throws IOException {
        String mail = field(request(net, "POST", api + "/2/users/get_current_account", access, NO_ARGS), "email");
        return mail == null ? "" : mail;
    }

    /** In a team's shared space, "allocation" has the team's own "used" beside what it is out of. */
    @Override
    long[] space(Net net, String access) throws IOException {
        String r = request(net, "POST", api + "/2/users/get_space_usage", access, NO_ARGS);
        String all = r.substring(Math.max(0, r.indexOf("\"allocation\"")));
        return new long[]{number(all, "used", number(r, "used", 0)), number(all, "allocated", 0)};
    }

    @Override
    boolean isFull(Refused e) {
        return e.code == 409 && e.reason.contains("insufficient_space");
    }

    @Override
    String folder(Net net, String access, String name) {
        return "";
    }

    @Override
    boolean exists(Net net, String access, String fileId) throws IOException {
        try {
            request(net, "POST", api + "/2/files/get_metadata", access, "{\"path\":" + quote(fileId) + "}");
            return true;
        } catch (Refused e) {
            if (e.code == 409) return false;
            throw e;
        }
    }

    /** The app folder's top level, where every trip goes. Folders in it are not ours: left out. */
    @Override
    List<Item> list(Net net, String access, String folder) throws IOException {
        List<Item> out = new ArrayList<>();
        String r = request(net, "POST", api + "/2/files/list_folder", access, "{\"path\":\"\",\"limit\":2000}");
        while (true) {
            for (String o : objects(r, "entries")) {
                String id = field(o, "id");
                String name = field(o, "name");
                if ("file".equals(field(o, ".tag")) && id != null && name != null) out.add(new Item(id, name, number(o, "size", 0)));
            }
            if (!"true".equals(field(r, "has_more"))) return out;
            r = request(net, "POST", api + "/2/files/list_folder/continue", access, "{\"cursor\":" + quote(need(r, "cursor")) + "}");
        }
    }

    /** Dropbox keeps deleted files for a while, but they no longer count against the account. */
    @Override
    void delete(Net net, String access, String fileId) throws IOException {
        try {
            request(net, "POST", api + "/2/files/delete_v2", access, "{\"path\":" + quote(fileId) + "}");
        } catch (Refused e) {
            if (!(e.code == 409 && e.reason.contains("not_found"))) throw e;
        }
    }

    /**
     * The name is given only when the file is finished, so it travels in the session: "ID/NAME", or
     * "overwrite:ID/NAME" to write over the file of that name rather than beside it.
     */
    @Override
    String startUpload(Net net, String access, String folder, String name, long length) throws IOException {
        return need(upload(net, access, "start", "{\"close\":false}", 0, null), "session_id") + "/" + name;
    }

    /** A file in the app folder is its path: the same name, overwritten. */
    @Override
    String startReplace(Net net, String access, String fileId, String name, long length) throws IOException {
        return OVERWRITE + startUpload(net, access, "", name, length);
    }

    private static final String OVERWRITE = "overwrite:";

    /** The session id, without the mode and the name. */
    private static String sessionId(String session) {
        String s = session.startsWith(OVERWRITE) ? session.substring(OVERWRITE.length()) : session;
        return s.substring(0, s.indexOf('/'));
    }

    /** Dropbox has no question for this: an empty append at the wrong place is answered with the right one. */
    @Override
    Progress progress(Net net, String access, String session, long length) throws IOException {
        Progress p = new Progress();
        try {
            append(net, access, session, 0, 0, null);
        } catch (Refused e) {
            p.next = offset(e, length);
        }
        return p.next == length ? finish(net, access, session, length) : p;
    }

    @Override
    Progress put(Net net, String access, String session, long from, long to, long length, Body body) throws IOException {
        Progress p = new Progress();
        try {
            append(net, access, session, from, to - from, body);
            p.next = to;
        } catch (Refused e) {
            p.next = offset(e, length);
        }
        return p.next == length ? finish(net, access, session, length) : p;
    }

    private static long offset(Refused e, long length) throws IOException {
        long at = e.code == 409 && e.reason.startsWith("incorrect_offset") ? number(e.body, "correct_offset", -1) : -1;
        if (at < 0) throw e;
        if (at > length) throw new IOException("bad offset");
        return at;
    }

    private Progress finish(Net net, String access, String session, long length) throws IOException {
        Progress p = new Progress();
        p.next = length;
        p.fileId = need(upload(net, access, "finish", "{\"cursor\":" + cursor(session, length) + ",\"commit\":{\"path\":"
                + quote("/" + session.substring(session.indexOf('/') + 1))
                + (session.startsWith(OVERWRITE) ? ",\"mode\":\"overwrite\"}}" : ",\"mode\":\"add\",\"autorename\":true}}"), 0, null), "id");
        return p;
    }

    private void append(Net net, String access, String session, long at, long n, Body body) throws IOException {
        upload(net, access, "append_v2", "{\"cursor\":" + cursor(session, at) + ",\"close\":false}", n, body);
    }

    private static String cursor(String session, long at) {
        return "{\"session_id\":" + quote(sessionId(session)) + ",\"offset\":" + at + "}";
    }

    private String upload(Net net, String access, String step, String arg, long n, Body body) throws IOException {
        HttpURLConnection c = open(net, "POST", content + "/2/files/upload_session/" + step, access);
        try {
            c.setRequestProperty("Content-Type", "application/octet-stream");
            c.setRequestProperty("Dropbox-API-Arg", arg);
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(n);
            try (OutputStream out = c.getOutputStream()) {
                if (body != null) body.write(out);
            }
            return check(c);
        } finally {
            c.disconnect();
        }
    }
}
