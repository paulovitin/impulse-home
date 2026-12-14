package com.havalh6.viewer;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Binder;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.IInterface;
import android.os.Parcel;
import android.os.SystemClock;
import android.util.Log;

import java.io.InputStream;

/**
 * Now-playing from the CarPlay projection service (com.ts.carplay).
 *
 * <p>CarPlay never registers a {@code MediaSession} either, and unlike Android
 * Auto it does not report through MediaCenter — it pushes metadata (including
 * the cover as raw JPEG bytes, at full resolution) to a registered callback
 * binder. Transaction ids and the parcel layout come from Haval Impulse
 * (`CarPlayNowPlayingMonitor`), which drives the same service.
 */
final class CarPlaySource {
    interface Listener {
        /** Published in connection order; {@code null} means CarPlay has nothing to show. */
        void onCarPlayTrack(MediaTrack track, boolean disconnected);
    }

    private static final String TAG = "H6Media";

    private static final String PACKAGE = "com.ts.carplay";
    private static final String SERVICE_CLASS = "com.ts.carplay.CarPlayService";
    private static final String SERVICE_ACTION = "com.ts.carplay.action.CarPlayService";
    private static final String SERVICE_DESCRIPTOR = "com.ts.carplay.common.aidl.ICarPlayService";
    private static final String CALLBACK_DESCRIPTOR =
            "com.ts.carplay.common.aidl.INowPlayingUpdateCallback";

    private static final int TX_START_NOW_PLAYING = 9;
    private static final int TX_STOP_NOW_PLAYING = 10;
    private static final int TX_SEND_HID_OVER_IAP = 25;
    private static final int TX_NOW_PLAYING_UPDATE = 1;

    private static final int PLAYBACK_PLAYING = 1;
    private static final int HID_PLAY = 1;
    private static final int HID_PAUSE = 2;
    private static final int HID_NEXT = 4;
    private static final int HID_PREVIOUS = 8;
    private static final int HID_DOWN = 0;
    private static final int HID_UP = 1;
    private static final long HID_PRESS_MS = 90;

    private static final long WATCHDOG_MS = 5000;

    private Context appContext;
    private volatile Listener listener;
    private volatile Handler worker;
    private volatile ServiceConnection connection;
    private volatile IBinder serviceBinder;
    private volatile boolean callbackRegistered;
    private volatile boolean started;
    private long bindingSince;
    private long connectionVersion;
    private String lastLogged = "";
    private String lastArtKey = "";
    private Bitmap lastArt;

    private volatile NowPlayingCallback callback;

    synchronized void start(Context context, Listener listener) {
        if (started) return;
        started = true;
        this.appContext = context.getApplicationContext();
        this.listener = listener;
        HandlerThread t = new HandlerThread("H6CarPlay");
        t.start();
        Handler owner = new Handler(t.getLooper());
        worker = owner;
        owner.post(new Runnable() {
            @Override public void run() {
                synchronized (CarPlaySource.this) {
                    if (worker != owner) return;
                    try {
                        bind();
                        if (serviceBinder != null && serviceBinder.isBinderAlive()
                                && !callbackRegistered) registerCallback();
                    } catch (Throwable t) {
                        Log.w(TAG, "CarPlay watchdog failed", t);
                    }
                    owner.postDelayed(this, WATCHDOG_MS);
                }
            }
        });
    }

    synchronized void stop() {
        started = false;
        listener = null;
        if (worker != null) {
            worker.removeCallbacksAndMessages(null);
            worker.getLooper().quitSafely();
            worker = null;
        }
        unregisterCallback();
        unbind();
        lastArtKey = "";
        lastArt = null;
    }

