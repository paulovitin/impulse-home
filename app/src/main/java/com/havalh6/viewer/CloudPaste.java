package com.havalh6.viewer;

import android.util.Log;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Semaphore;

/**
 * Signing in to Dropbox with no page of ours on the internet. Dropbox shows a long code when the
 * driver allows the access; this serves the phone one page, from the car, to open Dropbox and paste
 * that code into. The phone has to be on the car's Wi-Fi, or on the one the car joined.
 *
 * <p>Behind a random token, only while the dialog waits. Plain HTTP: whoever listens on that Wi-Fi
 * can see the code, but it is worth nothing without {@link #verifier}, which stays here (PKCE).
 */
final class CloudPaste {
    /** Tries the pasted code; true when the account is connected. Called on a connection's thread. */
    interface Taker {
        boolean take(String code);
    }

    interface Open {
        boolean still();
    }

    private static final int TIMEOUT_MS = 10_000;

    final String verifier = CloudLogin.random();
    final String url;
    private final String token = CloudLogin.random();
    private final String authorize;
    private final ServerSocket socket = new ServerSocket();
    private final Semaphore free = new Semaphore(6);

    CloudPaste(InetAddress at, String appKey) throws IOException {
        authorize = authorize(appKey, verifier);
        socket.bind(new InetSocketAddress(at, 0));
        socket.setSoTimeout(1_000);
        url = "http://" + at.getHostAddress() + ":" + socket.getLocalPort() + "/" + token + "/";
    }

    /** No scope: Dropbox then gives the ones the app was registered with. No redirect: it shows the code. */
    static String authorize(String appKey, String verifier) {
        return "https://www.dropbox.com/oauth2/authorize?client_id=" + appKey
                + "&response_type=code&token_access_type=offline&code_challenge_method=S256&code_challenge=" + CloudLogin.hash(verifier);
    }

    void serve(Open open, Taker taker) {
        Thread t = new Thread(() -> {
            try {
                while (open.still()) {
                    Socket c;
                    try {
                        c = socket.accept();
                    } catch (SocketTimeoutException e) {
                        continue;
                    }
                    // Browsers open connections they may not use: none may hold up the others.
                    if (!free.tryAcquire()) {
                        c.close();
                        continue;
                    }
                    Thread one = new Thread(() -> talk(c, taker), "h6-cloud-paste-" + c.getPort());
                    one.start();
                }
            } catch (IOException e) {
                Log.w("H6Cloud", "paste page: " + e.getMessage());
            } finally {
                try {
                    socket.close();
                } catch (IOException ignored) {
                }
            }
        }, "h6-cloud-paste");
        t.start();
    }

    private void talk(Socket c, Taker taker) {
        try (Socket s = c) {
            s.setSoTimeout(TIMEOUT_MS);
            answer(new BufferedInputStream(s.getInputStream(), 2048), s.getOutputStream(), token, authorize, taker);
        } catch (IOException | RuntimeException e) {
            Log.w("H6Cloud", "paste page request ended");
        } finally {
            free.release();
        }
    }

    // ── pure: CloudStoreTest ────────────────────────────────────────────────

    static void answer(InputStream in, OutputStream out, String token, String authorize, Taker taker) throws IOException {
        String[] req = TripLink.line(in).split(" ");
        for (int i = 0; !TripLink.line(in).isEmpty(); i++) if (i > 64) throw new IOException("headers");
        boolean ok = req.length == 3 && req[0].equals("GET") && "".equals(TripLink.path(req[1], token));
        String body;
        if (!ok) {
            body = page("Nada por aqui", "<p>Abra um novo código no carro.</p>");
        } else if (req[1].contains("?code=")) {
            String code = clean(req[1].substring(req[1].indexOf("?code=") + 6));
            body = !code.isEmpty() && taker.take(code) ? page("Conectado", "<p>Pode voltar ao carro.</p>")
                    : form(authorize, "Esse código não serviu. Abra o Dropbox de novo.");
        } else {
            body = form(authorize, "");
        }
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        TripLink.head(out, ok ? "200 OK" : "404 Not Found", "text/html; charset=utf-8", b.length, "");
        out.write(b);
        out.flush();
    }

    /** The code as Dropbox gives it, without the spaces a paste may bring; "" when it cannot be one. */
    static String clean(String raw) {
        String s = raw.replaceAll("(?:%20|%0A|%0D|%09|\\+|\\s)", "");
        return s.matches("[A-Za-z0-9_-]{20,200}") ? s : "";
    }

    private static String form(String authorize, String error) {
        return page("Dropbox", (error.isEmpty() ? "" : "<p class=e>" + error + "</p>")
                + "<a href=\"" + authorize.replace("&", "&amp;") + "\" target=\"_blank\" rel=\"noreferrer\">1. Abrir Dropbox</a>"
                + "<p>Permita, copie o código e volte aqui.</p>"
                + "<form><input name=code placeholder=\"2. Cole o código\" autocomplete=off autocapitalize=off spellcheck=false>"
                + "<button>Conectar</button></form>"
                + "<script>var f=document.forms[0];f.code.addEventListener('paste',function(){setTimeout(function(){"
                + "if(f.code.value.trim().length>19)f.submit()},50)})</script>");
    }

    private static String page(String title, String body) {
        return "<!doctype html><html lang=\"pt-BR\"><meta charset=utf-8><meta name=viewport content=\"width=device-width,initial-scale=1\"><title>"
                + title + "</title><style>body{margin:0 auto;max-width:420px;padding:32px 20px;font:18px/1.5 system-ui;background:#10181f;color:#e9eff4}"
                + "h1{font-size:28px;margin:0 0 16px}p{color:#a9b8c4}.e{color:#f0bd65}a,button,input{display:block;width:100%;box-sizing:border-box;"
                + "margin:12px 0;padding:16px;border:0;border-radius:12px;font:600 18px system-ui;text-align:center;text-decoration:none}"
                + "a,button{background:#0061ff;color:#fff}input{background:#22303b;color:#fff}</style><h1>" + title + "</h1>" + body + "</html>";
    }
}
