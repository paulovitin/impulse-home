package com.havalh6.viewer;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Parcel;
import android.util.Log;

/**
 * Whether a phone is actually linked for Android Auto or CarPlay.
 *
 * <p>Both stacks are always installed on the MMI, so package presence is not
 * enough. Impulse's projection layer already talks to these binders; we reuse
 * the same link-status transactions and treat a live now-playing track as a
 * fallback when the transact fails.
 */
final class ProjectionPresence {
    enum Kind { NONE, ANDROID_AUTO, CARPLAY }

    interface Listener {
        void onProjectionChanged(Kind kind);
    }

    private static final String TAG = "H6Viewer";

    private static final String AA_APP = "com.ts.androidauto.app";
    private static final String AA_ACTIVITY = "com.ts.androidauto.app.display.AapActivity";
    private static final String AA_SERVICE_PACKAGE = "com.ts.androidauto.projectionservice";
    private static final String AA_SERVICE_CLASS =
            "com.ts.androidauto.projectionservice.AndroidAutoService";
    private static final String AA_SERVICE_ACTION = "com.ts.androidauto.action.AndroidAutoService";
    private static final String AA_DESCRIPTOR = "com.ts.androidauto.sdk.aidl.LinkCommand";
    private static final int AA_TX_GET_LINK_STATUS = 0x15;

    private static final String CP_APP = "com.ts.carplay.app";
    private static final String CP_ACTIVITY =
            "com.ts.carplay.app.ui.display.view.CarPlayDisplayActivity";
    private static final String CP_HOST = "com.ts.carplay";
    private static final String CP_SERVICE_CLASS = "com.ts.carplay.CarPlayService";
    private static final String CP_DESCRIPTOR = "com.ts.carplay.common.aidl.ICarPlayService";

    private static final long POLL_MS = 2000;