    private synchronized void bind() {
        if (!started) return;
        if (appContext == null) return;
        if (serviceBinder != null && serviceBinder.isBinderAlive()) return;
        long now = SystemClock.elapsedRealtime();
        if (connection != null && now - bindingSince < 2 * WATCHDOG_MS) return;
        if (connection != null) disconnect(connection, true);
        bindingSince = now;
        connection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                synchronized (CarPlaySource.this) {
                    if (connection != this) return;
                    callback = new NowPlayingCallback(worker, ++connectionVersion);
                    serviceBinder = service;
                    callbackRegistered = false;
                    Log.w(TAG, "CarPlay service connected");
                    registerCallback();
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
        boolean bound = false;
        try {
            Intent explicit = new Intent().setComponent(new ComponentName(PACKAGE, SERVICE_CLASS));
            bound = appContext.bindService(explicit, connection, Context.BIND_AUTO_CREATE);
            if (!bound) {
                Intent byAction = new Intent(SERVICE_ACTION).setPackage(PACKAGE);
                bound = appContext.bindService(byAction, connection, Context.BIND_AUTO_CREATE);
            }
        } catch (Throwable t) {
            Log.w(TAG, "CarPlay bind failed", t);
        }
        if (!bound) {
            try {
                appContext.unbindService(connection);
            } catch (Throwable ignored) {}
            connection = null;
        }
    }

    private synchronized void disconnect(ServiceConnection owner, boolean rebind) {
        if (connection != owner) return;
        serviceBinder = null;
        callback = null;
        callbackRegistered = false;
        bindingSince = SystemClock.elapsedRealtime();
        if (rebind) unbind();
        publish(null, true);
    }

    private void unbind() {
        if (connection != null && appContext != null) {
            try {
                appContext.unbindService(connection);
            } catch (Throwable ignored) {}
        }
        connection = null;
        callback = null;
        serviceBinder = null;
        callbackRegistered = false;
    }

    private synchronized void registerCallback() {
        IBinder binder = serviceBinder;
        if (binder == null || callback == null) return;
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE_DESCRIPTOR);
            data.writeStrongBinder(callback);
            callbackRegistered =
                    binder.transact(TX_START_NOW_PLAYING, data, null, IBinder.FLAG_ONEWAY);
            Log.w(TAG, "CarPlay now-playing callback registered=" + callbackRegistered);
        } catch (Throwable t) {
            callbackRegistered = false;
            Log.w(TAG, "CarPlay callback registration failed", t);
        } finally {
            data.recycle();
        }
    }

    private void unregisterCallback() {
        IBinder binder = serviceBinder;
        if (binder == null || callback == null) return;
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE_DESCRIPTOR);
            data.writeStrongBinder(callback);
            binder.transact(TX_STOP_NOW_PLAYING, data, null, IBinder.FLAG_ONEWAY);
        } catch (Throwable ignored) {
        } finally {
            callbackRegistered = false;
            data.recycle();
        }
    }

    private final class NowPlayingCallback extends Binder {
        private final Handler owner;
        private final long version;

        NowPlayingCallback(Handler owner, long version) {
            this.owner = owner;
            this.version = version;
            attachInterface(new IInterface() {
                @Override
                public IBinder asBinder() {
                    return NowPlayingCallback.this;
                }
            }, CALLBACK_DESCRIPTOR);
        }

        @Override
        protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code == INTERFACE_TRANSACTION) {
                if (reply != null) reply.writeString(CALLBACK_DESCRIPTOR);
                return true;
            }
            if (code != TX_NOW_PLAYING_UPDATE) {
                try {
                    return super.onTransact(code, data, reply, flags);
                } catch (Throwable t) {
                    return true;
                }
            }
            if (!started || callback != this) return true;
            try {
                data.enforceInterface(CALLBACK_DESCRIPTOR);
                // The parcel is only valid during this call. Serialize image
                // decoding on the worker, with a separate token per connection.
                RawNowPlaying raw = data.readInt() == 0 ? null : readNowPlaying(data);
                owner.post(() -> {
                    if (!started || callback != this) return;
                    MediaTrack track = raw == null ? null : readTrack(raw);
                    synchronized (CarPlaySource.this) {
                        if (callback != this) return;
                        callbackRegistered = true;
                        if (track != null) track.projectionConnection = version;
                        publish(track, false);
                    }
                });
            } catch (Throwable t) {
                Log.w(TAG, "CarPlay now-playing decode failed", t);
            }
            return true;
        }
    }

    private static RawNowPlaying readNowPlaying(Parcel p) {
        RawNowPlaying raw = new RawNowPlaying();
        raw.positionAtMs = SystemClock.elapsedRealtime();
        raw.title = p.readString();
        raw.artist = p.readString();
        raw.durationMs = p.readLong();
        raw.artworkPath = p.readString();
        raw.playbackStatus = p.readInt();
        raw.elapsedMs = p.readLong();
        p.readInt(); // shuffle
        p.readInt(); // repeat
        int artworkSize = p.readInt();
        if (artworkSize > 0) {
            raw.artworkData = new byte[artworkSize];
            p.readByteArray(raw.artworkData);
        }
        return raw;
    }

    private MediaTrack readTrack(RawNowPlaying raw) {
        boolean playing = raw.playbackStatus == PLAYBACK_PLAYING;
        boolean anyContent = !isBlank(raw.title) || !isBlank(raw.artist)
                || !isBlank(raw.artworkPath) || (raw.artworkData != null && raw.artworkData.length > 0)
                || playing;
        if (!anyContent) return null;

        MediaTrack track = new MediaTrack(MediaTrack.SRC_CARPLAY, raw.positionAtMs);
        track.packageName = PACKAGE;
        track.appLabel = "CARPLAY";
        track.title = nz(raw.title);
        track.artist = nz(raw.artist);
        track.durationMs = Math.max(0, raw.durationMs);
        track.positionMs = Math.max(0, raw.elapsedMs);
        track.playing = playing;
        track.artKey = "carplay|" + track.title + "|" + track.artist + "|"
                + (raw.artworkData == null ? 0 : raw.artworkData.length) + "|" + nz(raw.artworkPath);
        synchronized (this) {
            if (track.artKey.equals(lastArtKey) && lastArt != null && !lastArt.isRecycled()) {
                track.art = lastArt;
            }
        }
        if (track.art == null) {
            Bitmap art = decodeBytes(raw.artworkData);
            if (art == null) art = decodePath(raw.artworkPath);
            track.art = art;
        }
        return track;
    }

    private void publish(MediaTrack track, boolean disconnected) {
        if (disconnected) {
            lastArtKey = "";
            lastArt = null;
        } else if (track != null) {
            lastArtKey = track.artKey;
            lastArt = track.art;
        }
        String signature = track == null
                ? (disconnected ? "disconnected" : "empty")
                : (track.title + "|" + track.artist + "|" + track.playing + "|"
                        + (track.art == null ? "noart" : track.art.getWidth() + "x" + track.art.getHeight()));
        if (!signature.equals(lastLogged)) {
            lastLogged = signature;
            Log.w(TAG, "CarPlay " + signature);
        }
        Listener l = listener;
        if (l != null) l.onCarPlayTrack(track, disconnected);
    }

    private Bitmap decodeBytes(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        try {
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
        } catch (Throwable t) {
            Log.w(TAG, "CarPlay artwork decode failed", t);
            return null;
        }
    }

    private Bitmap decodePath(String path) {
        if (appContext == null || path == null || path.isEmpty()) return null;
        try {
            Uri uri = Uri.parse(path);
            String scheme = uri.getScheme();
            if (scheme == null || scheme.isEmpty()) return BitmapFactory.decodeFile(path);
            if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) return null;
            if ("file".equalsIgnoreCase(scheme)) {
                String p = uri.getPath();
                return p == null ? null : BitmapFactory.decodeFile(p);
            }
            try (InputStream is = appContext.getContentResolver().openInputStream(uri)) {
                return is == null ? null : BitmapFactory.decodeStream(is);
            }
        } catch (Throwable t) {
            Log.w(TAG, "CarPlay artwork path decode failed " + path, t);
            return null;
        }
    }

    boolean setPlaying(long version, boolean play) {
        return sendHid(version, play ? HID_PLAY : HID_PAUSE, play ? "play" : "pause");
    }

    boolean next(long version) {
        return sendHid(version, HID_NEXT, "next");
    }

    boolean previous(long version) {
        return sendHid(version, HID_PREVIOUS, "previous");
    }

    private synchronized boolean sendHid(long version, int keyCode, String label) {
        if (callback == null || callback.version != version) return false;
        IBinder target = serviceBinder;
        if (!sendHidEvent(target, keyCode, HID_DOWN, label)) return false;
        // A release belongs to the original service, even if the activity
        // stops or the projection reconnects during the press.
        new Handler(android.os.Looper.getMainLooper()).postDelayed(
                () -> sendHidEvent(target, keyCode, HID_UP, label + " release"), HID_PRESS_MS);
        return true;
    }

    private static boolean sendHidEvent(IBinder binder, int keyCode, int action, String label) {
        if (binder == null) return false;
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(SERVICE_DESCRIPTOR);
            data.writeInt(keyCode);
            data.writeInt(action);
            boolean sent = binder.transact(TX_SEND_HID_OVER_IAP, data, null, IBinder.FLAG_ONEWAY);
            Log.w(TAG, "CarPlay HID " + label + " sent=" + sent);
            return sent;
        } catch (Throwable t) {
            Log.w(TAG, "CarPlay HID failed " + label, t);
            return false;
        } finally {
            data.recycle();
        }
    }

    private static boolean isBlank(String v) {
        return v == null || v.trim().isEmpty();
    }

    private static String nz(String v) {
        return v == null ? "" : v;
    }

    private static final class RawNowPlaying {
        String title;
        String artist;
        long durationMs;
        String artworkPath;
        int playbackStatus;
        long elapsedMs;
        long positionAtMs;
        byte[] artworkData;
    }
}
