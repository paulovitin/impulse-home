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
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** CloudLogin, DriveClient, DropboxClient and CloudUpload against small servers of our own: no account, no network. */
public class CloudStoreTest {
    private Google google;
    private CloudStore drive;
    private final CloudStore.Net net = url -> (HttpURLConnection) url.openConnection();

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
    public void signsInFromThePhone() throws IOException {
        CloudLogin l = new CloudLogin(google.url, "gdrive");
        String[] qr = l.url.substring(google.url.length()).split("/");
        assertEquals("g", qr[1]);
        assertEquals(CloudLogin.hash(l.verifier), qr[3]);
        assertTrue(qr[2].matches("[A-Za-z0-9_-]{43}"));
        assertNull(l.take(net));
        assertEquals("what the car shows is the hash of what it asks with", qr[2], CloudLogin.hash(google.lastBody));
        google.taken = "{\"code\":\"4/abc\"}";
        String code = l.take(net);
        assertEquals("4/abc", code);
        CloudStore.Tokens t = drive.exchange(net, l, code);
        assertTrue(google.lastBody.contains("code=4%2Fabc&code_verifier=" + l.verifier + "&redirect_uri="));
        assertEquals("access-1", t.access);
        assertEquals("1/refresh", t.refresh);
        assertNull(drive.refresh(net, t.refresh).refresh);
        assertEquals("a@example.com", drive.account(net, "access-1"));
        assertArrayEquals(new long[]{8200000000L, 16106127360L}, drive.space(net, "access-1"));
        google.unlimited = true;
        assertEquals("no limit", 0, drive.space(net, "access-1")[1]);
        drive.revoke(net, t.refresh);
        refused(400, "invalid_grant", () -> drive.refresh(net, t.refresh));
        google.taken = "{\"error\":\"denied\"}";
        refused(403, "denied", () -> l.take(net));
        assertTrue(new CloudLogin("https://x", "dropbox").url.startsWith("https://x/d/"));
    }

    @Test
    public void signsInWithGooglesShortCode() throws IOException {
        DriveClient d = new DriveClient(google.url, google.url, "id", "s3cret");
        DriveClient.Device v = d.startDevice(net);
        assertEquals("ABCD-EFGH", v.userCode);
        assertEquals("https://www.google.com/device?user_code=ABCD-EFGH", v.url);
        refused(428, "authorization_pending", () -> d.finishDevice(net, v.code));
        google.approved = true;
        assertEquals("1/refresh", d.finishDevice(net, v.code).refresh);
    }

    @Test
    public void signsInOnTheCarsScreen() throws IOException {
        DropboxClient d = new DropboxClient(google.url, google.url, "id", "");
        CloudStore.Tokens t = d.exchangeOwn(net, "verifier", CloudWebLogin.REDIRECT, "code-1");
        assertEquals("1/refresh", t.refresh);
        assertEquals("client_id=id&code=code-1&code_verifier=verifier&redirect_uri=http%3A%2F%2Flocalhost%2Fimpulse-dropbox"
                + "&grant_type=authorization_code", google.lastBody);
        String url = CloudWebLogin.authorize("id", "dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk", "st");
        assertTrue(url.contains("&redirect_uri=http%3A%2F%2Flocalhost%2Fimpulse-dropbox&"));
        assertTrue(url.endsWith("&code_challenge=E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM&state=st"));
    }

    @Test
    public void takesOnlyThisSignInsAnswer() {
        String back = CloudWebLogin.REDIRECT;
        assertEquals("abc+/=", CloudWebLogin.answer(back + "?code=abc%2B%2F%3D&state=st", "st"));
        assertEquals("abc", CloudWebLogin.answer(back + "?state=st&code=abc#_=_", "st"));
        assertEquals("said no there", "", CloudWebLogin.answer(back + "?error=access_denied&state=st", "st"));
        assertNull("another sign-in", CloudWebLogin.answer(back + "?code=abc&state=other", "st"));
        assertNull("no state", CloudWebLogin.answer(back + "?code=abc", "st"));
        assertNull("no code", CloudWebLogin.answer(back + "?state=st", "st"));
        assertNull("not ours", CloudWebLogin.answer("https://www.dropbox.com/oauth2/authorize?code=abc&state=st", "st"));
        assertFalse(CloudWebLogin.isBack(back + "-other?code=abc"));
        assertFalse(CloudWebLogin.isBack("https://evil.example/?r=" + back));
        assertTrue(CloudWebLogin.isBack(back + "?code=abc"));
    }

    @Test
    public void hashesAsTheRelayDoes() {
        // RFC 7636, appendix B.
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", CloudLogin.hash("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"));
    }

