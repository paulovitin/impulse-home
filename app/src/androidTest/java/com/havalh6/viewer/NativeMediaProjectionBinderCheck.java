package com.havalh6.viewer;

import android.app.Instrumentation;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.IBinder;
import android.os.Parcel;
import android.os.RemoteException;
import android.os.SystemClock;

import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/** Runs the projection sources against local binders without binding to OEM services. */
final class NativeMediaProjectionBinderCheck {
    private static final long TIMEOUT_MS = 6000;
    private static final String CARPLAY_SERVICE = "com.ts.carplay.common.aidl.ICarPlayService";
    private static final String CARPLAY_CALLBACK = "com.ts.carplay.common.aidl.INowPlayingUpdateCallback";
    private static final String CENTER_SERVICE =
            "com.beantechs.mediacenter.mediacentermodel.IMediaCenterService";
    private static final String CENTER_PLAY = "com.beantechs.mediacenter.mediacentermodel.IPlayService";

    static void verify(Instrumentation runner) {
        try {
            verifyCarPlay(runner.getTargetContext());
            verifyMediaCenter(runner.getTargetContext());
        } catch (RemoteException e) {
            throw new AssertionError("Local projection Binder failed", e);
        }
    }

    private static void verifyCarPlay(Context target) throws RemoteException {
        LocalBinding context = new LocalBinding(target);
        LinkedBlockingQueue<String> updates = new LinkedBlockingQueue<>();
        CarPlaySource source = new CarPlaySource();
        FakeCarPlay first = new FakeCarPlay();
        FakeCarPlay replacement = new FakeCarPlay();
        try {
            source.start(context, (track, disconnected) -> {
                if (track != null) updates.add(track.title);
                else if (disconnected) updates.add("disconnected");
            });
            Binding binding = take(context.binds, "CarPlay bind");
            binding.connection.onServiceConnected(binding.name, first);
            first.update("Initial");
            check("Initial".equals(take(updates, "first CarPlay metadata")), "Initial track missing");

            // A callback accepted by the binder can still be queued when the
            // connection changes. Hold the source monitor through replacement.
            synchronized (source) {
                first.update("Queued old callback");
                binding.connection.onServiceDisconnected(binding.name);
                binding.connection.onServiceConnected(binding.name, replacement);
                first.update("Late old callback");
                replacement.update("Current callback");
            }
            check("disconnected".equals(take(updates, "CarPlay disconnect")), "Disconnect must clear immediately");
            check("Current callback".equals(take(updates, "replacement CarPlay metadata")),
                    "Old callback reached the listener after reconnect");
            check(updates.isEmpty(), "Unexpected CarPlay publication");

            binding.connection.onBindingDied(binding.name);
            check("disconnected".equals(take(updates, "CarPlay binding death")), "Binding death must clear CarPlay");
            check(take(context.unbinds, "CarPlay dead binding release") == binding.connection,
                    "Binding death did not release the connection");
        } finally {
            source.stop();
        }
    }

    private static void verifyMediaCenter(Context target) {
        LocalBinding context = new LocalBinding(target);
        LinkedBlockingQueue<MediaTrack> updates = new LinkedBlockingQueue<>();
        FakeMediaCenter service = new FakeMediaCenter();
        MediaCenterSource source = new MediaCenterSource();
        try {
            source.start(context, track -> {
                if (track != null) updates.add(track);
            });
            Binding binding = take(context.binds, "MediaCenter bind");
            binding.connection.onServiceConnected(binding.name, service);
            MediaTrack usb = takeSource(updates, MediaCenterSource.SOURCE_USB);
            assertTransport(source, service, usb, false, 27, 2);
            assertTransport(source, service, usb, true, 28, 2);

            service.audioSource = MediaCenterSource.SOURCE_ANDROID_AUTO;
            MediaTrack auto = takeSource(updates, MediaCenterSource.SOURCE_ANDROID_AUTO);
            check(!source.canTransport(usb) && !source.setPlaying(usb, false),
                    "A USB snapshot must not control Android Auto");
            assertTransport(source, service, auto, false, 27, 402);
            assertTransport(source, service, auto, true, 28, 402);

            binding.connection.onServiceDisconnected(binding.name);
            check(!source.canTransport(auto) && !source.setPlaying(auto, true),
                    "A disconnected Android Auto snapshot still controls playback");
            FakeMediaCenter replacement = new FakeMediaCenter();
            replacement.audioSource = MediaCenterSource.SOURCE_ANDROID_AUTO;
            binding.connection.onServiceConnected(binding.name, replacement);
            long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
            MediaTrack reconnected;
            do {
                reconnected = take(updates, "new MediaCenter connection", deadline);
            } while (reconnected.projectionConnection == auto.projectionConnection);
            check(!source.canTransport(auto) && !source.setPlaying(auto, false),
                    "Old Android Auto snapshot controlled the replacement binder");
            assertTransport(source, replacement, reconnected, true, 28, 402);
            check(service.commands.isEmpty() && replacement.commands.isEmpty(),
                    "A stale snapshot reached a MediaCenter binder");
        } finally {
            source.stop();
        }
    }

