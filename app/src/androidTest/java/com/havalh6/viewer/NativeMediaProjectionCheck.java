package com.havalh6.viewer;

import android.app.Instrumentation;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** Local snapshots only. No OEM binder, USB, phone or media grants required. */
final class NativeMediaProjectionCheck {
    static void verify(Instrumentation runner) {
        Handler main = new Handler(Looper.getMainLooper());
        AtomicInteger changes = new AtomicInteger();
        MediaProjectionTracks sources = new MediaProjectionTracks(main, changes::incrementAndGet);
        MediaProjectionTracks replacement = new MediaProjectionTracks(main, () -> {});
        MediaProjectionTracks silence = new MediaProjectionTracks(main, () -> {});
        MediaProjectionTracks stopped = new MediaProjectionTracks(main, changes::incrementAndGet);
        MediaTrack player = track(MediaTrack.SRC_SESSION, "PLAYER", true);
        MediaTrack usb = track(MediaTrack.SRC_MEDIA_CENTER, "USB", false);
        MediaTrack auto = track(MediaTrack.SRC_MEDIA_CENTER, "ANDROID AUTO", true);
        MediaTrack phone = track(MediaTrack.SRC_CARPLAY, "CARPLAY", true);
        MediaTrack paused = track(MediaTrack.SRC_CARPLAY, "CARPLAY", false);
        try {
            runner.runOnMainSync(() -> sources.mediaCenter(usb));
            check(runner, "Paused USB vs live player", () -> sources.winner(player) == player
                    && sources.winner(null) == usb && !sources.hasAndroidAutoTrack());
            runner.runOnMainSync(() -> {
                sources.mediaCenter(auto);
                sources.carPlay(paused, false);
            });
            check(runner, "Live Android Auto vs paused CarPlay", () -> sources.hasAndroidAutoTrack()
                    && sources.hasCarPlayTrack() && sources.winner(player) == auto);
            runner.runOnMainSync(() -> sources.carPlay(phone, false));
            check(runner, "Playing priority", () -> sources.winner(player) == phone);
            runner.runOnMainSync(() -> sources.carPlay(null, true));
            check(runner, "Disconnect must clear immediately", () ->
                    !sources.hasCarPlayTrack() && sources.winner(player) == auto);
            runner.runOnMainSync(() -> {
                for (MediaProjectionTracks projection : new MediaProjectionTracks[]{
                        sources, replacement, silence, stopped}) {
                    projection.carPlay(phone, false);
                    projection.carPlay(null, false);
                }
                stopped.clear();
            });
            int expected = changes.get() + 1;
            SystemClock.sleep(1300);
            runner.runOnMainSync(() -> {
                sources.carPlay(null, false);
                replacement.carPlay(paused, false);
            });
            check(runner, "A brief gap must preserve the song", () ->
                    sources.winner(player) == phone && silence.winner(null) == phone);
            SystemClock.sleep(3000);
            check(runner, "A final blank and repeated blanks must both expire", () ->
                    sources.winner(player) == auto && silence.winner(null) == null);
            check(runner, "New song or stop must cancel expiry", () -> replacement.winner(null) == paused
                    && stopped.winner(null) == null && changes.get() == expected);
            runner.runOnMainSync(() -> sources.mediaCenter(null));
            check(runner, "Return to Android player", () -> sources.winner(player) == player);
            Bundle result = new Bundle();
            result.putString("projection", "player,usb,auto,carplay gap=4000ms disconnect,replacement,stop");
            runner.sendStatus(1, result);
        } finally {
            runner.runOnMainSync(() -> {
                sources.clear();
                replacement.clear();
                silence.clear();
                stopped.clear();
            });
        }
    }

    private static MediaTrack track(int source, String label, boolean playing) {
        MediaTrack track = new MediaTrack(source);
        track.appLabel = label;
        track.title = label;
        track.playing = playing;
        return track;
    }

    private static void check(Instrumentation runner, String message, BooleanSupplier test) {
        AtomicReference<Boolean> passed = new AtomicReference<>(false);
        runner.runOnMainSync(() -> passed.set(test.getAsBoolean()));
        if (!passed.get()) throw new AssertionError(message);
    }
}
