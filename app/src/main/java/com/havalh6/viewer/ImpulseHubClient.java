package com.havalh6.viewer;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;
import android.view.Surface;

import java.util.HashMap;
import java.util.Map;

import br.com.redesurftank.havalshisuku.streams.IImpulseHub;
import br.com.redesurftank.havalshisuku.streams.IImpulseHubCallback;
import br.com.redesurftank.havalshisuku.streams.StreamProtocol;

/**
 * Client of Impulse's hub ({@code ImpulseHubService}): the camera and AA map streams, and the root
 * actions this app used to run through its own Shizuku (reboot, Bluetooth share, surround view).
 * Impulse is now the only app that holds Shizuku.
 *
 * <p>Bound once at startup and kept: stream states arrive whether or not a widget is on screen, so
 * the page can decide what to show; frames only flow while a {@link StreamView} is attached.
 *
 * <p>An Impulse without the hub - not installed, older than the hub, or with an older contract -
 * is told apart BEFORE binding, from the {@code impulse.hub.api} meta-data on its service, and
 * reported as a {@link #status()} the page turns into "requer Impulse atualizado". Impulse being
 * installed, updated, downgraded or removed while this app runs is followed through the package
 * broadcasts and through the binding dying, so the widgets switch on or off without a restart.
 *
 * <p>Every binder call runs on {@link #ctl}, never on the main thread. Results come back on main.
 */
final class ImpulseHubClient {
    private static final String TAG = "H6Hub";

    /** Contract version this build was written against (our copy of StreamProtocol). */
    static final int REQUIRED_API = StreamProtocol.API_VERSION;
    private static final String META_HUB_API = "impulse.hub.api";

    /** Checking, or Impulse restarting: say nothing yet. */
    static final int HUB_CONNECTING = 0;
    static final int HUB_READY = 1;
    /** No hub at all: Impulse is not installed, or predates the hub. */
    static final int HUB_MISSING = 2;
    /** The hub is older than this app needs. */
    static final int HUB_OUTDATED = 3;
    /** The hub is there but refused this app (not registered, or our impulse.api too low). */
    static final int HUB_REFUSED = 4;

    interface Listener {
        /** Main thread. A stream's state changed (StreamProtocol.STATE_*). */
        void onStreamState(String stream, int state);

        /** Main thread. The hub's status changed (HUB_*). */
        void onHubStatus(int status);
    }

    interface Result {
        /** Main thread. */
        void done(int code);
    }

    interface CallerToken {
        PendingIntent get();
    }

    private final Context context;
    private final CallerToken caller;
    private final Listener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Handler ctl;
    private final Map<String, Integer> states = new HashMap<>();
    private volatile IImpulseHub hub;
    private volatile int status = HUB_CONNECTING;
    private boolean bound;
    private boolean watching;

    private final IImpulseHubCallback.Stub callback = new IImpulseHubCallback.Stub() {
        @Override
        public void onStreamState(String stream, int state) {
            main.post(() -> setState(stream, state));
        }
    };

    ImpulseHubClient(Context context, CallerToken caller, Listener listener) {
        this.context = context.getApplicationContext();
        this.caller = caller;
        this.listener = listener;
        HandlerThread t = new HandlerThread("h6-hub");
        t.start();
        ctl = new Handler(t.getLooper());
    }

    /** Main thread. Idempotent. */
    void connect() {
        watchImpulsePackage();
        if (bound) return;
        Intent intent = hubIntent();
        ResolveInfo info = null;
        try {
            info = context.getPackageManager().resolveService(intent, PackageManager.GET_META_DATA);
        } catch (RuntimeException ignored) {}
        if (info == null || info.serviceInfo == null) {
            // Impulse missing, or older than the hub. The package watch brings us back when that changes.
            Log.w(TAG, "Impulse hub not installed");
            setStatus(HUB_MISSING);
            return;
        }
        Bundle meta = info.serviceInfo.metaData;
        int declared = meta != null ? meta.getInt(META_HUB_API, 0) : 0;
        if (declared < REQUIRED_API) {
            Log.w(TAG, "Impulse hub too old: api " + declared + " < " + REQUIRED_API);
            setStatus(HUB_OUTDATED);
            return;
        }
        try {
            bound = context.bindService(intent, connection, Context.BIND_AUTO_CREATE);
        } catch (RuntimeException e) {
            bound = false;
        }
        if (!bound) {
            Log.w(TAG, "Impulse hub bind refused; retrying");
            setStatus(HUB_MISSING);
            main.removeCallbacks(connectRetry);
            main.postDelayed(connectRetry, 30000);
        }
    }

