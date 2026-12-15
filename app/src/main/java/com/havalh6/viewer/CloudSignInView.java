package com.havalh6.viewer;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

/**
 * Dropbox's own sign-in, full screen above the launcher ({@link CloudWebLogin}). The address Dropbox
 * sends the page back to is stopped before it loads; its code goes to {@link CloudCopy}. Closing
 * leaves no Dropbox session behind in the car's browser: its cookies and storage go with the view.
 */
@SuppressLint("ViewConstructor")
final class CloudSignInView extends FrameLayout {
    interface Done {
        void run(CloudSignInView v);
    }

    private static final String[] SITES = {"https://www.dropbox.com", "https://dropbox.com"};

    private final CloudWebLogin login;
    private final WebView web;
    private final Done onClose;
    private boolean closed;

    @SuppressLint("SetJavaScriptEnabled")
    CloudSignInView(Context c, CloudWebLogin login, int topInset, int bottomInset, Done onClose) {
        super(c);
        this.login = login;
        this.onClose = onClose;
        float d = c.getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.BLACK);
        setClickable(true);

        web = new WebView(c);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setSupportMultipleWindows(false);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                return back(r.getUrl().toString());
            }

            @Override
            @SuppressWarnings("deprecation")
            public boolean shouldOverrideUrlLoading(WebView v, String url) {
                return back(url);
            }
        });
        LayoutParams wl = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        wl.topMargin = topInset;
        wl.bottomMargin = bottomInset;
        addView(web, wl);

        CloseIcon close = new CloseIcon(c);
        close.setOnClickListener(v -> close());
        int size = Math.round(64 * d);
        LayoutParams cl = new LayoutParams(size, size, Gravity.TOP | Gravity.END);
        cl.topMargin = topInset + Math.round(16 * d);
        cl.rightMargin = Math.round(16 * d);
        addView(close, cl);

        web.loadUrl(login.url);
    }

    /** The address Dropbox sends the page back to: never loaded, its answer is taken here. */
    private boolean back(String address) {
        if (!CloudWebLogin.isBack(address)) return false;
        String code = login.answer(address);
        if (code != null) {
            CloudCopy.get(getContext()).onScreenAnswer(login, code);
            finish();
        }
        return true;
    }

    /** The X or Back: the sign-in is given up. */
    void close() {
        if (closed) return;
        CloudCopy.get(getContext()).onScreenClosed(login);
        finish();
    }

    private void finish() {
        if (closed) return;
        closed = true;
        web.stopLoading();
        forget();
        // Not inside the WebView's own callback, which may be what got here.
        new Handler(Looper.getMainLooper()).post(() -> {
            onClose.run(this);
            web.destroy();
        });
    }

    /** The car's browser keeps no Dropbox sign-in: the next driver starts from the e-mail field. */
    private static void forget() {
        CookieManager m = CookieManager.getInstance();
        for (String site : SITES) {
            String all = m.getCookie(site);
            if (all == null) continue;
            for (String pair : all.split(";")) {
                int eq = pair.indexOf('=');
                String name = (eq < 0 ? pair : pair.substring(0, eq)).trim();
                if (name.isEmpty()) continue;
                for (String domain : new String[] {"", "; Domain=.dropbox.com", "; Domain=www.dropbox.com"}) {
                    m.setCookie(site, name + "=; Max-Age=0; Path=/" + domain);
                }
            }
        }
        m.flush();
        for (String site : SITES) WebStorage.getInstance().deleteOrigin(site);
    }
}
