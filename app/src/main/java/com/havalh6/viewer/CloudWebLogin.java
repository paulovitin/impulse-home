package com.havalh6.viewer;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.net.URLEncoder;

/**
 * Signing in to Dropbox on the car's own screen, with no phone and no page of ours on the internet.
 * {@link CloudSignInView} opens {@link #url}, Dropbox's own sign-in; when the driver allows the
 * access, Dropbox sends the page on to {@link #REDIRECT}, which is never loaded: the view takes the
 * code out of that address and the car exchanges it with {@link #verifier} (PKCE), which never left it.
 *
 * <p>{@link #REDIRECT} has to be listed in the Dropbox app's settings (trips-and-recordings.md, step 11).
 */
final class CloudWebLogin {
    /** Dropbox takes plain http for localhost only; nothing answers there, and nothing has to. */
    static final String REDIRECT = "http://localhost/impulse-dropbox";

    final String verifier = CloudLogin.random();
    final String url;
    private final String state = CloudLogin.random();

    CloudWebLogin(String appKey) {
        url = authorize(appKey, verifier, state);
    }

    /** No scope: Dropbox then gives the ones the app was registered with. */
    static String authorize(String appKey, String verifier, String state) {
        return "https://www.dropbox.com/oauth2/authorize?client_id=" + appKey + "&redirect_uri=" + encode(REDIRECT)
                + "&response_type=code&token_access_type=offline&code_challenge_method=S256&code_challenge="
                + CloudLogin.hash(verifier) + "&state=" + state;
    }

    /** Is this where Dropbox sends the page back? Then the view stops it there. */
    static boolean isBack(String address) {
        return address != null && (address.equals(REDIRECT) || address.startsWith(REDIRECT + "?")
                || address.startsWith(REDIRECT + "#") || address.startsWith(REDIRECT + "/"));
    }

    /**
     * What came back: the code, "" when the driver said no there, null when it is not this sign-in's
     * answer (another state, or no code).
     */
    String answer(String address) {
        return answer(address, state);
    }

    static String answer(String address, String state) {
        if (!isBack(address)) return null;
        String query = address.indexOf('?') < 0 ? "" : address.substring(address.indexOf('?') + 1);
        int hash = query.indexOf('#');
        if (hash >= 0) query = query.substring(0, hash);
        if (!state.equals(param(query, "state"))) return null;
        if (param(query, "error") != null) return "";
        String code = param(query, "code");
        return code == null || code.isEmpty() ? null : code;
    }

    private static String param(String query, String name) {
        for (String p : query.split("&")) {
            int eq = p.indexOf('=');
            String k = eq < 0 ? p : p.substring(0, eq);
            if (k.equals(name)) return eq < 0 ? "" : decode(p.substring(eq + 1));
        }
        return null;
    }

    private static String encode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String decode(String s) {
        try {
            return URLDecoder.decode(s, "UTF-8");
        } catch (UnsupportedEncodingException | IllegalArgumentException e) {
            return null;
        }
    }
}