    // The same upload, to Dropbox.

    @Test
    public void dropboxSendsAndGoesOn() throws Exception {
        drive = new DropboxClient(google.url, google.url, "id", "s3cret");
        Fixture f = new Fixture(20_000_000);
        google.dropAfter = 11_000_000;
        try {
            f.send(new Always());
            fail();
        } catch (CloudStore.Refused e) {
            throw e;
        } catch (IOException expected) {
            // the connection
        }
        assertEquals("id:1", f.send(new Always()));
        assertArrayEquals(f.whole(), google.file);
        assertEquals("one upload, not two", 1, google.sessions);
        assertTrue(google.name.startsWith("/viagem-") && google.name.endsWith(".mp4"));
        assertTrue(drive.exists(net, "access-1", "id:1"));
        assertFalse(drive.exists(net, "access-1", "id:2"));
        assertEquals("b@example.com", drive.account(net, "access-1"));
        assertArrayEquals(new long[]{314159265L, 10000000000L}, drive.space(net, "access-1"));
        google.team = true;
        assertArrayEquals(new long[]{900L, 1000L}, drive.space(net, "access-1"));
    }

    /** CloudSite: a file there gets a new version of itself, never a second one beside it. */
    @Test
    public void bothWriteOverAFileOfOurs() throws Exception {
        byte[] js = "window.IMPULSE_TRIPS = {};".getBytes(StandardCharsets.UTF_8);
        String s = drive.startReplace(net, "access-1", "file-7", "viagens.js", js.length);
        assertEquals("file-1", drive.put(net, "access-1", s, 0, js.length, js.length, out -> out.write(js)).fileId);
        assertEquals("file-7", google.replaced);
        assertEquals("PATCH", google.override);
        assertEquals("text/javascript", google.uploadType);
        assertArrayEquals(js, google.file);

        CloudStore box = new DropboxClient(google.url, google.url, "id", "s3cret");
        s = box.startReplace(net, "access-1", "id:9", "viagens.js", js.length);
        assertEquals("id:1", box.put(net, "access-1", s, 0, js.length, js.length, out -> out.write(js)).fileId);
        assertEquals("/viagens.js", google.name);
        assertEquals("overwrite", google.mode);
        assertArrayEquals(js, google.file);
        s = box.startUpload(net, "access-1", "", "viagem-1.mp4", js.length);
        box.put(net, "access-1", s, 0, js.length, js.length, out -> out.write(js));
        assertEquals("a video still goes beside", "add", google.mode);
    }

    @Test
    public void dropboxStartsOverAndSaysFull() throws Exception {
        drive = new DropboxClient(google.url, google.url, "id", "s3cret");
        Fixture f = new Fixture(50_000);
        f.job.session = "gone/viagem.mp4";
        f.job.signature = f.videos.get(0).signature();
        f.send(new Always());
        assertArrayEquals(f.whole(), google.file);
        google.full = true;
        Fixture g = new Fixture(50_000);
        try {
            g.send(new Always());
            fail();
        } catch (CloudStore.Refused e) {
            assertTrue(drive.isFull(e));
        }
    }

    @Test
    public void driveListsOurFolderPageByPageAndDeletesForGood() throws IOException {
        google.store("file-a", "viagem-20261201-0800.mp4", 300);
        google.store("file-b", "viagem-20261201-0800-2.mp4", 200);
        google.store("file-c", "viagem-20261202-0900.mp4", 400);
        List<CloudStore.Item> got = drive.list(net, "access-1", "folder-1");
        assertEquals(3, got.size());
        assertEquals("file-c", got.get(2).id);
        assertEquals("viagem-20261202-0900.mp4", got.get(2).name);
        assertEquals(400, got.get(2).size);
        drive.delete(net, "access-1", "file-a");
        assertEquals(Arrays.asList("file-a"), google.deleted);
        assertEquals(2, drive.list(net, "access-1", "folder-1").size());
        drive.delete(net, "access-1", "file-a");
        assertEquals("already gone is fine", 1, google.deleted.size());
    }

    @Test
    public void dropboxListsItsFilesOnlyAndDeletes() throws IOException {
        drive = new DropboxClient(google.url, google.url, "id", "s3cret");
        google.store("id:a", "viagem-20261201-0800.mp4", 300);
        google.store("id:b", "viagem-20261202-0900.mp4", 400);
        google.store("id:c", "viagem-20261203-1000.mp4", 100);
        List<CloudStore.Item> got = drive.list(net, "access-1", "");
        assertEquals("three files over two pages, and not the folder", 3, got.size());
        assertEquals("id:b", got.get(1).id);
        assertEquals(400, got.get(1).size);
        drive.delete(net, "access-1", "id:b");
        assertEquals(Arrays.asList("id:b"), google.deleted);
        drive.delete(net, "access-1", "id:b");
        assertEquals("already gone is fine", 1, google.deleted.size());
        assertEquals(2, drive.list(net, "access-1", "").size());
    }

