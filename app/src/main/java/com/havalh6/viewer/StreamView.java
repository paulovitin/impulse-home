package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Outline;
import android.graphics.SurfaceTexture;
import android.util.Log;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;

import br.com.redesurftank.havalshisuku.streams.StreamProtocol;

/**
 * One stream widget's picture. Impulse draws the frames straight into this view's surface on its
 * GPU ({@code GlFanout}), so nothing here decodes, copies or draws: this process only composites
 * the view. (The first camera widget drew frames itself with a software Canvas and that cost
 * ~13 % of a core, measured on the car 2026-11-06.)
 *
 * <p>Attached only while it has a surface, is active (window visible) and the stream can be
 * attached; detached as soon as any of those stops being true. Not clickable, so touches fall
 * through to the widget card in the WebView underneath (tap to change the view, hold to edit).
 */
final class StreamView extends FrameLayout implements TextureView.SurfaceTextureListener, SurfaceHolder.Callback {
    private static final String TAG = "H6Stream";

    final String id;
    final String stream;
    private final ImpulseHubClient hub;
    private String variant;
    private int maxFps;
    private Surface surface;
    private int handle;
    private boolean attaching;
    private boolean active = true;
    /** Something of the page is drawn over the card (a popup): hidden and detached meanwhile. */
    private boolean covered;
    /** Frames Impulse has delivered into this view since it was created (diagnostics: __streamStats). */
    volatile long frames;
    /** Delivered rate, measured by fpsTick once a second (MainActivity); 0 before the first reading. */
    private long fpsFrames = -1;
    private long fpsAt;
    /** The card's own corner radius (page CSS px x WebView scale), so no card edge peeks out. */
    private float cornerRadius;
    /**
     * The picture: a TextureView (composited by this app: every frame Impulse sends redraws this
     * window, page included, which measured ~60 % of a core with three widgets live, 2026-12-03),
     * or a SurfaceView (its own layer, handed to the display compositor, so this app does no work
     * per frame). A SurfaceView cannot be clipped to the card's rounded corners, cannot fade
     * (alpha) and reports no frames, so it is opt-in per view (MainActivity, page "sv").
     */
    final boolean surfaceMode;
    private final View picture;

