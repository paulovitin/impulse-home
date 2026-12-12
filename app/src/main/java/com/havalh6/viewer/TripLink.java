package com.havalh6.viewer;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;

/**
 * The HTTP a phone needs to take a trip over Wi-Fi: GET and HEAD, behind a token, with Range so a
 * big video resumes where the Wi-Fi dropped and plays while it downloads. One request per
 * connection. Sockets and threads are {@link TripExportLink}'s; this half is pure: TripLinkTest.
 */
final class TripLink {
    private static final int MAX_LINE = 2_048;
    private static final int MAX_HEADERS = 64;

    private TripLink() {}

    /** A file the phone can take; it may only exist as it is written (TripMp4). */
    interface Item {
        String name();

        String type();

        long length();

        void write(OutputStream out, long from, long to) throws IOException;
    }

    interface Site {
        /** The page at "/token/". */
        byte[] page() throws IOException;

        /** The item with exactly this name, or null. */
        Item item(String name) throws IOException;
    }

    interface Watch {
        /** A request with the right token came in. */
        void seen();

        /** {@code n} more bytes of the item went out. */
        void sent(Item item, long n);
    }

    /**
     * One connection, start to finish. Our side is closed first and the phone's hang-up waited for:
     * closing both at once can reset the connection while the last of a video is still on its way,
     * and the phone ends up with a file cut short.
     */
    static void talk(Socket conn, int timeoutMs, String token, Site site, Watch watch) throws IOException {
        conn.setSoTimeout(timeoutMs);
        InputStream in = new BufferedInputStream(conn.getInputStream(), 4096);
        answer(in, conn.getOutputStream(), token, site, watch);
        conn.shutdownOutput();
        byte[] rest = new byte[512];
        try {
            for (int i = 0; i < 64 && in.read(rest) >= 0; i++) { }
        } catch (SocketTimeoutException e) {
            // It keeps the connection open: everything was sent, so ours may close.
        }
    }

    static void answer(InputStream in, OutputStream raw, String token, Site site, Watch watch) throws IOException {
        String[] req = line(in).split(" ");
        String range = null, ifRange = null;
        for (int i = 0; ; i++) {
            String h = line(in);
            if (h.isEmpty()) break;
            if (i >= MAX_HEADERS) throw new IOException("headers");
            int c = h.indexOf(':');
            if (c <= 0) continue;
            String k = h.substring(0, c).trim().toLowerCase(Locale.US), v = h.substring(c + 1).trim();
            if (k.equals("range")) range = v;
            else if (k.equals("if-range")) ifRange = v;
        }
        boolean head = req[0].equals("HEAD");
        String name = req.length == 3 && (head || req[0].equals("GET")) ? path(req[1], token) : null;
        if (name == null) {
            text(raw, "404 Not Found", head, "");
            return;
        }
        watch.seen();
        if (name.isEmpty()) {
            byte[] page = site.page();
            head(raw, "200 OK", "text/html; charset=utf-8", page.length, "");
            if (!head) raw.write(page);
            raw.flush();
            return;
        }
        Item item = site.item(name);
        if (item == null) {
            text(raw, "404 Not Found", head, "");
            return;
        }
        long size = item.length();
        String tag = "\"" + item.name() + "-" + size + "\"";
        long[] r = ifRange != null && !ifRange.equals(tag) ? null : range(range, size);
        if (r != null && r.length == 0) {
            text(raw, "416 Range Not Satisfiable", head, "Content-Range: bytes */" + size + "\r\n");
            return;
        }
        long from = r == null ? 0 : r[0], to = r == null ? size : r[1];
        head(raw, r == null ? "200 OK" : "206 Partial Content", item.type(), to - from,
                "Accept-Ranges: bytes\r\nETag: " + tag + "\r\n"
                        + (r == null ? "" : "Content-Range: bytes " + from + "-" + (to - 1) + "/" + size + "\r\n")
                        + "Content-Disposition: attachment; filename=\"" + item.name() + "\"\r\n");
        if (!head) {
            item.write(new OutputStream() {
                @Override
                public void write(int b) throws IOException {
                    write(new byte[] {(byte) b}, 0, 1);
                }

                @Override
                public void write(byte[] b, int off, int len) throws IOException {
                    raw.write(b, off, len);
                    watch.sent(item, len);
                }
            }, from, to);
        }
        raw.flush();
    }

    /** What follows "/token/" in a request target, "" for the page; null when the token is wrong. */
    static String path(String target, String token) {
        if (token == null || token.isEmpty() || target.length() < token.length() + 2 || target.charAt(0) != '/') return null;
        int q = target.indexOf('?');
        String p = q >= 0 ? target.substring(0, q) : target;
        int slash = p.indexOf('/', 1);
        if (slash < 0) return null;
        // Compared whole, so the time it takes says nothing about where it differs.
        boolean ok = MessageDigest.isEqual(p.substring(1, slash).getBytes(StandardCharsets.UTF_8),
                token.getBytes(StandardCharsets.UTF_8));
        return ok ? p.substring(slash + 1) : null;
    }

    /**
     * A Range header as [from, to): null to send everything (none, several ranges, or not bytes),
     * empty when it lies outside the file.
     */
    static long[] range(String header, long size) {
        if (header == null || !header.startsWith("bytes=") || header.indexOf(',') >= 0) return null;
        String v = header.substring(6).trim();
        int dash = v.indexOf('-');
        if (dash < 0) return null;
        try {
            String a = v.substring(0, dash).trim(), b = v.substring(dash + 1).trim();
            if (a.isEmpty()) {
                long last = Long.parseLong(b);
                if (last < 0) return null;
                return last == 0 || size == 0 ? new long[0] : new long[] {Math.max(0, size - last), size};
            }
            long from = Long.parseLong(a), last = b.isEmpty() ? size - 1 : Long.parseLong(b);
            if (from < 0 || last < from && !b.isEmpty()) return null;
            return from >= size ? new long[0] : new long[] {from, Math.min(last, size - 1) + 1};
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String line(InputStream in) throws IOException {
        StringBuilder b = new StringBuilder();
        for (int c; (c = in.read()) != '\n'; ) {
            if (c < 0 || b.length() >= MAX_LINE) throw new IOException("request");
            if (c != '\r') b.append((char) c);
        }
        return b.toString();
    }

    private static void text(OutputStream out, String status, boolean head, String extra) throws IOException {
        byte[] b = status.substring(4).getBytes(StandardCharsets.US_ASCII);
        head(out, status, "text/plain; charset=utf-8", b.length, extra);
        if (!head) out.write(b);
        out.flush();
    }

    private static void head(OutputStream out, String status, String type, long length, String extra) throws IOException {
        out.write(("HTTP/1.1 " + status + "\r\nContent-Type: " + type + "\r\nContent-Length: " + length
                + "\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Content-Type-Options: nosniff\r\n"
                + "Connection: close\r\n" + extra + "\r\n").getBytes(StandardCharsets.US_ASCII));
    }
}