    /** One instance, so a re-check can cancel a pending retry. */
    private final Runnable connectRetry = this::connect;

    boolean isReady() {
        return status == HUB_READY;
    }

    int status() {
        return status;
    }

    int state(String stream) {
        Integer s = states.get(stream);
        return s != null ? s : StreamProtocol.STATE_UNAVAILABLE;
    }

    void attach(String stream, Surface surface, String variant, int maxFps, Result result) {
        IImpulseHub h = hub;
        if (h == null || !isReady()) {
            result.done(StreamProtocol.ERR_UNAVAILABLE);
            return;
        }
        ctl.post(() -> {
            int code;
            try {
                code = h.attach(caller.get(), callback, stream, surface, variant, maxFps);
            } catch (Throwable t) {
                Log.w(TAG, "attach " + stream + " failed", t);
                code = StreamProtocol.ERR_FAILED;
            }
            final int c = code;
            main.post(() -> result.done(c));
        });
    }

    void setVariant(int handle, String variant) {
        IImpulseHub h = hub;
        if (h == null || handle <= 0) return;
        ctl.post(() -> {
            try {
                h.setVariant(handle, variant);
            } catch (Throwable t) {
                Log.w(TAG, "setVariant failed", t);
            }
        });
    }

    void detach(int handle) {
        IImpulseHub h = hub;
        if (h == null || handle <= 0) return;
        ctl.post(() -> {
            try {
                h.detach(handle);
            } catch (Throwable ignored) {
                // Impulse gone: it dropped the output with the connection.
            }
        });
    }

    void reboot(Result result) {
        call(result, h -> h.reboot(caller.get()));
    }

    void shareFile(String component, String path, Result result) {
        call(result, h -> h.shareFile(caller.get(), component, path));
    }

    void setSurroundView(boolean open, Result result) {
        call(result, h -> h.setSurroundView(caller.get(), open));
    }

    private interface HubCall {
        int run(IImpulseHub h) throws Exception;
    }

    private void call(Result result, HubCall call) {
        IImpulseHub h = hub;
        if (h == null || !isReady()) {
            if (result != null) result.done(StreamProtocol.ERR_UNAVAILABLE);
            return;
        }
        ctl.post(() -> {
            int code;
            try {
                code = call.run(h);
            } catch (Throwable t) {
                Log.w(TAG, "hub call failed", t);
                code = StreamProtocol.ERR_FAILED;
            }
            final int c = code;
            if (result != null) main.post(() -> result.done(c));
        });
    }

    private static Intent hubIntent() {
        return new Intent(StreamProtocol.ACTION_HUB).setPackage(StreamProtocol.IMPULSE_PACKAGE);
    }

    private void setState(String stream, int state) {
        Integer old = states.put(stream, state);
        if (old == null || old != state) listener.onStreamState(stream, state);
    }

    /** Main thread. Not ready also means every stream is unavailable, so views detach. */
    private void setStatus(int next) {
        if (next != HUB_READY) {
            for (String stream : states.keySet().toArray(new String[0])) {
                setState(stream, StreamProtocol.STATE_UNAVAILABLE);
            }
        }
        if (status == next) return;
        status = next;
        listener.onHubStatus(next);
    }