    private final Context app;
    private final Handler main;
    private final MediaNowPlaying media;
    private Listener listener;
    private Handler worker;
    private ServiceConnection aaConnection;
    private ServiceConnection cpConnection;
    private volatile IBinder aaBinder;
    private volatile IBinder cpBinder;
    private volatile Kind lastKind = Kind.NONE;
    private boolean started;
    private volatile CarPlayUiRequest pendingCarPlayShow;
    private Runnable pendingCarPlayShowTick;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            Kind next = detect();
            if (next != lastKind) {
                lastKind = next;
                Log.w(TAG, "Projection slot " + next);
                final Kind publish = next;
                main.post(() -> {
                    if (listener != null) listener.onProjectionChanged(publish);
                });
            }
            if (worker != null) worker.postDelayed(this, POLL_MS);
        }
    };

    ProjectionPresence(Context context, Handler mainHandler, MediaNowPlaying media) {
        this.app = context.getApplicationContext();
        this.main = mainHandler;
        this.media = media;
    }

    void start(Listener listener) {
        if (started) return;
        started = true;
        this.listener = listener;
        HandlerThread t = new HandlerThread("H6Projection");
        t.start();
        worker = new Handler(t.getLooper());
        worker.post(tick);
    }

    void stop() {
        cancelShow();
        started = false;
        if (worker != null) worker.removeCallbacks(tick);
        unbind(aaConnection);
        unbind(cpConnection);
        aaConnection = null;
        cpConnection = null;
        aaBinder = null;
        cpBinder = null;
    }

    Kind current() {
        return lastKind;
    }

    static String androidAutoAppPackage() {
        return AA_APP;
    }

    static Kind kindForPackage(String packageName) {
        if (!isProjectionPackage(packageName)) return Kind.NONE;
        String p = packageName.toLowerCase();
        if (p.contains("carplay")) return Kind.CARPLAY;
        return Kind.ANDROID_AUTO;
    }

    static boolean isProjectionPackage(String packageName) {
        if (packageName == null) return false;
        String p = packageName.toLowerCase();
        return p.equals(AA_APP)
                || p.equals("com.ts.androidauto")
                || p.equals(AA_SERVICE_PACKAGE)
                || p.equals(CP_APP)
                || p.equals(CP_HOST)
                || p.contains("androidauto")
                || p.contains("carplay")
                || p.contains("projection.gearhead");
    }

    static ComponentName componentFor(Kind kind) {
        if (kind == Kind.ANDROID_AUTO) return new ComponentName(AA_APP, AA_ACTIVITY);
        if (kind == Kind.CARPLAY) return new ComponentName(CP_APP, CP_ACTIVITY);
        return null;
    }

    /** Display-app packages to search when raising an existing projection task. */
    static String[] displayPackagesFor(Kind kind) {
        if (kind == Kind.ANDROID_AUTO) {
            return new String[]{AA_APP, "com.autolink.androidauto.app"};
        }
        if (kind == Kind.CARPLAY) {
            return new String[]{CP_APP, "com.autolink.carplay.app"};
        }
        return new String[0];
    }

    private static String[] packagesFor(Kind kind) {
        if (kind == Kind.ANDROID_AUTO) {
            return new String[]{
                    AA_APP, "com.autolink.androidauto.app", "com.ts.androidauto", AA_SERVICE_PACKAGE};
        }
        if (kind == Kind.CARPLAY) {
            return new String[]{CP_APP, "com.autolink.carplay.app", CP_HOST};
        }
        return new String[0];
    }

    /**
     * Ordered launch candidates, best first: the display activity by explicit
     * component, then whatever each projection package exports as its launcher
     * entry.
     *
     * <p>The display activity is the one that actually shows the phone, but it
     * is not exported on every ROM build — starting it then throws and the icon
     * does nothing. Handing back a list lets the caller walk down to the
     * package's own entry instead of dying on the first candidate.
     */
    java.util.List<Intent> launchIntents(Kind kind) {
        java.util.List<Intent> out = new java.util.ArrayList<>();
        if (kind == null || kind == Kind.NONE) return out;
        PackageManager pm = app.getPackageManager();
        ComponentName cn = componentFor(kind);
        if (cn != null && activityLaunchable(pm, cn)) out.add(new Intent().setComponent(cn));
        for (String pkg : packagesFor(kind)) {
            Intent launch;
            try {
                launch = pm.getLaunchIntentForPackage(pkg);
            } catch (Throwable t) {
                continue;
            }
            if (launch == null || launch.getComponent() == null) continue;
            if (cn != null && cn.equals(launch.getComponent())) continue;
            out.add(launch);
        }
        return out;
    }

    private static boolean activityLaunchable(PackageManager pm, ComponentName cn) {
        try {
            android.content.pm.ActivityInfo info = pm.getActivityInfo(cn, 0);
            return info != null && info.exported;
        } catch (Throwable t) {
            return false;
        }
    }

    Drawable iconFor(Kind kind) {
        if (kind == Kind.NONE) return null;
        // Display apps ship a car glyph; the projection services have no launcher
        // icon (generic Android). Use the bundled AA / CarPlay marks instead.
        int res = kind == Kind.ANDROID_AUTO ? R.drawable.ic_android_auto : R.drawable.ic_carplay;
        try {
            Drawable d = app.getDrawable(res);
            if (d != null) return d;
        } catch (Throwable ignored) {}
        int defRes = kind == Kind.ANDROID_AUTO ? R.drawable.ic_android_auto_default : R.drawable.ic_carplay_default;
        try {
            return app.getDrawable(defRes);
        } catch (Throwable ignored) {
            return null;
        }
    }

    String labelFor(Kind kind) {
        if (kind == Kind.ANDROID_AUTO) return "A.AUTO";
        if (kind == Kind.CARPLAY) return "CarPlay";
        return "";
    }

    /**
     * Best-effort nudge when we cannot discover the display task ourselves.
     * The projection service normally owns launching {@code AapActivity}; these
     * are the hooks visible from package manifests on the MMI.
     */
    void requestShow(Kind kind) {
        cancelShow();
        if (kind == Kind.ANDROID_AUTO) {
            try {
                Intent viewState = new Intent("ts.car.androidauto.view_state");
                viewState.putExtra("state", 1);
                app.sendBroadcast(viewState);
            } catch (Throwable ignored) {}
            // LinkCommand$Stub codes, read from the MMI's AndroidAutoService.apk:
            // 0x16 notifyBtDevicesDisconnected, 0x17 showMirrorHmi, 0x18 next,
            // 0x19 previous. Only showMirrorHmi is a "show" call; sending 0x18
            // too skipped the track on every AA open.
            sendAaTransact(0x17);
        } else if (kind == Kind.CARPLAY) {
            requestCarPlayShow();
        }
    }

    /** Cancel only an outstanding UI request, leaving presence polling intact. */
    void cancelShow() {
        CarPlayUiRequest request = pendingCarPlayShow;
        pendingCarPlayShow = null;
        if (request != null) request.cancel();
        if (worker != null && pendingCarPlayShowTick != null) {
            worker.removeCallbacks(pendingCarPlayShowTick);
        }
        pendingCarPlayShowTick = null;
    }

    private void requestCarPlayShow() {
        final Handler queue = worker;
        if (!started || queue == null) return;
        final CarPlayUiRequest request = new CarPlayUiRequest(android.os.SystemClock::uptimeMillis);
        pendingCarPlayShow = request;
        pendingCarPlayShowTick = new Runnable() {
            @Override public void run() {
                if (pendingCarPlayShow != request) return;
                final IBinder binder = ensureCpBinder();
                CarPlayUiRequest.Result result = request.attempt(new CarPlayUiRequest.Service() {
                    @Override public Integer readInt(int transaction) {
                        return ProjectionPresence.readInt(binder, CP_DESCRIPTOR, transaction);
                    }

                    @Override public boolean writeInt(int transaction, int value) {
                        if (binder == null || !binder.isBinderAlive()) return false;
                        Parcel data = Parcel.obtain();
                        Parcel reply = Parcel.obtain();
                        try {
                            data.writeInterfaceToken(CP_DESCRIPTOR);
                            data.writeInt(value);
                            if (!binder.transact(transaction, data, reply, 0)) return false;
                            reply.readException();
                            return true;
                        } catch (Throwable t) {
                            Log.w(TAG, "CarPlay requestUi failed", t);
                            return false;
                        } finally {
                            reply.recycle();
                            data.recycle();
                        }
                    }
                });
                if (result == CarPlayUiRequest.Result.RETRY && pendingCarPlayShow == request) {
                    queue.postDelayed(this, CarPlayUiRequest.RETRY_MS);
                } else {
                    Log.w(TAG, "CarPlay requestUi " + result);
                }
            }
        };
        queue.post(pendingCarPlayShowTick);
    }

    private void sendAaTransact(int code) {
        IBinder binder = ensureAaBinder();
        if (binder == null || !binder.isBinderAlive()) return;
        Parcel data = Parcel.obtain();
        try {
            data.writeInterfaceToken(AA_DESCRIPTOR);
            binder.transact(code, data, null, IBinder.FLAG_ONEWAY);
        } catch (Throwable ignored) {
        } finally {
            data.recycle();
        }
    }

    private Kind detect() {
        boolean cpLink = carPlayLinked();
        boolean aaLink = androidAutoLinked();
        // A live link beats a leftover track: after Android Auto drops, its last track can linger
        // in the media state, and CarPlay connecting next (no track yet) used to lose to it.
        if (cpLink && !aaLink) return Kind.CARPLAY;
        if (aaLink && !cpLink) return Kind.ANDROID_AUTO;
        boolean carPlay = cpLink || (media != null && media.hasCarPlayTrack());
        boolean androidAuto = aaLink || (media != null && media.hasAndroidAutoTrack());
        if (carPlay && androidAuto) {
            if (media != null && media.hasCarPlayTrack() && !media.hasAndroidAutoTrack()) {
                return Kind.CARPLAY;
            }
            if (media != null && media.hasAndroidAutoTrack() && !media.hasCarPlayTrack()) {
                return Kind.ANDROID_AUTO;
            }
            return Kind.CARPLAY;
        }
        if (carPlay) return Kind.CARPLAY;
        if (androidAuto) return Kind.ANDROID_AUTO;
        return Kind.NONE;
    }

    private boolean androidAutoLinked() {
        IBinder binder = ensureAaBinder();
        Integer status = readInt(binder, AA_DESCRIPTOR, AA_TX_GET_LINK_STATUS);
        // Impulse: 3 ACTIVATED, 7 SHOW_VIDEO, 8 AAP_FRX.
        return status != null && (status == 3 || status == 7 || status == 8);
    }

    private boolean carPlayLinked() {
        IBinder binder = ensureCpBinder();
        Integer status = readInt(binder, CP_DESCRIPTOR, CarPlayUiRequest.GET_LINK_STATUS);
        return status != null && status == CarPlayUiRequest.LINK_ACTIVATED;
    }

    private IBinder ensureAaBinder() {
        IBinder live = aaBinder;
        if (live != null && live.isBinderAlive()) return live;
        if (aaConnection != null) return aaBinder;
        aaConnection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                aaBinder = service;
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                aaBinder = null;
            }
        };
        try {
            Intent intent = new Intent(AA_SERVICE_ACTION);
            intent.setComponent(new ComponentName(AA_SERVICE_PACKAGE, AA_SERVICE_CLASS));
            if (!app.bindService(intent, aaConnection, Context.BIND_AUTO_CREATE)) {
                unbind(aaConnection);
                aaConnection = null;
            }
        } catch (Throwable t) {
            Log.w(TAG, "Android Auto bind failed", t);
            aaConnection = null;
        }
        return aaBinder;
    }

    private IBinder ensureCpBinder() {
        IBinder live = cpBinder;
        if (live != null && live.isBinderAlive()) return live;
        if (cpConnection != null) return cpBinder;
        cpConnection = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                cpBinder = service;
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                cpBinder = null;
            }
        };
        try {
            Intent intent = new Intent().setComponent(new ComponentName(CP_HOST, CP_SERVICE_CLASS));
            if (!app.bindService(intent, cpConnection, Context.BIND_AUTO_CREATE)) {
                unbind(cpConnection);
                cpConnection = null;
            }
        } catch (Throwable t) {
            Log.w(TAG, "CarPlay bind failed", t);
            cpConnection = null;
        }
        return cpBinder;
    }

    private void unbind(ServiceConnection connection) {
        if (connection == null) return;
        try {
            app.unbindService(connection);
        } catch (Throwable ignored) {}
    }

    private static Integer readInt(IBinder binder, String descriptor, int code) {
        if (binder == null || !binder.isBinderAlive()) return null;
        Parcel data = Parcel.obtain();
        Parcel reply = Parcel.obtain();
        try {
            data.writeInterfaceToken(descriptor);
            if (!binder.transact(code, data, reply, 0)) return null;
            reply.readException();
            if (reply.dataAvail() < 4) return null;
            return reply.readInt();
        } catch (Throwable t) {
            return null;
        } finally {
            reply.recycle();
            data.recycle();
        }
    }
}
