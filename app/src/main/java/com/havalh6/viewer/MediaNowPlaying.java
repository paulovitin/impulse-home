package com.havalh6.viewer;

import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.Drawable;
import android.media.MediaDescription;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Base64;
import android.util.Log;
import android.view.KeyEvent;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Collects now-playing from every source the head unit has and feeds the
 * winner to the dashboard.
 *
 * <ul>
 *   <li>{@link MediaNotificationListener} — apps with a MediaSession.</li>
 *   <li>{@link MediaCenterSource} — Android Auto audio and USB media.</li>
 *   <li>{@link CarPlaySource} — iPhone projection.</li>
 * </ul>
 *
 * Projection audio never registers a MediaSession, so the last two are the only
 * way Android Auto / CarPlay show up at all.
 */
final class MediaNowPlaying {
    interface Callback {
        void onUpdate(JSONObject payload);
        void onPosition(long positionMs);
        /**
         * Answer to {@link #requestLyrics(JSONObject)}. {@code definitive} is false when the
         * lookup could not reach the server, so the page may offer a retry.
         */
        void onLyrics(String trackKey, String lrc, boolean definitive);
    }

    private static final String TAG = "H6Media";
    private static final long POSITION_INTERVAL_MS = 250;
    /** Cover art is upscaled to fill a ~620x370 card, so keep it well above that. */
    private static final int ART_MAX_PX = 720;
    private static final int ART_JPEG_QUALITY = 88;
    /** The source app's own icon, drawn beside its name on the card. */
    private static final int APP_ICON_PX = 96;
    private static final Pattern YT_ID = Pattern.compile(
            "(?:(?:youtube(?:-nocookie)?\\.com/(?:watch\\?(?:.*&)?v=|embed/|shorts/|live/|v/)|youtu\\.be/|ytimg\\.com/vi(?:_webp)?/))([A-Za-z0-9_-]{11})");
    private static final Pattern YT_ID_BARE = Pattern.compile("^[A-Za-z0-9_-]{11}$");
    private static final Pattern SEARCH_VIDEO_ID =
            Pattern.compile("\"videoId\"\\s*:\\s*\"([A-Za-z0-9_-]{11})\"");
    /** Stop reading the results page once the top hit must have gone by. */
    private static final int SEARCH_SCAN_LIMIT = 2 * 1024 * 1024;
    /** How many top results are checked against the playing title. */
    private static final int SEARCH_CANDIDATES = 8;
    private static final long SEARCH_RETRY_MS = 20000;

    private static volatile MediaNowPlaying INSTANCE;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final MediaCenterSource mediaCenter = new MediaCenterSource();
    private final CarPlaySource carPlay = new CarPlaySource();
    private ComponentName listenerComponent;
    private Callback callback;
    private Context appContext;
    private final java.util.Map<String, String> appIconCache = new java.util.HashMap<>();
    private Runnable positionTick;
    private Runnable accessRetry;
    private String lastArtKey = "";
    private String lastArtData = "";
    private Handler artHandler;
    private Handler lyricsHandler;
    private LyricsFetcher lyricsFetcher;
    private String inflightLyrics = "";
    private String inflightArtUri = "";
    private boolean started;
    private long projectionRun;

    private MediaTrack sessionTrack;
    private final MediaProjectionTracks projection = new MediaProjectionTracks(handler, this::emit);
    private MediaController sessionController;
    private MediaController.Callback sessionCallback;
    private boolean visible;
    private long lastPosition = -1;
    private int lastWinnerSource;
    private Object publishedPlayer;
    private long publishedConnection;
    private boolean switchingPlayer;
    private final Runnable finishSwitch = () -> switchingPlayer = false;
    /**
     * Set once this process has heard Android Auto. A later pause keeps the
     * song on the card; a new boot starts clear, so yesterday's title does not.
     */
    private boolean androidAutoHeard;
    private boolean musicStreamCached;
    /** 0 until the first query. elapsedRealtime is not comparable against a sentinel. */
    private long musicStreamCachedAt;
    private String lastPayloadSignature = "";
    private String inflightSearch = "";
    private String failedSearch = "";
    private long failedSearchAtMs;
    private final java.util.HashMap<String, String> searchedArtUrl = new java.util.HashMap<>();
    private final java.util.LinkedHashMap<String, String> artCache = new java.util.LinkedHashMap<>();

    void attach(Context context, Callback callback) {
        this.appContext = context.getApplicationContext();
        this.callback = callback;
        this.listenerComponent = new ComponentName(context, MediaNotificationListener.class);
        INSTANCE = this;
        if (artHandler == null) {
            HandlerThread t = new HandlerThread("H6Art");
            t.start();
            artHandler = new Handler(t.getLooper());
        }
    }

    boolean hasListenerAccess() {
        if (appContext == null || listenerComponent == null) return false;
        // A bound service can lose session access before Android disconnects it.
        if (MediaNotificationListener.sessionAccessDenied()) return false;
        if (MediaNotificationListener.isConnected()) return true;
        if (Build.VERSION.SDK_INT >= 27) {
            try {
                NotificationManager nm =
                        (NotificationManager) appContext.getSystemService(Context.NOTIFICATION_SERVICE);
                if (nm != null && nm.isNotificationListenerAccessGranted(listenerComponent)) {
                    return true;
                }
            } catch (Throwable ignored) {}
        }
        String enabled = Settings.Secure.getString(
                appContext.getContentResolver(), "enabled_notification_listeners");
        if (enabled == null || enabled.isEmpty()) return false;
        String flat = listenerComponent.flattenToString();
        String shortFlat = listenerComponent.flattenToShortString();
        for (String part : enabled.split(":")) {
            if (flat.equals(part) || shortFlat.equals(part)) return true;
        }
        return false;
    }

    void start() {
        visible = true;
        // A recreated dashboard needs the full payload once. Query active
        // sessions at most once per start, including the initial resume.
        lastPayloadSignature = "";
        if (started) {
            syncPositionTick(winner());
            MediaNotificationListener listener = MediaNotificationListener.getInstance();
            if (listener != null) listener.requestPush();
            else emit();
            return;
        }
        started = true;
        stopAccessRetry();
        startProjectionSources();
        syncPositionTick(winner());
        MediaNotificationListener nls = MediaNotificationListener.getInstance();
        if (nls != null) {
            Log.w(TAG, "Using connected notification listener for sessions");
            nls.requestPush();
            return;
        }
        if (!hasListenerAccess()) {
            Log.w(TAG, "Notification listener not enabled — session media unavailable");
            clearSessionTrack();
            scheduleAccessRetry();
            return;
        }
        // Allowed in settings but service not bound yet — wait for onListenerConnected.
        Log.w(TAG, "Listener allowed; waiting for service connection");
        clearSessionTrack();
        scheduleAccessRetry();
    }

