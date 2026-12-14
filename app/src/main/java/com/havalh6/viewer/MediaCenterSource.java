package com.havalh6.viewer;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Log;

import java.io.InputStream;

/**
 * Now-playing from the head unit's native MediaCenter (com.beantechs.mediacenter).
 *
 * <p>Android Auto audio never registers a {@code MediaSession}: the projection
 * service hands metadata straight to MediaCenter, which is why the notification
 * listener sees nothing while Android Auto plays. MediaCenter also carries USB
 * media, and it hands out the artwork as a full-size bitmap instead of the
 * 320dp-capped copy {@code MediaMetadata} allows across a binder.
 *
 * <p>Transaction ids and the {@code MediaInfo} parcel layout come from Haval
 * Impulse (`BottomBarService`), which drives the same binder.
 */
final class MediaCenterSource {
    interface Listener {
        /** Published in connection order; {@code null} clears the selected source. */
        void onMediaCenterTrack(MediaTrack track);
    }

    private static final String TAG = "H6Media";

    private static final String PACKAGE = "com.beantechs.mediacenter";
    private static final String SERVICE_CLASS =
            "com.beantechs.mediacenter.mediacentermodel.MediaCenterService";
    private static final String SERVICE_DESCRIPTOR =
            "com.beantechs.mediacenter.mediacentermodel.IMediaCenterService";
    private static final String PLAY_DESCRIPTOR =
            "com.beantechs.mediacenter.mediacentermodel.IPlayService";

    private static final int BINDER_PLAY_SERVICE = 2;
    private static final int TX_QUERY_BINDER = 1;
    private static final int TX_GET_PLAY_STATE_BY_SOURCE = 19;
    private static final int TX_GET_MEDIA_INFO_BY_SOURCE = 22;
    private static final int TX_GET_CURRENT_SOURCE = 25;
    private static final int TX_GET_CURRENT_AUDIO_SOURCE = 26;
    private static final int TX_PAUSE_BY_SOURCE = 27;
    private static final int TX_RESUME_BY_SOURCE = 28;

    static final int SOURCE_USB = 2;
    static final int SOURCE_ANDROID_AUTO = 402;

    private static final int STATE_PLAYING = 3;

    private static final long POLL_MS = 1500;

    private Context appContext;
    private volatile Listener listener;
    private volatile Handler poll;
    private Runnable tick;
    private volatile ServiceConnection connection;
    private volatile IBinder serviceBinder;
    private volatile IBinder playBinder;
    private volatile int activeSource;
    private volatile boolean started;
    private long bindingSince;
    private long connectionVersion;

    /** Art is re-decoded only when the identity changes; polling runs every 1.5s. */
    private String cachedArtKey = "";
    private Bitmap cachedArt;
    private String lastLogged = "";

    synchronized void start(Context context, Listener listener) {
        if (started) return;
        started = true;
        this.appContext = context.getApplicationContext();
        this.listener = listener;
        HandlerThread t = new HandlerThread("H6MediaCenter");
        t.start();
        Handler owner = new Handler(t.getLooper());
        poll = owner;
        tick = new Runnable() {
            @Override public void run() {
                if (poll != owner) return;
                try {
                    pollOnce(owner);
                } catch (Throwable t) {
                    Log.w(TAG, "MediaCenter poll failed", t);
                }
                if (poll == owner) owner.postDelayed(this, POLL_MS);
            }
        };
        owner.post(tick);
    }

    synchronized void stop() {
        started = false;
        listener = null;
        if (poll != null) {
            poll.removeCallbacksAndMessages(null);
            poll.getLooper().quitSafely();
            poll = null;
            tick = null;
        }
        unbind();
        cachedArtKey = "";
        cachedArt = null;
    }

    private synchronized void ensureBound() {
        if (!started || appContext == null) return;
        // bindService is asynchronous. Allow an outstanding connection to
        // finish before retrying, and let Android reconnect after a crash.
        if (serviceBinder != null && serviceBinder.isBinderAlive()) return;
        long now = SystemClock.elapsedRealtime();
        if (connection != null && now - bindingSince < 3 * POLL_MS) return;
        unbind();
        bindingSince = now;
        connection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                synchronized (MediaCenterSource.this) {
                    if (connection != this) return;
                    connectionVersion++;
                    serviceBinder = service;
                    playBinder = null;
                    activeSource = 0;
                    Handler owner = poll;
                    Runnable task = tick;
                    // Queue behind the in-flight tick before replacing its timer.
                    owner.post(() -> {
                        if (connection != this) return;
                        owner.removeCallbacks(task);
                        owner.post(task);
                    });
                    Log.w(TAG, "MediaCenter service connected");
                }
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                disconnect(this, false);
            }

