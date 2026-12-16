package com.havalh6.viewer;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;

/**
 * Asks Impulse to hold the car's own A/C popup back, so this app can show its own.
 *
 * Impulse does the actual work: while this lease is held it keeps {@code com.beantechs.hvac}
 * disabled. Measured on the car 2026-09-22, that stops the OEM popup without touching the A/C
 * itself — the physical buttons still actuate and {@code car.hvac.panel_display_notify} still
 * fires, which is the trigger the page uses to raise its own popup.
 *
 * Two things this class is careful about:
 *
 * <ul>
 *   <li><b>Never assume the lease was granted.</b> Impulse refuses it when the owner has not
 *       enabled the hand-off, when this build is too old to declare it, or when the signer is not
 *       accepted — and the owner can switch it off while we are bound. The popup must only be ours
 *       while {@link #isActive()} is true, or both popups would appear at once.</li>
 *   <li><b>Give Impulse a way to notice we died.</b> {@link #token} is handed over and Impulse
 *       links to its death, so a crash of this process restores the car's A/C screen without
 *       anything polling. That is why it is a plain {@link Binder} owned by this process.</li>
 * </ul>
 */
final class ClimateHandoff {

    private static final String TAG = "ClimateHandoff";

    private static final String IMPULSE_PACKAGE = "br.com.redesurftank.havalshisuku";
    private static final String ACTION_CLIMATE_BRIDGE =
            "br.com.redesurftank.havalshisuku.ACTION_CLIMATE_BRIDGE";

    /** Must match ViewerClimateBridgeService on the Impulse side. */
    private static final int MSG_TAKE_CLIMATE_CONTROL = 1;
    private static final int MSG_RELEASE_CLIMATE_CONTROL = 2;
    private static final int MSG_CLIMATE_CONTROL_STATE = 3;
    /** Impulse -> us: one of its fan buttons was tapped. */
    private static final int MSG_SHOW_PANEL = 4;
    private static final String KEY_TOKEN = "token";
    /** Tells Impulse this build answers {@link #MSG_SHOW_PANEL}. */
    private static final String KEY_SHOW_PANEL = "showPanel";

    /** Set by the activity; runs on the main thread when Impulse asks for the A/C panel. */
    private Runnable panelRequest;
    private static final String EXTRA_CALLER = "caller";

    interface Listener {
        /** Called on the main thread whenever the OEM popup suppression starts or stops. */
        void onClimateHandoffChanged(boolean active);
    }

    private final Context context;
    private final PendingIntent callerToken;
    private final Listener listener;

    /** Handed to Impulse purely so it can watch this process die. */
    private final Binder token = new Binder();

    // Each TAKE gets a distinct reply endpoint. Messages already queued by a previous
    // service connection or foreground interval cannot grant or revoke the new lease.
    static final class Replies {
        private Object current;

        Object begin() { return current = new Object(); }
        void invalidate() { current = null; }
        boolean accepts(Object ticket) { return ticket != null && ticket == current; }
    }

    private final Replies replies = new Replies();

    private void forgetGrant() {
        replies.invalidate();
        setActive(false);
    }

    private static final long FIRST_RETRY_MS = 2000L;
    private static final long MAX_RETRY_MS = 60000L;
    /** Grace before handing the popup back on pause, so app-switching does not thrash pm. */
    private static final long BACKGROUND_RELEASE_DELAY_MS = 1500L;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private Messenger impulse;
    private boolean bound;
    private boolean active;
    private boolean stopped;
    private boolean ready;
    /** The owner's choice (CLIMA popup switch): off keeps the car's own A/C panel. */
    private boolean enabled = true;
    /** The overlay can show our panel while we are not in front, so the lease stays held. */
    private boolean holdInBackground;
    /** Whether this activity is in front. Starts true: onResume follows onCreate. */
    private boolean foreground = true;
    private long retryDelayMs = FIRST_RETRY_MS;

    ClimateHandoff(Context context, PendingIntent callerToken, Listener listener) {
        this.context = context.getApplicationContext();
        this.callerToken = callerToken;
        this.listener = listener;
    }

    void setPanelRequestListener(Runnable value) {
        panelRequest = value;
    }

