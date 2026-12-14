package com.havalh6.viewer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * One HTTPS call at a time for the cloud copy. The body of a reply is capped, and the clip itself
 * is streamed from disk. {@link #abort()} drops the call in flight when the driver disconnects.
 */
final class CloudHttp {
    static final int MAX_REPLY = 1024 * 1024;

    static final class Reply {
        final int code;
        final String body;
        final String location;

        Reply(int code, String body, String location) {
            this.code = code;
            this.body = body == null ? "" : body;
            this.location = location == null ? "" : location;
        }
    }

    interface Wrote {
        void bytes(int n);
    }

    private static volatile HttpURLConnection current;

    private CloudHttp() {}

    static void abort() {
        HttpURLConnection c = current;
        if (c != null) c.disconnect();
    }

    static Reply get(String url, String[] headers, int readMs) throws IOException {
        return send("GET", url, null, null, null, headers, readMs, null);
    }

    static Reply post(String url, String type, byte[] body, String[] headers, int readMs) throws IOException {
        return send("POST", url, type, body, null, headers, readMs, null);
    }

    static Reply putFile(String url, String type, File file, String[] headers, int readMs, Wrote wrote) throws IOException {
        return send("PUT", url, type, null, file, headers, readMs, wrote);
    }

    static Reply postFile(String url, String type, File file, String[] headers, int readMs, Wrote wrote) throws IOException {
        return send("POST", url, type, null, file, headers, readMs, wrote);
    }

    private static Reply send(String method, String url, String type, byte[] body, File file,
            String[] headers, int readMs, Wrote wrote) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        current = conn;
        try {
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(15_000);
            conn.setReadTimeout(readMs);
            conn.setRequestMethod(method);
            conn.setRequestProperty("User-Agent", "ImpulseLauncher");
            if (type != null) conn.setRequestProperty("Content-Type", type);
            if (headers != null) {
                for (int i = 0; i + 1 < headers.length; i += 2) {
                    conn.setRequestProperty(headers[i], headers[i + 1]);
                }
            }
            if (body != null || file != null) {
                conn.setDoOutput(true);
                long len = body != null ? body.length : file.length();
                conn.setFixedLengthStreamingMode(len);
                OutputStream out = conn.getOutputStream();
                if (body != null) {
                    out.write(body);
                } else {
                    byte[] buf = new byte[256 * 1024];
                    try (FileInputStream in = new FileInputStream(file)) {
                        for (int n; (n = in.read(buf)) > 0; ) {
                            out.write(buf, 0, n);
                            if (wrote != null) wrote.bytes(n);
                        }
                    }
                }
                out.flush();
            }
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            return new Reply(code, read(in), conn.getHeaderField("Location"));
        } finally {
            if (current == conn) current = null;
            conn.disconnect();
        }
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8 * 1024];
        int got = 0;
        try {
            for (int n; got < MAX_REPLY && (n = in.read(buf)) > 0; ) {
                int take = Math.min(n, MAX_REPLY - got);
                out.write(buf, 0, take);
                got += take;
            }
        } finally {
            in.close();
        }
        return out.toString("UTF-8");
    }
}
