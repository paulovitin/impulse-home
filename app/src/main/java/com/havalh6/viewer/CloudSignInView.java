package com.havalh6.viewer;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.View;
import android.view.Gravity;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebStorage;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

/**
 * Dropbox's own sign-in, full screen above the launcher ({@link CloudWebLogin}). The address Dropbox
 * sends the page back to is stopped before it loads; its code goes to {@link CloudCopy}. Closing
 * leaves no sign-in behind in the car's browser ({@link #forget}).
 */
@SuppressLint("ViewConstructor")
final class CloudSignInView extends FrameLayout {
    interface Done {
        void run(CloudSignInView v);
    }

    /** Dropbox, and the accounts it lets the driver sign in with: their storage goes with the view. */
    private static final String[] SITES = {
            "https://www.dropbox.com", "https://accounts.google.com", "https://www.google.com",
            "https://appleid.apple.com", "https://login.microsoftonline.com", "https://login.live.com",
    };

    private final CloudWebLogin login;
    private final WebView web;
    private final Done onClose;
    private final int topInset;
    private final int bottomInset;
    /** Windows the page opened ("Continue with Google" signs in in one and hands back to its opener). */
    private final java.util.List<WebView> popups = new java.util.ArrayList<>();
    private View close;
    private boolean closed;

    CloudSignInView(Context c, CloudWebLogin login, int topInset, int bottomInset, Done onClose) {
        super(c);
        this.login = login;
        this.onClose = onClose;
        float d = c.getResources().getDisplayMetrics().density;
        setBackgroundColor(Color.BLACK);
        setClickable(true);

        this.topInset = topInset;
        this.bottomInset = bottomInset;
        web = page(c);
        addPage(web);

        close = new CloseIcon(c);
        close.setOnClickListener(v -> close());
        int size = Math.round(64 * d);
        LayoutParams cl = new LayoutParams(size, size, Gravity.TOP | Gravity.END);
        cl.topMargin = topInset + Math.round(16 * d);
        cl.rightMargin = Math.round(16 * d);
        addView(close, cl);

        // From a clean slate too, whatever an earlier sign-in left.
        forget(() -> {
            if (!closed) web.loadUrl(login.url);
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView page(Context c) {
        WebView w = new WebView(c);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);
        // Third-party cookies: a provider's sign-in in a window hands back through them.
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);
        w.setWebViewClient(new WebViewClient() {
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
        w.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onCreateWindow(WebView v, boolean dialog, boolean user, Message result) {
                if (closed) return false;
                WebView p = page(getContext());
                popups.add(p);
                addPage(p);
                ((WebView.WebViewTransport) result.obj).setWebView(p);
                result.sendToTarget();
                return true;
            }

            @Override
            public void onCloseWindow(WebView p) {
                if (!popups.remove(p)) return;
                removeView(p);
                p.destroy();
            }
        });
        return w;
    }

    /** A page under the X, clear of the status bar and the climate bar. */
    private void addPage(WebView w) {
        LayoutParams l = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
        l.topMargin = topInset;
        l.bottomMargin = bottomInset;
        addView(w, close == null ? -1 : indexOfChild(close), l);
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
        for (WebView p : popups) p.stopLoading();
        forget(null);
        // Not inside the WebView's own callback, which may be what got here.
        new Handler(Looper.getMainLooper()).post(() -> {
            onClose.run(this);
            for (WebView p : popups) p.destroy();
            popups.clear();
            web.destroy();
        });
    }

    /**
     * The car's browser keeps no sign-in from here: the next driver starts from the e-mail field.
     * All cookies go, since nothing else in the app uses them; picking some out left Google's secure
     * ones behind and its sign-in going round in circles.
     */
    private static void forget(Runnable then) {
        CookieManager m = CookieManager.getInstance();
        m.removeAllCookies(gone -> {
            m.flush();
            if (then != null) then.run();
        });
        for (String site : SITES) WebStorage.getInstance().deleteOrigin(site);
    }
}