    /** Android Auto / CarPlay do not need the notification listener, so they start regardless. */
    private void startProjectionSources() {
        if (appContext == null) return;
        long run = ++projectionRun;
        try {
            mediaCenter.start(appContext, track -> handler.post(() -> {
                if (projectionRun != run) return;
                projection.mediaCenter(track);
            }));
        } catch (Throwable t) {
            Log.w(TAG, "MediaCenter source start failed", t);
        }
        try {
            carPlay.start(appContext, (track, disconnected) -> handler.post(() -> {
                if (projectionRun != run) return;
                projection.carPlay(track, disconnected);
            }));
        } catch (Throwable t) {
            Log.w(TAG, "CarPlay source start failed", t);
        }
    }

    void hide() {
        visible = false;
        stopPositionTick();
    }

    void stop() {
        started = false;
        projectionRun++;
        stopAccessRetry();
        stopPositionTick();
        mediaCenter.stop();
        carPlay.stop();
        projection.clear();
        handler.removeCallbacks(finishSwitch);
        publishedPlayer = null;
        switchingPlayer = false;
        detachSession();
        if (INSTANCE == this) INSTANCE = null;
        callback = null;
        if (artHandler != null) artHandler.getLooper().quitSafely();
        if (lyricsHandler != null) lyricsHandler.getLooper().quitSafely();
    }

    boolean hasAndroidAutoTrack() {
        return projection.hasAndroidAutoTrack();
    }

    boolean hasCarPlayTrack() {
        return projection.hasCarPlayTrack();
    }