    StreamView(Context context, ImpulseHubClient hub, String id, String stream, String variant, int maxFps,
               boolean surfaceMode) {
        super(context);
        this.hub = hub;
        this.id = id;
        this.stream = stream;
        this.variant = variant;
        this.maxFps = maxFps;
        this.surfaceMode = surfaceMode;
        setClickable(false);
        setFocusable(false);
        if (surfaceMode) {
            SurfaceView sv = new SurfaceView(context);
            sv.getHolder().addCallback(this);
            picture = sv;
        } else {
            TextureView tv = new TextureView(context);
            tv.setOpaque(true);
            tv.setSurfaceTextureListener(this);
            picture = tv;
        }
        picture.setClickable(false);
        picture.setFocusable(false);
        int start = surfaceMode ? 1 : LayoutParams.MATCH_PARENT; // see sync()
        addView(picture, new FrameLayout.LayoutParams(start, start));
        cornerRadius = 12 * context.getResources().getDisplayMetrics().density;
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerRadius);
            }
        });
        setClipToOutline(true);
    }

    void setCornerRadius(float px) {
        if (px <= 0 || px == cornerRadius) return;
        cornerRadius = px;
        invalidateOutline();
    }

    /**
     * A new rate cap. The hub takes it only at attach, so an attached view re-attaches - after
     * REATTACH_GAP_MS. Impulse builds before the detach-ordering fix remove the old output on their
     * main thread, after an immediate re-attach of the same Surface has already failed, which
     * stopped the camera on 2 of 4 switches to 30 fps (measured on the car 2026-11-27).
     */
    void setMaxFps(int fps) {
        if (fps <= 0 || fps == maxFps) return;
        maxFps = fps;
        if (handle > 0) {
            hub.detach(handle);
            handle = 0;
            holdUntil = android.os.SystemClock.uptimeMillis() + REATTACH_GAP_MS;
            postDelayed(this::sync, REATTACH_GAP_MS);
            return;
        }
        sync();
    }

    private static final long REATTACH_GAP_MS = 300;
    /** No attach before this (uptime ms): see setMaxFps. */
    private long holdUntil;

    void setVariant(String next) {
        if (next == null || next.equals(variant)) return;
        variant = next;
        if (handle > 0) hub.setVariant(handle, next);
    }

    /** Window visible (true) or hidden (false). Hidden detaches, so Impulse stops drawing. */
    void setActive(boolean on) {
        active = on;
        sync();
    }

    /**
     * The page says something is drawn over this card. This view sits ABOVE the WebView, so left
     * visible it would paint over that popup. Hidden and detached (Impulse stops drawing into it),
     * but the surface is kept, so it is back on the next frame Impulse sends once uncovered.
     */
    void setCovered(boolean on) {
        if (covered == on) return;
        covered = on;
        setVisibility(on ? INVISIBLE : VISIBLE);
        sync();
    }

    boolean isCovered() {
        return covered;
    }

    /** Re-evaluate after the hub or the stream's state changed. */
    void sync() {
        int state = hub.isReady() ? hub.state(stream) : StreamProtocol.STATE_UNAVAILABLE;
        // Attached as soon as the stream CAN be had - for the map that attach is what asks AA for
        // it - but drawn only once frames flow, so the card's own text ("Sem navegação ativa",
        // "Conectando…") shows through until then instead of a black box.
        boolean live = state == StreamProtocol.STATE_LIVE;
        if (surfaceMode) {
            // A SurfaceView cannot fade and punches a hole through the page wherever it is, so it
            // fills the card only while frames flow. It is NOT made invisible until then: that
            // destroys its surface, and the camera goes live only once something is attached, so
            // an invisible one waited forever ("Conectando…", measured on the car 2026-12-03).
            // A 1x1 hole keeps the surface and shows nothing; Impulse reads the size every frame.
            int size = live ? LayoutParams.MATCH_PARENT : 1;
            LayoutParams lp = (LayoutParams) picture.getLayoutParams();
            if (lp.width != size) {
                lp.width = size;
                lp.height = size;
                picture.setLayoutParams(lp);
            }
        } else {
            setAlpha(live ? 1f : 0f);
        }
        boolean want = active && !covered && surface != null && state != StreamProtocol.STATE_UNAVAILABLE
                && android.os.SystemClock.uptimeMillis() >= holdUntil;
        if (want && handle <= 0 && !attaching) {
            attaching = true;
            final Surface target = surface;
            hub.attach(stream, target, variant, maxFps, code -> {
                attaching = false;
                if (code > 0) {
                    if (surface == target && active) {
                        handle = code;
                        Log.w(TAG, id + ": " + stream + "/" + variant + " attached #" + code);
                    } else {
                        hub.detach(code); // the surface or the window went away meanwhile
                    }
                } else {
                    Log.w(TAG, id + ": " + stream + " attach refused " + code);
                }
            });
        } else if (!want && handle > 0) {
            hub.detach(handle);
            handle = 0;
        }
    }

    /** Impulse lost the connection: whatever we held is gone on its side. */
    void forget() {
        handle = 0;
        attaching = false;
    }

    void release() {
        if (handle > 0) hub.detach(handle);
        handle = 0;
        if (surface != null && !surfaceMode) surface.release();
        surface = null;
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int width, int height) {
        surface = new Surface(st);
        sync();
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int width, int height) {
        // Impulse reads the surface size on every frame; nothing to re-send.
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        if (handle > 0) hub.detach(handle);
        handle = 0;
        if (surface != null) surface.release();
        surface = null;
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {
        frames++;
    }

    // SurfaceView mode: the same life cycle as the TextureView's surface.
    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        surface = holder.getSurface();
        sync();
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        // Impulse reads the surface size on every frame.
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        if (handle > 0) hub.detach(handle);
        handle = 0;
        surface = null; // owned by the holder: not released here
    }

    /**
     * Frames a second since the last call, rounded; -1 on the first one, and always -1 in surface
     * mode: a SurfaceView reports no frames, so the label stays "–" rather than reading "0 fps".
     */
    int readFps() {
        if (surfaceMode) return -1;
        long now = android.os.SystemClock.uptimeMillis();
        long n = frames;
        int fps = fpsFrames < 0 || now <= fpsAt ? -1 : Math.round((n - fpsFrames) * 1000f / (now - fpsAt));
        fpsFrames = n;
        fpsAt = now;
        return fps;
    }

    int maxFps() {
        return maxFps;
    }

    boolean attached() {
        return handle > 0;
    }
}
