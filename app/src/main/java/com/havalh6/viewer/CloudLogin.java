package com.havalh6.viewer;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

/**
 * Signing in with the phone: the car shows {@link #url} as a QR code, the phone goes through it to
 * Google's or Dropbox's own page, and the one-time code that comes back waits at our relay
 * (relay/lib/relay.mjs) until {@link #take} fetches it.
 *
 * <p>The relay learns nothing it can use: the code needs {@link #verifier} (PKCE), which stays here,
 * and only who holds {@link #key} can fetch it; the QR carries the hashes of both.
 */
final class CloudLogin {
    /** Google's and the relay's codes last 10 minutes; a fresh QR replaces an old one. */
    static final long TTL_MS = 10 * 60_000;

    final String url;
    final String redirect;
    final String verifier;
    private final String key;
    private final String relay;

    /** {@code provider}: "gdrive" or "dropbox". */
    CloudLogin(String relay, String provider) {
        this.relay = relay;
        key = random();
        verifier = random();
        redirect = relay + "/done";
        url = relay + ("dropbox".equals(provider) ? "/d/" : "/g/") + hash(key) + "/" + hash(verifier);
    }

    /** The code; null while the phone is not done. Refused "denied" when the driver said no there. */
    String take(CloudStore.Net net) throws IOException {
        HttpURLConnection c = CloudStore.open(net, "POST", relay + "/take", null);
        try {
            CloudStore.send(c, "text/plain", key);
            String r = CloudStore.check(c);
            if ("denied".equals(CloudStore.field(r, "error"))) throw new CloudStore.Refused(403, "denied", "");
            return CloudStore.field(r, "code");
        } finally {
            c.disconnect();
        }
    }

    private static String random() {
        byte[] b = new byte[32];
        new SecureRandom().nextBytes(b);
        return base64(b);
    }

    static String hash(String s) {
        try {
            return base64(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.US_ASCII)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** base64url without padding: java.util.Base64 is API 26, android.util's is a stub in JVM tests. */
    private static String base64(byte[] b) {
        String abc = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < b.length; i += 3) {
            int left = Math.min(3, b.length - i);
            int v = (b[i] & 255) << 16 | (left > 1 ? (b[i + 1] & 255) << 8 : 0) | (left > 2 ? b[i + 2] & 255 : 0);
            for (int k = 0; k <= left; k++) out.append(abc.charAt(v >> 18 - 6 * k & 63));
        }
        return out.toString();
    }
}
