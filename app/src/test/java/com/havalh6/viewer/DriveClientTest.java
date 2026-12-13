package com.havalh6.viewer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** DriveClient and DriveUpload against a small Google of our own: no account, no network. */
public class DriveClientTest {
    private Google google;
    private DriveClient drive;
    private final DriveClient.Net net = url -> (HttpURLConnection) url.openConnection();

    @Before
    public void start() throws IOException {
        google = new Google();
        drive = new DriveClient(google.url, google.url, "id&1", "s3cret");
    }

    @After
    public void stop() throws IOException {
        google.close();
    }

    @Test
    public void signsInWithACodeTypedOnThePhone() throws IOException {
        DriveClient.Login l = drive.startLogin(net);
        assertEquals("GQVQ-JKEC", l.userCode);
        assertEquals("https://www.google.com/device", l.url);
        assertTrue(google.lastBody.contains("client_id=id%261&scope=https%3A%2F%2Fwww.googleapis.com%2Fauth%2Fdrive.file"));
        refused(428, "authorization_pending", () -> drive.finishLogin(net, l.deviceCode));
        google.approved = true;
        DriveClient.Tokens t = drive.finishLogin(net, l.deviceCode);
        assertEquals("access-1", t.access);
        assertEquals("1/refresh", t.refresh);
        assertNull(drive.refresh(net, t.refresh).refresh);
        drive.revoke(net, t.refresh);
        refused(400, "invalid_grant", () -> drive.refresh(net, t.refresh));
    }

    @Test
    public void usesItsOwnFolderAgain() throws IOException {
        String made = drive.folder(net, "access-1", "Impulse");
        assertEquals(made, drive.folder(net, "access-1", "Impulse"));
        assertEquals(1, google.folders);
        assertFalse(drive.exists(net, "access-1", "nothing"));
    }

    @Test
    public void sendsAVideoWhole() throws Exception {
        Fixture f = new Fixture(20_000_000);
        assertEquals("file-1", f.send(new Always()));
        assertArrayEquals(f.whole(), google.file);
        assertEquals("viagem-", google.name.substring(0, 7));
        assertTrue(drive.exists(net, "access-1", "file-1"));
        assertNull(f.job.session);
        assertEquals(1, f.job.part);
    }

    @Test
    public void goesOnWhereTheConnectionDropped() throws Exception {
        Fixture f = new Fixture(20_000_000);
        google.dropAfter = 11_000_000;
        try {
            f.send(new Always());
            fail();
        } catch (DriveClient.Refused e) {
            throw e;
        } catch (IOException expected) {
            // the connection
        }
        long had = google.held.size();
        assertTrue(had >= DriveClient.CHUNK && had < 20_000_000);
        f.send(new Always());
        assertArrayEquals(f.whole(), google.file);
        assertEquals("one upload, not two", 1, google.sessions);
        assertTrue("only the rest is sent again", google.received < f.whole().length + DriveClient.CHUNK);
    }

    @Test
    public void stopsWhenTheCarDrivesOffAndGoesOnLater() throws Exception {
        Fixture f = new Fixture(20_000_000);
        Always host = new Always();
        host.until = 9_000_000;
        try {
            f.send(host);
            fail();
        } catch (DriveUpload.Paused expected) {
            assertTrue(host.at >= 9_000_000 && host.at < 10_000_000);
        }
        // As after a restart: only what was saved is left.
        DriveUpload.Job again = new DriveUpload.Job(f.job.trip, f.job.askedAt);
        again.part = f.job.part;
        again.session = f.job.session;
        again.signature = f.job.signature;
        f.job = again;
        f.send(new Always());
        assertArrayEquals(f.whole(), google.file);
        assertEquals(1, google.sessions);
    }

    @Test
    public void startsOverWhenGoogleForgotTheUploadOrTheTripChanged() throws Exception {
        Fixture f = new Fixture(9_000_000);
        f.job.session = google.url + "/session/99";
        f.job.signature = f.videos.get(0).signature();
        f.send(new Always());
        assertArrayEquals(f.whole(), google.file);

        Fixture g = new Fixture(9_000_000);
        Always host = new Always();
        host.until = 8_500_000;
        try {
            g.send(host);
            fail();
        } catch (DriveUpload.Paused expected) {
            // now the trip's data changes
        }
        int before = google.sessions;
        g.data = "{\"trips\":[1]}";
        g.lay();
        g.send(new Always());
        assertEquals(before + 1, google.sessions);
        assertArrayEquals(g.whole(), google.file);
    }

    @Test
    public void sameTripSameBytes() throws Exception {
        Fixture f = new Fixture(50_000);
        long one = f.videos.get(0).signature();
        byte[] bytes = f.whole();
        f.lay();
        assertEquals(one, f.videos.get(0).signature());
        assertArrayEquals(bytes, f.whole());
    }

