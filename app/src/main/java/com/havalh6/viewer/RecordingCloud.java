package com.havalh6.viewer;

import java.io.File;
import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Which finished clips still need a copy in the driver's own account. The encoder never writes
 * there: a clip joins this list only after its {@code .part} rename, and a confirmed copy does
 * not delete the file on the car. Pure java.io, so it runs in a JVM test.
 */
final class RecordingCloud {
    static final Pattern CLIP = Pattern.compile("cam-\\d{8}-\\d{6}\\.mp4");
    private static final char[] B64 =
            "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray();

    private RecordingCloud() {}

    /** Finished clips under {@code root} and its starred folder, oldest name first. */
    static List<File> clips(File root) {
        List<File> out = new ArrayList<>();
        if (root == null) return out;
        for (File dir : new File[] {root, new File(root, CameraRecorder.KEPT_DIR)}) {
            File[] files = dir.listFiles((d, n) -> CLIP.matcher(n).matches());
            if (files != null) out.addAll(Arrays.asList(files));
        }
        out.sort((a, b) -> a.getName().compareTo(b.getName()));
        return out;
    }

    /** Names already confirmed on the account. A missing file is an empty set. */
    static Set<String> readSent(File ledger) {
        Set<String> out = new HashSet<>();
        if (ledger == null || !ledger.isFile()) return out;
        try {
            for (String line : Files.readAllLines(ledger.toPath(), StandardCharsets.UTF_8)) {
                String name = line.trim();
                if (CLIP.matcher(name).matches()) out.add(name);
            }
        } catch (IOException e) {
            return out;
        }
        return out;
    }

    /** Append one confirmed name. False when it could not be stored, so the clip is tried again. */
    static boolean remember(File ledger, String name) {
        if (ledger == null || name == null || !CLIP.matcher(name).matches()) return false;
        try {
            File parent = ledger.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) return false;
            Files.write(ledger.toPath(), (name + "\n").getBytes(StandardCharsets.UTF_8),
                    java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Oldest clip not yet confirmed. Does not delete or rename anything. */
    static File next(List<File> clips, Set<String> sent) {
        if (clips == null) return null;
        Set<String> done = sent == null ? Collections.<String>emptySet() : sent;
        File pick = null;
        for (File f : clips) {
            if (f == null || !CLIP.matcher(f.getName()).matches() || done.contains(f.getName())) continue;
            if (pick == null || f.getName().compareTo(pick.getName()) < 0) pick = f;
        }
        return pick;
    }

    /**
     * How a recording's clips read on the list: {@code sent} when every one is confirmed,
     * {@code sending} when one of them is the file in flight, {@code queued} when a copy is still
     * owed, {@code ""} when there is nothing to say.
     */
    static String status(Collection<String> names, Set<String> sent, String sending) {
        if (names == null || names.isEmpty()) return "";
        Set<String> done = sent == null ? Collections.<String>emptySet() : sent;
        boolean all = true;
        boolean any = false;
        boolean live = false;
        for (String name : names) {
            if (name == null) continue;
            any = true;
            if (name.equals(sending)) live = true;
            if (!done.contains(name)) all = false;
        }
        if (!any) return "";
        if (all) return "sent";
        if (live) return "sending";
        return "queued";
    }

    /**
     * The page the phone should open. Google's complete link wins. Otherwise the verification
     * page plus {@code user_code}, so a QR can sign the driver in without typing on the car.
     * Anything that is not an https address is refused.
     */
    static String signInUrl(String complete, String verificationUrl, String userCode) {
        if (complete != null && complete.startsWith("https://")) return complete;
        if (verificationUrl == null || !verificationUrl.startsWith("https://")) return "";
        if (userCode == null || userCode.isEmpty()) return "";
        return verificationUrl + (verificationUrl.indexOf('?') >= 0 ? "&" : "?") + "user_code=" + form(userCode);
    }

    private static String form(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8").replace("+", "%20");
        } catch (UnsupportedEncodingException e) {
            return s;
        }
    }

    /**
     * The page a phone opens on its own internet. The verifier stays on the car: this URL carries
     * only the challenge and the app key. An address that is not https, or that is not just an
     * origin, is refused.
     */
    static String pairUrl(String relay, String session, String challenge, String appKey) {
        String base = relayBase(relay);
        if (base.isEmpty() || !tokenOk(session, 16, 128) || !tokenOk(challenge, 43, 128)
                || !tokenOk(appKey, 8, 128)) return "";
        return base + "/p/" + session + "?c=" + challenge + "&k=" + appKey;
    }

    /** Where the car asks for the code the phone pasted. Empty unless {@code relay} is a bare https origin. */
    static String claimUrl(String relay, String session) {
        String base = relayBase(relay);
        if (base.isEmpty() || !tokenOk(session, 16, 128)) return "";
        return base + "/c/" + session;
    }

    /** The pasted Dropbox code, or empty when it is not one. */
    static String cleanCode(String raw) {
        if (raw == null) return "";
        String s = raw.trim().replace(" ", "").replace("\n", "").replace("\r", "").replace("\t", "");
        if (!tokenOk(s, 20, 200)) return "";
        return s;
    }

    private static String relayBase(String relay) {
        if (relay == null) return "";
        String s = relay.trim();
        if (!s.startsWith("https://") || s.indexOf(' ') >= 0 || s.indexOf('@') >= 0 || s.indexOf('\\') >= 0) return "";
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        if (s.indexOf('/', "https://".length()) >= 0 || s.indexOf('?') >= 0 || s.indexOf('#') >= 0) return "";
        return s;
    }

    private static boolean tokenOk(String s, int min, int max) {
        if (s == null || s.length() < min || s.length() > max) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '_' || c == '-';
            if (!ok) return false;
        }
        return true;
    }

    /** PKCE S256 challenge, unpadded base64url. The verifier is the raw ASCII string. */
    static String s256(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return b64url(digest);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String b64url(byte[] in) {
        StringBuilder b = new StringBuilder((in.length + 2) / 3 * 4);
        int i = 0;
        while (i + 3 <= in.length) {
            int n = ((in[i] & 0xff) << 16) | ((in[i + 1] & 0xff) << 8) | (in[i + 2] & 0xff);
            b.append(B64[(n >> 18) & 63]).append(B64[(n >> 12) & 63])
                    .append(B64[(n >> 6) & 63]).append(B64[n & 63]);
            i += 3;
        }
        if (i < in.length) {
            int n = (in[i] & 0xff) << 16;
            if (i + 1 < in.length) n |= (in[i + 1] & 0xff) << 8;
            b.append(B64[(n >> 18) & 63]).append(B64[(n >> 12) & 63]);
            if (i + 1 < in.length) b.append(B64[(n >> 6) & 63]);
        }
        return b.toString();
    }
}
