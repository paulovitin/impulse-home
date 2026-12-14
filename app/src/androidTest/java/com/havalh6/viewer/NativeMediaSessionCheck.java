package com.havalh6.viewer;

import android.app.Instrumentation;
import android.content.Intent;
import android.view.KeyEvent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** Exercise the system MediaSession binder and the visible rail, without
 * registering a global player, requesting audio focus or reading notifications. */
final class NativeMediaSessionCheck {
    private final Instrumentation runner;
    private final MainActivity activity;
    private final NativeHome home;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private static final long ACTIONS = PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
            | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS;

    private NativeMediaSessionCheck(Instrumentation runner, MainActivity activity, NativeHome home) {
        this.runner = runner;
        this.activity = activity;
        this.home = home;
    }

    static void verify(Instrumentation runner, MainActivity activity, NativeHome home) {
        new NativeMediaSessionCheck(runner, activity, home).run();
    }

    private void run() {
        MediaSession first = new MediaSession(activity, "PreviewSession");
        MediaSession second = new MediaSession(activity, "ReplacementSession");
        Bitmap cover = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888);
        cover.eraseColor(Color.rgb(21, 84, 200));
        StringBuilder commands = new StringBuilder();
        first.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { commands.append('P'); state(first, true, 42000); }
            @Override public void onPause() { commands.append('S'); state(first, false, 42000); }
            @Override public void onSkipToNext() { commands.append('N'); track(first, "Segunda", null); }
            @Override public void onSkipToPrevious() { commands.append('B'); track(first, "Primeira", cover); }
        }, handler);
        try {
            checkTransportAvailability();
            track(first, "Primeira", cover);
            state(first, false, 3000);
            connect(first);
            await("Initial metadata, cover and position", () -> title("Primeira") && blueCover() && position() == 3000);
            String original = home.read("app.viewer.media");
            Bitmap originalArt = home.mediaArt();
            state(first, false, 42000);
            await("External seek while paused", () -> position() == 42000);
            await("Seek rebuilt the metadata or cover", () -> original == home.read("app.viewer.media")
                    && originalArt == home.mediaArt());
            click("Play");
            await("Play through the card", () -> "P".contentEquals(commands) && button("Pause") != null);
            long baseline = home.scene.getRenderedFrameCount();
            await("Live progress", () -> position() >= 42500);
            long extraFrames = home.scene.getRenderedFrameCount() - baseline;
            require(extraFrames <= 1, "Position updates woke the parked vehicle: " + extraFrames);
            click("Pause");
            await("Pause through the card", () -> "PS".contentEquals(commands)
                    && button("Play") != null && position() == 42000);
            click("Next track");
            await("Next did not clear the old cover", () -> "PSN".contentEquals(commands)
                    && title("Segunda") && home.mediaArt() == null);
            click("Previous track");
            await("Previous did not restore the cover", () -> "PSNB".contentEquals(commands)
                    && title("Primeira") && blueCover());
            // Same package, song and cover. Only the session token and
            // playhead differ, so metadata alone cannot detect the switch.
            track(second, "Primeira", cover);
            StringBuilder keys = new StringBuilder();
            second.setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS | MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS);
            StringBuilder live = new StringBuilder();
            StringBuilder buttons = new StringBuilder();
            second.setCallback(new MediaSession.Callback() {
                @Override public void onPause() { live.append('S'); }
                @Override public void onPlay() { live.append('P'); }
                @Override public boolean onMediaButtonEvent(Intent intent) {
                    KeyEvent event = intent.getParcelableExtra(Intent.EXTRA_KEY_EVENT);
                    if (event != null && event.getKeyCode() == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) {
                        keys.append(event.getAction() == KeyEvent.ACTION_DOWN ? 'D' : 'U');
                    } else if (event != null) {
                        String name = KeyEvent.keyCodeToString(event.getKeyCode()).replace("KEYCODE_MEDIA_", "");
                        if (buttons.length() > 0) buttons.append(' ');
                        buttons.append(name).append(event.getAction() == KeyEvent.ACTION_DOWN ? '+' : '-');
                    } else keys.append('?');
                    return true;
                }
            }, handler);
            second.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY_PAUSE)
                    .setState(PlaybackState.STATE_PAUSED, 12000, 0f).build());
            MediaController replacement = new MediaController(activity, second.getSessionToken());
            runner.runOnMainSync(() -> {
                // The handover is queued. The widget is still showing the first session.
                MediaNowPlaying.emitFromController(replacement);
                home.onAction("mediaNext");
                // bindSession will run before this tap, but its posted card
                // update is behind it. Do not send this tap to the new app.
                handler.post(() -> home.onAction("mediaPrev"));
            });
            await("Widget skip must reach the session selected at tap time", () ->
                    "PSNBN".contentEquals(commands) && keys.length() == 0
                            && title("Primeira") && position() == 12000);
            track(second, "Outra fonte", null);
            await("Replacement publishes new metadata", () -> title("Outra fonte"));
            track(first, "Antiga", null);
            state(first, true, 1000);
            SystemClock.sleep(350);
            await("Late event from previous session", () -> title("Outra fonte") && position() == 12000);
            click("Play");
            await("Send both keys to the selected session", () ->
                    "DU".contentEquals(keys) && buttons.length() == 0 && "PSNBN".contentEquals(commands));
            // Change the controller and tap in one main-loop turn. The old
            // snapshot is still on screen until the state callback runs.
            MediaSession selected = second;
            runner.runOnMainSync(() -> {
                state(selected, true, 12000);
                home.onAction("mediaPlayPause");
            });
            await("Pause an externally resumed session", () ->
                    "S".contentEquals(live) && button("Pause") != null);
            runner.runOnMainSync(() -> {
                state(selected, false, 12000);
                home.onAction("mediaPlayPause");
            });
            await("Resume an externally paused session", () ->
                    "SP".contentEquals(live) && button("Play") != null
                            && "DU".contentEquals(keys) && buttons.length() == 0 && "PSNBN".contentEquals(commands));
            // This player only understands explicit button events. Require one
            // down/up pair per tap and no second command on either session.
            selected.setPlaybackState(new PlaybackState.Builder().setActions(0)
                    .setState(PlaybackState.STATE_PAUSED, 12000, 0f).build());
            click("Play");
            click("Previous track");
            click("Next track");
            String expected = "PLAY+ PLAY- PREVIOUS+ PREVIOUS- NEXT+ NEXT-";
            await("Explicit play and skip keys", () -> expected.contentEquals(buttons));
            selected.setPlaybackState(new PlaybackState.Builder().setActions(0)
                    .setState(PlaybackState.STATE_PLAYING, 12000, 1f).build());
            await("Button-only player started", () -> button("Pause") != null);
            click("Pause");
            await("Explicit pause without duplicate transport", () ->
                    (expected + " PAUSE+ PAUSE-").contentEquals(buttons) && "DU".contentEquals(keys)
                            && "SP".contentEquals(live) && "PSNBN".contentEquals(commands));
            second.release();
            second = null;
            await("Session destruction left the player active", () -> empty() && home.mediaArt() == null
                    && button("Play") != null && !button("Play").isEnabled());
            Bundle results = new Bundle();
            results.putString("media", "seek=42000 commands=" + commands + " toggle=" + keys + " extra3d=" + extraFrames);
            runner.sendStatus(1, results);
        } finally {
            connect(null);
            if (second != null) second.release();
            first.release();
            cover.recycle();
        }
    }

    private void checkTransportAvailability() {
        try {
            checkTransport(new JSONObject().put("title", "Faixa"), true);
            checkTransport(new JSONObject().put("artist", "Artista").put("hasTrack", false), true);
            checkTransport(new JSONObject().put("title", "Bloqueada").put("hasTrack", true)
                    .put("needsListener", true), false);
            checkTransport(new JSONObject().put("album", "Álbum"), false);
        } catch (org.json.JSONException e) {
            throw new AssertionError(e);
        }
    }

    private void checkTransport(JSONObject payload, boolean enabled) {
        activity.notifyMediaNowPlaying(payload);
        await("Rail and widget disagree on transport for " + payload, () -> {
            if (home.mediaSnapshot().available != enabled) return false;
            for (String label : new String[]{"Previous track", "Play", "Next track"}) {
                View control = button(label);
                if (control == null || control.isEnabled() != enabled) return false;
                if (enabled) {
                    android.graphics.drawable.Drawable background = control.getBackground();
                    android.graphics.drawable.Drawable idle = background.getCurrent();
                    try {
                        control.setPressed(true);
                        require(background.getCurrent() != idle, "Missing pressed state for " + label);
                    } finally {
                        control.setPressed(false);
                    }
                    require(background.getCurrent() == idle, "Stuck pressed state for " + label);
                }
            }
            return true;
        });
    }

    private void connect(MediaSession session) {
        MediaController controller = session == null ? null : new MediaController(activity, session.getSessionToken());
        runner.runOnMainSync(() -> MediaNowPlaying.emitFromController(controller));
    }

    private static void track(MediaSession session, String title, Bitmap cover) {
        MediaMetadata.Builder b = new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Teste local")
                .putLong(MediaMetadata.METADATA_KEY_DURATION, 90000);
        if (cover != null) b.putBitmap(MediaMetadata.METADATA_KEY_ART, cover);
        session.setMetadata(b.build());
    }

    private static void state(MediaSession session, boolean playing, long position) {
        session.setPlaybackState(new PlaybackState.Builder().setActions(ACTIONS)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED,
                        position, playing ? 1f : 0f, SystemClock.elapsedRealtime()).build());
    }

    private View rail() {
        return activity.getWindow().getDecorView().findViewWithTag("bottomCard:media");
    }

    private boolean title(String name) { return find(rail(), name, true) != null; }
    private View button(String label) { return find(rail(), label, false); }
    private long position() { return home.openingPanels().playback.position(-1, 90000); }
    private boolean blueCover() {
        Bitmap image = home.mediaArt();
        if (image == null || image.isRecycled()) return false;
        int pixel = image.getPixel(image.getWidth() / 2, image.getHeight() / 2);
        return Color.blue(pixel) - Color.red(pixel) > 100;
    }
    private boolean empty() {
        try {
            JSONObject payload = new JSONObject(home.read("app.viewer.media"));
            return !payload.optBoolean("hasTrack") && payload.optString("packageName").isEmpty();
        } catch (org.json.JSONException ignored) { return false; }
    }

    private void click(String label) {
        AtomicReference<Boolean> clicked = new AtomicReference<>(false);
        runner.runOnMainSync(() -> {
            View view = button(label);
            clicked.set(view != null && view.isEnabled() && view.performClick());
        });
        require(clicked.get(), "Missing live rail button " + label);
    }

    private static View find(View root, String label, boolean text) {
        if (root == null || !root.isShown()) return null;
        if (text && root instanceof TextView && label.contentEquals(((TextView) root).getText())) return root;
        if (!text && label.equals(root.getContentDescription())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); ++i) {
                View child = find(group.getChildAt(i), label, text);
                if (child != null) return child;
            }
        }
        return null;
    }

    private void await(String message, BooleanSupplier probe) {
        AtomicReference<Throwable> failed = new AtomicReference<>();
        AtomicReference<Boolean> result = new AtomicReference<>(false);
        long end = SystemClock.uptimeMillis() + 1800;
        do {
            runner.runOnMainSync(() -> {
                try { result.set(probe.getAsBoolean()); }
                catch (Throwable e) { failed.set(e); }
            });
            if (failed.get() != null) throw new AssertionError(message, failed.get());
            if (result.get()) return;
            SystemClock.sleep(32);
        } while (SystemClock.uptimeMillis() < end);
        throw new AssertionError(message);
    }

    private static void require(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }
}
