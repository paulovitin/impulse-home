package com.havalh6.viewer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;

public class RecordingCloudTest {
    @Rule public final TemporaryFolder tmp = new TemporaryFolder();

    private static File write(File dir, String name) throws IOException {
        dir.mkdirs();
        File f = new File(dir, name);
        Files.write(f.toPath(), new byte[] {1, 2, 3});
        return f;
    }

    @Test
    public void oldestUnsentClipAndNothingIsDeleted() throws IOException {
        File root = tmp.newFolder("recordings");
        File newer = write(root, "cam-20260101-100100.mp4");
        File older = write(root, "cam-20260101-090000.mp4");
        write(new File(root, "salvos"), "cam-20260101-080000.mp4");
        write(root, "cam-20260101-110000.mp4.part");
        File ledger = new File(tmp.newFolder("private"), "cloud-sent.txt");

        assertTrue(RecordingCloud.remember(ledger, "cam-20260101-080000.mp4"));
        File next = RecordingCloud.next(RecordingCloud.clips(root), RecordingCloud.readSent(ledger));

        assertEquals("cam-20260101-090000.mp4", next.getName());
        assertTrue(older.isFile());
        assertTrue(newer.isFile());
        assertTrue(new File(root, "cam-20260101-110000.mp4.part").isFile());
        assertTrue(new File(root, "salvos/cam-20260101-080000.mp4").isFile());
    }

    @Test
    public void aBadNameIsNotRemembered() throws IOException {
        File ledger = new File(tmp.newFolder("private"), "cloud-sent.txt");
        assertFalse(RecordingCloud.remember(ledger, "../cam-20260101-090000.mp4"));
        assertFalse(RecordingCloud.remember(ledger, "notes.txt"));
        assertTrue(RecordingCloud.readSent(ledger).isEmpty());
        assertNull(RecordingCloud.next(Collections.<File>emptyList(), RecordingCloud.readSent(ledger)));
    }

    @Test
    public void statusFollowsTheClipsInTheRecording() {
        assertEquals("queued", RecordingCloud.status(
                Arrays.asList("cam-20260101-090000.mp4", "cam-20260101-090100.mp4"),
                Collections.<String>emptySet(), null));
        java.util.Set<String> sent = new java.util.HashSet<String>();
        sent.add("cam-20260101-090000.mp4");
        sent.add("cam-20260101-090100.mp4");
        assertEquals("sent", RecordingCloud.status(
                Arrays.asList("cam-20260101-090000.mp4", "cam-20260101-090100.mp4"), sent, null));
        assertEquals("sending", RecordingCloud.status(
                Arrays.asList("cam-20260101-090000.mp4", "cam-20260101-090100.mp4"),
                Collections.singleton("cam-20260101-090000.mp4"), "cam-20260101-090100.mp4"));
        assertEquals("queued", RecordingCloud.status(
                Arrays.asList("cam-20260101-090000.mp4"), Collections.<String>emptySet(), null));
        assertEquals("", RecordingCloud.status(Collections.<String>emptyList(), sent, null));
    }

    @Test
    public void googleSignInUrlUsesTheCompleteLink() {
        assertEquals("https://www.google.com/device?user_code=WDJB-MJHT",
                RecordingCloud.signInUrl("https://www.google.com/device?user_code=WDJB-MJHT",
                        "https://www.google.com/device", "OTHER"));
    }

    @Test
    public void googleSignInUrlAddsTheCodeAndKeepsAnExistingQuery() {
        assertEquals("https://www.google.com/device?user_code=WDJB-MJHT",
                RecordingCloud.signInUrl("", "https://www.google.com/device", "WDJB-MJHT"));
        assertEquals("https://www.google.com/device?flow=tv&user_code=WDJB-MJHT",
                RecordingCloud.signInUrl(null, "https://www.google.com/device?flow=tv", "WDJB-MJHT"));
    }

    @Test
    public void googleSignInUrlRefusesAPageThatIsNotHttps() {
        assertEquals("", RecordingCloud.signInUrl("", "http://www.google.com/device", "WDJB-MJHT"));
        assertEquals("https://www.google.com/device?user_code=WDJB-MJHT",
                RecordingCloud.signInUrl("http://evil.example/device", "https://www.google.com/device", "WDJB-MJHT"));
        assertEquals("", RecordingCloud.signInUrl("http://evil.example/device", "http://www.google.com/device", "WDJB-MJHT"));
        assertEquals("", RecordingCloud.signInUrl("", "https://www.google.com/device", ""));
    }

    @Test
    public void thatSignInUrlBecomesAQr() {
        String url = RecordingCloud.signInUrl("", "https://www.google.com/device", "WDJB-MJHT");
        io.nayuki.qrcodegen.QrCode qr = io.nayuki.qrcodegen.QrCode.encodeText(url,
                io.nayuki.qrcodegen.QrCode.Ecc.MEDIUM);
        String path = TripExport.qrSvgPath(qr);
        assertTrue(path.startsWith("M"));
        assertTrue(qr.getModule(0, 0));
        assertFalse(path.contains("http"));
    }

    @Test
    public void dropboxPasteKeepsARealCodeAndDropsAShortOne() {
        assertEquals("AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_-",
                RecordingCloud.cleanCode(" AbCdEfGhIjKlMnOpQrStUvWxYz0123456789_- \n"));
        assertEquals("", RecordingCloud.cleanCode("curto"));
        assertEquals("", RecordingCloud.cleanCode("AbCdEfGhIjKlMnOpQrSt<script>"));
    }

    @Test
    public void dropboxPairPageIsHttpsAndLeavesTheVerifierOffTheUrl() {
        String challenge = "E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM";
        String session = "abcdefghijklmnopQR";
        assertEquals("https://pair.example/p/" + session + "?c=" + challenge + "&k=appkeyvalue00",
                RecordingCloud.pairUrl("https://pair.example/", session, challenge, "appkeyvalue00"));
        assertEquals("https://pair.example/c/" + session,
                RecordingCloud.claimUrl("https://pair.example", session));
        assertEquals("", RecordingCloud.pairUrl("http://pair.example", session, challenge, "appkeyvalue00"));
        assertEquals("", RecordingCloud.pairUrl("https://pair.example/extra", session, challenge, "appkeyvalue00"));
        assertFalse(RecordingCloud.pairUrl("https://pair.example", session, challenge, "appkeyvalue00").contains("verifier"));
    }

    /** RFC 7636 appendix B. */
    @Test
    public void pkceChallengeMatchesTheSpecVector() {
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM",
                RecordingCloud.s256("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"));
    }
}