    void prev() {
        MediaTrack winner = winner();
        if (!MediaTrack.hasTransportMetadata(winner)) return;
        if (switchingPlayer) return;
        if (winner.source == MediaTrack.SRC_CARPLAY) {
            carPlay.previous(winner.projectionConnection);
            return;
        }
        if (winner.source == MediaTrack.SRC_MEDIA_CENTER
                && !mediaCenter.canTransport(winner)) return;
        if (sessionCommand(winner, PlaybackState.ACTION_SKIP_TO_PREVIOUS)) return;
        dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS);
    }

    void playPause() {
        MediaTrack winner = winner();
        if (!MediaTrack.hasTransportMetadata(winner)) return;
        if (switchingPlayer) return;
        if (winner.source == MediaTrack.SRC_CARPLAY) {
            carPlay.setPlaying(winner.projectionConnection, !winner.playing);
            return;
        }
        if (winner.source == MediaTrack.SRC_MEDIA_CENTER) {
            mediaCenter.setPlaying(winner, !winner.playing);
            return;
        }
        if (winner.source == MediaTrack.SRC_SESSION) {
            sessionCommand(winner, PlaybackState.ACTION_PLAY_PAUSE);
            return;
        }
        dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE);
    }

    void next() {
        MediaTrack winner = winner();
        if (!MediaTrack.hasTransportMetadata(winner)) return;
        if (switchingPlayer) return;
        if (winner.source == MediaTrack.SRC_CARPLAY) {
            carPlay.next(winner.projectionConnection);
            return;
        }
        if (winner.source == MediaTrack.SRC_MEDIA_CENTER
                && !mediaCenter.canTransport(winner)) return;
        if (sessionCommand(winner, PlaybackState.ACTION_SKIP_TO_NEXT)) return;
        dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT);
    }

    // True means this is a session command. Even an unavailable token must
    // consume it, or a global media key can start a different application.
    private boolean sessionCommand(MediaTrack track, long action) {
        if (track == null || track != sessionTrack) return false;
        if (sessionController == null) return true;
        try {
            PlaybackState state = sessionController.getPlaybackState();
            if (state != null && state.getState() == PlaybackState.STATE_ERROR) return true;
            // The selected controller may already have changed playback while
            // its callback is still queued behind this tap.
            if (action == PlaybackState.ACTION_PLAY_PAUSE) {
                action = state != null && state.getState() == PlaybackState.STATE_PLAYING
                        ? PlaybackState.ACTION_PAUSE : PlaybackState.ACTION_PLAY;
            }
            long actions = state != null ? state.getActions() : action;
            if ((actions & action) == 0) {
                // Button-only players may understand explicit play and pause
                // without advertising transport actions. Keep toggles opt-in.
                int key;
                if (action == PlaybackState.ACTION_SKIP_TO_NEXT) key = KeyEvent.KEYCODE_MEDIA_NEXT;
                else if (action == PlaybackState.ACTION_SKIP_TO_PREVIOUS) key = KeyEvent.KEYCODE_MEDIA_PREVIOUS;
                else if ((actions & PlaybackState.ACTION_PLAY_PAUSE) != 0) key = KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE;
                else key = action == PlaybackState.ACTION_PAUSE ? KeyEvent.KEYCODE_MEDIA_PAUSE : KeyEvent.KEYCODE_MEDIA_PLAY;
                long now = SystemClock.uptimeMillis();
                sessionController.dispatchMediaButtonEvent(new KeyEvent(now, now,
                        KeyEvent.ACTION_DOWN, key, 0));
                sessionController.dispatchMediaButtonEvent(new KeyEvent(now, now,
                        KeyEvent.ACTION_UP, key, 0));
                return true;
            }
            MediaController.TransportControls controls = sessionController.getTransportControls();
            if (action == PlaybackState.ACTION_PLAY) controls.play();
            else if (action == PlaybackState.ACTION_PAUSE) controls.pause();
            else if (action == PlaybackState.ACTION_SKIP_TO_PREVIOUS) controls.skipToPrevious();
            else if (action == PlaybackState.ACTION_SKIP_TO_NEXT) controls.skipToNext();
        } catch (RuntimeException error) {
            Log.w(TAG, "Session transport failed", error);
        }
        return true;
    }

    boolean isPlaying() {
        MediaTrack winner = winner();
        return winner != null && winner.playing;
    }

    /**
     * Looks up synced lyrics for whatever is playing and answers through
     * {@link Callback#onLyrics}. Only ever called when the driver opens the
     * lyrics view, so a car nobody asks anything of makes no requests.
     */
    void requestLyrics(JSONObject shown) {
        // Match the title and artist selected by the widget. The live player
        // may already be publishing another song or a brief metadata gap.
        MediaTrack fallback = shown == null ? winner() : null;
        if (shown == null && fallback == null) return;
        String title = shown == null ? fallback.title : shown.optString("title", "");
        String artist = shown == null ? fallback.artist : shown.optString("artist", "");
        String album = shown == null ? fallback.album : shown.optString("album", "");
        long duration = shown == null ? fallback.durationMs : shown.optLong("durationMs", 0);
        handler.post(() -> lookupLyrics(title, artist, album, duration));
    }

    private void lookupLyrics(String title, String artist, String album, long durationMs) {
        if (callback == null || appContext == null) return;
        final String key = lyricsKey(title, artist);
        if (title.isEmpty()) {
            callback.onLyrics(key, "", true);
            return;
        }
        if (key.equals(inflightLyrics)) return;
        inflightLyrics = key;
        if (lyricsHandler == null) {
            HandlerThread t = new HandlerThread("H6Lyrics");
            t.start();
            lyricsHandler = new Handler(t.getLooper());
            lyricsFetcher = new LyricsFetcher(appContext);
        }
        lyricsHandler.post(() -> {
            LyricsFetcher.Result r = lyricsFetcher.fetch(artist, title, album, durationMs);
            handler.post(() -> {
                if (key.equals(inflightLyrics)) inflightLyrics = "";
                if (callback != null) callback.onLyrics(key, r.lrc, r.definitive);
            });
        });
    }

    /** Must match the page's own track identity (title, U+0001, artist). */
    static String lyricsKey(String title, String artist) {
        return (title == null ? "" : title) + "\u0001" + (artist == null ? "" : artist);
    }

    private void dispatchMediaKey(int keyCode) {
        if (appContext == null) return;
        try {
            android.media.AudioManager am =
                    (android.media.AudioManager) appContext.getSystemService(Context.AUDIO_SERVICE);
            if (am == null) return;
            long t = android.os.SystemClock.uptimeMillis();
            am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_DOWN, keyCode, 0));
            am.dispatchMediaKeyEvent(new KeyEvent(t, t, KeyEvent.ACTION_UP, keyCode, 0));
            Log.w(TAG, "media key " + keyCode);
        } catch (Throwable t) {
            Log.w(TAG, "media key failed", t);
        }
    }

    static void onListenerConnected() {
        MediaNowPlaying self = INSTANCE;
        if (self == null || !self.started) return;
        self.handler.post(self::stopAccessRetry);
    }

    static void onListenerDisconnected() {
        MediaNowPlaying self = INSTANCE;
        if (self == null) return;
        self.handler.post(() -> {
            self.clearSessionTrack();
            if (self.started) self.scheduleAccessRetry();
        });
    }

    static void emitNeedsListener() {
        MediaNowPlaying self = INSTANCE;
        if (self == null) return;
        self.handler.post(self::clearSessionTrack);
    }

    /** The notification listener re-pushes on notification posts while art is still missing. */
    static boolean needsArtwork() {
        MediaNowPlaying self = INSTANCE;
        if (self == null) return true;
        MediaTrack winner = self.winner();
        if (winner != null && winner.source != MediaTrack.SRC_SESSION) return false;
        String art = self.lastArtData;
        return art == null || art.isEmpty() || art.startsWith("http");
    }

    static void emitFromController(MediaController controller) {
        MediaNowPlaying self = INSTANCE;
        if (self == null) return;
        self.handler.post(() -> {
            if (self == INSTANCE && self.started) self.bindSession(controller);
        });
    }

    private void scheduleAccessRetry() {
        stopAccessRetry();
        accessRetry = () -> {
            MediaNotificationListener nls = MediaNotificationListener.getInstance();
            if (nls != null) {
                Log.w(TAG, "Notification listener connected — starting session watch");
                nls.requestPush();
                return;
            }
            if (!hasListenerAccess()) clearSessionTrack();
            handler.postDelayed(accessRetry, 2500);
        };
        handler.postDelayed(accessRetry, 2500);
    }

    private void stopAccessRetry() {
        if (accessRetry != null) handler.removeCallbacks(accessRetry);
        accessRetry = null;
    }

    private void syncPositionTick(MediaTrack track) {
        if (!started || !visible || track == null || !track.playing) {
            stopPositionTick();
            return;
        }
        if (positionTick != null) return;
        positionTick = new Runnable() {
            @Override public void run() {
                MediaTrack active = winner();
                if (active == null || !active.playing || !visible || !started) {
                    positionTick = null;
                    return;
                }
                publishPosition(active);
                if (positionTick == this) handler.postDelayed(this, POSITION_INTERVAL_MS);
            }
        };
        handler.postDelayed(positionTick, POSITION_INTERVAL_MS);
    }

    private void stopPositionTick() {
        if (positionTick != null) handler.removeCallbacks(positionTick);
        positionTick = null;
    }

    private void publishPosition(MediaTrack track) {
        long position = track.currentPositionMs();
        if (callback == null || position == lastPosition) return;
        lastPosition = position;
        callback.onPosition(position);
    }

    private void detachSession() {
        if (sessionController != null && sessionCallback != null) {
            try { sessionController.unregisterCallback(sessionCallback); }
            catch (RuntimeException ignored) {}
        }
        sessionCallback = null;
        sessionController = null;
        sessionTrack = null;
    }

    private void clearSessionTrack() {
        detachSession();
        emit();
    }

    // The notification listener discovers sessions. Only the winning Android
    // session needs callbacks, and its position updates never decode artwork.
    private void bindSession(MediaController controller) {
        if (controller == null) {
            clearSessionTrack();
            return;
        }
        stopAccessRetry();
        if (sessionController == null || !sessionController.getSessionToken().equals(controller.getSessionToken())) {
            detachSession();
            sessionController = controller;
            sessionCallback = new MediaController.Callback() {
                @Override public void onMetadataChanged(MediaMetadata metadata) {
                    if (this == sessionCallback) readSession(controller, metadata);
                }

                @Override public void onPlaybackStateChanged(PlaybackState state) {
                    if (this != sessionCallback || sessionTrack == null) return;
                    boolean wasPlaying = sessionTrack.playing;
                    applyPlaybackState(sessionTrack, state);
                    if (wasPlaying != sessionTrack.playing) {
                        emit();
                        // A pause can seek back to the previous metadata
                        // position after the UI clock has already advanced.
                        if (winner() == sessionTrack) lastPosition = -1;
                    }
                    if (visible && winner() == sessionTrack) publishPosition(sessionTrack);
                }

                @Override public void onSessionDestroyed() {
                    if (this != sessionCallback) return;
                    clearSessionTrack();
                    MediaNotificationListener listener = MediaNotificationListener.getInstance();
                    if (listener != null) listener.requestPush();
                }
            };
            try {
                controller.registerCallback(sessionCallback, handler);
            } catch (RuntimeException error) {
                Log.w(TAG, "Cannot observe session", error);
                clearSessionTrack();
                return;
            }
        }
        readSession(controller, controller.getMetadata());
    }

    private static void applyPlaybackState(MediaTrack track, PlaybackState state) {
        track.playing = state != null && state.getState() == PlaybackState.STATE_PLAYING;
        track.positionMs = state == null ? 0 : extrapolate(state, track.durationMs);
        track.positionAtMs = SystemClock.elapsedRealtime();
        track.speed = state == null ? 1f : MediaTrack.playbackSpeed(state.getPlaybackSpeed());
    }

    private void readSession(MediaController controller, MediaMetadata meta) {
        MediaTrack track = new MediaTrack(MediaTrack.SRC_SESSION);
        track.title = meta == null ? "" : nz(meta.getString(MediaMetadata.METADATA_KEY_TITLE));
        track.artist = meta == null ? "" : nz(meta.getString(MediaMetadata.METADATA_KEY_ARTIST));
        track.album = meta == null ? "" : nz(meta.getString(MediaMetadata.METADATA_KEY_ALBUM));
        track.durationMs = meta == null ? 0 : Math.max(0, meta.getLong(MediaMetadata.METADATA_KEY_DURATION));
        applyPlaybackState(track, controller.getPlaybackState());
        String pkg = controller.getPackageName() == null ? "" : controller.getPackageName();
        track.packageName = pkg;
        track.appLabel = appLabel(appContext, pkg);
        resolveSessionArt(track, meta);

        sessionTrack = track;
        emit();
    }

    /**
     * Resolves the app icon drawable, preferring our branded marks for projection
     * sources (Android Auto and CarPlay) before querying PackageManager.
     */
    private Drawable resolveAppIconDrawable(String pkg, String label, int source) {
        if (source == MediaTrack.SRC_CARPLAY || MainActivity.isCarPlayMediaSource(pkg, label)) {
            try {
                Drawable d = appContext.getDrawable(R.drawable.ic_carplay);
                if (d != null) return d;
            } catch (Throwable ignored) {}
            try {
                return appContext.getDrawable(R.drawable.ic_carplay_default);
            } catch (Throwable ignored) {}
        }
        if ((source == MediaTrack.SRC_MEDIA_CENTER && "ANDROID AUTO".equalsIgnoreCase(label))
                || MainActivity.isAndroidAutoMediaSource(pkg, label)) {
            try {
                Drawable d = appContext.getDrawable(R.drawable.ic_android_auto);
                if (d != null) return d;
            } catch (Throwable ignored) {}
            try {
                return appContext.getDrawable(R.drawable.ic_android_auto_default);
            } catch (Throwable ignored) {}
        }
        if (pkg != null && !pkg.isEmpty()) {
            try {
                return appContext.getPackageManager().getApplicationIcon(pkg);
            } catch (Throwable ignored) {}
        }
        return null;
    }

    private String appIconDataUrl(String pkg) {
        return appIconDataUrl(pkg, null, 0);
    }

    private String appIconDataUrl(String pkg, String label, int source) {
        if (appContext == null) return "";
        if ((pkg == null || pkg.isEmpty()) && (label == null || label.isEmpty()) && source == 0) return "";
        String cacheKey = (pkg != null ? pkg : "") + "|" + (label != null ? label : "") + "|" + source;
        String cached = appIconCache.get(cacheKey);
        if (cached != null) return cached;
        if (pkg != null && !pkg.isEmpty() && appIconCache.containsKey(pkg) && (label == null || label.isEmpty()) && source == 0) {
            return appIconCache.get(pkg);
        }
        String encoded = "";
        try {
            Drawable icon = resolveAppIconDrawable(pkg, label, source);
            if (icon != null) {
                int size = APP_ICON_PX;
                Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
                android.graphics.Canvas canvas = new android.graphics.Canvas(bmp);
                icon.setBounds(0, 0, size, size);
                icon.draw(canvas);
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.PNG, 100, out);
                bmp.recycle();
                encoded = "data:image/png;base64,"
                        + Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP);
            }
        } catch (Exception ignored) {}
        if (appIconCache.size() >= 8) appIconCache.clear();
        if (pkg != null && !pkg.isEmpty()) appIconCache.put(pkg, encoded);
        appIconCache.put(cacheKey, encoded);
        return encoded;
    }

    /**
     * Whether this package can be brought to the front at all.
     *
     * A projection source can publish a track from a package with no launcher
     * entry, and launchAppFullscreen returns silently when there is no launch
     * intent — so the card has to know, or it offers a tap that does nothing.
     */
    private boolean canLaunch(String pkg) {
        if (appContext == null || pkg == null || pkg.isEmpty()) return false;
        // AapActivity is not exported; PackageManager often has no launcher
        // entry, but the live projection task can still be raised.
        if (ProjectionPresence.isProjectionPackage(pkg)) return true;
        try {
            return appContext.getPackageManager().getLaunchIntentForPackage(pkg) != null;
        } catch (Exception e) {
            return false;
        }
    }

    private static String appLabel(Context ctx, String pkg) {
        if (ctx == null || pkg.isEmpty()) return pkg;
        try {
            android.content.pm.ApplicationInfo info = ctx.getPackageManager().getApplicationInfo(pkg, 0);
            CharSequence label = ctx.getPackageManager().getApplicationLabel(info);
            if (label != null) return label.toString();
        } catch (Exception ignored) {}
        return pkg;
    }

    private static long extrapolate(PlaybackState st, long durationMs) {
        long position = st.getPosition();
        if (st.getState() == PlaybackState.STATE_PLAYING && st.getLastPositionUpdateTime() > 0) {
            long elapsed = SystemClock.elapsedRealtime() - st.getLastPositionUpdateTime();
            float speed = st.getPlaybackSpeed() > 0 ? st.getPlaybackSpeed() : 1f;
            position = Math.max(0, position + (long) (elapsed * speed));
            if (durationMs > 0) position = Math.min(position, durationMs);
        }
        return Math.max(0, position);
    }

    // ------------------------------------------------------------ arbitration

    /** Playing beats paused; between equals, projection beats a plain session. */
    MediaTrack winner() {
        // Android Auto that this process has not heard is just the phone being
        // linked (countsAsNowPlaying): neither the session nor MediaCenter may
        // put it on the card. A bound non-AA session still names the app.
        MediaTrack session = sessionTrack;
        if (isAndroidAutoTrack(session) && !androidAutoHeard && !countsAsNowPlaying(session)) session = null;
        MediaTrack best = projection.winner(session);
        if (best != null && best != session && !countsAsNowPlaying(best)) best = session;
        return best;
    }

    /**
     * Whether this snapshot may occupy the card.
     *
     * MediaCenter reports Android Auto as the current source as soon as the
     * phone links, and it keeps the last title after the car was off. That
     * leftover is not a track until this process has heard it. Hearing latches
     * for the rest of the process, so a pause after a real song still shows.
     */
    private boolean countsAsNowPlaying(MediaTrack t) {
        if (t == null || !t.hasTrack()) return false;
        if (!isAndroidAutoTrack(t)) return true;
        if (androidAutoHeard) return true;
        return androidAutoAudible(t);
    }

    private static boolean isAndroidAutoTrack(MediaTrack t) {
        return t != null && MainActivity.isAndroidAutoMediaSource(t.packageName, t.appLabel);
    }

    /**
     * Play state, or the music stream when no other source is the one playing.
     * Android Auto often reports paused while the song is still audible.
     */
    private boolean androidAutoAudible(MediaTrack track) {
        if (track.playing) return true;
        if (sessionTrack != null && sessionTrack != track
                && sessionTrack.playing && sessionTrack.hasTrack()) {
            return false;
        }
        if (projection.carPlayPlaying()) return false;
        return musicStreamActive();
    }

    /** Cached: {@link #winner()} runs on the position tick, and this is a binder call. */
    private boolean musicStreamActive() {
        long now = SystemClock.elapsedRealtime();
        if (musicStreamCachedAt != 0 && now - musicStreamCachedAt < 1000) return musicStreamCached;
        musicStreamCachedAt = now;
        musicStreamCached = false;
        if (appContext == null) return false;
        try {
            android.media.AudioManager am = (android.media.AudioManager)
                    appContext.getSystemService(Context.AUDIO_SERVICE);
            musicStreamCached = am != null && am.isMusicActive();
        } catch (Throwable ignored) {}
        return musicStreamCached;
    }

    private void emit() {
        if (callback == null) return;
        MediaTrack winner = winner();
        syncPositionTick(winner);
        // Latch only when a publish is about to go out. winner() also runs on
        // the position tick, and a one-off music-stream blip there must not
        // stick yesterday's title on the card for the rest of the boot.
        if (winner != null && isAndroidAutoTrack(winner)) androidAutoHeard = true;
        if (winner == null) {
            lastPosition = -1;
            boolean needsListener = !hasListenerAccess() || !MediaNotificationListener.isConnected();
            lastArtKey = "";
            lastArtData = "";
            lastWinnerSource = 0;
            publishedPlayer = null;
            if (!changed("empty|" + needsListener)) return;
            callback.onUpdate(emptyPayload(needsListener));
            return;
        }
        if (winner.source != lastWinnerSource) {
            lastWinnerSource = winner.source;
            Log.w(TAG, "now playing source=" + winner.source);
        }
        // MediaCenter polls every 1.5s; only push when something other than the
        // position moved, or the dashboard repaints the card and its cover
        // several times a second.
        String art = artDataUrl(winner);
        boolean launchable = canLaunch(winner.packageName);
        String icon = appIconDataUrl(winner.packageName, winner.appLabel, winner.source);
        String signature = winner.source + "|" + winner.packageName + "|" + winner.title + "|"
                + winner.artist + "|" + winner.album + "|" + winner.durationMs + "|"
                + winner.playing + "|" + winner.appLabel + "|" + lastArtKey + "|" + art.length()
                + "|" + launchable + "|" + icon.length();
        if (!changed(signature)) {
            if (visible && !winner.playing) publishPosition(winner);
            // A replacement controller can publish the exact same song.
            guardHandover(winner);
            return;
        }

        JSONObject o = emptyPayload(false);
        try {
            o.put("title", winner.title);
            o.put("artist", winner.artist);
            o.put("album", winner.album);
            o.put("durationMs", winner.durationMs);
            lastPosition = winner.currentPositionMs();
            o.put("positionMs", lastPosition);
            o.put("playing", winner.playing);
            o.put("appLabel", winner.appLabel);
            o.put("packageName", winner.packageName);
            o.put("hasTrack", MediaTrack.hasTransportMetadata(winner));
            o.put("artDataUrl", art);
            o.put("appIcon", icon);
            o.put("canLaunch", launchable);
            o.put("needsListener", false);
        } catch (Exception e) {
            Log.w(TAG, "emit failed", e);
        }
        callback.onUpdate(o);
        guardHandover(winner);
    }

    private void guardHandover(MediaTrack winner) {
        // MainActivity posts the card update to this same looper. A tap already
        // queued ahead of it still belongs to the old player. Never forward it
        // to the replacement, even when both sessions use the same package.
        Object player = winner.source == MediaTrack.SRC_SESSION ? sessionController : winner.packageName;
        if (!java.util.Objects.equals(publishedPlayer, player)
                || publishedConnection != winner.projectionConnection) {
            publishedPlayer = player;
            publishedConnection = winner.projectionConnection;
            if (switchingPlayer) handler.removeCallbacks(finishSwitch);
            switchingPlayer = true;
            handler.post(finishSwitch);
        }
    }

    /** Base64 covers are ~100KB each, so keep only the handful in active rotation. */
    private void cacheArt(String key, String dataUrl) {
        if (key.isEmpty() || dataUrl.isEmpty()) return;
        if (artCache.size() >= 3) {
            java.util.Iterator<String> it = artCache.keySet().iterator();
            it.next();
            it.remove();
        }
        artCache.put(key, dataUrl);
    }

    private boolean changed(String signature) {
        if (signature.equals(lastPayloadSignature)) return false;
        lastPayloadSignature = signature;
        return true;
    }

    private static JSONObject emptyPayload(boolean needsListener) {
        JSONObject o = new JSONObject();
        try {
            o.put("title", "");
            o.put("artist", "");
            o.put("album", "");
            o.put("durationMs", 0);
            o.put("positionMs", 0);
            o.put("playing", false);
            o.put("appLabel", needsListener ? "ENABLE MEDIA ACCESS" : "");
            o.put("packageName", "");
            o.put("artDataUrl", "");
            o.put("appIcon", "");
            o.put("canLaunch", false);
            o.put("hasTrack", false);
            o.put("needsListener", needsListener);
        } catch (Exception ignored) {}
        return o;
    }

    // --------------------------------------------------------------- artwork

    private String artDataUrl(MediaTrack track) {
        String key = track.source + "|" + track.artKey;
        // Keyed by art identity, not by winner, so flipping between sources
        // (a session dropping out for a moment) does not re-encode or re-download.
        String cached = artCache.get(key);
        if (cached != null) {
            lastArtKey = key;
            lastArtData = cached;
            return cached;
        }
        if (track.art != null && !track.art.isRecycled()) {
            lastArtKey = key;
            lastArtData = encodeArt(track.art);
            cacheArt(key, lastArtData);
            return lastArtData;
        }
        if (!track.remoteArtUrl.isEmpty()) {
            lastArtKey = key;
            lastArtData = track.remoteArtUrl;
            scheduleArtworkDownload(track.remoteArtUrl, key);
            return lastArtData;
        }
        if (!track.artSearchQuery.isEmpty()) {
            scheduleYouTubeLookup(track.artSearchQuery, track.title, key);
        }
        lastArtKey = "";
        lastArtData = "";
        return "";
    }

    /**
     * Resolve a YouTube video by title and use its thumbnail as the cover.
     * One request per track, cached both ways so a miss is not retried in a loop.
     */
    private void scheduleYouTubeLookup(String query, String title, String expectKey) {
        if (artHandler == null || query.isEmpty()) return;
        if (query.equals(inflightSearch)) return;
        // A miss is usually a flaky mobile connection, not a missing video, so
        // retry after a cooldown instead of giving up on the track.
        if (query.equals(failedSearch)
                && SystemClock.elapsedRealtime() - failedSearchAtMs < SEARCH_RETRY_MS) {
            return;
        }
        String cached = searchedArtUrl.get(query);
        if (cached != null) {
            scheduleArtworkDownload(cached, expectKey);
            return;
        }
        inflightSearch = query;
        artHandler.post(() -> {
            String videoId = searchYouTubeVideoId(query, title);
            handler.post(() -> {
                if (!started || !query.equals(inflightSearch)) return;
                inflightSearch = "";
                if (videoId == null) {
                    failedSearch = query;
                    failedSearchAtMs = SystemClock.elapsedRealtime();
                    Log.w(TAG, "youtube lookup failed");
                    return;
                }
                String url = "https://i.ytimg.com/vi/" + videoId + "/maxresdefault.jpg";
                if (searchedArtUrl.size() > 64) searchedArtUrl.clear();
                searchedArtUrl.put(query, url);
                scheduleArtworkDownload(url, expectKey);
            });
        });
    }

    /** A video's own title from YouTube's oEmbed endpoint; null when it cannot be read. */
    private static String oembedTitle(String videoId) {
        HttpURLConnection conn = null;
        try {
            String url = "https://www.youtube.com/oembed?format=json&url="
                    + java.net.URLEncoder.encode("https://www.youtube.com/watch?v=" + videoId, "UTF-8");
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(5000);
            if (conn.getResponseCode() != 200) return null;
            try (InputStream is = conn.getInputStream()) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) != -1 && out.size() < 65536) out.write(buf, 0, n);
                return new JSONObject(out.toString("UTF-8")).optString("title", null);
            }
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** Titles compared as letters and digits only, so case, spacing and punctuation never matter. */
    private static boolean sameTitle(String a, String b) {
        String x = titleKey(a);
        String y = titleKey(b);
        if (x.isEmpty() || y.isEmpty()) return false;
        if (x.equals(y)) return true;
        // The player sometimes shortens a long title; a long shared start still counts.
        int n = Math.min(x.length(), y.length());
        return n >= 20 && (x.startsWith(y) || y.startsWith(x));
    }

    private static String titleKey(String s) {
        StringBuilder sb = new StringBuilder();
        if (s != null) {
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                if (Character.isLetterOrDigit(ch)) sb.append(Character.toLowerCase(ch));
            }
        }
        return sb.toString();
    }

    private static String searchYouTubeVideoId(String query, String title) {
        HttpURLConnection conn = null;
        try {
            String url = "https://www.youtube.com/results?hl=en&search_query="
                    + java.net.URLEncoder.encode(query, "UTF-8");
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(6000);
            // The results page is large and the car is often on mobile data.
            conn.setReadTimeout(15000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("Accept-Language", "en-US,en;q=0.9");
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko)"
                            + " Chrome/124.0 Safari/537.36");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            // The first videoId in the results payload is the top hit; stop there
            // instead of buffering the whole (multi-MB) page.
            try (InputStream is = conn.getInputStream()) {
                byte[] chunk = new byte[16384];
                StringBuilder window = new StringBuilder();
                int read;
                int total = 0;
                java.util.LinkedHashSet<String> ids = new java.util.LinkedHashSet<>();
                while ((read = is.read(chunk)) != -1 && total < SEARCH_SCAN_LIMIT
                        && ids.size() < SEARCH_CANDIDATES) {
                    total += read;
                    window.append(new String(chunk, 0, read, "UTF-8"));
                    Matcher m = SEARCH_VIDEO_ID.matcher(window);
                    while (m.find()) ids.add(m.group(1));
                    if (window.length() > 32768) window.delete(0, window.length() - 64);
                }
                // The top hit is often a sponsored or clickbait video, not the one that is
                // playing. Ask YouTube's oEmbed for each candidate's real title and take the
                // first whose title is the track's; no match means no cover rather than a wrong one.
                int tried = 0;
                for (String id : ids) {
                    if (tried++ >= SEARCH_CANDIDATES) break;
                    String found = oembedTitle(id);
                    if (found != null && sameTitle(found, title)) return id;
                }
            }
            return null;
        } catch (Throwable t) {
            Log.w(TAG, "youtube lookup error");
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * Session artwork, best resolution first.
     *
     * <p>Bitmaps that travel inside {@code MediaMetadata} are capped at 320dp by
     * the framework, so an art URI we can decode ourselves usually beats the
     * bitmap the app handed us. YouTube gives neither and only leaves a video
     * id behind, which resolves to an i.ytimg thumbnail.
     */
    private void resolveSessionArt(MediaTrack track, MediaMetadata meta) {
        String uri = artworkUri(meta);
        Bitmap parceled = MediaTrack.usableArt(artworkBitmap(meta));
        Bitmap fromUri = MediaTrack.usableArt(loadLocalArtworkUri(uri));
        Bitmap best = larger(parceled, fromUri);

        if (best == null) {
            MediaNotificationListener nls = MediaNotificationListener.getInstance();
            if (nls != null) best = MediaTrack.usableArt(nls.artworkFromNotification(track.packageName));
        }

        String remote = remoteArtworkUrl(meta, uri);
        // A notification-sized thumbnail loses to a real remote cover.
        if (best != null && !remote.isEmpty() && Math.max(best.getWidth(), best.getHeight()) < 320) {
            best = null;
        }

        track.art = best;
        track.remoteArtUrl = best == null ? remote : "";
        if (best == null && remote.isEmpty() && isYouTubeApp(track.packageName)) {
            // The YouTube app (and ReVanced) publishes title, channel and
            // duration and nothing else — no art bitmap, no art URI, not even
            // the video id. The title is exact, so the video can be looked up.
            track.artSearchQuery = (track.title + " " + track.artist).trim();
        }
        track.artKey = (best == null
                        ? "0"
                        : best.getWidth() + "x" + best.getHeight() + ":" + best.hashCode())
                + "|" + uri + "|" + remote + "|" + track.artSearchQuery + "|" + track.packageName;

    }

    private static boolean isYouTubeApp(String packageName) {
        return packageName != null && packageName.toLowerCase(Locale.US).contains("youtube");
    }

    private static Bitmap larger(Bitmap a, Bitmap b) {
        if (b == null) return a;
        if (a == null) return b;
        return b.getWidth() * b.getHeight() > a.getWidth() * a.getHeight() ? b : a;
    }

    /** YouTube puts the video thumbnail on DISPLAY_ICON, not ALBUM_ART. */
    private static Bitmap artworkBitmap(MediaMetadata meta) {
        if (meta == null) return null;
        Bitmap best = null;
        try {
            MediaDescription desc = meta.getDescription();
            if (desc != null) best = larger(best, desc.getIconBitmap());
        } catch (Throwable ignored) {}
        best = larger(best, meta.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART));
        best = larger(best, meta.getBitmap(MediaMetadata.METADATA_KEY_ART));
        best = larger(best, meta.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON));
        return best;
    }

    private static String artworkUri(MediaMetadata meta) {
        if (meta == null) return "";
        String uri = nz(meta.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI));
        if (uri.isEmpty()) uri = nz(meta.getString(MediaMetadata.METADATA_KEY_ART_URI));
        if (uri.isEmpty()) uri = nz(meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI));
        if (uri.isEmpty()) {
            try {
                MediaDescription desc = meta.getDescription();
                if (desc != null && desc.getIconUri() != null) uri = desc.getIconUri().toString();
            } catch (Throwable ignored) {}
        }
        if (!uri.isEmpty()) return uri;
        try {
            for (String k : meta.keySet()) {
                if (k == null) continue;
                String v = meta.getString(k);
                if (v == null || v.isEmpty()) continue;
                String lower = v.toLowerCase(Locale.US);
                if (lower.contains("ytimg.com") || lower.contains("ggpht.com")
                        || lower.startsWith("http://") || lower.startsWith("https://")
                        || lower.startsWith("content://")) {
                    String kl = k.toLowerCase(Locale.US);
                    if (kl.contains("art") || kl.contains("icon") || kl.contains("thumb")
                            || kl.contains("image") || kl.contains("cover")
                            || lower.contains("ytimg") || lower.contains("youtube")) {
                        return v;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return "";
    }

    private static String remoteArtworkUrl(MediaMetadata meta, String uri) {
        String ytId = youtubeVideoId(uri);
        if (ytId == null) ytId = youtubeVideoIdFromMeta(meta);
        if (ytId != null) return "https://i.ytimg.com/vi/" + ytId + "/maxresdefault.jpg";
        if (isHttp(uri)) return uri;
        return "";
    }

    private static String youtubeVideoIdFromMeta(MediaMetadata meta) {
        if (meta == null) return null;
        String id = youtubeVideoIdOrBare(nz(meta.getString(MediaMetadata.METADATA_KEY_MEDIA_ID)));
        if (id == null) id = youtubeVideoId(nz(meta.getString(MediaMetadata.METADATA_KEY_MEDIA_URI)));
        if (id == null) id = youtubeVideoId(nz(meta.getString(MediaMetadata.METADATA_KEY_DISPLAY_DESCRIPTION)));
        if (id != null) return id;
        try {
            MediaDescription desc = meta.getDescription();
            if (desc != null) {
                id = youtubeVideoIdOrBare(desc.getMediaId());
                if (id == null && desc.getMediaUri() != null) {
                    id = youtubeVideoId(desc.getMediaUri().toString());
                }
                if (id != null) return id;
            }
        } catch (Throwable ignored) {}
        try {
            for (String k : meta.keySet()) {
                String found = youtubeVideoId(meta.getString(k));
                if (found != null) return found;
            }
        } catch (Throwable ignored) {}
        return null;
    }

    private static String youtubeVideoId(String s) {
        if (s == null || s.isEmpty()) return null;
        Matcher m = YT_ID.matcher(s);
        return m.find() ? m.group(1) : null;
    }

    private static String youtubeVideoIdOrBare(String s) {
        String id = youtubeVideoId(s);
        if (id != null) return id;
        if (s != null && YT_ID_BARE.matcher(s).matches()) return s;
        return null;
    }

    private static boolean isHttp(String uri) {
        if (uri == null) return false;
        String u = uri.toLowerCase(Locale.US);
        return u.startsWith("http://") || u.startsWith("https://");
    }

    private void scheduleArtworkDownload(String uri, String expectKey) {
        if (artHandler == null || uri == null || uri.isEmpty()) return;
        if (uri.equals(inflightArtUri)) return;
        inflightArtUri = uri;
        artHandler.post(() -> {
            Bitmap bmp = downloadArtwork(uri);
            handler.post(() -> {
                if (!started || !uri.equals(inflightArtUri)) return;
                inflightArtUri = "";
                if (bmp == null || bmp.isRecycled()) {
                    Log.w(TAG, "art download failed");
                    return;
                }
                lastArtKey = expectKey;
                lastArtData = encodeArt(bmp);
                cacheArt(expectKey, lastArtData);
                MediaNotificationListener nls = MediaNotificationListener.getInstance();
                if (nls != null) nls.requestPush();
                else emit();
            });
        });
    }

    private Bitmap downloadArtwork(String uri) {
        String ytId = youtubeVideoId(uri);
        if (ytId != null) {
            // Highest first: maxres only exists for HD uploads, hq720 for most.
            String[] urls = {
                    "https://i.ytimg.com/vi/" + ytId + "/maxresdefault.jpg",
                    "https://i.ytimg.com/vi/" + ytId + "/hq720.jpg",
                    "https://i.ytimg.com/vi/" + ytId + "/hqdefault.jpg",
                    "https://i.ytimg.com/vi/" + ytId + "/mqdefault.jpg"
            };
            for (String u : urls) {
                Bitmap b = downloadBitmap(u);
                if (MediaTrack.usableArt(b) != null) return b;
            }
            return null;
        }
        return downloadBitmap(uri);
    }

    private static Bitmap downloadBitmap(String uri) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(uri).openConnection();
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(8000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "H6Viewer/1.0");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return null;
            try (InputStream is = conn.getInputStream()) {
                byte[] data = NetworkInput.read(is, NetworkInput.ART_BYTES);
                return NetworkInput.image(data, NetworkInput.ART_PIXELS);
            }
        } catch (Throwable t) {
            Log.w(TAG, "art http failed");
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private String encodeArt(Bitmap bmp) {
        Bitmap unboxed = removeLetterbox(bmp);
        Bitmap scaled = scaleArt(unboxed);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        scaled.compress(Bitmap.CompressFormat.JPEG, ART_JPEG_QUALITY, baos);
        return "data:image/jpeg;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP);
    }

    /**
     * Trims black letterbox bars baked into video thumbnails (such as 16:9 videos
     * returned by YouTube in a 4:3 320x240 frame with ~30px black bars on top and bottom).
     */
    private static Bitmap removeLetterbox(Bitmap src) {
        if (src == null || src.isRecycled()) return src;
        int w = src.getWidth();
        int h = src.getHeight();
        if (w < 16 || h < 16) return src;

        Bitmap soft = src;
        if (Build.VERSION.SDK_INT >= 26 && src.getConfig() == Bitmap.Config.HARDWARE) {
            Bitmap copy = src.copy(Bitmap.Config.ARGB_8888, false);
            if (copy != null) soft = copy;
            else return src;
        }

        int top = 0;
        int maxScan = h / 4;
        for (int y = 0; y < maxScan; y++) {
            boolean allBlack = true;
            for (int x = 0; x < w; x += 4) {
                int p = soft.getPixel(x, y);
                int r = (p >> 16) & 0xff;
                int g = (p >> 8) & 0xff;
                int b = p & 0xff;
                if (r > 25 || g > 25 || b > 25) {
                    allBlack = false;
                    break;
                }
            }
            if (!allBlack) break;
            top = y + 1;
        }

        int bottom = 0;
        for (int y = h - 1; y >= h - maxScan; y--) {
            boolean allBlack = true;
            for (int x = 0; x < w; x += 4) {
                int p = soft.getPixel(x, y);
                int r = (p >> 16) & 0xff;
                int g = (p >> 8) & 0xff;
                int b = p & 0xff;
                if (r > 25 || g > 25 || b > 25) {
                    allBlack = false;
                    break;
                }
            }
            if (!allBlack) break;
            bottom = (h - 1) - y + 1;
        }

        if (top >= h * 0.05 && bottom >= h * 0.05 && (h - top - bottom) > h / 2) {
            try {
                return Bitmap.createBitmap(soft, 0, top, w, h - top - bottom);
            } catch (Throwable ignored) {}
        }
        return soft;
    }

    /** Load content/file URIs locally. http(s) is handled by {@link #scheduleArtworkDownload}. */
    private Bitmap loadLocalArtworkUri(String uri) {
        if (appContext == null || uri == null || uri.isEmpty() || isHttp(uri)) return null;
        Uri parsed;
        try {
            parsed = Uri.parse(uri);
        } catch (Throwable t) {
            return null;
        }
        String scheme = parsed.getScheme();
        if (scheme == null) return null;
        try (InputStream is = appContext.getContentResolver().openInputStream(parsed)) {
            if (is == null) return null;
            return BitmapFactory.decodeStream(is);
        } catch (Throwable t) {
            Log.w(TAG, "art uri load failed");
            return null;
        }
    }

    private static Bitmap scaleArt(Bitmap src) {
        Bitmap soft = src;
        if (Build.VERSION.SDK_INT >= 26 && src.getConfig() == Bitmap.Config.HARDWARE) {
            Bitmap copy = src.copy(Bitmap.Config.ARGB_8888, false);
            if (copy != null) soft = copy;
        }
        int w = soft.getWidth();
        int h = soft.getHeight();
        if (w <= ART_MAX_PX && h <= ART_MAX_PX) return soft;
        float s = Math.min(ART_MAX_PX / (float) w, ART_MAX_PX / (float) h);
        return Bitmap.createScaledBitmap(
                soft, Math.max(1, Math.round(w * s)), Math.max(1, Math.round(h * s)), true);
    }

    private static String nz(String v) {
        return v == null ? "" : v;
    }
}