    @Test
    public void readsTheObjectsOfAnArray() {
        List<String> o = CloudStore.objects("{\"entries\": [{\"name\": \"a}[\\\"\", \"x\": {\"id\": 1}}, {\"name\": \"b\"}], \"more\": [{}]}", "entries");
        assertEquals(2, o.size());
        assertEquals("a}[\"", CloudStore.field(o.get(0), "name"));
        assertEquals("b", CloudStore.field(o.get(1), "name"));
        assertTrue(CloudStore.objects("{}", "entries").isEmpty());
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
        } catch (CloudStore.Refused e) {
            throw e;
        } catch (IOException expected) {
            // the connection
        }
        long had = google.held.size();
        assertTrue(had >= CloudStore.CHUNK && had < 20_000_000);
        f.send(new Always());
        assertArrayEquals(f.whole(), google.file);
        assertEquals("one upload, not two", 1, google.sessions);
        assertTrue("only the rest is sent again", google.received < f.whole().length + CloudStore.CHUNK);
    }

    @Test
    public void stopsWhenTheCarDrivesOffAndGoesOnLater() throws Exception {
        Fixture f = new Fixture(20_000_000);
        Always host = new Always();
        host.until = 9_000_000;
        try {
            f.send(host);
            fail();
        } catch (CloudUpload.Paused expected) {
            assertTrue(host.at >= 9_000_000 && host.at < 10_000_000);
        }
        // As after a restart: only what was saved is left.
        CloudUpload.Job again = new CloudUpload.Job(f.job.trip, f.job.askedAt);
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
        } catch (CloudUpload.Paused expected) {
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
        assertEquals("a\"b/cé", CloudStore.field("{\"x\": 1, \"k\" : \"a\\\"b\\/c\\u00e9\"}", "k"));
        assertEquals("1800", CloudStore.field("{\"expires_in\": 1800}", "expires_in"));
        assertNull(CloudStore.field("{\"error\": {\"code\": 403}}", "error"));
        assertNull(CloudStore.field("{\"k\": null}", "k"));
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private interface Call {
        void run() throws Exception;
    }

    private static void refused(int code, String reason, Call call) {
        try {
            call.run();
        } catch (CloudStore.Refused e) {
            assertEquals(code, e.code);
            assertEquals(reason, e.reason);
            return;
        } catch (Exception e) {
            throw new AssertionError(e);
        }
        fail("not refused");
    }

    private static class Always implements CloudUpload.Host {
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
        CloudUpload.Job job = new CloudUpload.Job(1_796_925_736_000L, 5);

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

        String send(CloudUpload.Host host) throws IOException {
            return CloudUpload.send(drive, net, "access-1", "folder-1", videos, job, host);
        }
    }

    /** The answers of Google's sign-in and Drive servers, as their documentation gives them. */
    private static final class Google implements Closeable {
        final ServerSocket socket = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        final String url = "http://127.0.0.1:" + socket.getLocalPort();
        volatile boolean approved, revoked, full, unlimited, team;
        volatile String taken = "{\"error\":\"pending\"}";
        volatile int folders, sessions;
        volatile long dropAfter = -1, received, length;
        volatile String lastBody = "", name = "";
        /** An upload's type, method override, the file it writes over (Drive) and its mode (Dropbox). */
        volatile String uploadType = "", override = "", replaced = "", mode = "";
        volatile byte[] file;
        ByteArrayOutputStream held = new ByteArrayOutputStream();
        /** Our folder's files: {id, name, MB}; and what was deleted, in order. */
        final List<String[]> stored = new ArrayList<>();
        final List<String> deleted = new ArrayList<>();

        void store(String id, String name, long size) {
            stored.add(new String[]{id, name, Long.toString(size)});
        }

        /** Two at a time, so every list has more than one page. */
        private String page(int from, boolean drive) {
            StringBuilder b = new StringBuilder();
            for (int i = from; i < Math.min(from + 2, stored.size()); i++) {
                String[] f = stored.get(i);
                if (b.length() > 0) b.append(", ");
                b.append(drive
                        ? "{\"id\": \"" + f[0] + "\", \"name\": \"" + f[1] + "\", \"size\": \"" + f[2] + "\"}"
                        : "{\".tag\": \"file\", \"name\": \"" + f[1] + "\", \"id\": \"" + f[0] + "\", \"size\": " + f[2]
                                + ", \"sharing_info\": {\"read_only\": false, \"modified_by\": \"dbid:x\"}}");
            }
            if (!drive && from == 0) b.append(", {\".tag\": \"folder\", \"name\": \"outra\", \"id\": \"id:folder\"}");
            return b.toString();
        }

        private boolean remove(String id) {
            for (int i = 0; i < stored.size(); i++) {
                if (stored.get(i)[0].equals(id)) {
                    stored.remove(i);
                    deleted.add(id);
                    return true;
                }
            }
            return false;
        }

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
            String auth = "", range = "", arg = "", type = "";
            long n = 0;
            for (String h; (h = line(in)) != null && !h.isEmpty(); ) {
                String l = h.toLowerCase(Locale.US);
                if (l.startsWith("content-length:")) n = Long.parseLong(h.substring(15).trim());
                if (l.startsWith("authorization:")) auth = h.substring(14).trim();
                if (l.startsWith("content-type:")) type = h.substring(13).trim();
                if (l.startsWith("dropbox-api-arg:")) arg = h.substring(16).trim();
                if (l.startsWith("content-range:")) range = h.substring(14).trim();
                if (l.startsWith("x-upload-content-length:")) length = Long.parseLong(h.substring(24).trim());
                if (l.startsWith("x-upload-content-type:")) uploadType = h.substring(22).trim();
                if (l.startsWith("x-http-method-override:")) override = h.substring(23).trim();
            }
            if (path.startsWith("/session/")) {
                session(s, in, path, range, n);
                return;
            }
            if (path.startsWith("/2/files/upload_session/")) {
                dropbox(s, in, path.substring(24), arg, n);
                return;
            }
            byte[] body = new byte[(int) n];
            for (int at = 0; at < n; ) at += in.read(body, at, (int) n - at);
            lastBody = new String(body, StandardCharsets.UTF_8);
            // As Dropbox: a call with no arguments still takes a JSON body ("null"), or it is a 400.
            if (path.startsWith("/2/") && (!type.startsWith("application/json") || lastBody.isEmpty())) {
                answer(s, 400, "", "Error in call to API function: Bad HTTP \"Content-Type\" header");
                return;
            }
            if (path.equals("/device/code")) {
                answer(s, 200, "", "{\"device_code\": \"dev\", \"user_code\": \"ABCD-EFGH\", \"verification_url\": \"https://www.google.com/device\", \"expires_in\": 1800, \"interval\": 5}");
            } else if (path.equals("/token") && lastBody.contains("device_code=dev")) {
                if (approved) answer(s, 200, "", "{\"access_token\": \"access-1\", \"expires_in\": 3920, \"refresh_token\": \"1/refresh\"}");
                else answer(s, 428, "", "{\"error\": \"authorization_pending\"}");
            } else if (path.equals("/take")) {
                answer(s, 200, "", taken);
            } else if (path.endsWith("/token") && lastBody.contains("grant_type=authorization_code")) {
                answer(s, 200, "", "{\"access_token\": \"access-1\", \"expires_in\": 3920, \"refresh_token\": \"1/refresh\", \"token_type\": \"Bearer\"}");
            } else if (path.equals("/token")) {
                if (revoked || !lastBody.contains("client_secret=s3cret")) answer(s, 400, "", "{\"error\": \"invalid_grant\"}");
                else answer(s, 200, "", "{\"access_token\": \"access-2\", \"expires_in\": 3920}");
            } else if (path.equals("/revoke")) {
                revoked = true;
                answer(s, 200, "", "{}");
            } else if (!auth.equals("Bearer access-1")) {
                answer(s, 401, "", "{\"error\": {\"code\": 401, \"errors\": [{\"reason\": \"authError\"}]}}");
            } else if (path.startsWith("/drive/v3/about?fields=storageQuota")) {
                answer(s, 200, "", "{\"storageQuota\": {" + (unlimited ? "" : "\"limit\": \"16106127360\", ") + "\"usage\": \"8200000000\"}}");
            } else if (path.equals("/2/users/get_space_usage")) {
                answer(s, 200, "", team
                        ? "{\"used\": 5, \"allocation\": {\".tag\": \"team\", \"used\": 900, \"allocated\": 1000}}"
                        : "{\"used\": 314159265, \"allocation\": {\".tag\": \"individual\", \"allocated\": 10000000000}}");
            } else if (path.startsWith("/drive/v3/about")) {
                answer(s, 200, "", "{\"user\": {\"emailAddress\": \"a@example.com\"}}");
            } else if (path.equals("/2/users/get_current_account")) {
                answer(s, 200, "", "{\"account_id\": \"x\", \"email\": \"b@example.com\"}");
            } else if (path.equals("/2/files/list_folder") || path.equals("/2/files/list_folder/continue")) {
                int from = path.endsWith("continue") ? Integer.parseInt(CloudStore.field(lastBody, "cursor").substring(1)) : 0;
                boolean more = from + 2 < stored.size();
                answer(s, 200, "", "{\"entries\": [" + page(from, false) + "], \"cursor\": \"c" + (from + 2) + "\", \"has_more\": " + more + "}");
            } else if (path.equals("/2/files/delete_v2")) {
                if (remove(CloudStore.field(lastBody, "path"))) answer(s, 200, "", "{\"metadata\": {}}");
                else answer(s, 409, "", "{\"error_summary\": \"path_lookup/not_found/..\", \"error\": {\".tag\": \"path_lookup\"}}");
            } else if (method.equals("DELETE") && path.startsWith("/drive/v3/files/")) {
                if (remove(path.substring(16))) answer(s, 204, "", "");
                else answer(s, 404, "", "{\"error\": {\"errors\": [{\"reason\": \"notFound\"}]}}");
            } else if (method.equals("GET") && path.startsWith("/drive/v3/files?") && URLDecoder.decode(path, "UTF-8").contains("'folder-1' in parents")) {
                String token = path.contains("pageToken=") ? path.substring(path.indexOf("pageToken=") + 10) : "p0";
                int from = Integer.parseInt(token.substring(1));
                String next = from + 2 < stored.size() ? "\"nextPageToken\": \"p" + (from + 2) + "\", " : "";
                answer(s, 200, "", "{" + next + "\"files\": [" + page(from, true) + "]}");
            } else if (path.equals("/2/files/get_metadata")) {
                if (lastBody.equals("{\"path\":\"id:1\"}")) answer(s, 200, "", "{\"id\": \"id:1\"}");
                else answer(s, 409, "", "{\"error_summary\": \"path/not_found/..\", \"error\": {\".tag\": \"path\"}}");
            } else if (path.startsWith("/upload/drive/v3/files/") && path.contains("?uploadType=resumable")) {
                replaced = path.substring(23, path.indexOf('?'));
                name = "";
                held = new ByteArrayOutputStream();
                sessions++;
                answer(s, 200, "Location: " + url + "/session/" + sessions + "\r\n", "");
            } else if (path.startsWith("/upload/drive/v3/files?uploadType=resumable")) {
                if (full) {
                    answer(s, 403, "", "{\"error\": {\"errors\": [{\"domain\": \"global\", \"reason\": \"storageQuotaExceeded\"}], \"code\": 403}}");
                    return;
                }
                name = CloudStore.field(lastBody, "name");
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

        private void dropbox(Socket s, InputStream in, String step, String arg, long n) throws IOException {
            if (step.equals("start")) {
                held = new ByteArrayOutputStream();
                sessions++;
                answer(s, 200, "", "{\"session_id\": \"s" + sessions + "\"}");
                return;
            }
            if (!("s" + sessions).equals(CloudStore.field(arg, "session_id"))) {
                answer(s, 409, "", "{\"error_summary\": \"not_found/..\", \"error\": {\".tag\": \"not_found\"}}");
                return;
            }
            boolean right = Long.parseLong(CloudStore.field(arg, "offset")) == held.size();
            byte[] buf = new byte[64 * 1024];
            for (long left = n; left > 0; ) {
                int k = in.read(buf, 0, (int) Math.min(buf.length, left));
                if (k < 0) return;
                if (right) held.write(buf, 0, k);
                received += k;
                left -= k;
                if (dropAfter >= 0 && received > dropAfter) {
                    dropAfter = -1;
                    return;
                }
            }
            if (!right) {
                answer(s, 409, "", "{\"error_summary\": \"incorrect_offset/..\", \"error\": {\".tag\": \"incorrect_offset\", \"correct_offset\": " + held.size() + "}}");
            } else if (step.equals("append_v2")) {
                answer(s, 200, "", "null");
            } else if (full) {
                answer(s, 409, "", "{\"error_summary\": \"path/insufficient_space/..\", \"error\": {\".tag\": \"path\"}}");
            } else {
                name = CloudStore.field(arg, "path");
                mode = CloudStore.field(arg, "mode");
                file = held.toByteArray();
                answer(s, 200, "", "{\"name\": \"x\", \"id\": \"id:1\"}");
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
