package com.havalh6.viewer;

import android.app.Notification;
import android.content.ComponentName;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.Icon;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import android.util.Log;

import java.util.List;

/**
 * Notification listener required for {@link MediaSessionManager#getActiveSessions}.
 * Session watch runs here (not from the Activity) so OEM/API media permission checks pass.
 * Enable via:
 * {@code adb shell cmd notification allow_listener com.havalh6.viewer/com.havalh6.viewer.MediaNotificationListener}
 */
public final class MediaNotificationListener extends NotificationListenerService {
    private static final String TAG = "H6Media";
    private static volatile MediaNotificationListener instance;

    private volatile boolean sessionAccessDenied;
    private MediaSessionManager manager;
    private MediaController controller;
    private MediaSessionManager.OnActiveSessionsChangedListener sessionsListener;
    private ComponentName selfComponent;

    static MediaNotificationListener getInstance() {
        return instance;
    }

    static boolean sessionAccessDenied() {
        MediaNotificationListener listener = instance;
        return listener != null && listener.sessionAccessDenied;
    }

    static boolean isConnected() {
        return instance != null;
    }

    @Override
    public void onListenerConnected() {
        super.onListenerConnected();
        instance = this;
        selfComponent = new ComponentName(this, MediaNotificationListener.class);
        manager = (MediaSessionManager) getSystemService(MEDIA_SESSION_SERVICE);
        Log.i(TAG, "Notification listener connected");
        startSessionWatch(true);
        MediaNowPlaying.onListenerConnected();
    }

    @Override
    public void onListenerDisconnected() {
        stopSessionWatch();
        if (instance == this) {
            instance = null;
            Log.i(TAG, "Notification listener disconnected");
            MediaNowPlaying.onListenerDisconnected();
        }
        super.onListenerDisconnected();
    }

    private void startSessionWatch(boolean retry) {
        stopSessionWatch();
        if (manager == null) return;
        sessionsListener = new MediaSessionManager.OnActiveSessionsChangedListener() {
            @Override public void onActiveSessionsChanged(List<MediaController> list) {
                if (instance == MediaNotificationListener.this && sessionsListener == this) {
                    pickController(list, false);
                }
            }
        };
        boolean registered = false;
        try {
            manager.addOnActiveSessionsChangedListener(sessionsListener, selfComponent);
            registered = true;
            refreshController();
        } catch (SecurityException e) {
            denySessionAccess(e);
        } catch (Throwable t) {
            // A failed snapshot does not invalidate a successful subscription.
            if (!registered) stopSessionWatch();
            Log.w(TAG, "NLS session watch failed", t);
            if (!retry) return;
            MediaSessionManager.OnActiveSessionsChangedListener watch = sessionsListener;
            new Handler(getMainLooper()).post(() -> {
                if (instance != this || sessionsListener != watch || controller != null || sessionAccessDenied) return;
                if (watch == null) startSessionWatch(false);
                else requestPush();
            });
        }
    }

    private void refreshController() {
        List<MediaController> active = manager.getActiveSessions(selfComponent);
        sessionAccessDenied = false;
        pickController(active, true);
    }

    private void denySessionAccess(SecurityException error) {
        sessionAccessDenied = true;
        stopSessionWatch();
        Log.w(TAG, "NLS missing media session access", error);
        MediaNowPlaying.emitNeedsListener();
    }

    void requestPush() {
        if (instance != this) return;
        if (sessionsListener == null) {
            startSessionWatch(true);
            return;
        }
        if (manager != null && selfComponent != null) {
            try {
                refreshController();
                return;
            } catch (SecurityException e) {
                denySessionAccess(e);
                return;
            } catch (Throwable ignored) {}
        }
        emitCurrent();
    }

    private void stopSessionWatch() {
        if (manager != null && sessionsListener != null) {
            try {
                manager.removeOnActiveSessionsChangedListener(sessionsListener);
            } catch (Exception ignored) {}
        }
        sessionsListener = null;
        controller = null;
    }