            @Override public void onBindingDied(ComponentName name) {
                disconnect(this, true);
            }

            @Override public void onNullBinding(ComponentName name) {
                disconnect(this, true);
            }
        };
        Intent intent = new Intent().setComponent(new ComponentName(PACKAGE, SERVICE_CLASS));
        boolean bound = false;
        try {
            bound = appContext.bindService(intent, connection, Context.BIND_AUTO_CREATE);
        } catch (Throwable t) {
            Log.w(TAG, "MediaCenter bind failed", t);
        }
        if (!bound) {
            try {
                appContext.unbindService(connection);
            } catch (Throwable ignored) {}
            connection = null;
            Log.w(TAG, "MediaCenter bind returned false");
        }
    }

    private synchronized void disconnect(ServiceConnection owner, boolean rebind) {
        if (connection != owner) return;
        connectionVersion++;
        serviceBinder = null;
        playBinder = null;
        activeSource = 0;
        cachedArtKey = "";
        cachedArt = null;
        bindingSince = SystemClock.elapsedRealtime();
        if (rebind) unbind();
        publish(null);
    }

    private void unbind() {
        if (connection != null && appContext != null) {
            try {
                appContext.unbindService(connection);
            } catch (Throwable ignored) {}
        }
        connection = null;
        activeSource = 0;
        serviceBinder = null;
        playBinder = null;
    }

    private void pollOnce(Handler owner) {
        IBinder play = resolvePlayBinder(owner);
        long version;
        synchronized (this) {
            if (poll != owner || play != playBinder) return;
            version = connectionVersion;
        }
        if (play == null) {
            finishPoll(owner, version, null, 0, null);
            return;
        }
        Integer current = readInt(play, TX_GET_CURRENT_SOURCE);
        Integer currentAudio = readInt(play, TX_GET_CURRENT_AUDIO_SOURCE);
        int source = pickSource(current, currentAudio);
        if (source == 0) {
            finishPoll(owner, version, play, 0, null);
            return;
        }
        MediaInfo info = readMediaInfo(play, source);
        PlayState state = readPlayState(play, source);
        if (info == null && state == null) {
            finishPoll(owner, version, play, 0, null);
            return;
        }
        MediaTrack track = toTrack(source, info, state);
        finishPoll(owner, version, play, source, track);
    }

    private synchronized void finishPoll(
            Handler owner, long version, IBinder play, int source, MediaTrack track) {
        if (poll != owner || connectionVersion != version || play != playBinder) return;
        if (play != null && !play.isBinderAlive()) {
            playBinder = null;
            track = null;
        }
        activeSource = track == null ? 0 : source;
        if (track != null) track.projectionConnection = version;
        cachedArtKey = track == null ? "" : track.artKey;
        cachedArt = track == null ? null : track.art;
        publish(track);
    }

    /** Android Auto wins over USB; anything else (radio, BT, tuner) is left alone. */
    static int pickSource(Integer current, Integer currentAudio) {
        if (isSource(current, SOURCE_ANDROID_AUTO) || isSource(currentAudio, SOURCE_ANDROID_AUTO)) {
            return SOURCE_ANDROID_AUTO;
        }
        if (isSource(current, SOURCE_USB) || isSource(currentAudio, SOURCE_USB)) {
            return SOURCE_USB;
        }
        return 0;
    }

    private static boolean isSource(Integer value, int want) {
        return value != null && value == want;
    }

    private MediaTrack toTrack(int source, MediaInfo info, PlayState state) {
        MediaTrack track = new MediaTrack(MediaTrack.SRC_MEDIA_CENTER);
        track.mediaCenterSource = source;
        // AA audio is MediaCenter source 402, but launching MediaCenter's MAIN
        // activity skips tracks. Name the projection app so the card raises
        // AapActivity instead (see launchAppForPackage).
        track.packageName = source == SOURCE_ANDROID_AUTO
                ? ProjectionPresence.androidAutoAppPackage() : PACKAGE;
        track.appLabel = source == SOURCE_ANDROID_AUTO ? "ANDROID AUTO" : "USB";
        if (info != null) {
            track.title = nz(info.title);
            track.artist = nz(info.artist);
            track.album = nz(info.album);
        }
        long duration = 0;
        if (state != null && state.durationMs > 0) duration = state.durationMs;
        else if (info != null && info.durationMs > 0) duration = info.durationMs;
        track.durationMs = duration;
        if (state != null) {
            track.playing = state.state == STATE_PLAYING;
            track.positionMs = Math.max(0, state.elapsedMs);
            track.speed = state.speed;
        }
        track.remoteArtUrl = info != null && isHttp(info.imageUrl) ? info.imageUrl : "";
        String artKey = source + "|" + track.title + "|" + track.artist + "|" + track.album
                + "|" + (info == null ? "" : nz(info.imageUrl))
                + "|" + (info == null || info.imageBitmap == null
                        ? "0"
                        : info.imageBitmap.getWidth() + "x" + info.imageBitmap.getHeight());
        track.artKey = artKey;
        track.art = resolveArt(artKey, info);
        if (!track.hasTrack()) return null;
        return track;
    }

    private Bitmap resolveArt(String artKey, MediaInfo info) {
        synchronized (this) {
            if (artKey.equals(cachedArtKey) && cachedArt != null && !cachedArt.isRecycled()) {
                return cachedArt;
            }
        }
        // The parceled bitmap is whatever MediaCenter cached (often 256px); a
        // file/content URI decodes at full size, so take the bigger of the two.
        Bitmap art = info == null ? null : info.imageBitmap;
        if (art != null && art.isRecycled()) art = null;
        Bitmap fromUri = info == null ? null : decodeUri(info.imageUrl);
        if (fromUri != null && !fromUri.isRecycled()
                && (art == null
                        || fromUri.getWidth() * fromUri.getHeight() > art.getWidth() * art.getHeight())) {
            art = fromUri;
        }
        return art;
    }

    private Bitmap decodeUri(String uri) {
        if (appContext == null || uri == null || uri.isEmpty()) return null;
        try {
            Uri parsed = Uri.parse(uri);
            String scheme = parsed.getScheme();
            if (scheme == null || scheme.isEmpty()) return BitmapFactory.decodeFile(uri);
            if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) return null;
            if ("file".equalsIgnoreCase(scheme)) {
                String path = parsed.getPath();
                return path == null ? null : BitmapFactory.decodeFile(path);
            }
            try (InputStream is = appContext.getContentResolver().openInputStream(parsed)) {
                return is == null ? null : BitmapFactory.decodeStream(is);
            }
        } catch (Throwable t) {
            Log.w(TAG, "MediaCenter art decode failed " + uri, t);
            return null;
        }
    }

    private void publish(MediaTrack track) {
        String signature = track == null
                ? "none"
                : (track.appLabel + "|" + track.title + "|" + track.artist + "|" + track.playing
                        + "|" + (track.art == null
                                ? "noart"
                                : track.art.getWidth() + "x" + track.art.getHeight())
                        + "|" + track.remoteArtUrl);
        if (!signature.equals(lastLogged)) {
            lastLogged = signature;
            Log.w(TAG, "MediaCenter " + signature);
        }
        Listener l = listener;
        if (l != null) l.onMediaCenterTrack(track);
    }

    synchronized boolean canTransport(MediaTrack track) {
        return playBinder != null && playBinder.isBinderAlive()
                && track.projectionConnection == connectionVersion
                && activeSource != 0 && activeSource == track.mediaCenterSource;
    }

    /** @return true when the command reached MediaCenter. */
    synchronized boolean setPlaying(MediaTrack track, boolean play) {
        if (!canTransport(track)) return false;
        IBinder binder = playBinder;
        int source = track.mediaCenterSource;
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(PLAY_DESCRIPTOR);
            data.writeInt(source);
            boolean sent = binder.transact(
                    play ? TX_RESUME_BY_SOURCE : TX_PAUSE_BY_SOURCE, data, null, IBinder.FLAG_ONEWAY);
            Log.w(TAG, "MediaCenter " + (play ? "resume" : "pause") + " source=" + source + " sent=" + sent);
            return sent;
        } catch (Throwable t) {
            Log.w(TAG, "MediaCenter transport failed", t);
            return false;
        } finally {
            data.recycle();
        }
    }

    private IBinder resolvePlayBinder(Handler owner) {
        IBinder service;
        long version;
        synchronized (this) {
            if (poll != owner) return null;
            if (playBinder != null && playBinder.isBinderAlive()) return playBinder;
            playBinder = null;
            service = serviceBinder;
            if (service == null || !service.isBinderAlive()) {
                ensureBound();
                return null;
            }
            version = connectionVersion;
        }
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE_DESCRIPTOR);
            data.writeInt(BINDER_PLAY_SERVICE);
            if (!service.transact(TX_QUERY_BINDER, data, reply, 0)) return null;
            reply.readException();
            IBinder resolved = reply.readStrongBinder();
            synchronized (this) {
                if (poll != owner || connectionVersion != version || serviceBinder != service) return null;
                if (resolved != null) {
                    playBinder = resolved;
                    Log.w(TAG, "MediaCenter play binder resolved");
                }
            }
            return resolved;
        } catch (Throwable t) {
            Log.w(TAG, "MediaCenter play binder query failed", t);
            return null;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private Integer readInt(IBinder binder, int transaction) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(PLAY_DESCRIPTOR);
            if (!binder.transact(transaction, data, reply, 0)) return null;
            reply.readException();
            return reply.readInt();
        } catch (Throwable t) {
            return null;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private PlayState readPlayState(IBinder binder, int source) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(PLAY_DESCRIPTOR);
            data.writeInt(source);
            if (!binder.transact(TX_GET_PLAY_STATE_BY_SOURCE, data, reply, 0)) return null;
            reply.readException();
            if (reply.readInt() == 0) return null;
            PlayState state = new PlayState();
            state.mediaSource = reply.readInt();
            state.state = reply.readInt();
            state.durationMs = Math.max(0, reply.readLong());
            reply.readLong();  // buffered position
            state.speed = MediaTrack.playbackSpeed(reply.readFloat());
            reply.readLong();  // tcp speed
            reply.readString(); // error
            state.elapsedMs = Math.max(0, reply.readLong());
            if (state.mediaSource != 0 && state.mediaSource != source) return null;
            return state;
        } catch (Throwable t) {
            Log.w(TAG, "MediaCenter play state read failed source=" + source, t);
            return null;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private MediaInfo readMediaInfo(IBinder binder, int source) {
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(PLAY_DESCRIPTOR);
            data.writeInt(source);
            if (!binder.transact(TX_GET_MEDIA_INFO_BY_SOURCE, data, reply, 0)) return null;
            reply.readException();
            if (reply.readInt() == 0) return null;
            int mediaSource = reply.readInt();
            reply.readByte();
            String serializableClass = reply.readString();
            if (serializableClass != null) reply.createByteArray();
            String parcelableClass = reply.readString();
            if (parcelableClass == null) return null;
            if (mediaSource != 0 && mediaSource != source) return null;
            return MediaInfo.read(reply);
        } catch (Throwable t) {
            Log.w(TAG, "MediaCenter media info read failed source=" + source, t);
            return null;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }

    private static boolean isHttp(String uri) {
        if (uri == null) return false;
        String u = uri.toLowerCase(java.util.Locale.US);
        return u.startsWith("http://") || u.startsWith("https://");
    }

    private static String nz(String v) {
        return v == null ? "" : v;
    }

    private static final class PlayState {
        int mediaSource;
        int state;
        long durationMs;
        long elapsedMs;
        float speed;
    }

    /** Field order of com.beantechs.mediacenter.core_common.data.MediaInfo. */
    private static final class MediaInfo {
        String album;
        String title;
        String artist;
        String imageUrl;
        long durationMs;
        Bitmap imageBitmap;

        static MediaInfo read(Parcel p) {
            MediaInfo info = new MediaInfo();
            p.readString(); // mediaId
            p.readString(); // channelId
            p.readString(); // path
            p.readString(); // cpId
            p.readString(); // categoryId
            p.readString(); // contentId
            info.album = p.readString();
            p.readString(); // trackId
            info.title = p.readString();
            p.readString(); // subTitle
            info.artist = p.readString();
            info.imageUrl = p.readString();
            p.readString(); // description
            p.readString(); // intro
            info.durationMs = p.readLong();
            p.readInt(); // order
            p.readInt(); // index
            p.readByte(); // playFromHistoryPosition
            try {
                info.imageBitmap = p.readParcelable(Bitmap.class.getClassLoader());
            } catch (Throwable ignored) {
                info.imageBitmap = null;
            }
            return info;
        }
    }
}