    @Test
    public void saysWhyGoogleRefused() throws Exception {
        Fixture f = new Fixture(50_000);
        google.full = true;
        refused(403, "storageQuotaExceeded", () -> f.send(new Always()));
        google.full = false;
        refused(401, "authError", () -> drive.folder(net, "old", "Impulse"));
    }

    @Test
    public void readsTheAnswers() {
        assertEquals("a\"b/cé", DriveClient.field("{\"x\": 1, \"k\" : \"a\\\"b\\/c\\u00e9\"}", "k"));
        assertEquals("1800", DriveClient.field("{\"expires_in\": 1800}", "expires_in"));
        assertNull(DriveClient.field("{\"error\": {\"code\": 403}}", "error"));
        assertNull(DriveClient.field("{\"k\": null}", "k"));
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private interface Call {
        void run() throws Exception;
    }

    private static void refused(int code, String reason, Call call) {
        try {
            call.run();
        } catch (DriveClient.Refused e) {
            assertEquals(code, e.code);
            assertEquals(reason, e.reason);
            return;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        fail("not refused");
    }

    private static class Always implements DriveUpload.Host {
        long until = Long.MAX_VALUE;
        long at;

        @Override
        public boolean go() {
            return at < until;
        }

        @Override
        public void progress(long done, long total) {
            assertTrue(done <= total);
            at = done;
        }

        @Override
        public void save() {
        }
    }

    /** A trip of one clip of about {@code size} bytes. */
    private final class Fixture {
        final File dir = java.nio.file.Files.createTempDirectory("drive").toFile();
        final List<TripMp4.Source> clips = new ArrayList<>();
        String data = "{\"trips\":[]}";
        List<TripExportSite.Video> videos;
        DriveUpload.Job job = new DriveUpload.Job(1_796_925_736_000L, 5);

        Fixture(int size) throws IOException {
            File f = new File(dir, "cam-20261210-150216.mp4");
            java.nio.file.Files.write(f.toPath(), TripMp4Test.clip("hvc1", 1, size / 2, size / 4, size / 4));
            clips.add(new TripMp4.Source(f, 1_796_925_736_000L));
            lay();
        }

        void lay() throws IOException {
            videos = TripExportSite.videosOf(new TripExportSite.Trip(job.trip, clips, () -> data));
        }

        byte[] whole() throws IOException {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            videos.get(0).write(out, 0, videos.get(0).length());
            return out.toByteArray();
        }

        String send(DriveUpload.Host host) throws IOException {
            return DriveUpload.send(drive, net, "access-1", "folder-1", videos, job, host);
        }
    }

    /** The answers of Google's sign-in and Drive servers, as their documentation gives them. */
    private static final class Google implements Closeable {
        final ServerSocket socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        final String url = "http://127.0.0.1:" + socket.getLocalPort();
        volatile boolean approved, revoked, full;
        volatile int folders, sessions;
        volatile long dropAfter = -1, received, length;
        volatile String lastBody = "", name = "";
        volatile byte[] file;
        ByteArrayOutputStream held = new ByteArrayOutputStream();

        Google() throws IOException {
            Thread t = new Thread(() -> {
                while (!socket.isClosed()) {
                    try (Socket s = socket.accept()) {
                        serve(s);
                    } catch (IOException e) {
                        // a dropped connection, or the end
                    }
                }
            });
            t.setDaemon(true);
            t.start();
        }

        private void serve(Socket s) throws IOException {
            InputStream in = new BufferedInputStream(s.getInputStream());
            String line = line(in);
            if (line == null) return;
            String method = line.split(" ")[0], path = line.split(" ")[1];
            String auth = "", range = "";
            long n = 0;
            for (String h; (h = line(in)) != null && !h.isEmpty(); ) {
                String l = h.toLowerCase(Locale.US);
                if (l.startsWith("content-length:")) n = Long.parseLong(h.substring(15).trim());
                if (l.startsWith("authorization:")) auth = h.substring(14).trim();
                if (l.startsWith("content-range:")) range = h.substring(14).trim();
                if (l.startsWith("x-upload-content-length:")) length = Long.parseLong(h.substring(24).trim());
            }
            if (path.startsWith("/session/")) {
                session(s, in, path, range, n);
                return;
            }
            byte[] body = new byte[(int) n];
            for (int at = 0; at < n; ) at += in.read(body, at, (int) n - at);
            lastBody = new String(body, StandardCharsets.UTF_8);
            if (path.equals("/device/code")) {
                answer(s, 200, "", "{\n  \"device_code\": \"4/4-GMM\",\n  \"user_code\": \"GQVQ-JKEC\",\n"
                        + "  \"verification_url\": \"https:\\/\\/www.google.com\\/device\",\n  \"expires_in\": 1800,\n  \"interval\": 5\n}");
            } else if (path.equals("/token") && lastBody.contains("device_code=4%2F4-GMM")) {
                if (!approved) answer(s, 428, "", "{\"error\": \"authorization_pending\", \"error_description\": \"Precondition Required\"}");
                else answer(s, 200, "", "{\"access_token\": \"access-1\", \"expires_in\": 3920, \"refresh_token\": \"1/refresh\", \"token_type\": \"Bearer\"}");
            } else if (path.equals("/token")) {
                if (revoked || !lastBody.contains("client_secret=s3cret")) answer(s, 400, "", "{\"error\": \"invalid_grant\"}");
                else answer(s, 200, "", "{\"access_token\": \"access-2\", \"expires_in\": 3920}");
            } else if (path.equals("/revoke")) {
                revoked = true;
                answer(s, 200, "", "{}");
            } else if (!auth.equals("Bearer access-1")) {
                answer(s, 401, "", "{\"error\": {\"code\": 401, \"errors\": [{\"reason\": \"authError\"}]}}");
            } else if (path.startsWith("/upload/drive/v3/files?uploadType=resumable")) {
                if (full) {
                    answer(s, 403, "", "{\"error\": {\"errors\": [{\"domain\": \"global\", \"reason\": \"storageQuotaExceeded\"}], \"code\": 403}}");
                    return;
                }
                name = DriveClient.field(lastBody, "name");
                held = new ByteArrayOutputStream();
                sessions++;
                answer(s, 200, "Location: " + url + "/session/" + sessions + "\r\n", "");
            } else if (method.equals("GET") && path.startsWith("/drive/v3/files?")) {
                assertTrue(URLDecoder.decode(path, "UTF-8").contains("name='Impulse' and mimeType="));
                answer(s, 200, "", folders == 0 ? "{\"files\": []}" : "{\"files\": [{\"id\": \"folder-1\"}]}");
            } else if (method.equals("POST")) {
                folders++;
                answer(s, 200, "", "{\"id\": \"folder-1\"}");
            } else if (path.startsWith("/drive/v3/files/file-1")) {
                answer(s, 200, "", "{\"trashed\": false}");
            } else {
                answer(s, 404, "", "{\"error\": {\"errors\": [{\"reason\": \"notFound\"}]}}");
            }
        }

        private void session(Socket s, InputStream in, String path, String range, long n) throws IOException {
            if (!path.equals("/session/" + sessions)) {
                answer(s, 404, "", "");
                return;
            }
            if (!range.startsWith("bytes */")) {
                String[] r = range.substring(6).split("[-/]");
                assertEquals("goes on exactly where it stopped", held.size(), Long.parseLong(r[0]));
                assertEquals(length, Long.parseLong(r[2]));
                assertTrue(Long.parseLong(r[1]) + 1 == length || n % (256 * 1024) == 0);
                byte[] buf = new byte[64 * 1024];
                for (long left = n; left > 0; ) {
                    int k = in.read(buf, 0, (int) Math.min(buf.length, left));
                    if (k < 0) return;
                    held.write(buf, 0, k);
                    received += k;
                    left -= k;
                    if (dropAfter >= 0 && received > dropAfter) {
                        dropAfter = -1;
                        return;
                    }
                }
            }
            if (held.size() == length) {
                file = held.toByteArray();
                answer(s, 200, "", "{\"id\": \"file-1\"}");
            } else {
                answer(s, 308, held.size() == 0 ? "" : "Range: bytes=0-" + (held.size() - 1) + "\r\n", "");
            }
        }

        private static void answer(Socket s, int code, String headers, String body) throws IOException {
            byte[] b = body.getBytes(StandardCharsets.UTF_8);
            s.getOutputStream().write(("HTTP/1.1 " + code + " x\r\nConnection: close\r\nContent-Length: " + b.length + "\r\n"
                    + headers + "\r\n").getBytes(StandardCharsets.UTF_8));
            s.getOutputStream().write(b);
            s.getOutputStream().flush();
            s.shutdownOutput();
            byte[] rest = new byte[1024];
            s.setSoTimeout(2000);
            while (s.getInputStream().read(rest) > 0) { /* the client hangs up first */ }
        }

        private static String line(InputStream in) throws IOException {
            StringBuilder b = new StringBuilder();
            for (int c; (c = in.read()) >= 0; ) {
                if (c == '\n') return b.toString();
                if (c != '\r') b.append((char) c);
            }
            return b.length() == 0 ? null : b.toString();
        }

        @Override
        public void close() throws IOException {
            socket.close();
        }
    }
}