    private void pickController(List<MediaController> controllers, boolean refresh) {
        MediaController next = null;
        MediaController fallback = null;
        if (controllers != null) {
            for (MediaController c : controllers) {
                if (c == null) continue;
                PlaybackState st = c.getPlaybackState();
                if (st != null && st.getState() == PlaybackState.STATE_ERROR) continue;
                if (st != null && st.getState() == PlaybackState.STATE_PLAYING) {
                    next = c;
                    break;
                }
                if (fallback == null) fallback = c;
            }
            if (next == null) next = fallback;
            // Last resort: take an ERROR session so art/title still show.
            if (next == null) {
                for (MediaController c : controllers) {
                    if (c != null) { next = c; break; }
                }
            }
        }
        // Android can return a new controller object for the same token on
        // each active-list change. The selected session has its own callbacks.
        if (!refresh && controller != null && next != null
                && controller.getSessionToken().equals(next.getSessionToken())) return;
        controller = next;
        emitCurrent();
    }

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (controller == null || sbn == null) return;
        if (!sbn.getPackageName().equals(controller.getPackageName())) return;
        if (!MediaNowPlaying.needsArtwork()) return;
        emitCurrent();
    }

    private void emitCurrent() {
        MediaNowPlaying.emitFromController(controller);
    }

    /**
     * YouTube (and some other players) put the video thumbnail on the media
     * notification instead of {@code MediaMetadata} album art.
     */
    Bitmap artworkFromNotification(String packageName) {
        if (packageName == null || packageName.isEmpty()) return null;
        StatusBarNotification[] notifs;
        try {
            notifs = getActiveNotifications();
        } catch (Throwable t) {
            Log.w(TAG, "getActiveNotifications failed", t);
            return null;
        }
        if (notifs == null) return null;
        Bitmap best = null;
        int bestArea = 0;
        for (StatusBarNotification sbn : notifs) {
            if (sbn == null || !packageName.equals(sbn.getPackageName())) continue;
            // Only the player's own media notification. The same app's other notifications
            // (a channel's new upload, a recommendation) carry big pictures of other videos,
            // and the largest one used to win, so the card showed a stale or unrelated cover.
            if (!isMediaNotification(sbn.getNotification())) continue;
            Bitmap candidate = bitmapFromNotification(sbn.getNotification());
            if (candidate == null || candidate.isRecycled()) continue;
            int area = candidate.getWidth() * candidate.getHeight();
            if (area > bestArea) {
                best = candidate;
                bestArea = area;
            }
        }
        return best;
    }

    private static boolean isMediaNotification(Notification n) {
        if (n == null) return false;
        if (Notification.CATEGORY_TRANSPORT.equals(n.category)) return true;
        return n.extras != null && n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION);
    }

    private Bitmap bitmapFromNotification(Notification n) {
        if (n == null) return null;
        Bitmap best = null;
        Bundle extras = n.extras;
        if (extras != null) {
            best = larger(best, extraBitmap(extras, Notification.EXTRA_PICTURE));
            best = larger(best, extraBitmap(extras, Notification.EXTRA_LARGE_ICON_BIG));
            best = larger(best, extraBitmap(extras, Notification.EXTRA_LARGE_ICON));
            if (Build.VERSION.SDK_INT >= 31) {
                best = larger(best, iconToBitmap(extraIcon(extras, Notification.EXTRA_PICTURE_ICON)));
            }
        }
        best = larger(best, iconToBitmap(n.getLargeIcon()));
        return MediaTrack.usableArt(best);
    }

    private static Bitmap larger(Bitmap a, Bitmap b) {
        if (b == null || b.isRecycled()) return a;
        if (a == null || a.isRecycled()) return b;
        int aArea = a.getWidth() * a.getHeight();
        int bArea = b.getWidth() * b.getHeight();
        return bArea > aArea ? b : a;
    }

    @SuppressWarnings("deprecation")
    private static Bitmap extraBitmap(Bundle extras, String key) {
        if (extras == null || key == null) return null;
        try {
            Object v;
            if (Build.VERSION.SDK_INT >= 33) {
                v = extras.getParcelable(key, Bitmap.class);
            } else {
                v = extras.getParcelable(key);
            }
            return v instanceof Bitmap ? (Bitmap) v : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static Icon extraIcon(Bundle extras, String key) {
        if (extras == null || key == null) return null;
        try {
            Object v;
            if (Build.VERSION.SDK_INT >= 33) {
                v = extras.getParcelable(key, Icon.class);
            } else {
                v = extras.getParcelable(key);
            }
            return v instanceof Icon ? (Icon) v : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private Bitmap iconToBitmap(Icon icon) {
        if (icon == null) return null;
        try {
            return drawableToBitmap(icon.loadDrawable(this));
        } catch (Throwable t) {
            return null;
        }
    }

    private static Bitmap drawableToBitmap(Drawable d) {
        if (d == null) return null;
        if (d instanceof BitmapDrawable) {
            Bitmap bmp = ((BitmapDrawable) d).getBitmap();
            return bmp == null || bmp.isRecycled() ? null : bmp;
        }
        int w = d.getIntrinsicWidth();
        int h = d.getIntrinsicHeight();
        if (w <= 0) w = 256;
        if (h <= 0) h = 256;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        d.setBounds(0, 0, w, h);
        d.draw(c);
        return bmp;
    }
}
