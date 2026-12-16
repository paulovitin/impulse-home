package com.havalh6.viewer;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.zip.GZIPInputStream;

public class TripLinkTest {
    private static final String T = "abcdefghijkmnpqrstuvwxyz23";
    private static final String STEM = "viagens-20261025-121141";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();
    private TripExportSite site;
    private long sent;
    private int seen;

    @Before
    public void files() throws IOException {
        Files.write(tmp.newFile(STEM + ".csv").toPath(), "0123456789".getBytes(StandardCharsets.US_ASCII));
        Files.write(tmp.newFile("trips.db").toPath(), new byte[9]);
        File clip = tmp.newFile("cam-1.mp4");
        Files.write(clip.toPath(), TripMp4Test.clip("hvc1", 1, 40, 41, 42));
        Files.write(tmp.newFile("cam-1.tlm").toPath(), "h6tlm 1 5\n0 spd \"9\"\n".getBytes(StandardCharsets.US_ASCII));
        site = new TripExportSite(tmp.getRoot(), STEM, Collections.singletonList(new TripExportSite.Trip(1_796_925_000_000L,
                Collections.singletonList(new TripMp4.Source(clip, 5)), () -> "{\"trips\":[1]}")));
    }

    /** {status line, headers, body}. */
    private byte[][] ask(String request) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        TripLink.answer(new ByteArrayInputStream(request.replace("\n", "\r\n").getBytes(StandardCharsets.US_ASCII)), out, T, site,
                new TripLink.Watch() {
                    @Override
                    public void seen() {
                        seen++;
                    }

                    @Override
                    public void sent(TripLink.Item item, long n) {
                        sent += n;
                    }
                });
        byte[] b = out.toByteArray();
        String s = new String(b, StandardCharsets.ISO_8859_1);
        int line = s.indexOf("\r\n"), end = s.indexOf("\r\n\r\n");
        return new byte[][] {Arrays.copyOf(b, line), Arrays.copyOfRange(b, line + 2, end), Arrays.copyOfRange(b, end + 4, b.length)};
    }

    private static String text(byte[] b) {
        return new String(b, StandardCharsets.UTF_8);
    }

    private byte[][] get(String name, String headers) throws IOException {
        return ask("GET /" + T + "/" + name + " HTTP/1.1\n" + headers + "\n");
    }

    @Test
    public void onlyTheTokenOpensIt() throws IOException {
        for (String target : new String[] {"/", "/" + T, "/wrong/", "/" + T + "x/", "/" + T.substring(1) + "/", "/wrong/" + STEM + ".csv"}) {
            assertEquals("HTTP/1.1 404 Not Found", text(ask("GET " + target + " HTTP/1.1\n\n")[0]));
        }
        assertEquals("HTTP/1.1 404 Not Found", text(ask("POST /" + T + "/ HTTP/1.1\n\n")[0]));
        assertEquals("a wrong token must not keep the link alive", 0, seen);
        assertEquals("HTTP/1.1 200 OK", text(get("", "")[0]));
        assertEquals(1, seen);
        assertNull(TripLink.path("/" + T + "/", ""));
    }

    @Test
    public void nothingOutsideTheExportIsReachable() throws IOException {
        for (String name : new String[] {"trips.db", "../trips.db", "cam-1.mp4", "viagens-20261025-000000.csv", STEM + ".zip"}) {
            assertEquals(name, "HTTP/1.1 404 Not Found", text(get(name, "")[0]));
        }
        assertEquals("0123456789", text(get(STEM + ".csv?x=1", "")[2]));
    }

    @Test
    public void aDownloadResumesWhereItStopped() throws IOException {
        byte[][] r = get(STEM + ".csv", "Range: bytes=4-\n");
        assertEquals("HTTP/1.1 206 Partial Content", text(r[0]));
        assertTrue(text(r[1]).contains("Content-Range: bytes 4-9/10"));
        assertTrue(text(r[1]).contains("Content-Length: 6\r\n"));
        assertEquals("456789", text(r[2]));
        String tag = "\"" + STEM + ".csv-10\"";
        assertTrue(text(r[1]).contains("ETag: " + tag));
        assertEquals("89", text(get(STEM + ".csv", "Range: bytes=-2\nIf-Range: " + tag + "\n")[2]));
        assertEquals("another file: start over", "0123456789",
                text(get(STEM + ".csv", "Range: bytes=-2\nIf-Range: \"old\"\n")[2]));
        r = get(STEM + ".csv", "Range: bytes=10-\n");
        assertEquals("HTTP/1.1 416 Range Not Satisfiable", text(r[0]));
        assertTrue(text(r[1]).contains("Content-Range: bytes */10"));
    }

    @Test
    public void rangesAreReadAsTheStandardSays() {
        assertArrayEquals(new long[] {0, 1}, TripLink.range("bytes=0-0", 10));
        assertArrayEquals(new long[] {2, 10}, TripLink.range("bytes=2-99", 10));
        assertArrayEquals(new long[] {0, 10}, TripLink.range("bytes=-99", 10));
        assertArrayEquals(new long[0], TripLink.range("bytes=-0", 10));
        for (String all : new String[] {null, "bytes=0-1,4-5", "bytes=5-2", "items=0-1", "bytes=x-", "bytes=", "bytes=-"}) {
            assertNull(all, TripLink.range(all, 10));
        }
    }

    @Test
    public void headSendsNoBody() throws IOException {
        byte[][] r = ask("HEAD /" + T + "/" + STEM + ".csv HTTP/1.1\n\n");
        assertTrue(text(r[1]).contains("Content-Length: 10\r\n"));
        assertTrue(text(r[1]).contains("Accept-Ranges: bytes"));
        assertEquals(0, r[2].length);
        assertEquals(0, sent);
    }

    @Test
    public void anEndlessRequestIsCutOff() throws IOException {
        char[] big = new char[5000];
        Arrays.fill(big, 'a');
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 500; i++) many.append("a: b\n");
        for (String headers : new String[] {"X: " + new String(big) + "\n", many.toString()}) {
            try {
                get("", headers);
                fail();
            } catch (IOException expected) {
            }
        }
    }

    @Test
    public void theVideoCarriesItsTrip() throws IOException {
        String name = TripExport.videoName(1_796_925_000_000L, 1);
        assertTrue(text(get("", "")[2]).contains("href=\"" + name + "\""));
        byte[][] r = get(name, "");
        assertTrue(text(r[1]).contains("Content-Type: video/mp4"));
        assertTrue(text(r[1]).contains("filename=\"" + name + "\""));
        byte[] f = r[2];
        assertEquals(3, TripMp4Test.samples(f).size());
        int[] u = TripMp4Test.find(f, 0, f.length, "uuid");
        ByteArrayOutputStream json = new ByteArrayOutputStream();
        try (InputStream z = new GZIPInputStream(new ByteArrayInputStream(f, u[0] + 16, u[1] - u[0] - 16))) {
            for (int c; (c = z.read()) >= 0; ) json.write(c);
        }
        assertEquals("{\"format\":\"impulse-trip-video\",\"version\":1,\"part\":1,\"parts\":1,\"clips\":[{\"start\":5,\"atMs\":0,"
                + "\"ms\":250,\"tlm\":\"h6tlm 1 5\\n0 spd \\\"9\\\"\\n\"}],\"trip\":{\"trips\":[1]}}", text(json.toByteArray()));
        // The second half alone is the second half.
        int half = f.length / 2;
        assertArrayEquals(Arrays.copyOfRange(f, half, f.length), get(name, "Range: bytes=" + half + "-\n")[2]);
    }

    @Test
    public void theVideoGoesOutEvenWhenTheTripsDataCannotBeRead() throws IOException {
        site = new TripExportSite(tmp.getRoot(), STEM, Collections.singletonList(new TripExportSite.Trip(1_796_925_000_000L,
                Collections.singletonList(new TripMp4.Source(new File(tmp.getRoot(), "cam-1.mp4"), 5)),
                () -> { throw new IllegalStateException("database closed"); })));
        assertEquals(3, TripMp4Test.samples(get(TripExport.videoName(1_796_925_000_000L, 1), "")[2]).size());
    }

    @Test
    public void theServerWaitsForThePhoneToHangUp() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getLoopbackAddress());
             Socket phone = new Socket(server.getInetAddress(), server.getLocalPort());
             Socket conn = server.accept()) {
            phone.setSoTimeout(5_000);
            Thread t = new Thread(() -> {
                try {
                    TripLink.talk(conn, 5_000, T, site, new TripLink.Watch() {
                        @Override
                        public void seen() {}

                        @Override
                        public void sent(TripLink.Item item, long n) {}
                    });
                } catch (IOException ignored) {
                }
            });
            t.start();
            phone.getOutputStream().write(("GET /" + T + "/" + STEM + ".csv HTTP/1.1\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            StringBuilder got = new StringBuilder();
            for (int c; (c = phone.getInputStream().read()) >= 0; ) got.append((char) c);
            assertTrue(got.toString().endsWith("0123456789"));
            t.join(200);
            assertTrue("still waiting for the phone", t.isAlive());
            phone.close();
            t.join(2_000);
            assertFalse(t.isAlive());
        }
    }

    @Test
    public void anExportWithoutVideoOffersNone() throws IOException {
        site = new TripExportSite(tmp.getRoot(), STEM, Collections.emptyList());
        assertFalse(text(get("", "")[2]).contains(".mp4"));
        assertEquals("HTTP/1.1 404 Not Found", text(get(TripExport.videoName(1_796_925_000_000L, 1), "")[0]));
    }
}