    /** Main thread. Drop whatever we hold and look at Impulse afresh (installed, updated, downgraded). */
    private void recheck(String why) {
        Log.w(TAG, "re-checking Impulse hub: " + why);
        if (bound) {
            try {
                context.unbindService(connection);
            } catch (IllegalArgumentException ignored) {}
            bound = false;
        }
        hub = null;
        setStatus(HUB_CONNECTING);
        main.removeCallbacks(connectRetry);
        connect();
    }

    private void watchImpulsePackage() {
        if (watching) return;
        watching = true;
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addDataScheme("package");
        context.registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context c, Intent intent) {
                String pkg = intent.getData() != null ? intent.getData().getSchemeSpecificPart() : null;
                if (!StreamProtocol.IMPULSE_PACKAGE.equals(pkg)) return;
                // An update sends REMOVED (replacing) then ADDED and REPLACED; settle on the last one.
                main.removeCallbacks(recheckAfterPackageChange);
                main.postDelayed(recheckAfterPackageChange, 1500);
            }
        }, filter);
    }

    private final Runnable recheckAfterPackageChange = () -> recheck("Impulse package changed");

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            IImpulseHub h = IImpulseHub.Stub.asInterface(binder);
            hub = h;
            refusals = 0;
            subscribe(h);
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            onDisconnected(name);
        }

        @Override
        public void onBindingDied(ComponentName name) {
            onBindingDiedImpl(name);
        }

        @Override
        public void onNullBinding(ComponentName name) {
            onNullBindingImpl(name);
        }
    };

    /** Refusals in a row on this binding; the retry stops after REFUSAL_RETRIES. */
    private int refusals;
    private static final int REFUSAL_RETRIES = 9;

    /**
     * Main thread. A refusal is retried: Impulse refuses while it has not yet read this app's
     * package (it reads it in its foreground service, a moment after the hub binds), which is
     * exactly when we connect after Impulse restarts - measured on the car 2026-12-02, the camera
     * and map stayed refused for the whole trip after an Impulse update.
     */
    private void subscribe(IImpulseHub h) {
            ctl.post(() -> {
                Bundle initial = null;
                int version = 0;
                try {
                    version = h.getApiVersion();
                    if (version >= REQUIRED_API) initial = h.subscribe(caller.get(), callback);
                } catch (Throwable t) {
                    Log.w(TAG, "subscribe failed", t);
                }
                final Bundle got = initial;
                final int v = version;
                main.post(() -> {
                    if (hub != h) return;
                    if (v < REQUIRED_API) {
                        // The manifest said new enough, the binder disagrees: trust the binder.
                        Log.w(TAG, "Impulse hub reports api " + v + " < " + REQUIRED_API);
                        setStatus(HUB_OUTDATED);
                        return;
                    }
                    if (got == null) {
                        // Bound but refused: not registered, or our impulse.api level is too low.
                        Log.w(TAG, "Impulse hub refused this app (api " + v + "), try " + (refusals + 1));
                        setStatus(HUB_REFUSED);
                        if (refusals++ < REFUSAL_RETRIES) {
                            main.postDelayed(() -> {
                                if (hub == h && status == HUB_REFUSED) subscribe(h);
                            }, refusals == 1 ? 5_000L : 15_000L);
                        }
                        return;
                    }
                    Log.w(TAG, "Impulse hub ready (api " + v + ")");
                    for (String stream : got.keySet()) setState(stream, got.getInt(stream));
                    setStatus(HUB_READY);
                });
            });
        }

    private void onDisconnected(ComponentName name) {
            // Impulse died or is restarting; bindService brings it back on its own if the
            // service still exists. If it does not (a downgrade), onBindingDied follows.
            Log.w(TAG, "Impulse hub disconnected");
            hub = null;
            setStatus(HUB_CONNECTING);
        }

    private void onBindingDiedImpl(ComponentName name) {
            // The service went away for good (package replaced, maybe by an older Impulse).
            main.post(() -> recheck("binding died"));
        }

    private void onNullBindingImpl(ComponentName name) {
            main.post(() -> recheck("null binding"));
        }

}