    private static void assertTransport(MediaCenterSource source, FakeMediaCenter binder,
            MediaTrack track, boolean play, int code, int expectedSource) {
        check(source.canTransport(track) && source.setPlaying(track, play), "MediaCenter command was rejected");
        check((code + ":" + expectedSource).equals(take(binder.commands, "MediaCenter transport")),
                "Wrong MediaCenter transport code or source");
    }

    private static MediaTrack takeSource(LinkedBlockingQueue<MediaTrack> tracks, int mediaSource) {
        long deadline = SystemClock.elapsedRealtime() + TIMEOUT_MS;
        MediaTrack track;
        do {
            track = take(tracks, "MediaCenter source " + mediaSource, deadline);
        } while (track.mediaCenterSource != mediaSource);
        return track;
    }

    private static <T> T take(LinkedBlockingQueue<T> queue, String what) {
        return take(queue, what, SystemClock.elapsedRealtime() + TIMEOUT_MS);
    }

    private static <T> T take(LinkedBlockingQueue<T> queue, String what, long deadline) {
        try {
            T item = queue.poll(Math.max(0, deadline - SystemClock.elapsedRealtime()), TimeUnit.MILLISECONDS);
            if (item != null) return item;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted waiting for " + what, e);
        }
        throw new AssertionError("Timed out waiting for " + what);
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static final class LocalBinding extends ContextWrapper {
        final LinkedBlockingQueue<Binding> binds = new LinkedBlockingQueue<>();
        final LinkedBlockingQueue<ServiceConnection> unbinds = new LinkedBlockingQueue<>();

        LocalBinding(Context base) {
            super(base);
        }

        @Override public Context getApplicationContext() {
            return this;
        }

        @Override public boolean bindService(Intent service, ServiceConnection connection, int flags) {
            binds.add(new Binding(service.getComponent(), connection));
            return true;
        }

        @Override public void unbindService(ServiceConnection connection) {
            unbinds.add(connection);
        }
    }

    private static final class Binding {
        final ComponentName name;
        final ServiceConnection connection;

        Binding(ComponentName name, ServiceConnection connection) {
            this.name = name;
            this.connection = connection;
        }
    }

    private static final class FakeCarPlay extends Binder {
        private IBinder callback;

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code != 9 && code != 10) return false;
            data.enforceInterface(CARPLAY_SERVICE);
            callback = code == 9 ? data.readStrongBinder() : null;
            return true;
        }

        void update(String title) throws RemoteException {
            check(callback != null, "CarPlay callback was not registered");
            Parcel data = Parcel.obtain();
            try {
                data.writeInterfaceToken(CARPLAY_CALLBACK);
                data.writeInt(1); // Non-null snapshot.
                data.writeString(title);
                data.writeString("");
                data.writeLong(45000);
                data.writeString("");
                data.writeInt(1); // Playing.
                data.writeLong(1200);
                data.writeInt(0); // Shuffle.
                data.writeInt(0); // Repeat.
                data.writeInt(0); // Artwork size.
                check(callback.transact(1, data, null, IBinder.FLAG_ONEWAY), "CarPlay update was not accepted");
            } finally {
                data.recycle();
            }
        }
    }

    private static final class FakeMediaCenter extends Binder {
        final LinkedBlockingQueue<String> commands = new LinkedBlockingQueue<>();
        volatile int audioSource = MediaCenterSource.SOURCE_USB;
        private final IBinder play = new Binder() {
            @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
                data.enforceInterface(CENTER_PLAY);
                switch (code) {
                    case 19:
                        int source = data.readInt();
                        reply.writeNoException();
                        reply.writeInt(1); // Non-null playback state.
                        reply.writeInt(source);
                        reply.writeInt(3); // Playing.
                        reply.writeLong(45000);
                        reply.writeLong(0);
                        reply.writeFloat(1);
                        reply.writeLong(0);
                        reply.writeString("");
                        reply.writeLong(1200);
                        return true;
                    case 22:
                        reply.writeNoException();
                        reply.writeInt(0); // Metadata has yet to arrive.
                        return true;
                    case 25:
                    case 26:
                        reply.writeNoException();
                        // Keep USB selected as the app, while AA can own audio.
                        reply.writeInt(code == 25 ? MediaCenterSource.SOURCE_USB : audioSource);
                        return true;
                    case 27:
                    case 28:
                        commands.add(code + ":" + data.readInt());
                        return true;
                    default:
                        return false;
                }
            }
        };

        @Override protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) {
            if (code != 1) return false;
            data.enforceInterface(CENTER_SERVICE);
            check(data.readInt() == 2, "Unexpected MediaCenter play service request");
            reply.writeNoException();
            reply.writeStrongBinder(play);
            return true;
        }
    }
}