    /** True while Impulse is really holding the OEM A/C app back for us. */
    boolean isActive() {
        return active;
    }

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            forgetGrant();
            impulse = new Messenger(service);
            retryDelayMs = FIRST_RETRY_MS;
            requestControl();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            // Impulse's process died. The binding survives, so Android calls onServiceConnected
            // again when it comes back; we only stop believing we own the popup meanwhile.
            impulse = null;
            forgetGrant();
        }

        @Override
        public void onBindingDied(ComponentName name) {
            // Impulse was UPGRADED or removed. Unlike a process death this kills the binding for
            // good, and nothing reconnects on its own - measured on the car 2026-09-23, an Impulse
            // reinstall left the viewer unbound until it was restarted, with the hand-off silently
            // inert. Rebind on a backoff.
            Log.w(TAG, "Impulse binding died (upgrade or uninstall); will rebind");
            impulse = null;
            forgetGrant();
            rebindLater();
        }

        @Override
        public void onNullBinding(ComponentName name) {
            Log.w(TAG, "Impulse climate bridge returned no binder");
            impulse = null;
            forgetGrant();
            rebindLater();
        }
    };

    /**
     * Rebinds after Impulse is replaced. The delay backs off because an Impulse that is not
     * installed at all must not cost a bind attempt every second for the life of the app.
     */
    private void rebindLater() {
        if (stopped) return;
        unbindQuietly();
        long delay = retryDelayMs;
        retryDelayMs = Math.min(retryDelayMs * 3, MAX_RETRY_MS);
        handler.removeCallbacks(rebind);
        handler.postDelayed(rebind, delay);
    }

    private final Runnable rebind = () -> {
        if (stopped) return;
        start();
    };

    static boolean supportsPackage(String packageName) {
        // Only the original viewer can bind without a capability check.
        return ImpulseViewerAccess.registered(packageName);
    }

    void start() {
        if (!supportsPackage(context.getPackageName())
                && MainActivity.resolveVehicleAccess(context) != ImpulseViewerAccess.ALLOWED) return;
        stopped = false;
        if (bound) return;
        Intent intent = new Intent(ACTION_CLIMATE_BRIDGE).setPackage(IMPULSE_PACKAGE);
        try {
            bound = context.bindService(intent, connection, Context.BIND_AUTO_CREATE);
        } catch (Exception e) {
            bound = false;
            Log.w(TAG, "bindService failed (" + e.getClass().getSimpleName() + ")");
        }
        if (!bound) {
            // No Impulse on this car, or a build without the bridge. The car keeps its own popup,
            // and we look again later in case it is installed or upgraded meanwhile.
            Log.w(TAG, "Impulse climate bridge unavailable; leaving the OEM A/C popup alone");
            forgetGrant();
            rebindLater();
        }
    }

    void stop() {
        releaseControl();
        stopped = true;
        handler.removeCallbacks(rebind);
        handler.removeCallbacks(releaseForBackground);
        unbindQuietly();
        impulse = null;
        forgetGrant();
    }

    private void unbindQuietly() {
        if (!bound) return;
        try {
            context.unbindService(connection);
        } catch (Exception e) {
            Log.w(TAG, "unbindService failed (" + e.getClass().getSimpleName() + ")");
        }
        bound = false;
    }

    /**
     * Keep the OEM A/C popup available throughout startup and while the dashboard is hidden.
     * A short delay prevents repeated handoffs during quick app switches.
     */
    void setForeground(boolean value) {
        if (foreground == value) return;
        foreground = value;
        handler.removeCallbacks(releaseForBackground);
        if (value) {
            requestControl();
        } else if (!holdInBackground) {
            // The remote hold has a grace period. Local presentation ends immediately.
            forgetGrant();
            handler.postDelayed(releaseForBackground, BACKGROUND_RELEASE_DELAY_MS);
        }
    }

    /** True while an overlay can draw our panel with the viewer hidden. */
    void setHoldInBackground(boolean value) {
        if (holdInBackground == value) return;
        holdInBackground = value;
        if (foreground) return;
        handler.removeCallbacks(releaseForBackground);
        if (value) {
            requestControl();
        } else {
            forgetGrant();
            handler.postDelayed(releaseForBackground, BACKGROUND_RELEASE_DELAY_MS);
        }
    }

    private final Runnable retake = this::requestControl;

    /** Gives the car its own A/C app for a while (the gear in our panel), then asks again. */
    void handBack(long retakeMs) {
        releaseControl();
        handler.removeCallbacks(retake);
        handler.postDelayed(retake, retakeMs);
    }

    private final Runnable releaseForBackground = () -> {
        if (foreground) return;
        releaseControl();
    };

    /** Drops the lease without unbinding, so the car shows its own popup again. */
    private void releaseControl() {
        if (impulse == null) return;
        try {
            Message message = Message.obtain(null, MSG_RELEASE_CLIMATE_CONTROL);
            message.getData().putBinder(KEY_TOKEN, token);
            impulse.send(message);
        } catch (RemoteException e) {
            Log.w(TAG, "Could not hand the climate lease back: " + e.getMessage());
        }
    }

    void setEnabled(boolean value) {
        if (enabled == value) return;
        enabled = value;
        handler.removeCallbacks(releaseForBackground);
        if (value) requestControl();
        else releaseControl();
    }

    void onViewerReady() {
        if (ready) return;
        ready = true;
        requestControl();
    }

    private void requestControl() {
        // Bound but not ready yet: the lease is taken at onViewerReady instead, so the car keeps
        // its own popup until we can actually show ours.
        if (impulse == null || !ready || !enabled) return;
        if (!foreground && !holdInBackground) return;
        Message message = Message.obtain(null, MSG_TAKE_CLIMATE_CONTROL);
        Bundle data = new Bundle();
        data.putParcelable(EXTRA_CALLER, callerToken);
        data.putBinder(KEY_TOKEN, token);
        data.putBoolean(KEY_SHOW_PANEL, true);
        message.setData(data);
        Object ticket = replies.begin();
        message.replyTo = new Messenger(new Handler(Looper.getMainLooper(), reply -> {
            if (reply.what == MSG_SHOW_PANEL) {
                // One of Impulse's fan buttons: only the current lease may raise our panel.
                if (replies.accepts(ticket) && isActive() && panelRequest != null) panelRequest.run();
                return true;
            }
            if (reply.what != MSG_CLIMATE_CONTROL_STATE) return false;
            if (replies.accepts(ticket)) setActive(reply.arg1 == 1);
            return true;
        }));
        try {
            impulse.send(message);
        } catch (RemoteException e) {
            Log.w(TAG, "Could not request the climate lease: " + e.getMessage());
            forgetGrant();
        }
    }

    private void setActive(boolean value) {
        if (active == value) return;
        active = value;
        Log.w(TAG, "Climate hand-off " + (value ? "ACTIVE (our popup)" : "off (the car's popup)"));
        if (listener != null) listener.onClimateHandoffChanged(value);
    }
}
