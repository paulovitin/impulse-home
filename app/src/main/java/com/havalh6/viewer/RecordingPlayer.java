package com.havalh6.viewer;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Plays one recording: its one-minute files in order behind a single timeline. Native, not a page
 * video element: this WebView paints video on a hole-punched overlay that the page would cover.
 * Main thread only.
 *
 * <p>With telemetry the screen is split: video on the left, and on the right a hole in this view
 * where the PAGE draws the telemetry panel and the map ({@link Host#onPanel}). Nothing here takes
 * a touch in that hole, so it reaches the WebView underneath. The scrubber is the recording's
 * speed profile with its hard stops and turn signals marked.
 *
 * <p>A trip plays the same way on the trip's own clock ({@link #trip}): each file sits at its real
 * time, and between recordings the video area says "sem vídeo" while the timeline, the panel and
 * the map go on with the trip's samples (docs/features/trips-and-recordings.md, step 5).
 */
final class RecordingPlayer extends FrameLayout implements TextureView.SurfaceTextureListener {
    private static final String TAG = "H6Play";
    private static final float[] SPEEDS = {1f, 2f, 4f}; // 8x was too much for the decoder and the eye
    /** Share of the width the telemetry panel takes. */
    private static final float PANEL_SHARE = 0.42f;
    /** Height of the page's chart strip along the bottom, with the panel (dp). */
    private static final int STRIP_DP = 176;
    private static final long SEEK_STEP_MS = 10_000;
    private static final long DOUBLE_TAP_MS = 300;
    /** After a double-tap, each tap on the same side within this adds another step. */
    private static final long STREAK_MS = 900;
    private static final String PREFS = "recording_player";
    /** Files closer than this play straight on; a longer gap plays as "sem vídeo". */
    private static final long GAP_JOIN_MS = 2_000;
    private static final int VIDEO_BAND = 0xFFB48CFF;
    /** Floating controls fade out after this long without a touch while playing. */
    private static final long CONTROLS_HIDE_MS = 5_000;

    /** What the activity does with the panel and the position: the page draws the panel. */
    interface Host {
        /**
         * Rects in this view's px, which is the root's: the panel, then the chart strip along the
         * bottom (width 0: none). {@code shown} false: no panel and no strip now.
         */
        void onPanel(boolean shown, int left, int top, int width, int height,
                     int stripLeft, int stripTop, int stripWidth, int stripHeight);

        void onPosition(long ms, boolean playing, float speed);

        /**
         * The lowest y (this view's px) the panel may reach: native views drawn above the page
         * (the quick-card rail) would show through the hole below it. 0: no limit.
         */
        int panelBottomLimit();

        /** Reads the saved trips off the main thread, then hands them to the drawer on it. */
        void loadTrips(TripDrawer drawer);

        /** Another trip was picked; this player has closed and let its decoder go. */
        void openTrip(long tripStart);
    }

    private final List<File> files;
    private final long[] starts;
    private final long[] lengths;
    private final long[] offsets;
    private final long total;
    /** Trip playback: offsets are real times from the trip's start, with gaps between files. */
    private final boolean trip;
    private final long tripStart;
    private final Runnable onClose;
    private final Host host;
    private final int topInset;
    private final int bottomInset;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final FrameLayout videoBox;
    private final TextureView video;
    private final TextView ripple;
    private final View topStrip;
    /** Under the panel's hole, down to the controls: black, as the rest of the player. */
    private final View panelFoot;
    /** The floating controls over the video's bottom: the timeline line, then the buttons. */
    private final LinearLayout row;
    /** Top-left: close, always there; Viagens beside it fades with the rest. */
    private final LinearLayout topRow;
    private TextView tripsBtn;
    /** In the video's middle: back, play / pause, forward. */
    private final LinearLayout center;
    /** Top right of the video: FULL HD, HD or SD, from the file's own size; fades with the controls. */
    private final TextView quality;
    private final FullIcon full;
    private final TextView play;
    private final TextView speed;
    private final TextView data;
    private final TextView clock;
    private final Scrubber bar;
    private final LinearLayout gapBox;
    /** The Viagens drawer over the video's left; null: closed. */
    private TripDrawer drawer;
    /** Closing to open this trip (> 0) once the decoder is free. */
    private long handOverTo;

    private Surface surface;
    private MediaPlayer player;
    private boolean prepared;
    private int index;
    private long pendingSeekMs;
    private boolean wantPlay = true;
    private boolean ended;
    /** Between recordings on a trip: no player; the position runs on the clock from gapPos. */
    private boolean gap;
    private long gapPos;
    private long gapClock;
    private int speedIdx;
    private boolean closed;
    private boolean hasTelemetry;
    private boolean panelWanted;
    /** Fullscreen: no panel, and the video covers the page's top strip too. */
    private boolean fullscreen;
    private boolean controlsShown = true;
    /** The page's map is scrubbing: paused meanwhile, playing again after if it was. */
    private boolean scrubbing;
    private boolean scrubResume;
    /** A seek that came while a file was still opening: where to go once it is (-1: nowhere). */
    private long scrubTarget = -1;
    /** When the current file started opening (uptime ms). */
    private long openedAt;
    /** A file still opening after this long is given up: the decoder may be stuck. */
    private static final long OPEN_STUCK_MS = 3_000;
    /** Players still being released: the surface is theirs until they are done. */
    private int releasing;
    /** open() waits for those releases (or this long, if one never ends). */
    private boolean openWaiting;
    private static final long RELEASE_WAIT_MS = 2_500;
    private String lastPanel = "";
    private String lastPos = "";

    // Taps on the video: single = play/pause, double on a side = seek, more taps = more seek.
    private Runnable pendingTap;
    private long lastTapAt;
    private int lastTapSide;
    private int streakSide;
    private long streakAt;
    private long streakBase;
    private int streakSteps;
    private float downX, downY;
    private long downAt;

    RecordingPlayer(Context c, List<File> files, long[] starts, long[] lengths,
                    int topInset, int bottomInset, Host host, Runnable onClose) {
        this(c, files, starts, lengths, 0, 0, topInset, bottomInset, host, onClose);
    }

    /**
     * {@code tripStart} > 0: a trip from {@code tripStart} to {@code tripEnd} (epoch ms). The files
     * are placed at their own times, in order; it opens at the first one. With no files it is the
     * trip's panel and chart alone, from the trip's start.
     */
    RecordingPlayer(Context c, List<File> files, long[] starts, long[] lengths, long tripStart, long tripEnd,
                    int topInset, int bottomInset, Host host, Runnable onClose) {
        super(c);
        this.files = files;
        this.starts = starts;
        this.lengths = lengths;
        this.onClose = onClose;
        this.host = host;
        this.topInset = topInset;
        this.bottomInset = bottomInset;
        trip = tripStart > 0 && tripEnd > tripStart;
        this.tripStart = tripStart;
        offsets = new long[lengths.length];
        long sum = 0;
        for (int i = 0; i < lengths.length; i++) {
            offsets[i] = trip ? Math.max(0, starts[i] - tripStart) : sum;
            sum += lengths[i];
        }
        long last = lengths.length == 0 ? 0 : offsets[lengths.length - 1] + lengths[lengths.length - 1];
        total = Math.max(1, trip ? Math.max(tripEnd - tripStart, last) : sum);
        panelWanted = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("panel", true);
        // Without video there is nothing to show full screen.
        fullscreen = !panelWanted && !files.isEmpty();

        // NOT clickable: the panel's hole must pass touches to the page. Each part below takes its own.
        setClickable(false);

        topStrip = new View(c);
        topStrip.setBackgroundColor(Color.BLACK);
        topStrip.setClickable(true);
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                Math.max(0, topInset));
        addView(topStrip, tp);

        videoBox = new FrameLayout(c);
        videoBox.setBackgroundColor(Color.BLACK);
        video = new TextureView(c);
        video.setSurfaceTextureListener(this);
        videoBox.addView(video, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        ripple = new TextView(c);
        ripple.setTextColor(Color.WHITE);
        ripple.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 22);
        ripple.setGravity(Gravity.CENTER);
        GradientDrawable rb = new GradientDrawable();
        rb.setShape(GradientDrawable.OVAL);
        rb.setColor(0x40FFFFFF);
        ripple.setBackground(rb);
        ripple.setAlpha(0f);
        ripple.setClickable(false);
        videoBox.addView(ripple, new FrameLayout.LayoutParams(dp(150), dp(150)));
        // Between recordings: the icon and one word, and a way to the next video (compact labels).
        gapBox = new LinearLayout(c);
        gapBox.setOrientation(LinearLayout.VERTICAL);
        // Above the centre controls, below the close button.
        gapBox.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        gapBox.setPadding(0, dp(96), 0, 0);
        TextView gapText = new TextView(c);
        gapText.setText("⊘  sem vídeo");
        gapText.setTextColor(0xFF8B97A3);
        gapText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 26);
        gapText.setGravity(Gravity.CENTER);
        gapBox.addView(gapText);
        TextView next = button("próximo ›", "Ir para o próximo vídeo da viagem");
        next.setPadding(dp(22), 0, dp(22), 0);
        next.setOnClickListener(v -> nextVideo());
        LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(60));
        np.topMargin = dp(18);
        if (!files.isEmpty()) gapBox.addView(next, np);
        gapBox.setVisibility(GONE);
        videoBox.addView(gapBox, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        videoBox.setOnTouchListener((v, e) -> onVideoTouch(e));
        addView(videoBox, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 0));
        panelFoot = new View(c);
        panelFoot.setBackgroundColor(Color.BLACK);
        panelFoot.setClickable(true);
        panelFoot.setVisibility(GONE);
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(0, 0);
        fp.gravity = Gravity.TOP | Gravity.START;
        addView(panelFoot, fp);

        row = new LinearLayout(c);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(20), dp(26), dp(20), dp(10));
        // Over the video: dark at the bottom, clear at the top, as YouTube's.
        row.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                new int[]{0xE6000000, 0x99000000, 0x00000000}));
        row.setClickable(true);
        play = button("❚❚", "Pausar");
        play.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 30);
        onVideo(play);
        play.setOnClickListener(v -> toggle());
        TextView back = button("−10 s", "Voltar 10 segundos");
        onVideo(back);
        back.setOnClickListener(v -> skip(-1));
        TextView fwd = button("+10 s", "Avançar 10 segundos");
        onVideo(fwd);
        fwd.setOnClickListener(v -> skip(1));
        speed = button("1×", "Velocidade");
        speed.setOnClickListener(v -> {
            if (gap) {
                gapPos = position();
                gapClock = SystemClock.uptimeMillis();
            }
            speedIdx = (speedIdx + 1) % SPEEDS.length;
            speed.setText((int) SPEEDS[speedIdx] + "×");
            applySpeed();
            pushPosition();
            showControls();
        });
        // Kept for the old preference only; the fullscreen button now shows and hides the panel.
        data = button("Dados", "Mostrar ou ocultar os dados do carro");
        data.setVisibility(GONE);
        full = new FullIcon(c);
        full.setContentDescription("Tela cheia");
        full.setOnClickListener(v -> {
            fullscreen = !fullscreen;
            panelWanted = !fullscreen;
            getContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean("panel", panelWanted).apply();
            relayout();
            showControls();
        });
        clock = new TextView(c);
        clock.setTextColor(Color.WHITE);
        clock.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        clock.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        clock.setShadowLayer(dp(3), 0, 0, Color.BLACK);
        bar = new Scrubber(c);
        bar.setContentDescription("Posição na gravação");
        // The video's own controls in its middle (owner, 2026-12-15): back, play / pause, forward.
        center = new LinearLayout(c);
        center.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams side = new LinearLayout.LayoutParams(dp(84), dp(64));
        side.setMargins(dp(18), 0, dp(18), 0);
        center.addView(back, side);
        center.addView(play, new LinearLayout.LayoutParams(dp(96), dp(96)));
        center.addView(fwd, new LinearLayout.LayoutParams(side));
        videoBox.addView(center, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        quality = new TextView(c);
        quality.setTextColor(Color.WHITE);
        quality.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        quality.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        quality.setPadding(dp(10), dp(4), dp(10), dp(4));
        GradientDrawable qb = new GradientDrawable();
        qb.setColor(0x8C000000);
        qb.setCornerRadius(dp(8));
        qb.setStroke(dp(1), 0x66FFFFFF);
        quality.setBackground(qb);
        quality.setVisibility(INVISIBLE);
        FrameLayout.LayoutParams qp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | Gravity.END);
        qp.setMargins(0, dp(20), dp(20), 0);
        videoBox.addView(quality, qp);
        // Bottom: the timeline the whole width (without the chart strip), the clock on the left,
        // speed and fullscreen on the right.
        row.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(56)));
        LinearLayout buttons = new LinearLayout(c);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.addView(clock, new LinearLayout.LayoutParams(0, dp(60), 1f));
        buttons.addView(data, cell(dp(100)));
        buttons.addView(speed, cell(dp(72)));
        if (!files.isEmpty()) buttons.addView(full, cell(dp(72)));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        blp.topMargin = dp(6);
        row.addView(buttons, blp);
        FrameLayout.LayoutParams rp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        rp.gravity = Gravity.BOTTOM | Gravity.START;
        rp.bottomMargin = bottomInset;
        addView(row, rp);
        // Close never fades: there is always a way out (owner, 2026-12-15).
        topRow = new LinearLayout(c);
        topRow.setGravity(Gravity.CENTER_VERTICAL);
        CloseIcon close = new CloseIcon(c);
        close.setContentDescription("Fechar a gravação");
        close.setOnClickListener(v -> close());
        topRow.addView(close, new LinearLayout.LayoutParams(dp(64), dp(64)));
        if (trip) {
            tripsBtn = button("Viagens", "Escolher outra viagem");
            onVideo(tripsBtn);
            tripsBtn.setOnClickListener(v -> openDrawer());
            LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(dp(120), dp(56));
            tl.leftMargin = dp(12);
            topRow.addView(tripsBtn, tl);
        }
        FrameLayout.LayoutParams tlp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT);
        tlp.gravity = Gravity.TOP | Gravity.START;
        tlp.leftMargin = dp(16);
        tlp.topMargin = topInset + dp(16);
        addView(topRow, tlp);
        // Below the controls, as the player always covered it: black, and it takes the touch.
        if (bottomInset > 0) {
            View bottomStrip = new View(c);
            bottomStrip.setBackgroundColor(Color.BLACK);
            bottomStrip.setClickable(true);
            FrameLayout.LayoutParams sp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, bottomInset);
            sp.gravity = Gravity.BOTTOM;
            addView(bottomStrip, sp);
        }
        if (trip && files.isEmpty()) enterGap(0);
        main.post(tick);
        main.postDelayed(hideControls, CONTROLS_HIDE_MS);
    }

    // ── The Viagens drawer ───────────────────────────────────────────────────

    private void openDrawer() {
        if (closed || drawer != null) return;
        drawer = new TripDrawer(getContext(), PREFS, tripStart, new TripDrawer.Listener() {
            @Override
            public void onTrip(long start) {
                handOver(start);
            }

            @Override
            public void onDismiss() {
                closeDrawer();
            }
        });
        addView(drawer, new FrameLayout.LayoutParams(0, 0));
        relayout();
        drawer.setTranslationX(-drawer.getLayoutParams().width);
        drawer.animate().translationX(0).setDuration(180).start();
        host.loadTrips(drawer);
    }

    private void closeDrawer() {
        final TripDrawer d = drawer;
        if (d == null) return;
        drawer = null;
        d.animate().translationX(-d.getWidth()).setDuration(150).withEndAction(() -> removeView(d)).start();
    }

    /**
     * Closes for another trip, but only once this one's decoder is free (or the wait is up): the
     * car's decoder jams when the next file opens while the last is still letting go.
     */
    private void handOver(long start) {
        if (closed) return;
        closed = true;
        handOverTo = start;
        main.removeCallbacksAndMessages(null);
        releasePlayer();
        if (releasing == 0) finishHandOver();
        else main.postDelayed(this::finishHandOver, RELEASE_WAIT_MS);
    }

    private void finishHandOver() {
        long start = handOverTo;
        if (start <= 0) return;
        leave();
        host.openTrip(start);
    }

    private void leave() {
        handOverTo = 0;
        main.removeCallbacksAndMessages(null);
        host.onPanel(false, 0, 0, 0, 0, 0, 0, 0, 0);
        onClose.run();
    }

    /** The recording's telemetry, once read (off the main thread). Null profile: there is none. */
    void setTelemetry(float[] profile, List<long[]> events) {
        if (closed) return;
        hasTelemetry = profile != null;
        bar.setTelemetry(profile, events);
        relayout();
    }

    private boolean panelShown() {
        return hasTelemetry && !fullscreen;
    }

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        super.onSizeChanged(w, h, ow, oh);
        // Not in the middle of a layout pass.
        main.post(this::relayout);
    }

    /** Video beside the panel's hole, or across the whole width. Tells the host either way. */
    private void relayout() {
        if (closed) return;
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        boolean shown = panelShown();
        int panelW = shown ? Math.round(w * PANEL_SHARE) : 0;
        // The controls float over the video now, so the video (and the panel) reach the bottom;
        // with the panel, the page's chart strip takes the bottom, the whole width.
        int top = fullscreen ? 0 : topInset;
        int stripH = shown ? dp(STRIP_DP) : 0;
        int videoH = Math.max(0, h - top - bottomInset - stripH);
        FrameLayout.LayoutParams vp = (FrameLayout.LayoutParams) videoBox.getLayoutParams();
        if (vp.width != w - panelW || vp.height != videoH || vp.topMargin != top) {
            vp.width = w - panelW;
            vp.height = videoH;
            vp.topMargin = top;
            videoBox.setLayoutParams(vp);
        }
        if (drawer != null) {
            FrameLayout.LayoutParams dl = (FrameLayout.LayoutParams) drawer.getLayoutParams();
            dl.width = Math.min(dp(460), w - panelW);
            dl.height = videoH;
            dl.topMargin = top;
            drawer.setLayoutParams(dl);
        }
        FrameLayout.LayoutParams rp = (FrameLayout.LayoutParams) row.getLayoutParams();
        if (rp.width != w - panelW || rp.bottomMargin != bottomInset + stripH) {
            rp.width = w - panelW;
            rp.bottomMargin = bottomInset + stripH;
            row.setLayoutParams(rp);
        }
        FrameLayout.LayoutParams tl = (FrameLayout.LayoutParams) topRow.getLayoutParams();
        if (tl.topMargin != top + dp(16)) {
            tl.topMargin = top + dp(16);
            topRow.setLayoutParams(tl);
        }
        // The strip is the timeline then; the native one stays for fullscreen and no-data.
        bar.setVisibility(shown ? GONE : VISIBLE);
        topStrip.setVisibility(fullscreen ? GONE : VISIBLE);
        full.setOn(fullscreen);
        int panelH = videoH;
        int limit = shown && stripH == 0 ? host.panelBottomLimit() : 0;
        if (limit > topInset + dp(200)) panelH = Math.min(videoH, limit - topInset);
        FrameLayout.LayoutParams fp = (FrameLayout.LayoutParams) panelFoot.getLayoutParams();
        int footH = videoH - panelH;
        panelFoot.setVisibility(shown && footH > 0 ? VISIBLE : GONE);
        if (fp.width != panelW || fp.height != footH || fp.leftMargin != w - panelW
                || fp.topMargin != topInset + panelH) {
            fp.width = panelW;
            fp.height = Math.max(0, footH);
            fp.leftMargin = w - panelW;
            fp.topMargin = topInset + panelH;
            panelFoot.setLayoutParams(fp);
        }
        String key = shown + ":" + (w - panelW) + "," + topInset + "," + panelW + "," + panelH + "," + stripH;
        if (!key.equals(lastPanel)) {
            lastPanel = key;
            host.onPanel(shown, w - panelW, topInset, panelW, panelH, 0, top + videoH, w, stripH);
            lastPos = "";
            pushPosition();
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout.LayoutParams cell(int w) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, dp(60));
        lp.setMargins(dp(5), 0, dp(5), 0);
        return lp;
    }

    private TextView button(String text, String what) {
        TextView b = new TextView(getContext());
        b.setText(text);
        b.setContentDescription(what);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 18);
        b.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x44FFFFFF);
        bg.setCornerRadius(dp(14));
        b.setBackground(bg);
        return b;
    }

    private void styleToggle(View b, boolean on) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(on ? 0xFFE8EDF2 : 0x44FFFFFF);
        bg.setCornerRadius(dp(14));
        b.setBackground(bg);
        if (b instanceof TextView) ((TextView) b).setTextColor(on ? 0xFF0A0D11 : Color.WHITE);
    }

    // ── Taps on the video ────────────────────────────────────────────────────

    private boolean onVideoTouch(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                downAt = SystemClock.uptimeMillis();
                return true;
            case MotionEvent.ACTION_UP:
                int slop = ViewConfiguration.get(getContext()).getScaledTouchSlop() * 2;
                if (Math.abs(e.getX() - downX) < slop && Math.abs(e.getY() - downY) < slop
                        && SystemClock.uptimeMillis() - downAt < 500) {
                    if (drawer != null) closeDrawer();
                    else tap(e.getX());
                }
                return true;
            default:
                return true;
        }
    }

    /** One tap: -1 left third, 0 middle, 1 right third. Play/pause waits to see if a second comes. */
    private void tap(float x) {
        int w = videoBox.getWidth();
        int side = x < w / 3f ? -1 : x > w * 2 / 3f ? 1 : 0;
        long now = SystemClock.uptimeMillis();
        if (streakSide != 0 && side == streakSide && now - streakAt < STREAK_MS) {
            step();
            return;
        }
        if (pendingTap != null && now - lastTapAt < DOUBLE_TAP_MS && side == lastTapSide) {
            main.removeCallbacks(pendingTap);
            pendingTap = null;
            if (side != 0) {
                streakSide = side;
                streakSteps = 0;
                streakBase = position();
                step();
            }
            return; // a double-tap in the middle: two taps that cancel out
        }
        if (pendingTap != null) main.removeCallbacks(pendingTap);
        lastTapAt = now;
        lastTapSide = side;
        final boolean wasHidden = !controlsShown;
        pendingTap = () -> {
            pendingTap = null;
            // A tap shows or hides the controls; play / pause is the centre button.
            if (wasHidden) showControls();
            else hideControls(true);
        };
        main.postDelayed(pendingTap, DOUBLE_TAP_MS);
    }

    /** One more seek step in the streak's direction, from where the streak began. */
    private void step() {
        streakSteps++;
        streakAt = SystemClock.uptimeMillis();
        seekTo(streakBase + streakSide * streakSteps * SEEK_STEP_MS);
        long secs = streakSteps * SEEK_STEP_MS / 1000;
        ripple.setText(streakSide < 0 ? "«\n" + secs + " s" : "»\n" + secs + " s");
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) ripple.getLayoutParams();
        int w = videoBox.getWidth();
        lp.gravity = Gravity.CENTER_VERTICAL | Gravity.START;
        lp.leftMargin = (streakSide < 0 ? w / 6 : w * 5 / 6) - lp.width / 2;
        ripple.setLayoutParams(lp);
        ripple.animate().cancel();
        ripple.setAlpha(1f);
        ripple.setScaleX(0.9f);
        ripple.setScaleY(0.9f);
        ripple.animate().scaleX(1f).scaleY(1f).setDuration(120).start();
        main.removeCallbacks(endStreak);
        main.postDelayed(endStreak, STREAK_MS);
    }

    private final Runnable endStreak = this::endStreak;

    private void endStreak() {
        streakSide = 0;
        ripple.animate().alpha(0f).setDuration(250).start();
    }

    // ── Playback ─────────────────────────────────────────────────────────────

    /** Opens file {@code i} at {@code atMs}. A file that cannot be read is skipped. */
    private void open(int i, long atMs) {
        releasePlayer();
        if (closed) return;
        if (i >= files.size()) {
            ended = true;
            wantPlay = false;
            showPlay();
            return;
        }
        ended = false;
        setGap(false);
        index = i;
        pendingSeekMs = atMs;
        if (surface == null) return; // onSurfaceTextureAvailable opens it
        if (releasing > 0) {
            // The surface takes one player at a time: a new one set on it while the old one is
            // still letting go fails to open (measured: IllegalStateException, file after file).
            if (!openWaiting) {
                openWaiting = true;
                main.postDelayed(releaseGiveUp, RELEASE_WAIT_MS);
            }
            return;
        }
        final MediaPlayer p = new MediaPlayer();
        player = p;
        openedAt = SystemClock.uptimeMillis();
        p.setOnPreparedListener(mp -> {
            if (player != mp) return;
            prepared = true;
            fit(mp.getVideoWidth(), mp.getVideoHeight());
            if (scrubTarget >= 0) {
                // The finger moved on while this file opened: go where it is now.
                final long t = scrubTarget;
                scrubTarget = -1;
                main.post(() -> seekTo(t));
            }
            // A paused player shows nothing until it is asked for a frame.
            if (pendingSeekMs > 0 || !wantPlay) {
                mp.seekTo((int) Math.max(0, Math.min(pendingSeekMs, mp.getDuration() - 200)));
            }
            if (wantPlay) {
                mp.start();
                applySpeed();
            }
        });
        p.setOnCompletionListener(mp -> {
            if (player == mp) advance();
        });
        p.setOnErrorListener((mp, what, extra) -> {
            Log.w(TAG, "cannot play " + files.get(index).getName() + " (" + what + "/" + extra + ")");
            main.post(() -> {
                if (player == mp) advance();
            });
            return true;
        });
        try {
            p.setDataSource(files.get(i).getPath());
            p.setSurface(surface);
            p.prepareAsync();
        } catch (Exception e) {
            Log.w(TAG, "cannot open " + files.get(i).getName(), e);
            main.post(() -> {
                if (player == p) advance();
            });
        }
    }

    /** File {@code index} is done: the next one, or on a trip the gap before it. */
    private void advance() {
        int n = index + 1;
        if (!trip) {
            open(n, 0);
            return;
        }
        long end = offsets[index] + lengths[index];
        if (n < files.size() && offsets[n] - end <= GAP_JOIN_MS) open(n, Math.max(0, end - offsets[n]));
        else enterGap(end);
    }

    /** Trip only: no video at {@code at}; the clock carries the position until the next file. */
    private void enterGap(long at) {
        releasePlayer();
        if (at >= total) {
            ended = true;
            wantPlay = false;
            showPlay();
            return;
        }
        ended = false;
        gapPos = at;
        gapClock = SystemClock.uptimeMillis();
        setGap(true);
    }

    private void setGap(boolean on) {
        gap = on;
        gapBox.setVisibility(on ? VISIBLE : GONE);
        video.setAlpha(on ? 0f : 1f);
        // No picture, no badge.
        if (quality != null && quality.length() > 0) quality.setVisibility(!on && controlsShown ? VISIBLE : INVISIBLE);
    }

    /** "próximo ›": the start of the next file after here, else the trip's end. */
    private void nextVideo() {
        long at = position();
        for (int i = 0; i < files.size(); i++) {
            if (offsets[i] > at) {
                seekTo(offsets[i]);
                return;
            }
        }
        seekTo(total - 1);
    }

    /** The file playing at {@code ms} on the timeline, -1 in a gap. */
    private int fileContaining(long ms) {
        for (int i = 0; i < files.size(); i++) {
            if (ms >= offsets[i] && ms < offsets[i] + lengths[i]) return i;
        }
        return -1;
    }

    private void releasePlayer() {
        MediaPlayer p = player;
        player = null;
        prepared = false;
        if (p == null) return;
        // Off the main thread: on a decoder in trouble release() can block for good, and on the
        // main thread that is an ANR. Its callbacks are already ignored (player != p).
        releasing++;
        new Thread(() -> {
            try {
                p.release();
            } catch (RuntimeException e) {
                Log.w(TAG, "release failed", e);
            }
            main.post(() -> {
                releasing = Math.max(0, releasing - 1);
                if (releasing > 0) return;
                if (handOverTo > 0) finishHandOver();
                else openAfterRelease();
            });
        }, "rec-release").start();
    }

    private void openAfterRelease() {
        if (!openWaiting) return;
        openWaiting = false;
        main.removeCallbacks(releaseGiveUp);
        if (!closed && !gap && !ended) open(index, pendingSeekMs);
    }

    /** A release that never ends: stop waiting for it and try anyway. */
    private final Runnable releaseGiveUp = () -> {
        Log.w(TAG, "release still running after " + RELEASE_WAIT_MS + " ms, opening anyway");
        releasing = 0;
        openAfterRelease();
    };

    /** Only on a playing player: setting the speed on a paused one starts it. */
    private void applySpeed() {
        MediaPlayer p = player;
        if (p == null || !prepared) return;
        try {
            if (p.isPlaying()) p.setPlaybackParams(p.getPlaybackParams().setSpeed(SPEEDS[speedIdx]));
        } catch (Exception e) {
            Log.w(TAG, "speed " + SPEEDS[speedIdx] + " not supported", e);
        }
    }

    private void toggle() {
        if (gap) {
            gapPos = position();
            gapClock = SystemClock.uptimeMillis();
        }
        wantPlay = !wantPlay;
        showPlay();
        if (wantPlay && ended) {
            if (trip) seekTo(files.isEmpty() ? 0 : offsets[0]);
            else open(0, 0);
        } else if (player != null && prepared) {
            if (wantPlay) {
                player.start();
                applySpeed();
            } else {
                player.pause();
            }
        }
        pushPosition();
    }

    private void showPlay() {
        play.setText(wantPlay ? "❚❚" : "▶");
        play.setContentDescription(wantPlay ? "Pausar" : "Reproduzir");
        showControls();
    }

    /** Brings the controls back and starts their fade-out timer (which waits while paused). */
    private void showControls() {
        main.removeCallbacks(hideControls);
        if (!controlsShown) {
            controlsShown = true;
            for (View v : fading()) {
                v.animate().cancel();
                v.setVisibility(VISIBLE);
                v.animate().alpha(1f).setDuration(150).start();
            }
        }
        main.postDelayed(hideControls, CONTROLS_HIDE_MS);
    }

    private final Runnable hideControls = () -> hideControls(false);

    /** After a while of nothing (not while paused or dragging), or at once on a tap ({@code now}). */
    private void hideControls(boolean now) {
        if (closed || !controlsShown) return;
        main.removeCallbacks(hideControls);
        if (!now && (!wantPlay || ended || bar.dragging || scrubbing)) {
            main.postDelayed(hideControls, CONTROLS_HIDE_MS);
            return;
        }
        controlsShown = false;
        for (View v : fading()) {
            v.animate().alpha(0f).setDuration(300).withEndAction(() -> {
                if (!controlsShown) v.setVisibility(INVISIBLE);
            }).start();
        }
    }

    /** What fades: everything but the close button. */
    private View[] fading() {
        List<View> out = new java.util.ArrayList<>(java.util.Arrays.asList(row, center));
        if (tripsBtn != null) out.add(tripsBtn);
        if (quality.length() > 0 && !gap) out.add(quality);
        return out.toArray(new View[0]);
    }

    /** Pure. The badge for a picture this size, by its short side. */
    static String qualityLabel(int w, int h) {
        int s = Math.min(w, h);
        if (s <= 0) return "";
        return s >= 1080 ? "FULL HD" : s >= 720 ? "HD" : "SD";
    }

    /** −10 s / +10 s from the centre buttons. */
    private void skip(int dir) {
        seekTo(Math.max(0, Math.min(total - 1, position() + dir * SEEK_STEP_MS)));
        showControls();
    }

    /** A button over the video: dark and round, so it reads on any picture. */
    private void onVideo(TextView b) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0x8C000000);
        bg.setCornerRadius(dp(48));
        bg.setStroke(dp(1), 0x40FFFFFF);
        b.setBackground(bg);
    }

    /**
     * The page's map is being dragged along the route: pause while it is, the seeks come one by
     * one from the page, then play again if it was playing.
     */
    void scrub(boolean on) {
        if (closed || on == scrubbing) return;
        scrubbing = on;
        if (!on && scrubTarget >= 0) {
            long t = scrubTarget;
            scrubTarget = -1;
            scrubbing = false;
            seekTo(t);
        }
        if (on) {
            scrubResume = wantPlay && !ended;
            if (scrubResume) toggle();
        } else if (scrubResume && !wantPlay) {
            toggle();
        }
    }

    /** Milliseconds into the whole recording. */
    private long position() {
        if (ended) return total;
        if (gap) {
            long run = wantPlay ? (long) ((SystemClock.uptimeMillis() - gapClock) * SPEEDS[speedIdx]) : 0;
            return Math.min(total, gapPos + run);
        }
        long in = player != null && prepared ? player.getCurrentPosition() : pendingSeekMs;
        return offsets[index] + Math.min(in, lengths[index]);
    }

    private int fileAt(long ms) {
        int i = 0;
        if (offsets.length == 0) return 0;
        while (i + 1 < offsets.length && offsets[i + 1] <= ms) i++;
        return i;
    }

    /** Also what the page's map asks for. */
    void seekTo(long ms) {
        if (closed) return;
        long at = Math.max(0, Math.min(total - 1, ms));
        if (player != null && !prepared && !gap
                && SystemClock.uptimeMillis() - openedAt < OPEN_STUCK_MS) {
            // Dropping a file while it opens can leave the car's decoder stuck (measured: a drag
            // on the map opened files many times a second, one failed, and the next release hung
            // the app). Wait for it, then go to the newest place asked for.
            scrubTarget = at;
            bar.setPosition(at);
            showClock(at);
            return;
        }
        int i = trip ? fileContaining(at) : fileAt(at);
        if (i < 0) {
            enterGap(at);
            bar.setPosition(at);
            showClock(at);
            pushPosition(at);
            return;
        }
        long in = at - offsets[i];
        if (i == index && player != null && prepared && !ended && !gap) {
            player.seekTo((int) Math.max(0, Math.min(in, player.getDuration() - 200)));
        } else {
            open(i, in);
        }
        bar.setPosition(at);
        showClock(at);
        pushPosition(at);
    }

    private void showClock(long at) {
        int i = fileAt(Math.min(at, total - 1));
        long epoch = trip ? tripStart + at : files.isEmpty() ? at : starts[i] + at - offsets[i];
        String when = new SimpleDateFormat("dd/MM HH:mm:ss", Locale.US).format(new Date(epoch));
        clock.setText(when + "  ·  " + hms(at) + " / " + hms(total));
    }

    private static String hms(long ms) {
        long s = ms / 1000;
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private void pushPosition() {
        pushPosition(position());
    }

    /** Only when something moved: a paused player sends nothing. */
    private void pushPosition(long at) {
        if (!panelShown()) return;
        boolean playing = wantPlay && !ended;
        String key = at + "|" + playing + "|" + speedIdx;
        if (key.equals(lastPos)) return;
        lastPos = key;
        host.onPosition(at, playing, SPEEDS[speedIdx]);
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (closed) return;
            if (gap && wantPlay) {
                long at = position();
                int i = fileContaining(at);
                if (i >= 0) open(i, at - offsets[i]);
                else if (at >= total) enterGap(total);
            }
            if (!bar.dragging) {
                long at = position();
                bar.setPosition(at);
                showClock(at);
                pushPosition(at);
            }
            main.postDelayed(this, 250);
        }
    };

    /** Letterbox: the recording is 2.45:1, the space for it is not. */
    private void fit(int vw, int vh) {
        int w = video.getWidth();
        int h = video.getHeight();
        if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) return;
        String q = qualityLabel(vw, vh);
        if (!q.contentEquals(quality.getText())) {
            quality.setText(q);
            quality.setAlpha(controlsShown ? 1f : 0f);
            quality.setVisibility(controlsShown && !gap ? VISIBLE : INVISIBLE);
        }
        float s = Math.min((float) w / vw, (float) h / vh);
        android.graphics.Matrix m = new android.graphics.Matrix();
        m.setScale(vw * s / w, vh * s / h, w / 2f, h / 2f);
        video.setTransform(m);
    }

    void close() {
        if (closed) {
            // Closed while waiting to open another trip: forget that one.
            if (handOverTo > 0) leave();
            return;
        }
        closed = true;
        releasePlayer();
        leave();
    }

    /** Another app came in front: hold where it is. */
    void hold() {
        if (wantPlay) toggle();
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        surface = new Surface(st);
        if (!closed && !ended && !gap) open(index, pendingSeekMs);
    }

    @Override
    public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
        if (player != null && prepared) fit(player.getVideoWidth(), player.getVideoHeight());
    }

    @Override
    public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        if (player != null && prepared) pendingSeekMs = player.getCurrentPosition();
        releasePlayer();
        if (surface != null) surface.release();
        surface = null;
        return true;
    }

    @Override
    public void onSurfaceTextureUpdated(SurfaceTexture st) {}

    // ── Scrubber: the speed profile is the timeline ──────────────────────────

    /** Four corners: out for fullscreen, in to leave it. Drawn, not a glyph the car may lack. */
    private final class FullIcon extends View {
        private final Paint ink = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean on;

        FullIcon(Context c) {
            super(c);
            ink.setStyle(Paint.Style.STROKE);
            ink.setStrokeWidth(dp(3));
            ink.setStrokeCap(Paint.Cap.ROUND);
            setClickable(true);
            setOn(false);
        }

        void setOn(boolean v) {
            on = v;
            styleToggle(this, v);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            ink.setColor(on ? 0xFF0A0D11 : Color.WHITE);
            float cx = getWidth() / 2f, cy = getHeight() / 2f, r = dp(11), k = dp(6);
            for (int sx = -1; sx <= 1; sx += 2) {
                for (int sy = -1; sy <= 1; sy += 2) {
                    float x = cx + sx * r, y = cy + sy * r;
                    // The corner's arms point along the edges (out) or toward the middle (in).
                    float d = on ? 1 : -1;
                    if (on) {
                        x = cx + sx * (r - k);
                        y = cy + sy * (r - k);
                    }
                    c.drawLine(x, y, x + d * sx * k, y, ink);
                    c.drawLine(x, y, x, y + d * sy * k, ink);
                }
            }
        }
    }

    private final class Scrubber extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint played = new Paint();
        private final Paint head = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint mark = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private float[] profile;
        private List<long[]> events;
        private long pos;
        boolean dragging;

        Scrubber(Context c) {
            super(c);
            fill.setColor(0xFF1F3B33);
            line.setColor(0xFF5DCAA5);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(dp(2));
            line.setStrokeJoin(Paint.Join.ROUND);
            played.setColor(0x1FFFFFFF);
            head.setColor(Color.WHITE);
            head.setStrokeWidth(dp(3));
        }

        void setTelemetry(float[] p, List<long[]> e) {
            profile = p;
            events = e;
            invalidate();
        }

        void setPosition(long at) {
            if (dragging || at == pos) return;
            pos = at;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            float top = dp(14); // the marks' row
            float x = w * Math.min(1f, pos / (float) total);
            if (profile != null && profile.length > 0) {
                float max = 40f;
                for (float v : profile) max = Math.max(max, v);
                float base = h - dp(2);
                path.reset();
                path.moveTo(0, base);
                for (int i = 0; i < profile.length; i++) {
                    float v = Math.max(0f, profile[i]);
                    float px = w * (i + 0.5f) / profile.length;
                    path.lineTo(px, base - (base - top) * v / max);
                }
                path.lineTo(w, base);
                path.close();
                c.drawPath(path, fill);
                path.reset();
                for (int i = 0; i < profile.length; i++) {
                    float v = Math.max(0f, profile[i]);
                    float px = w * (i + 0.5f) / profile.length;
                    float py = base - (base - top) * v / max;
                    if (i == 0) path.moveTo(px, py);
                    else path.lineTo(px, py);
                }
                c.drawPath(path, line);
            } else {
                mark.setColor(0x558A949E);
                c.drawRect(0, h / 2 - dp(2), w, h / 2 + dp(2), mark);
            }
            c.drawRect(0, 0, x, h, played);
            if (trip) {
                // Where the trip has video: a band along the bottom, as on the page's chart.
                mark.setColor(VIDEO_BAND);
                for (int i = 0; i < offsets.length; i++) {
                    float a = w * offsets[i] / (float) total;
                    float b = w * (offsets[i] + lengths[i]) / (float) total;
                    c.drawRect(a, h - dp(5), Math.max(a + dp(2), b), h, mark);
                }
            }
            if (events != null) {
                float r = dp(5);
                for (long[] e : events) {
                    float ex = w * e[0] / (float) total;
                    if (e[1] == RecordingTelemetry.EVENT_BRAKE) {
                        mark.setColor(0xFFE24B4A);
                        c.drawCircle(ex, r + dp(1), r, mark);
                    } else {
                        mark.setColor(0xFFEF9F27);
                        c.drawRect(ex - r * 0.8f, dp(2), ex + r * 0.8f, dp(2) + r * 1.6f, mark);
                    }
                }
            }
            c.drawLine(x, 0, x, h, head);
            c.drawCircle(x, h - dp(2), dp(6), head);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            float w = Math.max(1, getWidth());
            long at = (long) (total * Math.max(0f, Math.min(1f, e.getX() / w)));
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    getParent().requestDisallowInterceptTouchEvent(true);
                    dragging = true;
                    showControls();
                    // fall through
                case MotionEvent.ACTION_MOVE:
                    pos = Math.min(at, total - 1);
                    showClock(pos);
                    invalidate();
                    return true;
                case MotionEvent.ACTION_UP:
                    dragging = false;
                    seekTo(at);
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    return true;
                default:
                    return true;
            }
        }
    }
}
